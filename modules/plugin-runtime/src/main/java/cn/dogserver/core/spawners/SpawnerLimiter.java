package cn.dogserver.core.spawners;

import org.bukkit.NamespacedKey;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.SpawnerSpawnEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

public final class SpawnerLimiter implements Listener {
   private static SpawnerLimiter instance;
   private final JavaPlugin plugin;
   private final NamespacedKey cooldown;

   private SpawnerLimiter(JavaPlugin var1) {
      this.plugin = var1;
      this.cooldown = new NamespacedKey(var1, "spawner_last_spawn_ms");
   }

   public static void enable(JavaPlugin var0) {
      disable();
      instance = new SpawnerLimiter(var0);
      var0.getServer().getPluginManager().registerEvents(instance, var0);
   }

   public static void disable() {
      if (instance != null) {
         HandlerList.unregisterAll(instance);
         instance = null;
      }
   }

   static int clamp(int var0, int var1, int var2) {
      return Math.max(var1, Math.min(var2, var0));
   }

   static long waitMillis(long var0, Long var2, int var3) {
      return var2 != null && var0 >= var2 ? Math.max(0L, var3 * 50L - (var0 - var2)) : 0L;
   }

   private int min() {
      return clamp(this.plugin.getConfig().getInt("spawner-limit.min-delay-ticks", 600), 20, 72000);
   }

   private int max(int var1) {
      return clamp(this.plugin.getConfig().getInt("spawner-limit.max-delay-ticks", 1200), var1, 72000);
   }

   private boolean enabled() {
      return this.plugin.isEnabled() && this.plugin.getConfig().getBoolean("spawner-limit.enabled", true);
   }

   private void tune(CreatureSpawner var1, int var2, int var3) {
      var2 = Math.max(var2, var1.getMinSpawnDelay());
      var3 = Math.max(var3, Math.max(var2, var1.getMaxSpawnDelay()));
      if (var2 > var1.getMaxSpawnDelay()) {
         var1.setMaxSpawnDelay(var3);
         var1.setMinSpawnDelay(var2);
      } else {
         var1.setMinSpawnDelay(var2);
         var1.setMaxSpawnDelay(var3);
      }

      var1.setSpawnCount(1);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void guard(SpawnerSpawnEvent var1) {
      if (this.enabled()) {
         CreatureSpawner var2 = var1.getSpawner();
         int var3 = this.min();
         Long var4 = var2.getPersistentDataContainer().get(this.cooldown, PersistentDataType.LONG);
         long var5 = waitMillis(System.currentTimeMillis(), var4, var3);
         if (var5 > 0L) {
            var1.setCancelled(true);
            this.tune(var2, var3, this.max(var3));
            var2.setDelay((int)Math.max(1L, (var5 + 49L) / 50L));
            var2.update(false, false);
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void accepted(SpawnerSpawnEvent var1) {
      if (this.enabled()) {
         CreatureSpawner var2 = var1.getSpawner();
         int var3 = this.min();
         this.tune(var2, var3, this.max(var3));
         var2.getPersistentDataContainer().set(this.cooldown, PersistentDataType.LONG, System.currentTimeMillis());
         var2.update(false, false);
      }
   }
}
