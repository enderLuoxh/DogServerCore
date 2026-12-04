package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.world.ChunkLoadEvent;

public final class TntLimiterModule extends AbstractModule implements Listener {
   private int maxActiveTnt;
   private boolean cancelExcessSpawns;
   private boolean trimOnChunkLoad;
   private boolean notifyNearbyAdmins;
   private long logCooldownMillis;
   private Set<String> enabledWorlds = Set.of();
   private final Map<String, Long> lastWarning = new HashMap<>();
   private final Map<String, Integer> activeTnt = new HashMap<>();
   private final Map<UUID, String> trackedTnt = new HashMap<>();

   public TntLimiterModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "tnt-limiter";
   }

   @Override
   public void enable() {
      this.loadSettings();
      this.register(this);
   }

   @Override
   public void disable() {
      this.unregister(this);
      this.lastWarning.clear();
      this.activeTnt.clear();
      this.trackedTnt.clear();
   }

   private void loadSettings() {
      YamlConfiguration var1 = this.plugin.configFiles().module("protection");
      String var2 = "tnt-limiter.";
      this.maxActiveTnt = Math.max(1, var1.getInt(var2 + "max-active-tnt-per-chunk", 16));
      this.cancelExcessSpawns = var1.getBoolean(var2 + "cancel-excess-spawns", true);
      this.trimOnChunkLoad = var1.getBoolean(var2 + "trim-on-chunk-load", true);
      this.notifyNearbyAdmins = var1.getBoolean(var2 + "notify-nearby-admins", true);
      this.logCooldownMillis = Math.max(1L, var1.getLong(var2 + "log-cooldown-seconds", 10L)) * 1000L;
      this.enabledWorlds = new HashSet<>(var1.getStringList(var2 + "enabled-worlds"));
      this.activeTnt.clear();
      this.trackedTnt.clear();
   }

   private boolean applies(World var1) {
      return this.enabledWorlds.isEmpty() || this.enabledWorlds.contains(var1.getName());
   }

   private int countActiveTnt(Chunk var1, Entity var2) {
      int var3 = 0;

      for (Entity var7 : var1.getEntities()) {
         if (var7 != var2 && var7.getType() == EntityType.TNT && var7.isValid()) {
            var3++;
         }
      }

      return var3;
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onTntSpawn(EntitySpawnEvent var1) {
      if (var1.getEntityType() == EntityType.TNT && this.applies(var1.getLocation().getWorld())) {
         Chunk var2 = var1.getLocation().getChunk();
         String var3 = chunkKey(var2);
         int var4 = this.activeTnt.computeIfAbsent(var3, var3x -> this.countActiveTnt(var2, var1.getEntity()));
         if (var4 >= this.maxActiveTnt && this.cancelExcessSpawns) {
            var1.setCancelled(true);
            this.warn(var2);
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void trackTntSpawn(EntitySpawnEvent var1) {
      if (var1.getEntityType() == EntityType.TNT && this.applies(var1.getLocation().getWorld())) {
         Chunk var2 = var1.getLocation().getChunk();
         String var3 = chunkKey(var2);
         this.trackedTnt.put(var1.getEntity().getUniqueId(), var3);
         this.activeTnt.compute(var3, (var3x, var4) -> var4 == null ? this.countActiveTnt(var2, var1.getEntity()) + 1 : var4 + 1);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onTntRemove(EntityRemoveEvent var1) {
      if (var1.getEntityType() == EntityType.TNT) {
         String var2 = this.trackedTnt.remove(var1.getEntity().getUniqueId());
         if (var2 == null) {
            var2 = chunkKey(var1.getEntity().getLocation().getChunk());
         }

         this.activeTnt.computeIfPresent(var2, (var0, var1x) -> var1x <= 1 ? null : var1x - 1);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onChunkLoad(ChunkLoadEvent var1) {
      if (this.trimOnChunkLoad && this.applies(var1.getWorld())) {
         int var2 = 0;
         int var3 = 0;

         for (Entity var7 : var1.getChunk().getEntities()) {
            if (var7.getType() == EntityType.TNT) {
               if (var2 >= this.maxActiveTnt) {
                  var7.remove();
                  var3++;
               } else {
                  this.trackedTnt.put(var7.getUniqueId(), chunkKey(var1.getChunk()));
                  var2++;
               }
            }
         }

         if (var3 > 0) {
            this.warn(var1.getChunk());
         }

         this.activeTnt.put(chunkKey(var1.getChunk()), var2);
      }
   }

   private static String chunkKey(Chunk var0) {
      return var0.getWorld().getUID() + ":" + var0.getX() + ":" + var0.getZ();
   }

   private void warn(Chunk var1) {
      String var2 = var1.getWorld().getName() + ":" + var1.getX() + ":" + var1.getZ();
      long var3 = System.currentTimeMillis();
      if (this.lastWarning.size() > 4096) {
         this.lastWarning.entrySet().removeIf(var3x -> var3 - var3x.getValue() >= this.logCooldownMillis);
      }

      if (var3 - this.lastWarning.getOrDefault(var2, 0L) >= this.logCooldownMillis) {
         this.lastWarning.put(var2, var3);
         this.plugin
            .getLogger()
            .warning("[TNT区块限流] 已拦截超额 TNT：世界=" + var1.getWorld().getName() + " 区块=" + var1.getX() + "," + var1.getZ() + " 上限=" + this.maxActiveTnt);
         if (this.notifyNearbyAdmins) {
            double var5 = (var1.getX() << 4) + 8.0;
            double var7 = (var1.getZ() << 4) + 8.0;

            for (Player var10 : var1.getWorld().getPlayers()) {
               double var11 = var10.getLocation().getX() - var5;
               double var13 = var10.getLocation().getZ() - var7;
               if (var10.hasPermission("dogtntlimit.admin") && var11 * var11 + var13 * var13 <= 4096.0) {
                  var10.sendMessage(this.plugin.language().text("tnt-limiter.limited", Map.of("limit", Integer.toString(this.maxActiveTnt))));
               }
            }
         }
      }
   }

   public boolean execute(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("dogtntlimit.admin")) {
         this.plugin.language().send(var1, "no-permission");
         return true;
      } else if (var2.length > 0 && var2[0].equalsIgnoreCase("reload")) {
         this.plugin.configFiles().reload();
         this.loadSettings();
         var1.sendMessage(this.plugin.language().text("tnt-limiter.reloaded", Map.of("limit", Integer.toString(this.maxActiveTnt))));
         return true;
      } else {
         int var3 = var1 instanceof Player var4 ? this.countActiveTnt(var4.getLocation().getChunk(), null) : 0;
         var1.sendMessage(
            this.plugin.language().text("tnt-limiter.status", Map.of("limit", Integer.toString(this.maxActiveTnt), "current", Integer.toString(var3)))
         );
         return true;
      }
   }
}
