package cn.dogserver.core;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

public final class ModuleTaskScope implements AutoCloseable {
   private final DogServerCore owner;
   private final Set<BukkitTask> tasks = ConcurrentHashMap.newKeySet();
   private boolean closed;
   private final BukkitTask cancelledTask = new BukkitTask() {
      @Override
      public int getTaskId() {
         return -1;
      }

      @Override
      public Plugin getOwner() {
         return ModuleTaskScope.this.owner;
      }

      @Override
      public boolean isSync() {
         return true;
      }

      @Override
      public boolean isCancelled() {
         return true;
      }

      @Override
      public void cancel() {
      }
   };

   public ModuleTaskScope(DogServerCore var1) {
      this.owner = var1;
   }

   public BukkitTask next(Runnable var1) {
      return this.later(var1, 1L);
   }

   public void io(Runnable var1) {
      synchronized (this) {
         if (this.closed) {
            return;
         }
      }

      this.owner.asyncTasks().runIo("module-io", () -> {
         synchronized (this) {
            if (this.closed) {
               return;
            }
         }

         var1.run();
      });
   }

   public void laterIo(Runnable var1, long var2) {
      this.later(() -> this.io(var1), var2);
   }

   public synchronized BukkitTask track(BukkitTask var1) {
      this.tasks.removeIf(BukkitTask::isCancelled);
      if (this.closed) {
         var1.cancel();
      } else {
         this.tasks.add(var1);
      }

      return var1;
   }

   public synchronized BukkitTask later(Runnable var1, long var2) {
      if (this.closed) {
         return this.cancelledTask;
      }

      BukkitTask[] var4 = new BukkitTask[1];
      var4[0] = Bukkit.getScheduler().runTaskLater(this.owner, () -> {
         synchronized (this) {
            this.tasks.remove(var4[0]);
            if (this.closed) {
               return;
            }
         }

         var1.run();
      }, Math.max(1L, var2));
      this.tasks.add(var4[0]);
      return var4[0];
   }

   public synchronized BukkitTask repeating(Runnable var1, long var2, long var4) {
      if (this.closed) {
         return this.cancelledTask;
      }

      BukkitTask var6 = Bukkit.getScheduler().runTaskTimer(this.owner, () -> {
         synchronized (this) {
            if (this.closed) {
               return;
            }
         }

         var1.run();
      }, Math.max(1L, var2), Math.max(1L, var4));
      this.tasks.add(var6);
      return var6;
   }

   public synchronized void cancel(BukkitTask var1) {
      if (var1 != null) {
         var1.cancel();
         this.tasks.remove(var1);
      }
   }

   @Override
   public synchronized void close() {
      this.closed = true;
      this.tasks.forEach(BukkitTask::cancel);
      this.tasks.clear();
   }
}
