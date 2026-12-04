package cn.dogserver.core;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor.AbortPolicy;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.plugin.IllegalPluginAccessException;

public final class AsyncTaskPool implements AutoCloseable {
   private final DogServerCore plugin;
   private final ThreadPoolExecutor executor;
   private long lastWarning;
   private long warningCount;

   private synchronized void warn(String var1) {
      this.warningCount++;
      long var2 = System.nanoTime();
      if (this.lastWarning == 0L || var2 - this.lastWarning >= TimeUnit.MINUTES.toNanos(5L)) {
         this.plugin.getLogger().warning(var1 + " (aggregated=" + this.warningCount + ")");
         this.lastWarning = var2;
         this.warningCount = 0L;
      }
   }

   private void dispatch(Runnable var1) {
      if (this.plugin.isEnabled()) {
         try {
            Bukkit.getScheduler().runTask(this.plugin, () -> {
               if (this.plugin.isEnabled()) {
                  var1.run();
               }
            });
         } catch (IllegalPluginAccessException var3) {
         }
      }
   }

   public AsyncTaskPool(DogServerCore var1, int var2, int var3, int var4) {
      this.plugin = var1;
      AtomicInteger var5 = new AtomicInteger();
      ThreadFactory var6 = var1x -> {
         Thread var2x = new Thread(var1x, "DogServerCore-IO-" + var5.incrementAndGet());
         var2x.setDaemon(true);
         return var2x;
      };
      this.executor = new ThreadPoolExecutor(
         Math.max(1, var2), Math.max(1, Math.max(var2, var3)), 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(Math.max(16, var4)), var6, new AbortPolicy()
      );
      this.executor.allowCoreThreadTimeOut(true);
   }

   public void runIo(String var1, Runnable var2) {
      try {
         this.executor.execute(() -> {
            try {
               var2.run();
            } catch (Throwable var4x) {
               this.warn("异步任务 " + var1 + " 失败: " + var4x.getMessage());
            }
         });
      } catch (RejectedExecutionException var4) {
         this.warn("异步任务 " + var1 + " 未提交：I/O 队列正在关闭或已满。");
      }
   }

   public <T> void supplyIo(String var1, Supplier<T> var2, Consumer<T> var3, Consumer<Throwable> var4) {
      try {
         this.executor.execute(() -> {
            try {
               T var5 = var2.get();
               this.dispatch(() -> var3.accept(var5));
            } catch (Throwable var6x) {
               this.dispatch(() -> var4.accept(var6x));
               this.warn("异步任务 " + var1 + " 失败: " + var6x.getMessage());
            }
         });
      } catch (RejectedExecutionException var6) {
         this.warn("异步任务 " + var1 + " 未提交：I/O 队列正在关闭或已满。");
         this.dispatch(() -> var4.accept(var6));
      }
   }

   public int activeCount() {
      return this.executor.getActiveCount();
   }

   public int queuedCount() {
      return this.executor.getQueue().size();
   }

   @Override
   public void close() {
      this.executor.shutdown();

      try {
         if (!this.executor.awaitTermination(5L, TimeUnit.SECONDS)) {
            this.executor.shutdownNow();
         }
      } catch (InterruptedException var2) {
         Thread.currentThread().interrupt();
         this.executor.shutdownNow();
      }
   }
}
