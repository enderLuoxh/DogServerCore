package cn.dogserver.core;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

public final class ModuleTaskScope implements AutoCloseable {
   private static final AtomicLong NEXT_STANDALONE_SCOPE = new AtomicLong();
   private final DogServerCore owner;
   private final String ownerId;
   private final Set<CoreKernel.Cancellation> periodic = new HashSet<>();
   private long nextPeriodic;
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

   public ModuleTaskScope(DogServerCore owner) {
      this(owner, "standalone-scope-" + NEXT_STANDALONE_SCOPE.incrementAndGet());
   }

   ModuleTaskScope(DogServerCore owner, String ownerId) {
      this.owner = owner;
      this.ownerId = ownerId;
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

   public synchronized CoreKernel.Cancellation repeating(Runnable action, long delay, long period) {
      if (this.closed) return () -> {};
      CoreKernel.Cancellation task = this.owner.kernel().exact(
            this.ownerId, "scope-" + ++this.nextPeriodic, Math.max(1L, delay), Math.max(1L, period), action);
      this.periodic.add(task);
      return task;
   }

   public synchronized void cancel(CoreKernel.Cancellation task) {
      if (task != null) {
         task.cancel();
         this.periodic.remove(task);
      }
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
      this.periodic.forEach(CoreKernel.Cancellation::cancel);
      this.periodic.clear();
      this.tasks.forEach(BukkitTask::cancel);
      this.tasks.clear();
   }
}
