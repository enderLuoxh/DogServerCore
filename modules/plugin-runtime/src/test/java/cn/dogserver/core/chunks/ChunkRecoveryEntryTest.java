package cn.dogserver.core.chunks;

import cn.dogserver.core.DogServerCore;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.sqlite.JDBC;
import org.sqlite.SQLiteConfig;

/** Production start/console-scan/close calls with in-memory Bukkit services and fixture DBs only. */
final class ChunkRecoveryEntryTest {
    private static final List<String> DIMENSIONS = List.of("survival_world", "survival_world_nether", "survival_world_the_end");
    private static final List<World> WORLDS = new ArrayList<>();
    private static final String IDENTITY;
    private static int checks;

    static {
        for (int i = 0; i < DIMENSIONS.size(); i++) {
            String name = DIMENSIONS.get(i);
            UUID uid = new UUID(0, i + 1);
            WORLDS.add(proxy(World.class, (p, method, args) -> switch (method.getName()) {
                case "getKey" -> new NamespacedKey("minecraft", name);
                case "getUID" -> uid;
                default -> throw new AssertionError("Unexpected world access: " + method.getName());
            }));
        }
        IDENTITY = String.join(",", WORLDS.stream().map(w -> w.getKey().getKey() + "=" + w.getUID()).toList());
    }

    static void run(Path root) throws Exception {
        Path normal = root.resolve("normal");
        seed(normal);
        runEntry(normal, true, "normal-close");
        runEntry(normal, true, "normal-restart");

        Path missing = root.resolve("missing-database");
        Files.createDirectories(index(missing));
        Files.createFile(index(missing).resolve(TrackingFence.INITIALIZED));
        runEntry(missing, false, "missing-database");
        check(!Files.exists(index(missing).resolve("chunks.sqlite")), "failed entry does not create a missing DB");

        Path empty = root.resolve("empty-database");
        Files.createDirectories(index(empty));
        Files.createFile(index(empty).resolve("chunks.sqlite"));
        runEntry(empty, false, "empty-database");
        check(Files.size(index(empty).resolve("chunks.sqlite")) == 0, "failed entry leaves empty DB unrepaired");

        for (String table : List.of("epoch", "chunks")) {
            Path folder = root.resolve("missing-" + table);
            seed(folder);
            try (var connection = new JDBC().connect("jdbc:sqlite:" + index(folder).resolve("chunks.sqlite"), new java.util.Properties());
                 var statement = connection.createStatement()) {
                statement.executeUpdate("DROP TABLE " + table); // fixture names only
            }
            runEntry(folder, false, "missing-" + table);
            try (var connection = read(index(folder));
                 var query = connection.prepareStatement("SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name=?")) {
                query.setString(1, table);
                try (var rows = query.executeQuery()) {
                    check(rows.next() && rows.getInt(1) == 0, "failed entry never recreates " + table);
                }
            }
        }

        Path dirty = root.resolve("dirty-without-external-marker");
        seed(dirty);
        try (var ignored = new ChunkIndex(index(dirty), IDENTITY)) {
            // Leave committed dirty=1, without an external flag, to exercise the independent DB latch.
        }
        runEntry(dirty, false, "dirty-epoch");
        try (var connection = read(index(dirty)); var statement = connection.createStatement();
             var row = statement.executeQuery("SELECT gap,dirty FROM epoch WHERE id=1")) {
            check(row.next() && row.getInt(1) == 1 && row.getInt(2) == 1, "dirty epoch remains blocked after close");
        }
        System.out.println("Chunk recovery entry regression OK checks=" + checks);
    }

    private static Path index(Path folder) { return folder.resolve("data/chunk-maintenance"); }

    private static void seed(Path folder) throws Exception {
        long old = System.currentTimeMillis() - ChunkIndex.QUIET_AGE_MS - 60_000;
        try (var db = new ChunkIndex(index(folder), IDENTITY)) {
            db.flush(Map.of(new ChunkIndex.Key(DIMENSIONS.getFirst(), 10, 10), new ChunkIndex.Change(old, old, 1, false)));
            db.finish(true);
        }
    }

    private static void runEntry(Path folder, boolean expectedReady, String name) throws Exception {
        var bootstraps = new ArrayList<Runnable>();
        var heartbeats = new ArrayList<Runnable>();
        var visits = new java.util.concurrent.atomic.AtomicInteger();
        var serverTick = new java.util.concurrent.atomic.AtomicInteger();
        var messages = new ArrayList<String>();
        BukkitTask task = proxy(BukkitTask.class, (p, method, args) -> {
            if (method.getName().equals("cancel")) return null;
            throw new AssertionError(method.getName());
        });
        PluginManager manager = proxy(PluginManager.class, (p, method, args) -> {
            if (method.getName().equals("registerEvents")) return null;
            throw new AssertionError(method.getName());
        });
        BukkitScheduler scheduler = proxy(BukkitScheduler.class, (p, method, args) -> switch (method.getName()) {
            case "runTaskLater" -> { bootstraps.add((Runnable) args[1]); yield task; }
            case "runTaskTimer" -> {
                check((long) args[2] == 1L && (long) args[3] == 1L, "kernel is the only Bukkit repeat");
                heartbeats.add((Runnable) args[1]);
                yield task;
            }
            default -> throw new AssertionError(method.getName());
        });
        Server server = proxy(Server.class, (p, method, args) -> switch (method.getName()) {
            case "getPluginManager" -> manager;
            case "getScheduler" -> scheduler;
            case "getOnlinePlayers" -> { visits.incrementAndGet(); yield List.of(); }
            case "getCurrentTick" -> serverTick.get();
            case "getWorlds" -> WORLDS;
            case "isStopping" -> true;
            default -> throw new AssertionError(method.getName());
        });
        ConsoleCommandSender console = proxy(ConsoleCommandSender.class, (p, method, args) -> {
            if (method.getName().equals("sendMessage")) { messages.add(String.valueOf(args[0])); return null; }
            throw new AssertionError(method.getName());
        });
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        var plugin = (DogServerCore) unsafe.allocateInstance(DogServerCore.class);
        var config = new YamlConfiguration();
        config.set("chunk-maintenance.enabled", true);
        config.set("chunk-maintenance.auto-delete", false);
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        field(plugin, "unifiedConfiguration").set(plugin, config);
        field(plugin, "server").set(plugin, server);
        field(plugin, "dataFolder").set(plugin, folder.toFile());
        field(plugin, "logger").set(plugin, logger);
        var kernel = new cn.dogserver.core.CoreKernel(plugin);
        field(plugin, "kernel").set(plugin, kernel);
        var tracker = new ChunkMaintenance(plugin);
        var io = (ScheduledExecutorService) field(tracker, "io").get(tracker);
        Path preview = index(folder).resolve("preview.tsv");
        Files.writeString(preview, "stale report must be invalidated\n");
        try {
            kernel.start();
            tracker.start();
            bootstraps.forEach(Runnable::run);
            drain(io);
            check(field(tracker, "ready").getBoolean(tracker) == expectedReady, name + " readiness");
            check(field(tracker, "collecting").getBoolean(tracker) == expectedReady, name + " collection gate");
            check(!Files.exists(preview), name + " invalidates stale preview before scan");
            check(heartbeats.size() == 1, name + " single heartbeat");
            Runnable beat = () -> {
                serverTick.incrementAndGet();
                heartbeats.getFirst().run();
            };
            int before = visits.get();
            for (int i = 0; i < 19; i++) beat.run();
            check(visits.get() == before, name + " no early sample");
            beat.run();
            check(visits.get() == before + (expectedReady ? 1 : 0), name + " sample at tick 20 when ready");
            if (expectedReady) {
                var busy = (java.util.concurrent.atomic.AtomicBoolean) field(tracker, "scanning").get(tracker);
                check(busy.compareAndSet(false, true), "reserve maintenance window");
                tracker.command(console, new String[]{"chunks", "scan"});
                check(busy.get() && messages.getLast().contains("已在运行"), "reject duplicate scan");
                tracker.finishScan();
            }
            check(tracker.command(console, new String[]{"chunks", "scan"}), name + " handles actual console scan entry");
            drain(io);
            if (expectedReady) {
                String report = Files.readString(preview);
                check(report.startsWith("# advisory only") && report.contains("survival_world\t10\t10\t"), name + " issues advisory candidate from fixture");
            } else {
                check(!Files.exists(preview) && !messages.isEmpty(), name + " refuses preview and reports status");
            }
        } finally {
            tracker.close();
            check(((java.util.Map<?, ?>) field(kernel, "jobs").get(kernel)).isEmpty(), name + " tracker cancels its registration");
            int closedVisits = visits.get();
            for (int i = 0; i < 20; i++) {
                serverTick.incrementAndGet();
                heartbeats.forEach(Runnable::run);
            }
            check(visits.get() == closedVisits, name + " no sampling after tracker close");
            kernel.close();
        }
        check(io.isTerminated(), name + " leaves no DB worker");
        check(Files.exists(index(folder).resolve("gap.flag")) != expectedReady, name + " external fence state after close");
        if (expectedReady) {
            try (var connection = read(index(folder)); var statement = connection.createStatement();
                 var row = statement.executeQuery("SELECT gap,dirty FROM epoch WHERE id=1")) {
                check(row.next() && row.getInt(1) == 0 && row.getInt(2) == 0, name + " clean close persists");
            }
        }
        System.out.println("ENTRY " + name + " ready=" + expectedReady + " previewBeforeClose=" + expectedReady);
    }

    private static void drain(ScheduledExecutorService io) throws Exception {
        io.submit(() -> {}).get(5, TimeUnit.SECONDS);
        io.submit(() -> {}).get(5, TimeUnit.SECONDS); // include cleanup queued by an opening failure
    }

    private static Connection read(Path folder) throws Exception {
        var config = new SQLiteConfig();
        config.setReadOnly(true);
        return new JDBC().connect("jdbc:sqlite:" + folder.resolve("chunks.sqlite"), config.toProperties());
    }

    private static Field field(Object target, String name) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try { Field field = type.getDeclaredField(name); field.setAccessible(true); return field; }
            catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(name);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, method, args) -> {
            if (method.getName().equals("hashCode")) return System.identityHashCode(p);
            if (method.getName().equals("equals")) return p == args[0];
            if (method.getName().equals("toString")) return "synthetic-" + type.getSimpleName();
            return handler.invoke(p, method, args);
        }));
    }

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }
}