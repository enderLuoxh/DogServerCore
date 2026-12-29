package cn.dogserver.core.chunks;

import cn.dogserver.core.CoreKernel;
import cn.dogserver.core.DogServerCore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.*;
import org.bukkit.event.world.ChunkLoadEvent;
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
    private final Map<ChunkIndex.Key, Boolean> protectedRecently = new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<ChunkIndex.Key, Boolean> eldest) {
            return size() > BUFFER_LIMIT;
        }
    }; // bounded hot-chunk deduplication; SQLite remains the durable authority
    private final ChunkEdits edits;
    private final ChunkCleanup cleanup;
    private final TrackingFence fence;
    private final Map<String, UUID> startupWorlds = new HashMap<>();
    private volatile boolean ready;
    private volatile boolean collecting;
    private volatile boolean broken;
    private volatile boolean closed;
    private CoreKernel.Cancellation pulse;
    private BukkitTask bootstrap;
    private ChunkIndex db; // accessed only by the worker

    public ChunkMaintenance(DogServerCore plugin) {
        this.plugin = plugin;
        directory = plugin.getDataFolder().toPath().resolve("data/chunk-maintenance");
        fence = new TrackingFence(directory);
        edits = new ChunkEdits(where -> collecting && key(where) != null, this::protect,
                task -> plugin.getServer().getScheduler().runTask(plugin, task),
                () -> fail("Container observation lost; retaining tracking gap", null));
        io = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "DogCore-chunk-index");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        cleanup = new ChunkCleanup(this);
    }

    DogServerCore plugin() {
        return plugin;
    }

    Path directory() {
        return directory;
    }

    static List<String> dimensions() {
        return DIMENSIONS;
    }

    /** Runs {@code task} on the single index worker; disk and SQLite work must not use the server thread. */
    void io(Runnable task) {
        io.execute(task);
    }

    /** Only valid on the index worker. */
    ChunkIndex index() {
        return db;
    }

    /** Only valid on the index worker. */
    void flushNow() throws Exception {
        if (broken || !ready || !collecting || closed) throw new IllegalStateException("tracking unavailable");
        flush();
        if (broken || !collecting) throw new IllegalStateException("tracking interrupted");
    }

    /** Main thread, before unloading containers or sampling the authoritative candidate list. */
    void settleObservations() {
        edits.flush();
        sample();
    }

    boolean matchesTrackedWorld(String name, World world) {
        return name.equals(allowedDimension(world)) && world.getUID().equals(worlds.get(name));
    }

    boolean trackingAvailable() {
        return ready && collecting && !broken && !closed;
    }

    void cleanupFailed(Throwable error) {
        fail("Cleanup/index consistency uncertain; retaining tracking gap", error);
    }

    void finishScan() {
        scanning.set(false);
    }

    public boolean blocksCoreReload() {
        return scanning.get() || cleanup.sealed();
    }

    public void start() {
        // Establish the durable startup fence and listeners before returning. Deferring either
        // until a worker/next tick would miss edits to already indexed chunks during startup.
        // This one-time fence I/O is deliberately separate from the event hot path.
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
        plugin.getServer().getPluginManager().registerEvents(edits, plugin);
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
        pulse = plugin.kernel().exact("chunk-maintenance", "visits", 20, 20, this::sample);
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

    private void protect(Location where) {
        if (!collecting) return;
        var k = key(where);
        if (k != null && protectedRecently.put(k, true) == null) add(k, 0, 0, 0, true);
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
        // A maintenance window unloads and reloads these worlds on purpose; only unexpected reloads
        // invalidate the index.
        if (cleanup.sealed()) {
            if (allowedDimension(e.getWorld()) != null) cleanup.worldLoaded();
            return;
        }
        if (!worlds.isEmpty() && allowedDimension(e.getWorld()) != null) fail("跟踪中的维度重新加载；需要重新核对档期", null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void worldUnloaded(WorldUnloadEvent e) {
        if (cleanup.sealed()) return;
        if (!closed && !plugin.getServer().isStopping() && allowedDimension(e.getWorld()) != null) fail("跟踪中的维度已卸载", null);
    }

    /** Seals the entrance: while a window runs, nothing can teleport a player back in. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void gate(PlayerTeleportEvent e) {
        if (!cleanup.sealed() || e.getTo() == null) return;
        if (allowedDimension(e.getTo().getWorld()) == null) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage("§c世界服正在维护，暂时无法进入，请稍后再试。");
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

    @EventHandler(priority = EventPriority.MONITOR)
    public void respawn(PlayerRespawnEvent e) {
        if (collecting) transition(e.getPlayer(), e.getRespawnLocation(), System.nanoTime(), System.currentTimeMillis(), false);
    }

    public boolean command(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) {
            sender.sendMessage("区块维护命令只能在服务器控制台运行。");
            return true;
        }
        if (args.length == 2 && "cancel".equalsIgnoreCase(args[1])) {
            sender.sendMessage(cleanup.cancel() ? "已请求取消，等待安全边界并恢复世界。" : "当前没有可取消的清理。");
            return true;
        }
        if (args.length == 2 && "new-season".equalsIgnoreCase(args[1])) {
            sender.sendMessage("未清空索引：本版本尚不能独立验证三个维度均已换档。地图与旧索引均保持不变。");
            return true;
        }
        if (args.length != 2 || !"scan".equalsIgnoreCase(args[1])) {
            sender.sendMessage("用法：dogcore chunks scan | cancel");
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
        if (autoDelete) {
            // Same task, wider window: report, then clean in the same run, only for eligible chunks.
            sender.sendMessage("已提交后台区块清理：先卸载三个世界服维度，再删除合格区块。");
            try {
                cleanup.run(sender);
            } catch (RuntimeException | LinkageError e) {
                scanning.set(false);
                fail("区块清理窗口未能启动", e);
            }
            return true;
        }
        sender.sendMessage("已提交后台区块预览。");
        io.execute(() -> {
            long started = System.nanoTime();
            try {
                plugin.getLogger().info("[区块维护] 预览开始：写入待保存的索引记录，再查询三个维度；不会读取地图文件。");
                flush();
                if (broken || !collecting) throw new IllegalStateException("索引记录有断档");
                var result = db.scan(System.currentTimeMillis(), DIMENSIONS, new ChunkIndex.ScanProgress() {
                    private long dimensionStarted;

                    @Override public void started(String dimension) {
                        dimensionStarted = System.nanoTime();
                        plugin.getLogger().info("[区块维护] 正在查询 " + dimension + " 的索引。");
                    }

                    @Override public void completed(String dimension, int listed, boolean truncated) {
                        plugin.getLogger().info("[区块维护] " + dimension + "：列出 " + listed + " 个候选，用时 "
                                + elapsedMillis(dimensionStarted) + " ms"
                                + (truncated ? "；已达报告上限，剩余候选及后续维度未列出。" : "。"));
                    }
                });
                if (broken || !collecting) throw new IllegalStateException("扫描期间记录停止");
                plugin.getLogger().info("[区块维护] 仅预览：" + result.listed() + " 个候选"
                        + (result.truncated() ? "（报告已截断）" : "")
                        + "，总用时 " + elapsedMillis(started)
                        + " ms，报告 data/chunk-maintenance/preview.tsv；未修改地图。");
            } catch (Exception | LinkageError e) {
                fail("区块预览未完成", e);
            } finally {
                scanning.set(false);
            }
        });
        return true;
    }

    private static long elapsedMillis(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    @Override public void close() {
        if (closed) return;
        cleanup.requestStop();
        try {
            if (collecting) { edits.flush(); sample(); }
        } catch (RuntimeException | LinkageError e) {
            fail("Unable to settle chunk observations during disable; retaining tracking gap", e);
        }
        closed = true;
        collecting = false;
        HandlerList.unregisterAll(this);
        HandlerList.unregisterAll(edits);
        if (bootstrap != null) bootstrap.cancel();
        if (pulse != null) pulse.cancel();
        visits.clear();
        boolean serverShutdown = plugin.getServer().isStopping();
        io.execute(() -> {
            if (db != null) {
                try {
                    boolean clean = serverShutdown && ready && !broken && cleanup.cleanServerStop();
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
            // This queue owns file/index work only. No worker waits on the main scheduler.
            if (!io.awaitTermination(3, TimeUnit.SECONDS)) {
                plugin.getLogger().warning("[区块维护] 等待索引关闭超时；下次启动以数据库断档标记为准。");
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        // During server stop loading worlds again is unsafe; Paper/Multiverse reload on startup.
        // During a hot disable only a published worker result proves the files were relinquished.
        if (!serverShutdown && cleanup.sealed() && !cleanup.restoreAfterHotDisable())
            plugin.getLogger().warning("[Chunk maintenance] Plugin disabled before safe world restore. "
                    + "Tracking gap retained; restart the server instead of force-loading these worlds.");
        scanning.set(false);
    }
}
