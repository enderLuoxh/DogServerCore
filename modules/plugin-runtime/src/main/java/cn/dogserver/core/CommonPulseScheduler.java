package cn.dogserver.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Map.Entry;
import org.bukkit.scheduler.BukkitTask;

public final class CommonPulseScheduler {
   private static final long PULSE_TICKS = 20L;
   private final DogServerCore plugin;
   private final Map<String, CommonPulseScheduler.PulseJob> jobs = new LinkedHashMap<>();
   private BukkitTask task;
   private long elapsedTicks;

   CommonPulseScheduler(DogServerCore var1) {
      this.plugin = var1;
   }

   void start() {
      if (this.task == null) {
         this.task = this.plugin.getServer().getScheduler().runTaskTimer(this.plugin, this::pulse, 20L, 20L);
      }
   }

   public void register(String var1, long var2, Runnable var4) {
      Objects.requireNonNull(var1, "id");
      Objects.requireNonNull(var4, "action");
      long var5 = Math.max(20L, (var2 + 20L - 1L) / 20L * 20L);
      this.jobs.put(var1, new CommonPulseScheduler.PulseJob(var5, this.elapsedTicks + var5, var4));
   }

   public void unregister(String var1) {
      this.jobs.remove(var1);
   }

   void close() {
      this.jobs.clear();
      if (this.task != null) {
         this.task.cancel();
         this.task = null;
      }

      this.elapsedTicks = 0L;
   }

   int jobCount() {
      return this.jobs.size();
   }

   private void pulse() {
      this.elapsedTicks += 20L;

      for (Entry var2 : new ArrayList<>(this.jobs.entrySet())) {
         CommonPulseScheduler.PulseJob var3 = (CommonPulseScheduler.PulseJob)var2.getValue();
         if (this.jobs.get(var2.getKey()) == var3 && this.elapsedTicks >= var3.nextRunTick) {
            var3.nextRunTick = this.elapsedTicks + var3.intervalTicks;

            try {
               var3.action.run();
            } catch (Throwable var7) {
               var3.suppressedErrors++;
               long var5 = System.nanoTime();
               if (var3.lastErrorAt == 0L || var5 - var3.lastErrorAt >= 300000000000L) {
                  this.plugin
                     .getLogger()
                     .warning("[公共周期调度] 任务 " + (String)var2.getKey() + " 执行失败（累计 " + var3.suppressedErrors + " 次），其他周期任务不受影响: " + var7.getMessage());
                  var3.lastErrorAt = var5;
                  var3.suppressedErrors = 0L;
               }
            }
         }
      }
   }

   private static final class PulseJob {
      private final long intervalTicks;
      private long nextRunTick;
      private final Runnable action;
      private long lastErrorAt;
      private long suppressedErrors;

      private PulseJob(long var1, long var3, Runnable var5) {
         this.intervalTicks = var1;
         this.nextRunTick = var3;
         this.action = var5;
      }
   }
}
