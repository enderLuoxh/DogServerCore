package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.CoreKernel;
import cn.dogserver.core.DogServerCore;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor.AbortPolicy;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.FileHandler;
import java.util.logging.Formatter;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityRemoveEvent.Cause;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

public final class EntityCleanerModule extends AbstractModule implements Listener {
   private static final String CLEAN_JOB_ID = "entity-cleaner-clean";
   private static final String PRESSURE_JOB_ID = "entity-cleaner-pressure";
   private static final String WARNING_JOB_PREFIX = "entity-cleaner-warning-";
   private final List<BukkitTask> tasks = new ArrayList<>();
   private final List<String> pulseJobs = new ArrayList<>();
   private long lastPressureCleanMillis;
   private int lowTpsSamples;
   private EntityCleanerModule.Sweep sweep;
   private CoreKernel.Cancellation sweepTask;
   private FileHandler namedEntityAuditFile;
   private Logger namedEntityAudit;
   private ThreadPoolExecutor namedEntityAuditWriter;
   private final AtomicLong droppedNamedEntityAudits = new AtomicLong();

   public EntityCleanerModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "entity-cleaner";
   }

   @Override
   public void enable() {
      if (this.config().getBoolean("entity-cleaner.audit-named-living-removals", true)) {
         try {
            Path var1 = this.plugin.getDataFolder().toPath().resolve("logs");
            Files.createDirectories(var1);
            this.namedEntityAuditFile = new FileHandler(var1.resolve("named-entity-audit-%g.log").toString(), 10485760, 5, true);
            this.namedEntityAuditFile.setEncoding("UTF-8");
            this.namedEntityAuditFile.setFormatter(new Formatter() {
               @Override
               public String format(LogRecord var1) {
                  return var1.getInstant() + " " + var1.getMessage() + System.lineSeparator();
               }
            });
            this.namedEntityAudit = Logger.getLogger("DogCore.NamedEntityAudit." + UUID.randomUUID());
            this.namedEntityAudit.setUseParentHandlers(false);
            this.namedEntityAudit.addHandler(this.namedEntityAuditFile);
            this.namedEntityAuditWriter = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(4096), var0 -> {
               Thread var1x = new Thread(var0, "DogCore-NamedEntityAudit");
               var1x.setDaemon(true);
               return var1x;
            }, new AbortPolicy());
            this.namedEntityAuditWriter.allowCoreThreadTimeOut(true);
         } catch (Exception var2) {
            this.closeNamedEntityAudit();
            throw new IllegalStateException("无法初始化命名实体审计文件", var2);
         }
      }

      this.register(this);
      this.scheduleCycle();
   }

   @Override
   public void disable() {
      this.stopSweep();
      this.unregister(this);
      this.tasks.forEach(BukkitTask::cancel);
      this.tasks.clear();
      this.pulseJobs.forEach(name -> this.plugin.kernel().cancel(this.id(), name));
      this.pulseJobs.clear();
      this.closeNamedEntityAudit();
   }

   private void closeNamedEntityAudit() {
      if (this.namedEntityAuditWriter != null) {
         this.namedEntityAuditWriter.shutdown();

         try {
            if (!this.namedEntityAuditWriter.awaitTermination(5L, TimeUnit.SECONDS)) {
               this.plugin.getLogger().warning("命名实体审计写入队列未在 5 秒内清空；请检查审计文件磁盘状态。");
               this.namedEntityAuditWriter.shutdownNow();
            }
         } catch (InterruptedException var2) {
            this.namedEntityAuditWriter.shutdownNow();
            Thread.currentThread().interrupt();
         }

         this.namedEntityAuditWriter = null;
      }

      if (this.namedEntityAuditFile != null) {
         if (this.namedEntityAudit != null) {
            this.namedEntityAudit.removeHandler(this.namedEntityAuditFile);
         }

         this.namedEntityAuditFile.close();
         this.namedEntityAuditFile = null;
         this.namedEntityAudit = null;
      }
   }

   private YamlConfiguration config() {
      return this.plugin.configFiles().module("maintenance");
   }

   @EventHandler(ignoreCancelled = true)
   public void onEntityRemove(EntityRemoveFromWorldEvent var1) {
      if (var1.getEntity().getType().name().equalsIgnoreCase("ALLAY")) {
         this.plugin.getLogger().fine("悦灵离开世界：" + var1.getEntity().getUniqueId() + "，原因需结合区块卸载/回档或其他插件日志判断。");
      }
   }

   @EventHandler
   public void onNamedLivingRemove(EntityRemoveEvent var1) {
      if (this.config().getBoolean("entity-cleaner.audit-named-living-removals", true)
         && var1.getEntity() instanceof LivingEntity var2
         && var2.customName() != null
         && var1.getCause() != Cause.UNLOAD) {
         Location var8 = var2.getLocation();
         String var4 = "type="
            + var2.getType()
            + " name="
            + this.plainName(var2)
            + " cause="
            + var1.getCause()
            + " world="
            + var8.getWorld().getName()
            + " xyz="
            + var8.getBlockX()
            + ","
            + var8.getBlockY()
            + ","
            + var8.getBlockZ()
            + " uuid="
            + var2.getUniqueId();
         ThreadPoolExecutor var5 = this.namedEntityAuditWriter;
         if (var5 != null) {
            try {
               var5.execute(() -> {
                  long var2x = this.droppedNamedEntityAudits.getAndSet(0L);
                  if (var2x > 0L) {
                     this.namedEntityAudit.warning("审计写入队列满，之前丢弃 " + var2x + " 条记录");
                  }

                  this.namedEntityAudit.info(var4);
               });
            } catch (RejectedExecutionException var7) {
               this.droppedNamedEntityAudits.incrementAndGet();
            }
         }
      }
   }

   private String plainName(LivingEntity var1) {
      String var2 = var1.getCustomName();
      return var2 != null && !var2.isBlank() ? var2.replace('\n', ' ').replace('\r', ' ') : "<component>";
   }

   @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
   public void onZombieHorseSpawn(CreatureSpawnEvent var1) {
      if (var1.getEntityType().name().equals("ZOMBIE_HORSE") && var1.getSpawnReason() == SpawnReason.NATURAL) {
         if (this.config().getStringList("entity-cleaner.block-natural-zombie-horse-spawns-worlds").contains(var1.getLocation().getWorld().getName())) {
            var1.setCancelled(true);
         }
      }
   }

   private void scheduleCycle() {
      long var1 = Math.max(120L, this.config().getLong("entity-cleaner.interval-seconds", 600L));
      long var3 = var1 * 20L;

      for (int var6 : this.config().getIntegerList("entity-cleaner.warning-seconds")) {
         if (var6 > 0 && var6 < var1) {
            String var7 = "entity-cleaner-warning-" + var6;
            this.pulseJobs.add(var7);
            long var8 = (var1 - var6) * 20L;
            this.tasks.add(this.plugin.getServer().getScheduler().runTaskLater(this.plugin, () -> {
               if (this.isEnabled()) {
                  this.warnPlayers(var6);
                  this.plugin.kernel().onSecondGrid(this.id(), var7, var3, () -> this.warnPlayers(var6));
               }
            }, var8));
         }
      }

      this.pulseJobs.add("entity-cleaner-clean");
      this.plugin.kernel().onSecondGrid(this.id(), "entity-cleaner-clean", var3, this::clean);
      this.pulseJobs.add("entity-cleaner-pressure");
      this.plugin.kernel().onSecondGrid(this.id(), "entity-cleaner-pressure", 100L, this::pressureClean);
   }

   private void pressureClean() {
      if (this.config().getBoolean("entity-cleaner.pressure-enabled", true)) {
         double var1 = this.config().getDouble("entity-cleaner.pressure-tps-threshold", 15.0);
         double var3 = this.plugin.getServer().getTPS()[0];
         long var5 = System.currentTimeMillis();
         if (var3 >= var1) {
            this.lowTpsSamples = 0;
         } else {
            int var7 = Math.max(2, Math.min(12, this.config().getInt("entity-cleaner.pressure-consecutive-checks", 3)));
            if (++this.lowTpsSamples >= var7) {
               this.lowTpsSamples = 0;
               long var8 = Math.max(60L, this.config().getLong("entity-cleaner.pressure-cooldown-seconds", 300L)) * 1000L;
               if (var5 - this.lastPressureCleanMillis >= var8) {
                  this.lastPressureCleanMillis = var5;
                  this.startSweep(true);
               }
            }
         }
      }
   }

   private boolean pressureRemovable(Entity var1) {
      if (var1 instanceof LivingEntity var2 && !(var1 instanceof Player)) {
         String var3 = var1.getType().name();
         if (var3.equals("VILLAGER") || var3.equals("WANDERING_TRADER") || var3.equals("ARMOR_STAND")) {
            return false;
         } else {
            return var1.customName() != null || var1.isPersistent() || var2.isLeashed() || var1.isInsideVehicle() || !var1.getPassengers().isEmpty()
               ? false
               : !(var2 instanceof Tameable var4 && var4.isTamed());
         }
      } else {
         return false;
      }
   }

   private void warnPlayers(int var1) {
      this.broadcast(this.plugin.language().text("entity-cleaner.warning", Map.of("seconds", Integer.toString(var1))));
   }

   private void clean() {
      this.startSweep(false);
   }

   private void startSweep(boolean var1) {
      if (this.sweep == null) {
         this.sweep = new EntityCleanerModule.Sweep(var1, new ArrayList<>(this.plugin.getServer().getWorlds()));
         this.sweepTask = this.tasks().repeating(() -> {
            try {
               this.stepSweep();
            } catch (RuntimeException var2) {
               this.stopSweep();
               this.plugin.getLogger().warning("实体分批清理中止: " + var2.getMessage());
            }
         }, 1L, 1L);
      }
   }

   private void stopSweep() {
      if (this.sweepTask != null) {
         this.tasks().cancel(this.sweepTask);
      }

      this.sweepTask = null;
      this.sweep = null;
   }

   private void stepSweep() {
      EntityCleanerModule.Sweep var1 = this.sweep;
      if (var1 != null) {
         long var2 = System.nanoTime();
         int var4 = 0;

         TrashRecoveryModule recovery = this.plugin.module("trash-recovery") instanceof TrashRecoveryModule module ? module : null;
         boolean archived = false;

         try {
            while (var4++ < 200 && System.nanoTime() - var2 < 1000000L) {
               if (var1.entityIndex < var1.entities.length) {
                  Entity var5 = var1.entities[var1.entityIndex++];
                  if (var5.isValid() && !var5.isDead() && !this.plugin.warzone().isWarzoneWorld(var5.getWorld())) {
                     EntityCleanerModule.RemovalType var6 = var1.pressure
                        ? (this.pressureRemovable(var5) ? EntityCleanerModule.RemovalType.MONSTER : EntityCleanerModule.RemovalType.NONE)
                        : this.removalType(var5);
                     if (var6 != EntityCleanerModule.RemovalType.NONE) {
                        if (var5 instanceof Item var7) {
                           archived |= this.archive(var7, recovery);
                        }

                        var5.remove();
                        switch (var6) {
                           case ITEM:
                              var1.items++;
                              break;
                           case EXPERIENCE:
                              var1.experience++;
                              break;
                           case MONSTER:
                              var1.monsters++;
                        }
                     }
                  }
               } else {
                  var1.entities = new Entity[0];
                  var1.entityIndex = 0;
                  if (var1.chunkIndex < var1.chunks.length) {
                     Chunk var8 = var1.chunks[var1.chunkIndex++];
                     if (var8.isLoaded() && var8.isEntitiesLoaded() && !this.plugin.warzone().isWarzoneWorld(var8.getWorld())) {
                        var1.entities = var8.getEntities();
                     }
                  } else {
                     var1.chunks = new Chunk[0];
                     var1.chunkIndex = 0;
                     if (var1.worldIndex >= var1.worlds.size()) {
                        this.stopSweep();
                        if (var1.pressure) {
                           if (var1.monsters > 0) {
                           }
                        } else {
                           this.reportClean(var1.items, var1.experience, var1.monsters);
                        }

                        return;
                     }

                     World var9 = var1.worlds.get(var1.worldIndex++);
                     if (this.plugin.getServer().getWorld(var9.getUID()) == var9 && !this.plugin.warzone().isWarzoneWorld(var9)) {
                        var1.chunks = var9.getLoadedChunks();
                     }
                  }
               }
            }
         } finally {
            // Submit one snapshot per sweep tick, including a final or interrupted batch.
            if (archived && recovery.isEnabled()) recovery.flushRecovered();
         }
      }
   }

   private void reportClean(int var1, int var2, int var3) {
      int var4 = var1 + var2 + var3;
      this.broadcast(
         this.plugin
            .language()
            .text(
               "entity-cleaner.done",
               Map.of(
                  "count", Integer.toString(var4), "items", Integer.toString(var1), "experience", Integer.toString(var2), "monsters", Integer.toString(var3)
               )
            )
      );
   }

   private EntityCleanerModule.RemovalType removalType(Entity var1) {
      if (var1.customName() != null) {
         return EntityCleanerModule.RemovalType.NONE;
      }

      if (var1 instanceof Item var5) {
         if (!this.config().getBoolean("entity-cleaner.clean-dropped-items", true)) {
            return EntityCleanerModule.RemovalType.NONE;
         }

         ItemMeta var6 = var5.getItemStack().getItemMeta();
         return var6 != null && var6.hasDisplayName() ? EntityCleanerModule.RemovalType.NONE : EntityCleanerModule.RemovalType.ITEM;
      } else if (var1 instanceof ExperienceOrb) {
         return this.config().getBoolean("entity-cleaner.clean-experience-orbs", false)
            ? EntityCleanerModule.RemovalType.EXPERIENCE
            : EntityCleanerModule.RemovalType.NONE;
      } else if (var1 instanceof Monster var2
         && this.config().getBoolean("entity-cleaner.clean-unnamed-monsters", false)
         && !(var2.getRemoveWhenFarAway() ^ true)
         && !var2.isLeashed()
         && !var2.isInsideVehicle()
         && var2.getPassengers().isEmpty()) {
         return EntityCleanerModule.RemovalType.MONSTER;
      } else {
         return var1.getType().name().equals("ZOMBIE_HORSE")
               && this.config().getBoolean("entity-cleaner.clean-unnamed-zombie-horses", true)
               && var1 instanceof LivingEntity var4
               && !var4.isLeashed()
               && !(var4 instanceof Tameable var3 && var3.isTamed())
               && !var1.isInsideVehicle()
               && var1.getPassengers().isEmpty()
            ? EntityCleanerModule.RemovalType.MONSTER
            : EntityCleanerModule.RemovalType.NONE;
      }
   }

   private boolean archive(Item var1, TrashRecoveryModule recovery) {
      UUID var2 = var1.getOwner() != null ? var1.getOwner() : var1.getThrower();
      if (var2 == null) {
         double var3 = 1024.0;

         for (Player var6 : var1.getLocation().getNearbyPlayers(32.0)) {
            double var7 = var6.getLocation().distanceSquared(var1.getLocation());
            if (var7 < var3) {
               var2 = var6.getUniqueId();
               var3 = var7;
            }
         }
      }

      return var2 != null && recovery != null && recovery.isEnabled()
         && recovery.stageRecovered(var2, var1.getItemStack());
   }

   public boolean execute(CommandSender var1) {
      if (!var1.hasPermission("dogcleaner.admin")) {
         this.plugin.language().send(var1, "no-permission");
         return true;
      } else {
         this.clean();
         return true;
      }
   }

   private void broadcast(String var1) {
      var1 = var1.replaceFirst("(?i)[。．.]+(?=(?:\\s|§[0-9a-fk-orx])*$)", "");

      for (Player var3 : this.plugin.getServer().getOnlinePlayers()) {
         if (!this.plugin.warzone().isWarzoneWorld(var3.getWorld()) && !this.plugin.warzone().isActive(var3)) {
            var3.sendMessage(var1);
         }
      }
   }

   private enum RemovalType {
      NONE,
      ITEM,
      EXPERIENCE,
      MONSTER;
   }

   private static final class Sweep {
      final boolean pressure;
      final List<World> worlds;
      Chunk[] chunks = new Chunk[0];
      Entity[] entities = new Entity[0];
      int worldIndex;
      int chunkIndex;
      int entityIndex;
      int items;
      int experience;
      int monsters;

      Sweep(boolean var1, List<World> var2) {
         this.pressure = var1;
         this.worlds = var2;
      }
   }
}
