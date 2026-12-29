package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.CoreKernel.Slot;
import java.io.File;
import java.util.Locale;
import java.util.Map;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.block.NotePlayEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.block.TNTPrimeEvent.PrimeCause;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;

public final class RedstoneGuardModule extends AbstractModule implements Listener {
   private static final String PULSE_JOB_ID = "redstone-guard-monitor";
   private double threshold;
   private long lowRequiredMillis;
   private long pauseDurationMillis;
   private long checkIntervalTicks;
   private boolean freezeRedstone;
   private boolean pausePistons;
   private boolean pauseDispensers;
   private boolean pauseHoppers;
   private boolean pauseCrafters;
   private boolean pauseNotes;
   private boolean pauseRedstoneTnt;
   private boolean broadcast;
   private boolean paused;
   private long pauseUntilMillis;
   private long lowSinceMillis = -1L;
   private double lastTps = 20.0;
   private File stateFile;
   private YamlConfiguration state;
   private final Object stateWriteLock = new Object();
   private long stateGeneration;

   public RedstoneGuardModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "redstone-guard";
   }

   @Override
   public void enable() {
      this.plugin.migration().importLegacyConfig("DogRedstoneGuard", "protection", "redstone-guard", "redstone-guard-config");
      this.stateFile = this.plugin.migration().importLegacyData("DogRedstoneGuard", "state.yml", "redstone-guard-state.yml");
      this.state = YamlConfiguration.loadConfiguration(this.stateFile);
      this.loadSettings();
      this.restoreState();
      this.register(this);
      this.startMonitor();
   }

   @Override
   public void disable() {
      this.unregister(this);
      this.plugin.kernel().cancel(this.id(), "redstone-guard-monitor");
      this.saveState();
   }

   private YamlConfiguration config() {
      return this.plugin.configFiles().module("protection");
   }

   private void loadSettings() {
      String var1 = "redstone-guard.";
      this.threshold = Math.max(1.0, Math.min(20.0, this.config().getDouble(var1 + "tps-threshold", 12.0)));
      this.lowRequiredMillis = Math.max(10L, this.config().getLong(var1 + "low-tps-seconds", 120L)) * 1000L;
      this.pauseDurationMillis = Math.max(1L, this.config().getLong(var1 + "pause-minutes", 10L)) * 60000L;
      this.checkIntervalTicks = Math.max(1L, this.config().getLong(var1 + "check-interval-ticks", 20L));
      this.freezeRedstone = this.config().getBoolean(var1 + "freeze-redstone-current", true);
      this.pausePistons = this.config().getBoolean(var1 + "pause-pistons", true);
      this.pauseDispensers = this.config().getBoolean(var1 + "pause-dispensers-and-droppers", true);
      this.pauseHoppers = this.config().getBoolean(var1 + "pause-hoppers", true);
      this.pauseCrafters = this.config().getBoolean(var1 + "pause-crafters", true);
      this.pauseNotes = this.config().getBoolean(var1 + "pause-note-blocks", true);
      this.pauseRedstoneTnt = this.config().getBoolean(var1 + "pause-redstone-tnt", true);
      this.broadcast = this.config().getBoolean(var1 + "broadcast", true);
   }

   private void startMonitor() {
      this.plugin.kernel().onSecondGrid(this.id(), "redstone-guard-monitor", Slot.T15, this.checkIntervalTicks, this::monitor);
   }

   private void monitor() {
      long var1 = System.currentTimeMillis();
      double[] var3 = this.plugin.getServer().getTPS();
      this.lastTps = var3.length == 0 ? 20.0 : var3[0];
      if (this.paused) {
         if (var1 >= this.pauseUntilMillis) {
            this.resume(false);
         }
      } else {
         if (this.lastTps < this.threshold) {
            if (this.lowSinceMillis < 0L) {
               this.lowSinceMillis = var1;
            }

            if (var1 - this.lowSinceMillis >= this.lowRequiredMillis) {
               this.pause(false, this.pauseDurationMillis);
            }
         } else {
            this.lowSinceMillis = -1L;
         }
      }
   }

   private void pause(boolean var1, long var2) {
      this.paused = true;
      this.pauseUntilMillis = System.currentTimeMillis() + var2;
      this.lowSinceMillis = -1L;
      this.saveState();
      String var4 = var1 ? "redstone-guard.manual-paused" : "redstone-guard.activated";
      String var5 = this.plugin
         .language()
         .text(
            var4,
            Map.of("seconds", Long.toString(this.lowRequiredMillis / 1000L), "threshold", this.format(this.threshold), "minutes", Long.toString(var2 / 60000L))
         );
      this.announce(var5);
      this.plugin.getLogger().warning(ChatColor.stripColor(var5));
   }

   private void resume(boolean var1) {
      this.paused = false;
      this.pauseUntilMillis = 0L;
      this.lowSinceMillis = this.lastTps < this.threshold ? System.currentTimeMillis() : -1L;
      this.saveState();
      String var2 = this.plugin.language().text(var1 ? "redstone-guard.manual-resumed" : "redstone-guard.recovered");
      this.announce(var2);
      this.plugin.getLogger().info(ChatColor.stripColor(var2));
   }

   private void restoreState() {
      long var1 = this.state.getLong("pause-until-epoch-millis", 0L);
      long var3 = System.currentTimeMillis();
      if (this.state.getBoolean("paused", false) && var1 > var3) {
         this.paused = true;
         this.pauseUntilMillis = var1;
      } else {
         this.paused = false;
         this.pauseUntilMillis = 0L;
         this.saveState();
      }
   }

   private void saveState() {
      if (this.state != null && this.stateFile != null) {
         this.state.set("paused", this.paused);
         this.state.set("pause-until-epoch-millis", this.pauseUntilMillis);
         long var1 = ++this.stateGeneration;
         String var3 = this.state.saveToString();
         File var4 = this.stateFile;
         this.plugin.asyncTasks().runIo("红石托底状态保存", () -> {
            synchronized (this.stateWriteLock) {
               if (var1 == this.stateGeneration) {
                  try {
                     YamlConfiguration var6 = new YamlConfiguration();
                     var6.loadFromString(var3);
                     var6.save(var4);
                  } catch (Exception var8) {
                     this.plugin.getLogger().warning("无法保存红石托底状态：" + var8.getMessage());
                  }
               }
            }
         });
      }
   }

   private void announce(String var1) {
      if (this.broadcast) {
         this.plugin.getServer().getConsoleSender().sendMessage(var1);

         for (Player var3 : this.plugin.getServer().getOnlinePlayers()) {
            var3.sendMessage(var1);
         }
      }
   }

   private String format(double var1) {
      return String.format(Locale.ROOT, "%.2f", var1);
   }

   private String remaining() {
      long var1 = Math.max(0L, (this.pauseUntilMillis - System.currentTimeMillis() + 999L) / 1000L);
      return var1 / 60L + "分" + var1 % 60L + "秒";
   }

   private String lowTime() {
      return this.lowSinceMillis < 0L ? "0秒" : Math.max(0L, (System.currentTimeMillis() - this.lowSinceMillis) / 1000L) + "秒";
   }

   public boolean execute(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("dogredstoneguard.admin")) {
         this.plugin.language().send(var1, "no-permission");
         return true;
      }

      String var3 = var2.length == 0 ? "status" : var2[0].toLowerCase(Locale.ROOT);
      switch (var3) {
         case "status":
            var1.sendMessage(
               this.plugin
                  .language()
                  .text(
                     this.paused ? "redstone-guard.status-active" : "redstone-guard.status-normal",
                     Map.of("remaining", this.remaining(), "tps", this.format(this.lastTps), "lowtime", this.lowTime())
                  )
            );
            break;
         case "pause":
         case "on":
            long var6 = this.pauseDurationMillis / 60000L;
            if (var2.length >= 2) {
               try {
                  var6 = Math.max(1L, Long.parseLong(var2[1]));
               } catch (NumberFormatException var9) {
                  this.plugin.language().send(var1, "redstone-guard.invalid-minutes");
                  return true;
               }
            }

            this.pause(true, var6 * 60000L);
            break;
         case "resume":
         case "off":
            if (this.paused) {
               this.resume(true);
            } else {
               this.plugin.language().send(var1, "redstone-guard.already-normal");
            }
            break;
         case "reload":
            this.plugin.configFiles().reload();
            this.loadSettings();
            this.startMonitor();
            this.plugin.language().send(var1, "redstone-guard.reloaded");
            break;
         default:
            this.plugin.language().send(var1, "redstone-guard.usage");
      }

      return true;
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onRedstone(BlockRedstoneEvent var1) {
      if (this.paused && this.freezeRedstone) {
         var1.setNewCurrent(var1.getOldCurrent());
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onPistonExtend(BlockPistonExtendEvent var1) {
      if (this.paused && this.pausePistons) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onPistonRetract(BlockPistonRetractEvent var1) {
      if (this.paused && this.pausePistons) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onDispense(BlockDispenseEvent var1) {
      if (this.paused && this.pauseDispensers) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onHopperMove(InventoryMoveItemEvent var1) {
      if (this.paused && this.pauseHoppers) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onHopperPickup(InventoryPickupItemEvent var1) {
      if (this.paused && this.pauseHoppers) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onCrafter(CrafterCraftEvent var1) {
      if (this.paused && this.pauseCrafters) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onNote(NotePlayEvent var1) {
      if (this.paused && this.pauseNotes) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onTntPrime(TNTPrimeEvent var1) {
      if (this.paused && this.pauseRedstoneTnt && (var1.getCause() == PrimeCause.REDSTONE || var1.getCause() == PrimeCause.DISPENSER)) {
         var1.setCancelled(true);
      }
   }
}
