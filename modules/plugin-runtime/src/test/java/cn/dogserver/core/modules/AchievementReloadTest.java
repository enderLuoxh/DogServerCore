package cn.dogserver.core.modules;

import cn.dogcoin.titles.DogTitles;
import cn.dogserver.core.*;
import cn.dogserver.core.io.BatchedYamlIO;
import cn.dogserver.core.legacy.LegacyDelegateModule;
import java.lang.reflect.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.*;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.cumulus.form.SimpleForm;

/** Standalone JVM only. Exercise production command dispatch with isolated Bukkit services and files. */
public final class AchievementReloadTest {
    private static final UUID ID = new UUID(1, 23);
    private static final String TITLE = "achievement_foot_travel_1";
    private static final String ROOT = "players." + ID + ".sample.";
    private static final String OWNED = "owned." + ID + "." + TITLE;
    private static final String PROOF = "admin-grants." + ID + "." + TITLE;
    private static final List<String> messages = new ArrayList<>();
    static final List<Runnable> delays = new ArrayList<>();
    private static final List<EventExecutor> listeners = new ArrayList<>();
    private static final List<SimpleForm> forms = new ArrayList<>();
    private static int checks, lookups;
    static final Deque<Runnable> reads = new ArrayDeque<>(), callbacks = new ArrayDeque<>();
    private static boolean onlineDuringReload;
    static Player player;
    static DogServerCore core;
    static ModuleRegistry registry;
    private static Path achievements, titles;
    private static boolean titlesAvailable = true;

    public static void main(String[] args) throws Exception {
        if (Bukkit.getServer() != null) throw new IllegalStateException("Standalone JVM required");
        Path root = Files.createTempDirectory("achievement-reload-");
        bootstrap(root);
        var module = new DogAchievementModule(core);
        var legacy = new LegacyDelegateModule(core, "titles", () -> new DogTitles(core));
        registry.register(module);
        registry.register(legacy);
        try {
            byte[] invalid = "players: [unterminated\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            Files.write(achievements, invalid);
            registry.enableConfigured();
            check(!module.isEnabled() && registry.failures().containsKey(module.id()), "bad file isolated");
            check(Arrays.equals(invalid, Files.readAllBytes(achievements)), "failed cleanup preserves every byte");
            check(legacy.isEnabled(), "title module started " + registry.failures());
            var progress = new YamlConfiguration();
            progress.set(ROOT + "earned", true);
            progress.set(ROOT + "count", 1);
            progress.save(achievements.toFile());
            reload(module.id());
            check(module.isEnabled(), "fixed file reopens after failed start " + registry.failures());
            SignDays first = (SignDays) field(module, "signs").get(module);
            check(listeners.size() == 1, "first sign binding");
            prepareHistory(root);
            fireSign(first);
            delays.removeFirst().run();
            reads.removeFirst().run();
            int before = lookups;
            onlineDuringReload = true;
            reload(module.id());
            onlineDuringReload = false;
            SignDays second = (SignDays) field(module, "signs").get(module);
            check(first != second && listeners.size() == 2, "module reload binds a new sign listener");
            delays.forEach(Runnable::run);
            check(lookups == before, "closed listener ignores outstanding callbacks");
            callbacks.removeFirst().run();
            check(first.get(ID) < 0 && second.get(ID) < 0, "old worker result cannot populate the new cache");
            reads.removeFirst().run();
            callbacks.removeFirst().run();
            check(second.get(ID) == 2, "online player refreshed on reload, distinct dates only");
            try (var c = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("history.sqlite"));
                 var q = c.createStatement()) {
                q.execute("UPDATE fixture SET History='2026-1-2,2026-1-2,2026-1-1,2025-12-31'");
            }
            before = lookups;
            fireSign(second);
            delays.forEach(Runnable::run);
            check(lookups == before + 3, "new listener handles all delayed refresh attempts");
            while (!reads.isEmpty()) reads.removeFirst().run();
            while (!callbacks.isEmpty()) callbacks.removeFirst().run();
            check(second.get(ID) == 3, "retroactive sign-in refreshes committed history");
            check(SignDays.read(SignDays.Source.of(root.resolve("history.sqlite"), "fixture", getLoader()), new UUID(0, 2)) == 0,
                    "missing player has zero days");
            var defs = (org.bukkit.configuration.ConfigurationSection) field(module, "configuredDefinitions").get(module);
            check(DogAchievementModule.threshold(defs, "foot_travel_3") == 120, "120-day threshold");
            titlesAvailable = false;
            reload("titles");
            check(!legacy.isEnabled(), "dependency pause");
            command(player, "dogachievements");
            check(!read(achievements).getBoolean(ROOT + "title-granted"), "disabled titles never acknowledged");
            titlesAvailable = true;
            reload("titles");
            DogTitles active = legacy.activeDelegate(DogTitles.class);
            check(active != null, "title service restored");
            check(!active.grantAchievementTitle(ID, "missing"), "unknown title rejected");
            active.getConfig().set("titles.temporary.permanent", false);
            check(!active.grantAchievementTitle(ID, "temporary"), "temporary title rejected");
            Path obstacle = Files.createDirectory(titles.resolveSibling("state.yml.tmp"));
            command(player, "dogachievements");
            check(!read(achievements).getBoolean(ROOT + "title-granted"), "failed title write stays pending");
            check(!active.getConfig().contains(OWNED) && !active.getConfig().contains(PROOF), "failed delivery rolled back");
            Files.delete(obstacle);
            // Point only the acknowledgement at an impossible path. Real eligibility remains on disk.
            field(module, "file").set(module, achievements.resolve("unwritable.yml"));
            command(player, "dogachievements");
            long proof = read(titles).getLong(PROOF);
            check(proof > 0 && !read(achievements).getBoolean(ROOT + "title-granted"), "interrupted acknowledgement stays pending");
            check(messages.stream().noneMatch(m -> m.contains("已解锁")), "no premature success message");
            onlineDuringReload = true;
            reload(module.id());
            onlineDuringReload = false;
            reads.removeFirst().run();
            callbacks.removeFirst().run();
            command(player, "dogachievements");
            check(read(titles).getLong(PROOF) == proof, "retry after interrupted acknowledgement preserves original proof");
            check(read(titles).getLong(OWNED) == -1 && proof > 0, "ownership and proof committed");
            check(read(achievements).getBoolean(ROOT + "title-granted"), "achievement acknowledged");
            check(messages.stream().filter(m -> m.contains("已解锁")).count() == 1, "one unlock message");
            command(player, "dogachievements");
            check(messages.stream().filter(m -> m.contains("已解锁")).count() == 1, "repeat menu does not pay twice");
            check(forms.size() == 5 && forms.getLast().content().contains("签到 3/120 天"), "Bedrock menu includes sign threshold");
            var tiers = DogAchievementModule.class.getDeclaredMethod("achievementTierLines", Player.class, String.class, boolean.class);
            tiers.setAccessible(true);
            check(tiers.invoke(module, player, "foot_travel", false).toString().contains("· 签到 3/120 天"), "Java sign progress");
            check(active.grantAchievementTitle(ID, TITLE) && read(titles).getLong(PROOF) == proof, "retry retains proof");
            command(player, "titleadmin", "grant", "Fixture", "achievement_foot_travel_2");
            String secondOwned = "owned." + ID + ".achievement_foot_travel_2";
            reload("titles");
            active = legacy.activeDelegate(DogTitles.class);
            check(active != null && active.getConfig().getLong(secondOwned) == -1, "immediate single reload keeps grant");
            command(player, "titleadmin", "revoke", "Fixture", "achievement_foot_travel_2");
            command(player, "titleadmin", "create", "fixture_title", "Fixture");
            command(player, "titleadmin", "reload");
            check(active.getConfig().getBoolean("titles.fixture_title.permanent"), "new admin definition survives immediate reload");
            check(!active.getConfig().contains(secondOwned), "titleadmin reload keeps revocation");
            command(player, "titleadmin", "grant", "Fixture", "achievement_foot_travel_2");
            reload("all");
            active = legacy.activeDelegate(DogTitles.class);
            check(active != null && active.getConfig().getLong(secondOwned) == -1, "full reload keeps delayed grant");
            check(module.isEnabled() && listeners.size() == 4 && field(module, "signs").get(module) != second,
                    "full reload restores sign service");
            check(read(titles).getLong(PROOF) == proof, "old grant retained across reloads");
            command(player, "titleadmin", "revoke", "Fixture", "achievement_foot_travel_2");
            obstacle = Files.createDirectory(titles.resolveSibling("state.yml.tmp"));
            reload("titles");
            check(!legacy.isEnabled(), "failed flush blocks stale replacement");
            Files.delete(obstacle);
            reload("titles");
            active = legacy.activeDelegate(DogTitles.class);
            check(active != null && !active.getConfig().contains(secondOwned), "failed flush retries before next reload");
            var latest = (YamlConfiguration) field(module, "state").get(module);
            latest.set(ROOT + "count", 7);
            field(module, "file").set(module, achievements.resolve("unwritable.yml"));
            reload(module.id());
            check(module.isEnabled() && read(achievements).getInt(ROOT + "count") == 7,
                    "reload retries the frozen progress snapshot before reading old data");
            registry.disableAll();
            BatchedYamlIO.close(core);
            check(read(titles).getLong(PROOF) == proof && !read(titles).contains(secondOwned), "queued saves cannot undo commits");
            System.out.println("ACHIEVEMENT_RELOAD_PASS checks=" + checks);
        } finally {
            core.asyncTasks().close();
            BatchedYamlIO.close(core);
        }
    }

    // Only storage discovery is synthetic. The real event type, date parser, JDBC reader and callbacks run.
    public static final class Storage {
        static Path folder;
        public static final Storage PLAYER_DATA = new Storage();
        public static boolean useMySQLStorage() { return false; }
        public static boolean useSQLiteStorage() { return true; }
        public static Storage getInstance() { return PLAYER_DATA; }
        public String getTableSyntax(Storage table) { return "fixture"; }
        public String getFolderPath() { return folder.toString(); }
        public String getFileName() { return "history.sqlite"; }
    }

    private static ClassLoader getLoader() { return AchievementReloadTest.class.getClassLoader(); }

    private static void prepareHistory(Path root) throws Exception {
        Path db = root.resolve("history.sqlite");
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + db); var q = c.createStatement()) {
            q.execute("CREATE TABLE fixture(UUID TEXT, History TEXT)");
            q.execute("INSERT INTO fixture VALUES ('" + ID + "','2026-1-2,2026-1-2,2026-1-1')");
        }
        Storage.folder = root;
    }

    private static void fireSign(SignDays signs) throws Exception {
        delays.clear();
        var event = Class.forName("studio.trc.bukkit.litesignin.event.custom.PlayerSignInEvent");
        var date = Class.forName("studio.trc.bukkit.litesignin.util.SignInDate");
        var value = (org.bukkit.event.Event) event.getConstructor(UUID.class, date, boolean.class).newInstance(ID, null, true);
        listeners.getLast().execute(signs, value);
        check(delays.size() == 3, "sign event schedules refreshes");
    }

    static void reload(String id) throws Exception { command(player, "dogcore", "reload", id); }

    private static void command(CommandSender sender, String name, String... args) throws Exception {
        var method = DogServerCore.class.getDeclaredMethod("dispatchCommand", CommandSender.class, Command.class, String.class, String[].class);
        method.setAccessible(true);
        Command command = new Command(name) {
            public boolean execute(CommandSender s, String label, String[] values) { throw new AssertionError(); }
        };
        check((boolean) method.invoke(core, sender, command, name, args), "handled /" + name);
    }

    static <T> T allocate(Class<T> type) throws Exception {
        var unsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        return type.cast(((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(type));
    }

    static void bootstrap(Path root) throws Exception {
        Path folder = Files.createDirectories(root.resolve("plugins/DogServerCore"));
        achievements = Files.createDirectories(folder.resolve("data/achievements")).resolve("state.yml");
        titles = folder.resolve("data/titles/state.yml");
        Files.writeString(folder.resolve("config.yml"), """
                dog-achievements:
                  definitions:
                    sample:
                      display: Fixture
                      title-id: achievement_foot_travel_1
                      target: 1
                """);
        var log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        core = allocate(DogServerCore.class);
        var fixtureLoader = new ClassLoader(getLoader()) {
            @Override public Class<?> loadClass(String name) throws ClassNotFoundException {
                return switch (name) {
                    case "studio.trc.bukkit.litesignin.util.PluginControl",
                         "studio.trc.bukkit.litesignin.database.engine.SQLiteEngine",
                         "studio.trc.bukkit.litesignin.database.DatabaseTable" -> Storage.class;
                    default -> super.loadClass(name);
                };
            }
        };
        var lite = (Plugin) Proxy.newProxyInstance(fixtureLoader, new Class<?>[]{Plugin.class}, (p,m,a) -> switch (m.getName()) {
            case "getName" -> "LiteSignIn";
            case "isEnabled" -> true;
            default -> null;
        });
        var manager = mock(PluginManager.class, (p,m,a) -> switch (m.getName()) {
            case "getPlugin" -> "LiteSignIn".equals(a[0]) ? lite : null;
            case "isPluginEnabled" -> "floodgate".equals(a[0]) || ("LuckPerms".equals(a[0]) && titlesAvailable);
            case "registerEvent" -> { listeners.add((EventExecutor) a[3]); yield null; }
            default -> null;
        });
        var task = mock(BukkitTask.class, (p,m,a) -> null);
        var scheduler = mock(BukkitScheduler.class, (p,m,a) -> {
            if (m.getName().equals("getPendingTasks")) return List.of();
            if (m.getName().equals("runTaskLater") && a[0] == core) delays.add((Runnable) a[1]);
            if (m.getName().equals("runTaskAsynchronously") && a[0] == core) reads.add((Runnable) a[1]);
            if (m.getName().equals("runTask") && a[0] == core) callbacks.add((Runnable) a[1]);
            return m.getReturnType() == BukkitTask.class ? task : null;
        });
        var services = mock(ServicesManager.class, (p,m,a) -> service((Class<?>)a[0]));
        var legacy = mock(org.bukkit.UnsafeValues.class, (p,m,a) -> org.bukkit.Material.AIR);
        var server = mock(Server.class, (p,m,a) -> switch (m.getName()) {
            case "getUnsafe" -> legacy;
            case "getLogger" -> log;
            case "getPluginManager" -> manager;
            case "getServicesManager" -> services;
            case "getScheduler" -> scheduler;
            case "getOnlinePlayers" -> onlineDuringReload ? List.of(player) : List.of();
            case "isPrimaryThread" -> true;
            case "getCurrentTick" -> 0;
            case "getPlayerExact" -> player;
            case "getPlayer" -> { lookups++; yield player; }
            case "dispatchCommand" -> throw new AssertionError("must not use console dispatch for awards");
            default -> null;
        });
        var bukkit = Bukkit.class.getDeclaredField("server");
        bukkit.setAccessible(true);
        bukkit.set(null, server);
        player = mock(Player.class, (p,m,a) -> switch (m.getName()) {
            case "getName" -> "Fixture";
            case "getUniqueId" -> ID;
            case "getStatistic" -> 0;
            case "isOnline", "hasPermission", "isOp" -> true;
            case "getPlayer" -> null; // No live LuckPerms prefix adapter in this fixture.
            case "sendMessage" -> { messages.add(String.valueOf(a[0])); yield null; }
            default -> null;
        });
        var api = Class.forName("org.geysermc.floodgate.api.InstanceHolder").getDeclaredField("api");
        api.setAccessible(true);
        api.set(null, mock(FloodgateApi.class, (p,m,a) -> switch (m.getName()) {
            case "isFloodgatePlayer" -> true;
            case "sendForm" -> { forms.add((SimpleForm)a[1]); yield true; }
            default -> null;
        }));
        field(core, "dataFolder").set(core, folder.toFile());
        field(core, "server").set(core, server);
        field(core, "logger").set(core, log);
        field(core, "classLoader").set(core, core.getClass().getClassLoader());
        field(core, "isEnabled").set(core, true);
        var meta = new PluginDescriptionFile("DogServerCore", "test", DogServerCore.class.getName());
        field(core, "description").set(core, meta);
        field(core, "pluginMeta").set(core, meta);
        field(core, "kernel").set(core, new cn.dogserver.core.CoreKernel(core));
        field(core, "configFiles").set(core, create(ConfigFiles.class));
        field(core, "language").set(core, create(LanguageService.class));
        field(core, "asyncTasks").set(core, new AsyncTaskPool(core, 1, 1, 16));
        registry = create(ModuleRegistry.class);
        field(core, "modules").set(core, registry);
    }

    private static <T> RegisteredServiceProvider<T> service(Class<T> type) {
        return new RegisteredServiceProvider<>(type, mock(type, (p,m,a) -> null), ServicePriority.Normal, core);
    }

    private static <T> T create(Class<T> type) throws Exception {
        var constructor = type.getDeclaredConstructor(DogServerCore.class);
        constructor.setAccessible(true);
        return constructor.newInstance(core);
    }

    static YamlConfiguration read(Path file) throws Exception {
        var yaml = new YamlConfiguration();
        yaml.load(file.toFile());
        return yaml;
    }

    static Field field(Object target, String name) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                var f = type.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(name);
    }

    static <T> T mock(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p,m,a) -> switch (m.getName()) {
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            case "toString" -> "fixture-" + type.getSimpleName();
            default -> handler.invoke(p,m,a);
        }));
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message + " " + messages);
        checks++;
    }
}
