package cn.dogserver.core.chunks;

import cn.dogserver.core.DogServerCore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.scheduler.BukkitTask;

public final class ChunkMaintenance implements Listener, AutoCloseable {
    private static final String SETTINGS = "chunk-maintenance.";
    private static final List<String> DIMENSIONS = List.of("survival_world", "survival_world_nether", "survival_world_the_end");
    private static final int BUFFER_LIMIT = 16_384;

    private record Visit(ChunkIndex.Key chunk, long startedNanos) {}
    private final DogServerCore plugin;
    private final Path directory;
    private final ScheduledExecutorService io;
    private final AtomicBoolean scanning = new AtomicBoolean();
    private final Map<UUID, Visit> visits = new HashMap<>();
    private final Object bufferLock = new Object();
    private Map<ChunkIndex.Key, ChunkIndex.Change> pending = new HashMap<>();
    private Map<String, UUID> worlds = Map.of();
    private final TrackingFence fence;
    private final Map<String, UUID> startupWorlds = new HashMap<>();
    private volatile boolean ready;
    private volatile boolean collecting;
    private volatile boolean broken;
    private volatile boolean closed;
    private BukkitTask pulse;
    private BukkitTask bootstrap;
    private ChunkIndex db; // accessed only by the worker

    public ChunkMaintenance(DogServerCore plugin) {
        this.plugin = plugin;
        directory = plugin.getDataFolder().toPath().resolve("data/chunk-maintenance");
        fence = new TrackingFence(directory);
        io = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "DogCore-chunk-index");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
    }

    public void start() {
        try {
            if (!plugin.getConfig().getBoolean(SETTINGS + "enabled", false)) {
                fence.recordDisabledRun();
                return;
            }
            fence.begin();
        } catch (Exception e) {
            fail("Cannot establish continuous chunk tracking", e);
            return;
        }
        collecting = true;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        sample();
        bootstrap = plugin.getServer().getScheduler().runTaskLater(plugin, this::openIndex, 20L);
    }

    private void openIndex() {
        bootstrap = null;
        var ids = new HashMap<String, UUID>();
        for (World world : plugin.getServer().getWorlds()) {
            String id = allowedDimension(world);
            if (id != null) ids.put(id, world.getUID());
        }
        if (ids.size() != DIMENSIONS.size()) {
            fail("三个目标维度未全部加载；没有开始记录", null);
            return;
        }
        if (broken) return;
        for (var seen : startupWorlds.entrySet()) {
            if (!seen.getValue().equals(ids.get(seen.getKey()))) {
                fail("World identity changed during tracker startup", null);
                return;
            }
        }
        worlds = Map.copyOf(ids);
        startupWorlds.clear();
        String identity = String.join(",", DIMENSIONS.stream().map(id -> id + "=" + ids.get(id)).toList());
        io.execute(() -> {
            try {
                db = new ChunkIndex(directory, identity);
                if (db.hasGap()) {
                    fail("上一次记录未完整结束；没有生成候选", null);
                    return;
                }
                if (!closed && !broken) ready = true;
            } catch (Exception | LinkageError e) {
                fail("SQLite 索引打开失败", e);
            }
        });
        io.scheduleWithFixedDelay(this::flushSafely, 2, 2, TimeUnit.SECONDS);
        pulse = plugin.getServer().getScheduler().runTaskTimer(plugin, this::sample, 20L, 20L);
    }

    private void fail(String reason, Throwable error) {
        if (broken) return;
        broken = true;
        collecting = false;
        plugin.getLogger().log(Level.WARNING, "[区块维护] " + reason + "；已停止本次索引，保留地图。", error);
        // A stale advisory report is never a deletion manifest. Remove it on controlled failures.
        if (!closed && !io.isShutdown()) {
            try { io.execute(() -> {
                try { Files.deleteIfExists(directory.resolve("preview.tsv")); }
                catch (Exception ignored) { /* report includes explicit advisory marker and generation time */ }
            }); } catch (java.util.concurrent.RejectedExecutionException ignored) {}
        }
    }

    private static String allowedDimension(World world) {
        if (world == null) return null;
        var key = world.getKey();
        return "minecraft".equals(key.getNamespace()) && DIMENSIONS.contains(key.getKey()) ? key.getKey() : null;
    }

    private ChunkIndex.Key key(World world, int x, int z) {
        String dimension = allowedDimension(world);
        if (dimension == null) return null;
        UUID uid = world.getUID();
        if (worlds.isEmpty()) {
            UUID previous = startupWorlds.putIfAbsent(dimension, uid);
            if (previous != null && !previous.equals(uid)) {
                fail("Conflicting world IDs during tracker startup", null);
                return null;
            }
        } else if (!uid.equals(worlds.get(dimension))) {
            fail("Unexpected world ID while tracking chunks", null);
            return null;
        }
        return new ChunkIndex.Key(dimension, x, z);
    }

    private ChunkIndex.Key key(Location location) {
        return location == null ? null : key(location.getWorld(), location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    private void add(ChunkIndex.Key k, long generated, long visited, long duration, boolean protectedChunk) {
        if (!collecting || k == null) return;
        boolean overflow;
        synchronized (bufferLock) {
            overflow = pending.size() >= BUFFER_LIMIT && !pending.containsKey(k);
            if (!overflow) pending.merge(k, new ChunkIndex.Change(generated, visited, duration, protectedChunk), ChunkIndex.Change::merge);
        }
        if (overflow) fail("事件缓冲区已满，记录可能有断档", null);
    }

    private void flush() throws Exception {
        if (db == null || broken) return;
        Map<ChunkIndex.Key, ChunkIndex.Change> batch;
        synchronized (bufferLock) {
            batch = pending;
            pending = new HashMap<>();
        }
        db.flush(batch);
    }

    private void flushSafely() {
        try { flush(); }
        catch (Exception | LinkageError e) { fail("SQLite 批量写入失败", e); }
    }

    private void protect(Block block) {
        if (collecting && block != null) add(key(block.getWorld(), block.getX() >> 4, block.getZ() >> 4), 0, 0, 0, true);
    }
    private void protect(Location where) {
        if (collecting) add(key(where), 0, 0, 0, true);
    }

    private void transition(Player player, Location where, long nano, long millis, boolean heartbeat) {
        UUID playerId = player.getUniqueId();
        ChunkIndex.Key next = key(where);
        Visit previous = visits.get(playerId);
        if (previous != null && !heartbeat && previous.chunk.equals(next)) return;
        if (previous != null) {
            long elapsed = Math.max(1, TimeUnit.NANOSECONDS.toMillis(nano - previous.startedNanos));
            add(previous.chunk, 0, millis, Math.min(elapsed, ChunkIndex.STAY_LIMIT_MS), false);
        }
        if (next == null) {
            visits.remove(playerId);
        } else {
            visits.put(playerId, new Visit(next, nano));
            add(next, 0, millis, previous == null || !previous.chunk.equals(next) ? 1 : 0, false);
        }
    }

    private void sample() {
        if (!collecting) return;
        long now = System.nanoTime(), wall = System.currentTimeMillis();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            transition(player, player.getLocation(), now, wall, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void generated(ChunkLoadEvent e) {
        // Buffer protection and visits immediately, but do not enroll new chunks before ID binding.
        if (!collecting || worlds.isEmpty() || !e.isNewChunk()) return;
        var c = e.getChunk();
        add(key(c.getWorld(), c.getX(), c.getZ()), System.currentTimeMillis(), 0, 0, false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void worldLoaded(WorldLoadEvent e) {
        if (!worlds.isEmpty() && allowedDimension(e.getWorld()) != null) fail("跟踪中的维度重新加载；需要重新核对档期", null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void worldUnloaded(WorldUnloadEvent e) {
        if (!closed && !plugin.getServer().isStopping() && allowedDimension(e.getWorld()) != null) fail("跟踪中的维度已卸载", null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void move(PlayerMoveEvent e) {
        if (!collecting || !e.hasChangedBlock() || e instanceof PlayerTeleportEvent) return;
        Location from = e.getFrom(), to = e.getTo();
        if ((from.getBlockX() >> 4) != (to.getBlockX() >> 4) || (from.getBlockZ() >> 4) != (to.getBlockZ() >> 4)
                || from.getWorld() != to.getWorld()) {
            transition(e.getPlayer(), to, System.nanoTime(), System.currentTimeMillis(), false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent e) {
        if (collecting) transition(e.getPlayer(), e.getTo(), System.nanoTime(), System.currentTimeMillis(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent e) {
        if (collecting) transition(e.getPlayer(), e.getPlayer().getLocation(), System.nanoTime(), System.currentTimeMillis(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e) {
        if (collecting) transition(e.getPlayer(), null, System.nanoTime(), System.currentTimeMillis(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void place(BlockPlaceEvent e) { protect(e.getBlockPlaced()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void multiPlace(BlockMultiPlaceEvent e) {
        if (collecting) for (BlockState s : e.getReplacedBlockStates()) protect(s.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void destroy(BlockBreakEvent e) { protect(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void interact(PlayerInteractEvent e) {
        // Intentionally conservative: denied interactions also preserve the affected chunk.
        if (e.getAction() != Action.PHYSICAL) protect(e.getClickedBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void emptyBucket(PlayerBucketEmptyEvent e) { protect(e.getBlock()); protect(e.getBlockClicked()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void fillBucket(PlayerBucketFillEvent e) { protect(e.getBlock()); protect(e.getBlockClicked()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void entityExplode(EntityExplodeEvent e) {
        if (collecting) for (Block block : e.blockList()) protect(block);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void blockExplode(BlockExplodeEvent e) {
        protect(e.getBlock());
        if (collecting) for (Block block : e.blockList()) protect(block);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void extend(BlockPistonExtendEvent e) {
        if (!collecting) return;
        protect(e.getBlock());
        protect(e.getBlock().getRelative(e.getDirection()));
        for (Block block : e.getBlocks()) { protect(block); protect(block.getRelative(e.getDirection())); }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void retract(BlockPistonRetractEvent e) {
        if (!collecting) return;
        protect(e.getBlock());
        protect(e.getBlock().getRelative(e.getDirection()));
        for (Block block : e.getBlocks()) {
            protect(block);
            protect(block.getRelative(e.getDirection()));
            protect(block.getRelative(e.getDirection().getOppositeFace()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hang(HangingPlaceEvent e) { protect(e.getEntity().getLocation()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void unhang(HangingBreakEvent e) { protect(e.getEntity().getLocation()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void entityChangedBlock(EntityChangeBlockEvent e) { protect(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void fluidMoved(BlockFromToEvent e) {
        if (!collecting) return;
        Block from = e.getBlock(), to = e.getToBlock();
        if ((from.getX() >> 4) != (to.getX() >> 4) || (from.getZ() >> 4) != (to.getZ() >> 4)) {
            protect(from);
            protect(to);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void fertilized(BlockFertilizeEvent e) {
        if (collecting) for (BlockState s : e.getBlocks()) protect(s.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void respawn(PlayerRespawnEvent e) {
        if (collecting) transition(e.getPlayer(), e.getRespawnLocation(), System.nanoTime(), System.currentTimeMillis(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void grow(StructureGrowEvent e) {
        if (collecting) for (BlockState s : e.getBlocks()) protect(s.getBlock());
    }

    public boolean command(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) {
            sender.sendMessage("区块维护命令只能在服务器控制台运行。");
            return true;
        }
        if (args.length == 2 && "new-season".equalsIgnoreCase(args[1])) {
            sender.sendMessage("未清空索引：本版本尚不能独立验证三个维度均已换档。地图与旧索引均保持不变。");
            return true;
        }
        if (args.length != 2 || !"scan".equalsIgnoreCase(args[1])) {
            sender.sendMessage("用法：dogcore chunks scan");
            return true;
        }
        if (!ready || !collecting || !plugin.getConfig().getBoolean(SETTINGS + "enabled", false)) {
            sender.sendMessage("区块索引未开启、尚未就绪或有断档；没有扫描。");
            return true;
        }
        boolean autoDelete = plugin.getConfig().getBoolean(SETTINGS + "auto-delete", false);
        if (!scanning.compareAndSet(false, true)) {
            sender.sendMessage("区块扫描已在运行。");
            return true;
        }
        sender.sendMessage(autoDelete ? "自动删除未放行：当前仅生成预览，不改地图。" : "已提交后台区块预览。");
        io.execute(() -> {
            try {
                flush();
                if (broken || !collecting) throw new IllegalStateException("索引记录有断档");
                var result = db.scan(System.currentTimeMillis(), DIMENSIONS);
                if (broken || !collecting) throw new IllegalStateException("扫描期间记录停止");
                plugin.getLogger().info("[区块维护] 仅预览：" + result.listed() + " 个候选"
                        + (result.truncated() ? "（报告已截断）" : "")
                        + "，报告 data/chunk-maintenance/preview.tsv；未修改地图。");
            } catch (Exception | LinkageError e) {
                fail("区块预览未完成", e);
            } finally {
                scanning.set(false);
            }
        });
        return true;
    }

    @Override public void close() {
        if (closed) return;
        if (collecting) sample();
        closed = true;
        collecting = false;
        HandlerList.unregisterAll(this);
        if (bootstrap != null) bootstrap.cancel();
        if (pulse != null) pulse.cancel();
        visits.clear();
        boolean serverShutdown = plugin.getServer().isStopping();
        io.execute(() -> {
            if (db != null) {
                try {
                    boolean clean = serverShutdown && ready && !broken;
                    try (var connection = db) {
                        flush();
                        connection.finish(clean);
                    }
                    if (clean && !broken) fence.finish();
                } catch (Exception | LinkageError e) {
                    fail("Close failed; retaining tracking gap marker", e);
                }
            }
        });
        io.shutdown();
        try {
            if (!io.awaitTermination(3, TimeUnit.SECONDS)) {
                plugin.getLogger().warning("[区块维护] 等待索引关闭超时；下次启动以数据库断档标记为准。");
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
