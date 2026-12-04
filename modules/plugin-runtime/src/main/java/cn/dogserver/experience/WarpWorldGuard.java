package cn.dogserver.experience;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.World.Environment;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.java.JavaPlugin;

public final class WarpWorldGuard implements Listener {
   private static WarpWorldGuard instance;
   private static final Map<Object, WarpWorldGuard.Identity> IDENTITIES = new WeakHashMap<>();
   private static final Map<UUID, WarpWorldGuard.Pending> PENDING = new HashMap<>();
   private static final Set<String> WARNED = new HashSet<>();
   private final JavaPlugin core;

   public WarpWorldGuard(JavaPlugin var1) {
      this.core = var1;
   }

   public static void enable(JavaPlugin var0) {
      disable();
      instance = new WarpWorldGuard(var0);
      Bukkit.getPluginManager().registerEvents(instance, var0);
   }

   public static void disable() {
      WarpAudit.reset();
      if (instance != null) {
         HandlerList.unregisterAll(instance);
      }

      instance = null;
      PENDING.clear();
      WARNED.clear();
   }

   private static Object get(Object var0, String var1) {
      try {
         Field var2 = var0.getClass().getDeclaredField(var1);
         var2.setAccessible(true);
         return var2.get(var0);
      } catch (Exception var3) {
         throw new IllegalStateException(var3);
      }
   }

   private static WarpWorldGuard.Identity of(World var0) {
      return new WarpWorldGuard.Identity(var0.getUID(), var0.getKey().toString(), var0.getEnvironment().name());
   }

   private static String normalized(String var0) {
      if (var0 == null) {
         return "";
      }

      String var1 = var0.toLowerCase(Locale.ROOT);
      return var1.startsWith("minecraft:") ? var1.substring(10) : var1;
   }

   public static World resolve(String var0) {
      String var1 = normalized(var0);
      if (var1.isEmpty()) {
         return null;
      }

      World var2 = Bukkit.getWorld(var0);
      if (var2 != null && matchesName(var2, var1)) {
         return validEnvironment(var2, var1) ? var2 : null;
      }

      for (World var4 : Bukkit.getWorlds()) {
         if (matchesName(var4, var1)) {
            return validEnvironment(var4, var1) ? var4 : null;
         }
      }

      return null;
   }

   private static boolean matchesName(World var0, String var1) {
      return normalized(var0.getName()).equals(var1)
         || var0.getKey().getKey().equals(var1)
         || var1.equals("home_world") && var0 == Bukkit.getWorlds().getFirst() && var0.getKey().getKey().equals("overworld");
   }

   private static boolean validEnvironment(World var0, String var1) {
      return switch (var1) {
         case "home_world", "overworld", "survival_world" -> var0.getEnvironment() == Environment.NORMAL;
         case "survival_world_nether" -> var0.getEnvironment() == Environment.NETHER;
         case "survival_world_the_end" -> var0.getEnvironment() == Environment.THE_END;
         default -> true;
      };
   }

   public static void captured(Object var0, Location var1) {
      IDENTITIES.put(var0, of(var1.getWorld()));
   }

   public static Object loaded(Object var0, ConfigurationSection var1) {
      if (var0 == null) {
         return null;
      }

      String var2 = var1.getString("location.world-uuid");
      if (var2 == null) {
         World var3 = resolve((String)get(var0, "world"));
         if (var3 != null) {
            IDENTITIES.put(var0, of(var3));
         }

         return var0;
      } else {
         try {
            IDENTITIES.put(
               var0,
               new WarpWorldGuard.Identity(UUID.fromString(var2), var1.getString("location.world-key", ""), var1.getString("location.world-environment", ""))
            );
         } catch (IllegalArgumentException var4) {
            IDENTITIES.put(var0, new WarpWorldGuard.Identity(null, "INVALID", "INVALID"));
         }

         return var0;
      }
   }

   public static void saved(Object var0, ConfigurationSection var1, String var2) {
      WarpWorldGuard.Identity var3 = IDENTITIES.get(var0);
      if (var3 == null) {
         World var4 = resolve((String)get(var0, "world"));
         if (var4 != null) {
            var3 = of(var4);
            IDENTITIES.put(var0, var3);
         }
      }

      if (var3 != null) {
         var1.set(var2 + ".location.world-uuid", var3.uuid == null ? "INVALID" : var3.uuid.toString());
         var1.set(var2 + ".location.world-key", var3.key);
         var1.set(var2 + ".location.world-environment", var3.environment);
      }
   }

   public static Location location(Object var0) {
      World var1 = resolve((String)get(var0, "world"));
      if (var1 == null) {
         return null;
      }

      WarpWorldGuard.Identity var2 = IDENTITIES.get(var0);
      WarpWorldGuard.Identity var3 = of(var1);
      if (var2 != null && !var2.equals(var3)) {
         warn(var0);
         return null;
      }

      if (var2 == null) {
         IDENTITIES.put(var0, var3);
      }

      double var4 = (Double)get(var0, "x");
      double var6 = (Double)get(var0, "y");
      double var8 = (Double)get(var0, "z");
      float var10 = (Float)get(var0, "yaw");
      float var11 = (Float)get(var0, "pitch");
      return Double.isFinite(var4)
            && Double.isFinite(var6)
            && Double.isFinite(var8)
            && Float.isFinite(var10)
            && Float.isFinite(var11)
            && !(var6 < var1.getMinHeight())
            && !(var6 + 1.0 >= var1.getMaxHeight())
         ? new Location(var1, var4, var6, var8, var10, var11)
         : null;
   }

   private static void warn(Object var0) {
      WarpAudit.warn(var0);
   }

   private static boolean portal(Material var0) {
      return var0 == Material.END_PORTAL || var0 == Material.NETHER_PORTAL || var0 == Material.END_GATEWAY;
   }

   public static boolean checked(boolean var0, Location var1) {
      if (var0 && var1 != null && var1.getWorld() != null) {
         World var2 = var1.getWorld();
         int var3 = (int)Math.floor(var1.getX() - 0.3);
         int var4 = (int)Math.floor(var1.getX() + 0.3);
         int var5 = (int)Math.floor(var1.getZ() - 0.3);
         int var6 = (int)Math.floor(var1.getZ() + 0.3);

         for (int var7 = var3; var7 <= var4; var7++) {
            for (int var8 = var5; var8 <= var6; var8++) {
               if (!var2.isChunkLoaded(var7 >> 4, var8 >> 4)) {
                  return false;
               }

               for (int var9 = var1.getBlockY() - 1; var9 <= var1.getBlockY() + 1; var9++) {
                  if (portal(var2.getBlockAt(var7, var9, var8).getType())) {
                     return false;
                  }
               }
            }
         }

         return true;
      } else {
         return false;
      }
   }

   public static CompletableFuture<Boolean> teleport(Player var0, Location var1) {
      if (PENDING.containsKey(var0.getUniqueId())) {
         return CompletableFuture.completedFuture(false);
      }

      if (instance != null && checked(true, var1)) {
         World var2 = resolve(var1.getWorld().getKey().toString());
         if (var2 != var1.getWorld()) {
            return CompletableFuture.completedFuture(false);
         }

         WarpWorldGuard.Pending var3 = new WarpWorldGuard.Pending(of(var2), UUID.randomUUID());
         PENDING.put(var0.getUniqueId(), var3);
         CompletableFuture var4 = new CompletableFuture();

         try {
            var0.teleportAsync(var1).whenComplete((var3x, var4x) -> sync(() -> {
               boolean var5 = var4x == null && Boolean.TRUE.equals(var3x) && var0.isOnline() && var3.identity.equals(of(var0.getWorld()));
               PENDING.remove(var0.getUniqueId(), var3);
               if (var4x != null) {
                  var4.completeExceptionally(var4x);
               } else {
                  var4.complete(var5);
               }
            }));
         } catch (RuntimeException var6) {
            PENDING.remove(var0.getUniqueId(), var3);
            var4.completeExceptionally(var6);
         }

         return var4;
      } else {
         return CompletableFuture.completedFuture(false);
      }
   }

   private static void sync(Runnable var0) {
      WarpWorldGuard var1 = instance;
      if (var1 != null && var1.core.isEnabled()) {
         if (Bukkit.isPrimaryThread()) {
            var0.run();
         } else {
            try {
               Bukkit.getScheduler().runTask(var1.core, var0);
            } catch (IllegalPluginAccessException var3) {
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void teleporting(PlayerTeleportEvent var1) {
      if (var1.getCause() != TeleportCause.END_PORTAL && var1.getCause() != TeleportCause.NETHER_PORTAL && var1.getCause() != TeleportCause.END_GATEWAY) {
         WarpWorldGuard.Pending var2 = PENDING.get(var1.getPlayer().getUniqueId());
         Location var3 = var1.getTo();
         if (var2 != null && (var3 == null || var3.getWorld() == null || !var2.identity.equals(of(var3.getWorld())) || !checked(true, var3))) {
            var1.setCancelled(true);
            var1.getPlayer().sendMessage("§c公共传送点目标世界发生冲突或落点包含传送门，已取消传送。");
         }
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      PENDING.remove(var1.getPlayer().getUniqueId());
   }

   private record Identity(UUID uuid, String key, String environment) {
   }

   private record Pending(WarpWorldGuard.Identity identity, UUID token) {
   }
}
