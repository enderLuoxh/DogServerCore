package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.YamlDataFile;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Test-only plugin: drives the real WorldTravelModule load/remember/save path. */
public final class B29ModuleProbe extends JavaPlugin {
   private static final UUID A = UUID.fromString("11111111-1111-1111-1111-111111111111");
   private static final UUID B = UUID.fromString("22222222-2222-2222-2222-222222222222");
   private static final UUID C = UUID.fromString("33333333-3333-3333-3333-333333333333");

   @Override
   public void onEnable() {
      Bukkit.getScheduler().runTaskLater(this, this::run, 80L);
   }

   private void run() {
      String phase = System.getProperty("b29.phase", "unknown");
      Map<String, Object> evidence = new LinkedHashMap<>();
      evidence.put("phase", phase);
      try {
         DogServerCore core = (DogServerCore) Bukkit.getPluginManager().getPlugin("DogServerCore");
         if (core == null) throw new IllegalStateException("DogServerCore missing");
         AbstractModule module = core.module("world-travel");
         if (!(module instanceof WorldTravelModule travel)) {
            throw new IllegalStateException("world-travel module unavailable");
         }
         evidence.put("module_enabled", travel.isEnabled());
         World home = world("home_world");
         World survival = world("survival_world");
         if ("write".equals(phase)) {
            remember(travel, A, new Location(home, 12.5, 64.0, -3.25, 90.5f, 12.25f));
            remember(travel, B, new Location(survival, -8.0, 70.5, 4.75, 180.0f, -15.5f));
         } else if ("write-candidate".equals(phase)) {
            remember(travel, C, new Location(home, 1.25, 72.0, 2.5, 0.0f, 0.0f));
         }
         evidence.put("locations", dump(travel));
         evidence.put("locations_order", order(travel));
         Path file = core.getDataFolder().toPath().resolve("data/world-travel.yml");
         evidence.put("file_before_stop", fileEvidence(file));
         travel.disable();
         evidence.put("file_after_save", fileEvidence(file));
      } catch (Throwable t) {
         evidence.put("error", t.getClass().getName() + ": " + t.getMessage());
      }
      writeEvidence(phase, evidence);
      Bukkit.getScheduler().runTaskLater(this, Bukkit::shutdown, 20L);
   }

   private static World world(String name) {
      World world = Bukkit.getWorld(name);
      if (world == null) world = new WorldCreator(name).createWorld();
      if (world == null) throw new IllegalStateException("cannot create world " + name);
      return world;
   }

   @SuppressWarnings("unchecked")
   private static void remember(WorldTravelModule module, UUID uuid, Location location) throws Exception {
      Method m = WorldTravelModule.class.getDeclaredMethod("remember", Player.class, Location.class);
      m.setAccessible(true);
      m.invoke(module, player(uuid), location);
   }

   private static Player player(UUID uuid) {
      InvocationHandler handler = (proxy, method, args) -> {
         if (method.getName().equals("getUniqueId")) return uuid;
         if (method.getName().equals("getName")) return "B29-" + uuid.toString().substring(0, 8);
         if (method.getName().equals("isOnline")) return true;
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
      };
      return (Player) Proxy.newProxyInstance(B29ModuleProbe.class.getClassLoader(), new Class<?>[]{Player.class}, handler);
   }

   @SuppressWarnings("unchecked")
   private static Map<String, Object> dump(WorldTravelModule module) throws Exception {
      Field f = WorldTravelModule.class.getDeclaredField("locations");
      f.setAccessible(true);
      Map<UUID, Map<String, Object>> locations = (Map<UUID, Map<String, Object>>) f.get(module);
      Map<String, Object> out = new TreeMap<>();
      for (Map.Entry<UUID, Map<String, Object>> entry : locations.entrySet()) {
         Map<String, Object> worlds = new TreeMap<>();
         for (Map.Entry<String, Object> world : entry.getValue().entrySet()) {
            worlds.put(world.getKey(), location(world.getValue()));
         }
         out.put(entry.getKey().toString(), worlds);
      }
      return out;
   }

   private static Map<String, Object> order(WorldTravelModule module) throws Exception {
      Field f = WorldTravelModule.class.getDeclaredField("locations");
      f.setAccessible(true);
      @SuppressWarnings("unchecked")
      Map<UUID, Map<String, Object>> locations = (Map<UUID, Map<String, Object>>) f.get(module);
      Map<String, Object> out = new LinkedHashMap<>();
      for (Map.Entry<UUID, Map<String, Object>> entry : locations.entrySet()) {
         out.put(entry.getKey().toString(), new ArrayList<>(entry.getValue().keySet()));
      }
      return out;
   }

   private static Map<String, Object> location(Object saved) throws Exception {
      Map<String, Object> out = new LinkedHashMap<>();
      for (String name : List.of("world", "x", "y", "z", "yaw", "pitch")) {
         Method m = saved.getClass().getDeclaredMethod(name);
         m.setAccessible(true);
         out.put(name, m.invoke(saved));
      }
      return out;
   }

   private static Map<String, Object> fileEvidence(Path file) throws Exception {
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("path", file.toString().replace('\\', '/'));
      if (!Files.exists(file)) {
         out.put("exists", false);
         return out;
      }
      byte[] bytes = Files.readAllBytes(file);
      out.put("exists", true);
      out.put("size", bytes.length);
      out.put("sha256", sha256(bytes));
      out.put("text", new String(bytes, StandardCharsets.UTF_8));
      return out;
   }

   private static String sha256(byte[] bytes) throws Exception {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      StringBuilder sb = new StringBuilder();
      for (byte b : digest.digest(bytes)) sb.append(String.format("%02x", b));
      return sb.toString();
   }

   private void writeEvidence(String phase, Map<String, Object> evidence) {
      Path dir = getDataFolder().toPath();
      try {
         Files.createDirectories(dir);
         Files.writeString(dir.resolve("evidence-" + phase + ".json"), json(evidence), StandardCharsets.UTF_8);
      } catch (IOException e) {
         getLogger().severe("B29 evidence write failed: " + e);
      }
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