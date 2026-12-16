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
    private static final int FILES_PER_DIMENSION = 8;
    // One maximal file can use four terrain passes plus two associated-file reads.
    private static final long IO_BYTES_PER_DIMENSION = 6 * RegionPrune.MAX_REGION_BYTES + 8;
    private volatile boolean sealed;
    private final Set<UUID> notifiedPlayers = new LinkedHashSet<>();

    private record Snapshot(UUID uid, WorldCreator creator, Path folder) {}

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
        // Eligibility is re-checked before the unload so a window with nothing to delete costs no
        // downtime; the authoritative check still runs again after the unload.
        host.io(() -> {
            int count;
            try {
                host.flushNow();
                count = 0;
                long now = System.currentTimeMillis();
                for (String name : names) count += host.index().candidates(now, name).size();
            } catch (Exception | LinkageError e) {
                plugin.getServer().getScheduler().runTask(plugin,
                        () -> abort(sender, "候选复查失败：" + e.getMessage()));
                return;
            }
            int preflightCount = count;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (preflightCount == 0) {
                    abort(sender, "没有合格区块，未进入维护窗口。");
                    return;
                }
                sender.sendMessage("[区块维护] 合格候选 " + preflightCount + " 个，开始维护窗口。");
                window(sender, loaded, home, snapshots);
            });
        });
    }

    /** Server thread: seals entry, evacuates, unloads, prunes and reloads. */
    private void window(CommandSender sender, Map<String, World> loaded, World home,
                        Map<String, Snapshot> snapshots) {
        notifiedPlayers.clear();
        sealed = true;
        sender.sendMessage("[区块维护] 已封闭世界服入口，先把世界服玩家送回 " + home.getName() + "。");
        try {
            movePlayersHome(loaded, home);
            host.settleObservations();
        } catch (RuntimeException e) {
            finish(sender, Map.of(), "Evacuation/observation failed; nothing deleted: " + e.getMessage());
            return;
        }
        List<String> busy = new ArrayList<>();
        for (World world : loaded.values()) {
            if (!world.getPlayers().isEmpty()) busy.add(world.getName());
        }
        if (!busy.isEmpty()) {
            finish(sender, Map.of(), "维度仍有玩家，本轮未删除：" + String.join("，", busy));
            return;
        }

        Map<String, Snapshot> unloaded = new LinkedHashMap<>();
        for (Map.Entry<String, World> entry : loaded.entrySet()) {
            World world = entry.getValue();
            boolean gone;
            try {
                world.save();
                gone = Bukkit.unloadWorld(world, true) && Bukkit.getWorld(entry.getKey()) == null;
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "[区块维护] 卸载 " + entry.getKey() + " 抛出异常", e);
                gone = false;
            }
            if (!gone) {
                // A loader can throw after removing the world: include it in recovery as well.
                if (Bukkit.getWorld(entry.getKey()) == null)
                    unloaded.put(entry.getKey(), snapshots.get(entry.getKey()));
                // Stop here: every dimension must be unloaded before any region file is read.
                finish(sender, unloaded, "维度 " + entry.getKey() + " 无法卸载；本轮未删除任何区块。");
                return;
            }
            unloaded.put(entry.getKey(), snapshots.get(entry.getKey()));
        }
        prune(sender, unloaded);
    }

    private void movePlayersHome(Map<String, World> loaded, World home) {
        for (Player player : List.copyOf(plugin.getServer().getOnlinePlayers())) {
            if (!loaded.containsValue(player.getWorld())) continue;
            notifiedPlayers.add(player.getUniqueId());
            player.sendMessage("§e[世界服] 开始区块维护，即将传送你到家园。");
            player.teleport(home.getSpawnLocation());
        }
    }

    /** Disk phase: re-confirm candidates now that the worlds are unloaded, then prune the regions. */
    private void prune(CommandSender sender, Map<String, Snapshot> unloaded) {
        host.io(() -> {
            Outcome outcome;
            List<ChunkIndex.Key> cleared = new ArrayList<>(), absent = new ArrayList<>();
            List<String> regions = new ArrayList<>(), failures = new ArrayList<>();
            int missing = 0, empty = 0, considered = 0;
            long beforeBytes = 0, afterBytes = 0;
            try {
                host.flushNow();
                long now = System.currentTimeMillis();
                for (Map.Entry<String, Snapshot> entry : unloaded.entrySet()) {
                    String dimension = entry.getKey();
                    host.flushNow();
                    var page = host.index().candidates(now, dimension);
                    considered += page.size();
                    if (page.isEmpty()) continue;
                    var result = RegionPrune.delete(regionDirectory(entry.getValue().folder(), dimension),
                            page.stream().map(ChunkIndex.Candidate::key).toList(),
                            new RegionPrune.Budget(FILES_PER_DIMENSION, IO_BYTES_PER_DIMENSION));
                    // Do not advance past any entry that did not get a fair attempt.
                    var attempted = Set.copyOf(result.attempted());
                    ChunkIndex.Candidate progress = null;
                    for (var candidate : page) {
                        if (!attempted.contains(candidate.key())) break;
                        progress = candidate;
                    }
                    if (result.deferred()) regions.add(dimension + ": remaining files deferred to the next run");
                    cleared.addAll(result.cleared());
                    absent.addAll(result.absent());
                    regions.addAll(result.regions());
                    failures.addAll(result.failures());
                    missing += result.missingRegion();
                    empty += result.alreadyEmpty();
                    beforeBytes += result.beforeBytes(); afterBytes += result.afterBytes();
                    if (progress != null) host.index().advanceCleanupCursor(progress);
                }
                // Rows whose chunk slot was already empty need no further attempt either.
                int forgotten;
                try {
                    forgotten = host.index().forget(cleared) + host.index().forget(absent);
                } catch (Exception e) {
                    host.cleanupFailed(e);
                    failures.add("Index update failed after " + cleared.size() + " removals; tracking stopped");
                    forgotten = 0;
                }
                outcome = new Outcome(cleared.size(), forgotten, missing, empty, List.copyOf(regions),
                        List.copyOf(failures), null, beforeBytes, afterBytes, considered);
            } catch (Exception | LinkageError e) {
                outcome = new Outcome(cleared.size(), 0, missing, empty, List.copyOf(regions),
                        List.copyOf(failures), e, beforeBytes, afterBytes, considered);
                host.cleanupFailed(e);
            }
            Outcome finalOutcome = outcome;
            plugin.getServer().getScheduler().runTask(plugin, () -> finish(sender, unloaded, finalOutcome));
        });
    }

    private record Outcome(int cleared, int forgotten, int missingRegion, int alreadyEmpty,
                           List<String> regions, List<String> failures, Throwable error, long beforeBytes, long afterBytes, int considered) {}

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

    /** Server thread: reload the dimensions, reopen entry, and report. */
    private void finish(CommandSender sender, Map<String, Snapshot> unloaded, Outcome outcome) {
        String blocker = outcome.error() == null ? null : "删除阶段失败：" + outcome.error().getMessage();
        String summary;
        if (blocker != null) {
            summary = blocker + "；已删除 " + outcome.cleared() + " 个区块记录，其余保留。";
        } else {
            summary = "卸载后复检候选 " + outcome.considered()
                    + " 个，删除 " + outcome.cleared() + " 个，索引清除 " + outcome.forgotten()
                    + " 行；区域文件 " + (outcome.regions().isEmpty() ? "无改动"
                    : String.join("，", outcome.regions()))
                    + (outcome.missingRegion() > 0 ? "；" + outcome.missingRegion() + " 个候选在存档中没有区域文件" : "")
                    + (outcome.alreadyEmpty() > 0 ? "；" + outcome.alreadyEmpty() + " 个早已为空" : "")
                    + (outcome.failures().isEmpty() ? "" : "；失败 " + String.join("，", outcome.failures()));
        }
        summary += " [region bytes " + outcome.beforeBytes() + " -> " + outcome.afterBytes()
                + ", reclaimed " + (outcome.beforeBytes() - outcome.afterBytes()) + "]";
        finish(sender, unloaded, summary);
    }

    private void finish(CommandSender sender, Map<String, Snapshot> unloaded, String summary) {
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, Snapshot> entry : unloaded.entrySet()) {
            try {
                World world = Bukkit.getWorld(entry.getKey());
                if (world == null) world = load(entry.getKey(), entry.getValue());
                if (world == null || !world.getUID().equals(entry.getValue().uid())
                        || !world.getWorldFolder().toPath().equals(entry.getValue().folder())) {
                    problems.add("Reload identity/folder failed: " + entry.getKey());
                } else if (Bukkit.getPluginManager().isPluginEnabled("Residence")) {
                    try {
                        ResidenceWorldReferences.refresh(world, plugin.getLogger());
                    } catch (RuntimeException | LinkageError e) {
                        // Residence is optional. Keep the existing world reload/entry policy.
                        plugin.getLogger().log(Level.WARNING, "[区块维护] Residence world refresh failed: " + entry.getKey(), e);
                    }
                }
            } catch (RuntimeException e) {
                problems.add("Reload failed: " + entry.getKey() + ": " + e.getMessage());
                plugin.getLogger().log(Level.WARNING, "World reload failed", e);
            }
        }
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
        writeLog(message);
        host.finishScan();
    }

    private void abort(CommandSender sender, String reason) {
        sealed = false;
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
        World viaMultiverse = multiverseLoad(name);
        if (viaMultiverse != null) return viaMultiverse;
        World existing = Bukkit.getWorld(name);
        if (existing != null) return existing;
        try {
            return snapshot.creator().createWorld();
        } catch (RuntimeException e) {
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