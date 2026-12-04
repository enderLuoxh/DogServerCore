import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.YamlDataFile;
import cn.dogserver.core.modules.WorldTravelModule;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import sun.misc.Unsafe;

/** Offline probe: drives the exact B38/rc14 WorldTravelModule load/remember/save path. */
public final class B41ModuleProbe {
    private static final UUID A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID B = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID C = UUID.fromString("33333333-3333-3333-3333-333333333333");

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        Path dir = Path.of(args[1]).toAbsolutePath();
        if (!dir.normalize().startsWith(Path.of("D:/project/DogServerCore-b55c-statistics-combined-20261204/.isolated/b55c-data"))) throw new IllegalArgumentException("B53C fixture root only");
        Path file = dir.resolve("world-travel.yml");
        Files.createDirectories(dir);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", mode);
        out.put("file", file.toString().replace('\\', '/'));
        out.put("module_class_source", WorldTravelModule.class.getProtectionDomain().getCodeSource().getLocation().toString());
        try {
            if ("init".equals(mode)) {
                Files.writeString(file, fixture(), StandardCharsets.UTF_8);
                out.put("sha256", sha(Files.readAllBytes(file)));
            } else if ("corrupt".equals(mode)) {
                byte[] before = Files.readAllBytes(file);
                try {
                    module(file, false);
                    out.put("error", "<none>");
                } catch (Throwable t) {
                    out.put("error", t.getClass().getName() + ": " + t.getMessage());
                }
                out.put("sha256", sha(Files.readAllBytes(file)));
                out.put("unchanged", java.util.Arrays.equals(before, Files.readAllBytes(file)));
            } else {
                installBukkit();
                WorldTravelModule module = module(file, false);
                out.put("loaded", dump(module));
                if ("write".equals(mode) || "write-next".equals(mode)) {
                    remember(module, C, "home_world", "write-next".equals(mode) ? 8.25 : 1.25, 72.0, 2.5, 0.0f, 0.0f, 3);
                    YamlDataFile data = (YamlDataFile) field(module, "data");
                    data.saveNow();
                    out.put("saved", dump(module));
                }
                if (Files.exists(file)) {
                    out.put("sha256", sha(Files.readAllBytes(file)));
                    out.put("bytes", new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
                } else {
                    out.put("exists", false);
                }
            }
        } catch (Throwable t) {
            out.put("error", t.getClass().getName() + ": " + t.getMessage());
            t.printStackTrace();
        }
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : out.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey()).append("\":").append(json(e.getValue()));
        }
        System.out.println(sb.append('}'));
    }

    private static String fixture() {
        return "players:\n"
                + "  " + A + ":\n"
                + "    home_world:\n"
                + "      x: 12.5\n"
                + "      y: 64.0\n"
                + "      z: -3.25\n"
                + "      yaw: 90.5\n"
                + "      pitch: 12.25\n"
                + "  " + B + ":\n"
                + "    survival_world:\n"
                + "      x: -8.0\n"
                + "      y: 70.5\n"
                + "      z: 4.75\n"
                + "      yaw: 180.0\n"
                + "      pitch: -15.5\n";
    }

    private static void installBukkit() throws Exception {
        Server server = (Server) Proxy.newProxyInstance(
                B41ModuleProbe.class.getClassLoader(), new Class<?>[]{Server.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("isPrimaryThread")) return true;
                    if (method.getName().equals("getName")) return "B41-synthetic";
                    if (method.getName().equals("getLogger")) return Logger.getLogger("B41");
                    Class<?> type = method.getReturnType();
                    if (!type.isPrimitive()) return null;
                    if (type == boolean.class) return false;
                    if (type == char.class) return (char) 0;
                    if (type == byte.class) return (byte) 0;
                    if (type == short.class) return (short) 0;
                    if (type == int.class) return 0;
                    if (type == long.class) return 0L;
                    if (type == float.class) return 0f;
                    return 0d;
                });
        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        serverField.set(null, server);
    }

    private static Unsafe unsafe() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return (Unsafe) f.get(null);
    }

    private static WorldTravelModule module(Path file, boolean unused) throws Exception {
        Unsafe u = unsafe();
        DogServerCore plugin = (DogServerCore) u.allocateInstance(DogServerCore.class);
        Field enabled = JavaPlugin.class.getDeclaredField("isEnabled");
        enabled.setAccessible(true);
        enabled.setBoolean(plugin, false);
        WorldTravelModule module = (WorldTravelModule) u.allocateInstance(WorldTravelModule.class);
        setField(module, "plugin", plugin);
        setField(module, "locations", new HashMap<UUID, Map<String, Object>>());
        setField(module, "transfersInProgress", new java.util.HashSet<UUID>());
        setField(module, "homeWorld", "home_world");
        setField(module, "survivalWorld", "survival_world");
        YamlDataFile data = new YamlDataFile(plugin, file.toFile());
        setField(module, "data", data);
        Method load = WorldTravelModule.class.getDeclaredMethod("loadData");
        load.setAccessible(true);
        load.invoke(module);
        return module;
    }

    @SuppressWarnings("unchecked")
    private static void remember(WorldTravelModule module, UUID uuid, String world, double x, double y, double z,
                                 float yaw, float pitch, int amount) throws Exception {
        World w = (World) Proxy.newProxyInstance(B41ModuleProbe.class.getClassLoader(), new Class<?>[]{World.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getName")) return world;
                    Class<?> type = method.getReturnType();
                    if (!type.isPrimitive()) return null;
                    if (type == boolean.class) return false;
                    if (type == int.class) return 0;
                    if (type == long.class) return 0L;
                    if (type == double.class) return 0d;
                    if (type == float.class) return 0f;
                    return null;
                });
        Player player = (Player) Proxy.newProxyInstance(B41ModuleProbe.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getUniqueId")) return uuid;
                    if (method.getName().equals("getName")) return "B41-" + uuid.toString().substring(0, 4);
                    Class<?> type = method.getReturnType();
                    if (!type.isPrimitive()) return null;
                    if (type == boolean.class) return false;
                    if (type == char.class) return (char) 0;
                    if (type == byte.class) return (byte) 0;
                    if (type == short.class) return (short) 0;
                    if (type == int.class) return 0;
                    if (type == long.class) return 0L;
                    if (type == float.class) return 0f;
                    return 0d;
                });
        Method m = WorldTravelModule.class.getDeclaredMethod("remember", Player.class, Location.class);
        m.setAccessible(true);
        m.invoke(module, player, new Location(w, x, y, z, yaw, pitch));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dump(WorldTravelModule module) throws Exception {
        Map<UUID, Map<String, Object>> locations = (Map<UUID, Map<String, Object>>) field(module, "locations");
        Map<String, Object> out = new TreeMap<>();
        for (Map.Entry<UUID, Map<String, Object>> e : locations.entrySet()) {
            Map<String, Object> worlds = new TreeMap<>();
            for (Map.Entry<String, Object> w : e.getValue().entrySet()) {
                Map<String, Object> value = new LinkedHashMap<>();
                for (String name : List.of("world", "x", "y", "z", "yaw", "pitch")) {
                    Method m = w.getValue().getClass().getDeclaredMethod(name);
                    m.setAccessible(true);
                    value.put(name, m.invoke(w.getValue()));
                }
                worlds.put(w.getKey(), value);
            }
            out.put(e.getKey().toString(), worlds);
        }
        return out;
    }

    private static Object field(Object target, String name) throws Exception {
        Field f = findField(target.getClass(), name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = findField(target.getClass(), name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Field findField(Class<?> type, String name) throws Exception {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try { return c.getDeclaredField(name); } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name + " in " + type.getName());
    }

    private static String sha(byte[] bytes) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        StringBuilder sb = new StringBuilder();
        for (byte b : d.digest(bytes)) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof String s) return quote(s);
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map<?, ?> map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(quote(String.valueOf(e.getKey()))).append(':').append(json(e.getValue()));
            }
            return sb.append('}').toString();
        }
        if (value instanceof Iterable<?> list) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object o : list) {
                if (!first) sb.append(',');
                first = false;
                sb.append(json(o));
            }
            return sb.append(']').toString();
        }
        return quote(String.valueOf(value));
    }

    private static String quote(String s) {
        return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + '"';
    }
}