package cn.dogserver.core.chunks;

import cn.dogserver.core.DogServerCore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;

/**
 * One guarded maintenance window for the three world-server dimensions.
 *
 * <p>Order is fixed: seal entry, move players home, save and unload every dimension, re-confirm the
 * candidate list from the index <em>after</em> the unload, delete those chunk records from the
 * untouched region files, then reload the dimensions from their folders. Failures attempt to reload every unloaded dimension. Entry only reopens after all identities
 * are restored; a reload failure requires operator recovery. Region files are only touched while the owning world is unloaded; this class
 * never edits map files of a loaded world.</p>
 */
final class ChunkCleanup {
    private final ChunkMaintenance host;
    private final DogServerCore plugin;
    private static final long WINDOW_NS = java.time.Duration.ofSeconds(300).toNanos();
    private long started;
    private boolean active, diskPhase;
    private volatile boolean cancelled, unexpectedLoad;

    boolean cancel() {
        if (!active) return false;
        cancelled = true;
        return true;
    }

    void worldLoaded() {
        if (diskPhase) unexpectedLoad = true;
    }

    private boolean interrupted() {
        if (unexpectedLoad) throw new IllegalStateException("Dimension unexpectedly reloaded");
        if (handoff.stopping()) return true;
        if (!host.trackingAvailable()) throw new IllegalStateException("Chunk tracking interrupted");
        return cancelled;
    }

    private volatile boolean sealed;
    private final Set<UUID> notifiedPlayers = new LinkedHashSet<>();

    private record Snapshot(UUID uid, WorldCreator creator, Path folder) {}
    private record Completion(CommandSender sender, Map<String, Snapshot> snapshots, String summary) {}
    private final CompletionHandoff<Completion> handoff = new CompletionHandoff<>();

    /** Worker never waits for the main-thread callback, including at plugin disable. */
    static final class CompletionHandoff<T> {
        private final java.util.concurrent.atomic.AtomicReference<T> result = new java.util.concurrent.atomic.AtomicReference<>();
        private volatile boolean stopping;

        void stop() { stopping = true; }
        boolean stopping() { return stopping; }
        void publish(T completion) { result.set(completion); }
        T take() { return result.getAndSet(null); }
        boolean cleanServerStop(boolean sealed, boolean unexpectedLoad) {
            return !unexpectedLoad && (!sealed || result.get() != null);
        }
    }

    void requestStop() {
        handoff.stop();
        cancelled = true;
    }

    /** Main thread after the I/O task has published its result; never waits for a scheduler callback. */
    boolean restoreAfterHotDisable() {
        finishPublished();
        return !sealed;
    }

    boolean cleanServerStop() { return handoff.cleanServerStop(sealed, unexpectedLoad); }

    private void postMain(Runnable action) {
        if (handoff.stopping() || !plugin.isEnabled()) return;
        try {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!handoff.stopping()) action.run();
            });
        } catch (IllegalPluginAccessException e) {
            if (!handoff.stopping() && plugin.isEnabled()) throw e;
        }
    }

    private void finishPublished() {
        var done = handoff.take();
        if (done != null) finish(done.sender(), done.snapshots(), done.summary());
    }

    ChunkCleanup(ChunkMaintenance host) {
        this.host = host;
        this.plugin = host.plugin();
    }

    /** Whether player entry to the three dimensions must currently be refused. */
    boolean sealed() {
        return sealed;
    }

    /** Starts one window. Must be called on the server thread. */
    void run(CommandSender sender) {
        List<String> names = ChunkMaintenance.dimensions();
        Map<String, World> loaded = new LinkedHashMap<>();
        for (String name : names) {
            World world = Bukkit.getWorld(name);
            if (world == null) {
                abort(sender, "维度 " + name + " 未加载；本轮不进入维护窗口。");
                return;
            }
            if (!host.matchesTrackedWorld(name, world)) {
                host.cleanupFailed(new IllegalStateException("Unexpected dimension identity: " + name));
                abort(sender, "维度身份与索引不符，未进入维护窗口。");
                return;
            }
            loaded.put(name, world);
        }
        World home = home(loaded);
        if (home == null) {
            abort(sender, "找不到家园世界；本轮不进入维护窗口。");
            return;
        }
        Map<String, Snapshot> snapshots = new LinkedHashMap<>();
        for (Map.Entry<String, World> entry : loaded.entrySet()) {
            World world = entry.getValue();
            snapshots.put(entry.getKey(), new Snapshot(world.getUID(), WorldCreator.ofKey(world.getKey()).copy(world),
                    world.getWorldFolder().toPath()));
        }

        host.settleObservations();
        cancelled = unexpectedLoad = false;
        active = true;
        // Eligibility is re-checked before the unload so a window with nothing to delete costs no
        // downtime; the authoritative check still runs again after the unload.
        host.io(() -> {
            if (handoff.stopping()) return;
            int count;
            try {
                host.flushNow();
                count = 0;
                long now = System.currentTimeMillis();
                for (String name : names) count += host.index().candidates(now, name).size();
            } catch (Exception | LinkageError e) {
                host.cleanupFailed(e);
                postMain(() -> abort(sender, "候选复查失败：" + e.getMessage()));
                return;
            }
            int preflightCount = count;
            postMain(() -> {
                if (cancelled || !host.trackingAvailable()) {
                    abort(sender, "已取消或跟踪中断，未进入维护窗口。");
                    return;
                }
                if (preflightCount == 0) {
                    abort(sender, "没有合格区块，未进入维护窗口。");
                    return;
                }
                sender.sendMessage("[区块维护] 首批合格候选 " + preflightCount + " 个，开始维护窗口。");
                window(sender, loaded, home, snapshots);
            });
        });
    }

    /** Server thread: seals entry, evacuates, unloads, prunes and reloads. */
    private void window(CommandSender sender, Map<String, World> loaded, World home,
                        Map<String, Snapshot> snapshots) {
        notifiedPlayers.clear();
        started = System.nanoTime();
        sealed = true;
        sender.sendMessage("[区块维护] 已封闭世界服入口，先把世界服玩家送回 " + home.getName() + "。");
        try {
            movePlayersHome(loaded, home);
            if (handoff.stopping()) return;
            host.settleObservations();
        } catch (RuntimeException | LinkageError e) {
            finish(sender, snapshots, "Evacuation/observation failed; nothing deleted: " + e.getMessage());
            return;
        }
        List<String> busy = new ArrayList<>();
        for (World world : loaded.values()) {
            if (!world.getPlayers().isEmpty()) busy.add(world.getName());
        }
        if (!busy.isEmpty()) {
            finish(sender, snapshots, "维度仍有玩家，本轮未删除：" + String.join("，", busy));
            return;
        }

        diskPhase = true;
        for (Map.Entry<String, World> entry : loaded.entrySet()) {
            World world = entry.getValue();
            boolean gone;
            if (handoff.stopping()) return;
            try {
                world.save();
                if (handoff.stopping()) return;
                gone = Bukkit.unloadWorld(world, true) && Bukkit.getWorld(entry.getKey()) == null;
                if (handoff.stopping()) return;
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().log(Level.WARNING, "[区块维护] 卸载 " + entry.getKey() + " 抛出异常", e);
                gone = false;
            }
            if (!gone) {
                // Stop here: every dimension must be unloaded before any region file is read.
                finish(sender, snapshots, "维度 " + entry.getKey() + " 无法卸载；本轮未删除任何区块。");
                return;
            }
        }
        try {
            for (String name : snapshots.keySet())
                if (Bukkit.getWorld(name) != null) throw new IllegalStateException("Still loaded: " + name);
            prune(sender, snapshots);
        } catch (RuntimeException | LinkageError e) {
            host.cleanupFailed(e);
            finish(sender, snapshots, "无法开始清理：" + e.getMessage());
        }
    }

    private void movePlayersHome(Map<String, World> loaded, World home) {
        for (Player player : List.copyOf(plugin.getServer().getOnlinePlayers())) {
            if (!loaded.containsValue(player.getWorld())) continue;
            notifiedPlayers.add(player.getUniqueId());
            player.sendMessage("§e[世界服] 开始区块维护，即将传送你到家园。");
            player.teleport(home.getSpawnLocation());
        }
    }

    static boolean deadlineReached(long startedNanos, long nowNanos) {
        return nowNanos - startedNanos >= WINDOW_NS;
    }

    /** Disk phase: re-confirm candidates now that the worlds are unloaded, then prune the regions. */
    private void prune(CommandSender sender, Map<String, Snapshot> unloaded) {
        host.io(() -> {
            var cycle = new ChunkCycle(this::interrupted, () -> deadlineReached(started, System.nanoTime()),
                    ChunkCycle.IO_BYTES_PER_DIMENSION);
            try {
                if (unexpectedLoad) throw new IllegalStateException("Dimension unexpectedly reloaded");
                if (handoff.stopping()) {
                    cycle.reason = "用户取消";
                } else {
                    host.flushNow();
                    Map<String, Path> paths = new LinkedHashMap<>();
                    for (var entry : unloaded.entrySet())
                        paths.put(entry.getKey(), regionDirectory(entry.getValue().folder(), entry.getKey()));
                    cycle.run(host.index(), System.currentTimeMillis(), paths);
                }
            } catch (Exception | LinkageError e) {
                cycle.reason = "清理失败：" + e.getMessage();
                host.cleanupFailed(e);
            }
            // Publication is after the last write, even when Bukkit already refuses plugin tasks.
            handoff.publish(new Completion(sender, unloaded, cycle.summary()));
            postMain(this::finishPublished);
        });
    }

    /**
     * Region folder of a dimension. Paper 26.x stores dimensions under
     * {@code <level>/dimensions/minecraft/<name>/region}; a world folder that already points at the
     * dimension keeps the plain {@code region} child.
     */
    private static Path regionDirectory(Path worldFolder, String name) {
        Path direct = worldFolder.resolve("region");
        if (Files.isDirectory(direct)) return direct;
        Path nested = worldFolder.resolve("dimensions").resolve("minecraft").resolve(name).resolve("region");
        if (Files.isDirectory(nested)) return nested;
        return direct;
    }

    static <T> List<String> restore(Map<String, T> expected, java.util.function.BiPredicate<String, T> reload) {
        List<String> problems = new ArrayList<>();
        for (var entry : expected.entrySet()) {
            try {
                if (!reload.test(entry.getKey(), entry.getValue()))
                    problems.add("Reload identity/folder failed: " + entry.getKey());
            } catch (RuntimeException | LinkageError e) {
                problems.add("Reload failed: " + entry.getKey() + ": " + e);
            }
        }
        return problems;
    }

    private void finish(CommandSender sender, Map<String, Snapshot> expected, String summary) {
        diskPhase = active = false;
        if (unexpectedLoad) host.cleanupFailed(new IllegalStateException("Unexpected dimension load"));
        var problems = restore(expected, (name, snapshot) -> {
            World world = Bukkit.getWorld(name);
            if (world == null) world = load(name, snapshot);
            if (world == null || !world.getUID().equals(snapshot.uid())
                    || !world.getWorldFolder().toPath().equals(snapshot.folder())) return false;
            if (Bukkit.getPluginManager().isPluginEnabled("Residence")) {
                try {
                    ResidenceWorldReferences.refresh(world, plugin.getLogger());
                } catch (RuntimeException | LinkageError e) {
                    plugin.getLogger().log(Level.WARNING, "[区块维护] Residence world refresh failed: " + name, e);
                }
            }
            return true;
        });
        // A later loader may have removed an earlier dimension during its own enable hooks.
        if (problems.isEmpty()) problems.addAll(restore(expected, (name, snapshot) -> {
            World world = Bukkit.getWorld(name);
            return host.matchesTrackedWorld(name, world) && snapshot.uid().equals(world.getUID())
                    && snapshot.folder().equals(world.getWorldFolder().toPath());
        }));
        if (unexpectedLoad) problems.add("Unexpected dimension load during maintenance");
        // A failed reload must not expose a partially restored destination to players.
        sealed = !problems.isEmpty();
        if (sealed) host.cleanupFailed(new IllegalStateException(String.join("; ", problems)));
        StringBuilder line = new StringBuilder("[区块维护] ").append(summary);
        if (!problems.isEmpty()) line.append("；重载异常：").append(String.join("，", problems));
        line.append(sealed ? "; entrance remains sealed: operator recovery required." : "；世界服入口已恢复开放。");
        String playerMessage = sealed
                ? "§c[世界服] 本轮维护结束，但世界服暂未开放，请等待管理员处理。"
                : "§a[世界服] 本轮维护结束，世界服已开放，可以返回了。";
        for (UUID id : notifiedPlayers) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) player.sendMessage(playerMessage);
        }
        notifiedPlayers.clear();
        String message = line.toString();
        sender.sendMessage(message);
        try {
            if (!handoff.stopping()) writeLog(message);
        } finally {
            host.finishScan();
        }
    }

    private void abort(CommandSender sender, String reason) {
        active = false;
        sender.sendMessage("[区块维护] " + reason);
        host.finishScan();
    }

    private void writeLog(String message) {
        String stamp = Instant.now().toString().replace(':', '-');
        host.io(() -> {
            try {
                Files.writeString(host.directory().resolve("cleanup-" + stamp + ".log"),
                        Instant.now() + "\t" + message + System.lineSeparator());
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "[区块维护] 清理日志写入失败", e);
            }
        });
    }

    /** The home world players are moved to. Prefers the configured world-travel home. */
    private World home(Map<String, World> targets) {
        String configured = plugin.getConfig().getString("world-travel.home-world", "home_world");
        World candidate = Bukkit.getWorld(configured);
        if (candidate != null && !targets.containsValue(candidate)) return candidate;
        for (World world : Bukkit.getWorlds()) {
            if (!targets.containsValue(world)) return world;
        }
        return null;
    }

    /**
     * Reloads one dimension from its unchanged folder. Multiverse owns these worlds in production,
     * so its loader is preferred (it re-applies worlds.yml); a plain WorldCreator with the captured
     * world creation settings is the fallback when Multiverse is absent.
     */
    private World load(String name, Snapshot snapshot) {
        if (plugin.getServer().isStopping()) return null;
        World viaMultiverse = multiverseLoad(name);
        if (viaMultiverse != null) return viaMultiverse;
        World existing = Bukkit.getWorld(name);
        if (existing != null) return existing;
        try {
            return snapshot.creator().createWorld();
        } catch (RuntimeException | LinkageError e) {
            plugin.getLogger().log(Level.WARNING, "[区块维护] 重载 " + name + " 失败", e);
            return null;
        }
    }

    private World multiverseLoad(String name) {
        try {
            Class<?> apiClass = Class.forName("org.mvplugins.multiverse.core.MultiverseCoreApi");
            if (!(boolean) apiClass.getMethod("isLoaded").invoke(null)) return null;
            Object api = apiClass.getMethod("get").invoke(null);
            Object manager = api.getClass().getMethod("getWorldManager").invoke(api);
            Object attempt = manager.getClass().getMethod("loadWorld", String.class).invoke(manager, name);
            Object loaded = attempt.getClass().getMethod("getOrNull").invoke(attempt);
            if (loaded == null) return null;
            Object bukkit = loaded.getClass().getMethod("getBukkitWorld").invoke(loaded);
            return bukkit instanceof World world ? world : Bukkit.getWorld(name);
        } catch (ClassNotFoundException | NoSuchMethodException ignored) {
            return null; // Multiverse is optional; fall back to WorldCreator.
        } catch (Throwable e) {
            plugin.getLogger().log(Level.WARNING, "[区块维护] Multiverse 重载 " + name + " 失败", e);
            return null;
        }
    }
}