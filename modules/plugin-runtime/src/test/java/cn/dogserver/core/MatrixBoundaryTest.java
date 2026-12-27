package cn.dogserver.core;

import cn.dogserver.core.compat.MatrixAdapterVersion;
import cn.dogserver.core.modules.*;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.io.File;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.*;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.floodgate.api.InstanceHolder;

/** Separate JVM. No Matrix implementation, packet handling, server or persistent player data. */
public final class MatrixBoundaryTest {
    public static final class OfflineInfo implements io.papermc.paper.ServerBuildInfo {
        public net.kyori.adventure.key.Key brandId() { return BRAND_PAPER_ID; }
        public boolean isBrandCompatible(net.kyori.adventure.key.Key key) { return BRAND_PAPER_ID.equals(key); }
        public String brandName() { return "offline"; }
        public String minecraftVersionId() { return "26.3"; }
        public String minecraftVersionName() { return "26.3"; }
        public OptionalInt buildNumber() { return OptionalInt.empty(); }
        public java.time.Instant buildTime() { return java.time.Instant.EPOCH; }
        public Optional<String> gitBranch() { return Optional.empty(); }
        public Optional<String> gitCommit() { return Optional.empty(); }
        public String asString(StringRepresentation style) { return "offline"; }
    }

    private static final UUID id = UUID.randomUUID();
    private static Player current;
    private static World world;
    private static boolean floodgate;
    private static int checks;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        checks++;
        System.out.println("PASS " + name);
    }

    private static <T> T mock(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static void set(Object obj, String field, Object value) throws Exception {
        var f = obj.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(obj, value);
    }

    // Construct only our own two Core objects without JavaPlugin boot or disk migration.
    private static <T> T empty(Class<T> type) throws Exception {
        var f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return type.cast(f.getType().getMethod("allocateInstance", Class.class).invoke(f.get(null), type));
    }

    private static final Map<Player, org.bukkit.permissions.PermissionAttachment> owned = new IdentityHashMap<>();
    private static boolean modernTest, fgEnabled = true, fgError, reservedId, online = true, authDisabled, authUnavailable, geyserDown;
    private static String matrixVersion = "8.0.3";
    private static World canonical;
    private static Plugin owner;

    private static void testHome(Plugin matrix) {
        var policy = new cn.dogserver.core.compat.MatrixJavaHome(owner);
        modernTest = true;
        current = session();
        canonical = world = map("home_world","minecraft:overworld");
        var join = new PlayerJoinEvent(current, (String)null);
        policy.join(join);
        var first = owned.get(current);
        check("exact nodes and source", first != null && first.getPlugin() == owner &&
            first.getPermissions().equals(Map.of("matrix.bypass.move",true,"matrix.bypass.interact",true)));
        policy.refresh();
        check("no duplicate grants", owned.size()==1 && owned.get(current)==first);
        for (var name : List.of("survival_world","survival_world_nether","survival_world_the_end","home_world_nether","HOME_WORLD","home_world")) {
            world = map(name,"minecraft:overworld");
            policy.world(new PlayerChangedWorldEvent(current,canonical));
            check("outside or non-canonical "+name, owned.isEmpty());
            var previous=world;
            world=canonical;
            policy.world(new PlayerChangedWorldEvent(current,previous));
            check("home restores",owned.size()==1);
        }
        floodgate=true; policy.refresh(); check("bedrock",owned.isEmpty());
        floodgate=false; reservedId=true; policy.refresh(); check("reserved UUID",owned.isEmpty());
        reservedId=false; fgEnabled=false; policy.refresh(); check("missing Floodgate",owned.isEmpty());
        fgEnabled=true; policy.refresh(); check("identity recovered",owned.size()==1);
        fgError=true; policy.refresh(); check("API error revokes",owned.isEmpty());
        fgError=false; online=false; policy.refresh(); check("unverified offline",owned.isEmpty());
        online=true; authDisabled=true; policy.refresh(); check("AuthMe stopped",owned.isEmpty());
        authDisabled=false; authUnavailable=true; policy.refresh(); check("AuthMe unavailable",owned.isEmpty());
        authUnavailable=false; geyserDown=true; policy.refresh(); check("Geyser stopped",owned.isEmpty());
        geyserDown=false;
        for(String version:List.of("7.27.2","9.0.0","8.0","8.0.3-unknown","18.0.3")){
            matrixVersion=version;policy.refresh();check("no modern nodes "+version,owned.isEmpty());
        }
        matrixVersion="8.0.3";policy.refresh();
        var old=current;
        current=session();policy.join(new PlayerJoinEvent(current,(String)null));
        policy.quit(new PlayerQuitEvent(old,(String)null));
        check("same UUID stale quit",owned.size()==1 && owned.containsKey(current));
        policy.quit(new PlayerQuitEvent(current,(String)null));check("quit",owned.isEmpty());
        current=session();policy.join(new PlayerJoinEvent(current,(String)null));check("reconnect",owned.size()==1);
        policy.dependencyDisabled(new org.bukkit.event.server.PluginDisableEvent(matrix));policy.refresh();
        check("Matrix disabled",owned.isEmpty());
        var second=new cn.dogserver.core.compat.MatrixJavaHome(owner);
        second.refresh(); check("re-enable",owned.size()==1);
        second.dependencyDisabled(new org.bukkit.event.server.PluginDisableEvent(mock(Plugin.class,(p,m,a)->"floodgate")));
        second.refresh();check("Floodgate disable",owned.isEmpty());
        var third=new cn.dogserver.core.compat.MatrixJavaHome(owner);
        third.refresh();check("Core active",owned.size()==1);
        third.close();third.refresh();check("Core close",owned.isEmpty());
        modernTest=false;
    }

    private static Player session() {
        return mock(Player.class, (p,m,a) -> switch (m.getName()) {
            case "getUniqueId" -> id;
            case "getWorld" -> world;
            case "isOnline" -> p == current;
            case "addAttachment" -> {
                if (!modernTest || a[0]!=owner || owned.containsKey(p)) throw new AssertionError("unexpected grant");
                var grant=new org.bukkit.permissions.PermissionAttachment(owner,(Player)p);
                owned.put((Player)p,grant); yield grant;
            }
            case "removeAttachment" -> {
                if (owned.remove(p)!=a[0]) throw new AssertionError("foreign removal");
                yield null;
            }
            case "recalculatePermissions" -> null;
            case "kick", "kickPlayer", "ban" -> throw new AssertionError(m);
            default -> throw new UnsupportedOperationException(m.toString());
        });
    }

    private static World map(String name, String key) {
        return mock(World.class, (p,m,a) -> switch (m.getName()) {
            case "getName" -> name;
            case "getKey" -> NamespacedKey.fromString(key);
            default -> throw new UnsupportedOperationException(m.toString());
        });
    }

    private static Object flight(PaidFlightModule module, String method) throws Exception {
        var fn = module.getClass().getDeclaredMethod(method, Player.class);
        fn.setAccessible(true);
        return fn.invoke(module, current);
    }

    private static boolean noPermissions(Object module, String name) throws Exception {
        var field = module.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return ((Map<?,?>)field.get(module)).isEmpty();
    }

    public static void main(String[] args) throws Exception {
        PluginMeta meta = mock(PluginMeta.class, (p,m,a) -> matrixVersion);
        Plugin matrix = mock(Plugin.class, (p,m,a) -> switch (m.getName()) {
            case "isEnabled" -> true;
            case "getPluginMeta" -> meta;
            case "getName" -> "Matrix";
            default -> null;
        });
        owner=mock(Plugin.class,(p,m,a)->m.getName().equals("isEnabled"));
        Plugin disabled=mock(Plugin.class,(p,m,a)->false);
        PluginManager manager = mock(PluginManager.class, (p,m,a) -> switch(m.getName()){
            case "isPluginEnabled" -> "floodgate".equals(a[0]) && fgEnabled;
            case "getPlugin" -> switch((String)a[0]) {
                case "Matrix" -> matrix;
                case "AuthMe" -> authDisabled ? disabled : (authUnavailable ? owner : null);
                case "Geyser-Spigot" -> geyserDown ? disabled : null;
                default -> null;
            };
            default -> null;
        });
        Bukkit.setServer(mock(Server.class, (p,m,a) -> switch (m.getName()) {
            case "getPlayer" -> current;
            case "getWorld" -> canonical;
            case "isPrimaryThread" -> true;
            case "getOnlineMode" -> online;
            case "getOnlinePlayers" -> List.of(current);
            case "getLogger" -> Logger.getLogger("offline");
            case "getPluginManager" -> manager;
            case "getName", "getVersion", "getBukkitVersion" -> "offline";
            default -> null;
        }));
        FloodgateApi api = mock(FloodgateApi.class, (p,m,a) -> {
            if(fgError) throw new IllegalStateException("unavailable");
            return switch(m.getName()){
                case "isFloodgatePlayer" -> id.equals(a[0]) && floodgate;
                case "isFloodgateId" -> reservedId;
                default -> null;
            };
        });
        InstanceHolder.set(api, null, null, null, null, null, UUID.randomUUID());
        check("8.0.3 excludes legacy", !MatrixAdapterVersion.supportsCurrentLegacyBridge());
        check("7.27.2 retained", MatrixAdapterVersion.supportsVersion("7.27.2"));
        var config = YamlConfiguration.loadConfiguration(new File(args[0], "config.yml"));
        var economy = YamlConfiguration.loadConfiguration(new File(args[0], "modules/economy.yml"));
        var core = empty(DogServerCore.class);
        var files = empty(ConfigFiles.class);
        set(files, "loaded", new HashMap<>(Map.of("economy", economy)));
        set(core, "configFiles", files);
        var paid = new PaidFlightModule(core);
        var data = new YamlDataFile(core, new File(args[1], UUID.randomUUID() + ".yml"));
        set(paid, "state", data);
        var bridge = new MatrixCompatibilityModule(core);
        set(bridge, "movementWorlds", Set.of("home_world"));
        set(bridge, "movementChecks", Set.of("move"));
        var observer = new BedrockObservationModule(core);
        set(observer, "active", true);
        set(observer, "maxPlayers", 10);
        set(observer, "worlds", Set.copyOf(config.getStringList("bedrock-observation.worlds")));
        set(observer, "excludedWorlds", Set.copyOf(config.getStringList("bedrock-observation.excluded-worlds")));
        var field = observer.getClass().getDeclaredField("states");
        field.setAccessible(true);
        Map<?,?> tracked = (Map<?,?>)field.get(observer);
        current = session();
        World home = map("home_world", "minecraft:overworld");
        world = home;
        bridge.onJoin(new PlayerJoinEvent(current, (String)null));
        check("home allowed", (boolean)flight(paid, "isAllowedWorld"));
        check("no balance", (long)flight(paid, "remaining") == 0);
        data.data().set("enabled." + id, true);
        data.data().set("active-until." + id, System.currentTimeMillis() + 60000);
        check("active credit", (long)flight(paid, "remaining") > 0);
        flight(paid, "grantFlightBypass");
        check("active paid flight grants no legacy permission", noPermissions(paid, "matrixBypasses"));
        data.data().set("active-until." + id, System.currentTimeMillis() - 5000);
        check("expired credit", (long)flight(paid, "remaining") == 0);
        world = map("home_world", "minecraft:the_nether");
        check("wrong dimension", !(boolean)flight(paid, "isAllowedWorld"));
        for (String name : List.of("survival_world","survival_world_nether","survival_world_the_end")) {
            world = map(name, "minecraft:overworld");
            var change = new PlayerChangedWorldEvent(current, home);
            bridge.onWorldChange(change);
            observer.world(change);
            check(name + " no paid flight", !(boolean)flight(paid, "isAllowedWorld"));
            check(name + " Java not tracked", tracked.isEmpty());
            floodgate = true;
            observer.join(new PlayerJoinEvent(current, (String)null));
            check(name + " Floodgate tracked", tracked.containsKey(id));
            var old = current;
            observer.quit(new PlayerQuitEvent(current, (String)null));
            check("quit cleared", tracked.isEmpty());
            current = session();
            bridge.onJoin(new PlayerJoinEvent(current, (String)null));
            observer.join(new PlayerJoinEvent(current, (String)null));
            check("same UUID rejoin", tracked.containsKey(id));
            World previous = world;
            world = home;
            bridge.onWorldChange(new PlayerChangedWorldEvent(old, previous));
            bridge.onWorldChange(new PlayerChangedWorldEvent(current, previous));
            observer.world(new PlayerChangedWorldEvent(current, previous));
            check("no retained legacy attachment", noPermissions(bridge, "attachments"));
            check("home excluded by default", tracked.isEmpty());
            floodgate = false;
        }
        int prior=checks;
        testHome(matrix);
        System.out.println("JAVA_HOME_PASS checks="+(checks-prior));
        System.out.println("CORE_MATRIX_BOUNDARY_PASS checks=" + checks);
    }
}
