package cn.dogserver.core;

import io.papermc.paper.plugin.configuration.PluginMeta;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.*;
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

    private static final Map<Player, org.bukkit.permissions.PermissionAttachment> owned = new IdentityHashMap<>();
    private static boolean modernTest, fgEnabled = true, fgError, reservedId, online = true, authDisabled, authUnavailable, geyserDown;
    private static String matrixVersion = "8.0.3";
    private static World canonical;
    private static Plugin owner;

    private static final Map<String, Boolean> existing = new java.util.HashMap<>();
    private static final Map<String, Boolean> expected = Map.ofEntries(
        Map.entry("matrix.bypass.move", true),
        Map.entry("matrix.bypass.interact", true),
        Map.entry("matrix.bypass.aim", true),
        Map.entry("matrix.bypass.reaction", true),
        Map.entry("matrix.bypass.timer", true),
        Map.entry("matrix.bypass.proto.move", true),
        Map.entry("matrix.bypass.proto.teleport", true),
        Map.entry("matrix.bypass.proto.order", true),
        Map.entry("matrix.bypass.proto.rotation", true),
        Map.entry("matrix.bypass.inventory.move", true),
        Map.entry("matrix.bypass.inventory.rotation", true),
        Map.entry("matrix.bypass.dig", true));

    private static void testHome(Plugin matrix) {
        var policy = new cn.dogserver.core.compat.MatrixJavaHome(owner);
        modernTest = true;
        current = session();
        canonical = world = map("home_world","minecraft:overworld");
        var join = new PlayerJoinEvent(current, (String)null);
        check("ordinary player", !current.isOp()); policy.join(join);
        var first = owned.get(current);
        check("exact nodes and source", first != null && first.getPlugin() == owner &&
            first.getPermissions().equals(expected));
        policy.refresh();
        check("home inventory movement and rotation only", current.hasPermission("matrix.bypass.inventory.move")
            && current.hasPermission("matrix.bypass.inventory.rotation") && !current.hasPermission("matrix.bypass.inventory.action"));
        check("no duplicate grants", owned.size()==1 && owned.get(current)==first);
        check("home grants dig via check permission", current.hasPermission("matrix.bypass.dig"));
        check("twelve exact grants", first.getPermissions().size()==12);
        for (String node : List.of("matrix.bypass", "matrix.bypass.*", "matrix.bypass.proto",
                "matrix.bypass.proto.*", "matrix.bypass.proto.invalid", "matrix.bypass.proto.vehicle",
                "matrix.bypass.proto.pong", "matrix.bypass.proto.use", "matrix.bypass.inventory",
                "matrix.bypass.inventory.*", "matrix.bypass.inventory.action",
                "matrix.bypass.reach", "matrix.bypass.click", "matrix.bypass.dig.fast", "matrix.bypass.dig.*", "matrix.bypass.cloud")) {
            check("excluded " + node, !first.getPermissions().containsKey(node));
        }
        for (var name : List.of("warzone_lobby","world","survival_world","survival_world_nether","survival_world_the_end","home_world_nether","HOME_WORLD","home_world")) {
            world = map(name,"minecraft:overworld");
            policy.world(new PlayerChangedWorldEvent(current,canonical));
            check("outside or non-canonical "+name, owned.isEmpty());
            check("immediate inventory revoke in "+name, !current.hasPermission("matrix.bypass.inventory.move")
                && !current.hasPermission("matrix.bypass.inventory.rotation"));
            check("immediate dig revoke in "+name, !current.hasPermission("matrix.bypass.dig"));
            var previous=world;
            world=canonical;
            policy.world(new PlayerChangedWorldEvent(current,previous));
            check("home restores",owned.size()==1 && owned.get(current).getPermissions().equals(expected));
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
        for(String version:List.of("8.0.2","8.0.4","9.0.0","8.0","8.0.3-unknown","18.0.3")){
            matrixVersion=version;policy.refresh();check("no modern nodes "+version,owned.isEmpty());
        }
        matrixVersion="8.0.3";policy.refresh();
        var old=current;
        current=session();policy.join(new PlayerJoinEvent(current,(String)null));
        policy.quit(new PlayerQuitEvent(old,(String)null));
        check("same UUID stale quit",owned.size()==1 && owned.containsKey(current));
        policy.quit(new PlayerQuitEvent(current,(String)null));check("quit",owned.isEmpty());
        current=session();policy.join(new PlayerJoinEvent(current,(String)null));check("reconnect",owned.size()==1 && owned.get(current).getPermissions().equals(expected));
        world = map("world","minecraft:overworld");
        policy.world(new PlayerChangedWorldEvent(current,canonical));
        check("world revoked", owned.isEmpty());
        policy.quit(new PlayerQuitEvent(current,(String)null));
        current = session();
        policy.join(new PlayerJoinEvent(current,(String)null));
        policy.refresh();
        check("outside reconnect dig clear", !current.hasPermission("matrix.bypass.dig"));
        check("ordinary rejoin outside home", !current.isOp() && owned.isEmpty());
        check("outside reconnect inventory clear", !current.hasPermission("matrix.bypass.inventory.move")
            && !current.hasPermission("matrix.bypass.inventory.rotation"));
        existing.put("matrix.bypass.aim", false);
        existing.put("matrix.bypass.proto.order", true);
        existing.put("matrix.bypass.inventory", false);
        var previousWorld = world;
        world = canonical;
        policy.world(new PlayerChangedWorldEvent(current,previousWorld));
        var subset = new java.util.HashMap<>(expected);
        subset.keySet().removeAll(existing.keySet());
        check("preserve existing permissions",owned.get(current).getPermissions().equals(subset));
        world = previousWorld;
        policy.world(new PlayerChangedWorldEvent(current,canonical));
        check("world preserves external nodes",owned.isEmpty() && existing.equals(Map.of(
                "matrix.bypass.aim",false,"matrix.bypass.proto.order",true,"matrix.bypass.inventory",false)));
        existing.clear();
        world = canonical;
        policy.refresh();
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
            case "isOp" -> false;
            case "isPermissionSet" -> set((String)a[0]); case "hasPermission" -> allowed((String)a[0]);
            case "addAttachment" -> {
                if (!modernTest || a[0]!=owner || owned.containsKey(p)) throw new AssertionError("unexpected grant");
                var grant=new org.bukkit.permissions.PermissionAttachment(owner,(Player)p);
                owned.put((Player)p,grant); yield grant;
            }
            case "removeAttachment" -> {
                if(failRemove){failRemove=false;throw new IllegalStateException("test transient");} if (owned.remove(p)!=a[0]) throw new AssertionError("foreign removal");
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

    public static void main(String[] args) throws Exception {
        PluginMeta meta = mock(PluginMeta.class, (p,m,a) -> matrixVersion);
        Plugin matrix = mock(Plugin.class, (p,m,a) -> switch (m.getName()) {
            case "isEnabled" -> true;
            case "getPluginMeta" -> meta;
            case "getName" -> "Matrix";
            default -> null;
        });
        owner=mock(Plugin.class,(p,m,a)->m.getName().equals("getLogger") ? Logger.getLogger("offline") : m.getName().equals("isEnabled"));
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
        var loader = MatrixBoundaryTest.class.getClassLoader();
        for (String name : List.of("DogServerCore", "modules.MatrixCompatibilityModule",
                "modules.PaidFlightModule", "compat.HomeNetworkCompatibility", "compat.MatrixJavaHome")) {
            check("class load " + name, Class.forName("cn.dogserver.core." + name, false, loader) != null);
        }
        check("inactive if Matrix missing", !cn.dogserver.core.compat.MatrixJavaHome.supports(null));
        check("inactive if Matrix disabled", !cn.dogserver.core.compat.MatrixJavaHome.supports(disabled));
        testHome(matrix);
        scenario();
        System.out.println("AUDIT PASSED checks="+checks);
    }
    private static Map<String,Boolean> local() {
        var a=owned.get(current);
        return a==null ? Map.of() : a.getPermissions();
    }
    private static boolean set(String node) {
        return existing.containsKey(node) || existing.containsKey("*") || local().containsKey(node);
    }
    private static boolean allowed(String node) {
        return existing.getOrDefault(node,existing.getOrDefault("*",local().getOrDefault(node,false)));
    }
    private static boolean failRemove;
    private static void scenario() {
        modernTest=true;
        var p=new cn.dogserver.core.compat.MatrixJavaHome(owner);
        canonical=world=map("home_world","minecraft:overworld");
        current=session();
        var away=map("warzone_lobby","minecraft:warzone_lobby");
        existing.put("*",true);
        p.join(new PlayerJoinEvent(current,(String)null));
        check("non-OP wildcard at home, root external, Core nodes=0",
            !current.isOp() && current.hasPermission("matrix.bypass") && local().isEmpty());
        world=away;
        p.world(new PlayerChangedWorldEvent(current,canonical));
        check("warzone wildcard still grants root, Core absent",owned.isEmpty() && current.hasPermission("matrix.bypass"));
        existing.clear();
        existing.put("matrix.bypass",true);
        world=canonical;
        p.world(new PlayerChangedWorldEvent(current,away));
        check("external root coexists with Core twelve", current.hasPermission("matrix.bypass") && local().equals(expected));
        world=away;
        p.world(new PlayerChangedWorldEvent(current,canonical));
        check("warzone explicit external root persists alone",owned.isEmpty() && current.hasPermission("matrix.bypass"));
        existing.clear();
        world=canonical;
        p.world(new PlayerChangedWorldEvent(current,away));
        check("ordinary at home has twelve only",local().equals(expected) && !current.hasPermission("matrix.bypass"));
        world=away;
        p.world(new PlayerChangedWorldEvent(current,canonical));
        check("ordinary outside has no grants",owned.isEmpty() && !current.hasPermission("matrix.bypass"));
        existing.put("*",true);
        world=canonical;
        p.world(new PlayerChangedWorldEvent(current,away));
        existing.clear();
        p.refresh();
        boolean resync=local().equals(expected);
        System.out.println("Re-evaluate missing grants after inherited rights expire: "+resync);
        world=away;
        p.world(new PlayerChangedWorldEvent(current,canonical));
        existing.put("matrix.bypass.dig",false);
        world=canonical;
        p.world(new PlayerChangedWorldEvent(current,away));
        check("existing dig denial preserved", !local().containsKey("matrix.bypass.dig") && !current.hasPermission("matrix.bypass.dig"));
        existing.clear();
        p.refresh();
        check("expired dig denial recovers exact twelve", local().equals(expected));
        world=away;
        p.world(new PlayerChangedWorldEvent(current,canonical));
        existing.put("matrix.bypass.aim",false);
        existing.put("matrix.bypass.timer",true);
        world=canonical;
        p.world(new PlayerChangedWorldEvent(current,away));
        p.refresh();
        check("existing true and false preserved", local().size()==10 && !current.hasPermission("matrix.bypass.aim") && !local().containsKey("matrix.bypass.timer"));
        existing.remove("matrix.bypass.timer");
        p.refresh();
        boolean partial=local().size()==11 && !local().containsKey("matrix.bypass.aim");
        System.out.println("Re-evaluate single expired grant while retaining denial: "+partial);
        failRemove=true;
        world=away;
        try { p.world(new PlayerChangedWorldEvent(current,canonical)); } catch (IllegalStateException expectedFailure) { System.out.println("simulated transient detach failure"); }
        boolean cleared=local().isEmpty();
        System.out.println("Own grants cleared immediately on detach failure: "+cleared);
        p.refresh();
        boolean retry=owned.isEmpty() && cleared;
        System.out.println("No residual after next refresh following failed detach: "+retry);
        p.close();
        check("external deny preserved after detach failure",Boolean.FALSE.equals(existing.get("matrix.bypass.aim")));
        check("no foreign node created",existing.size()==1);
        check("refresh missing inherited grants", resync);
        check("refresh partial grants", partial);
        check("clear on detach failure", cleared);
        check("retry detach", retry);
    }

}