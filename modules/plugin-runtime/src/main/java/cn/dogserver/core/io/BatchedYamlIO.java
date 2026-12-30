package cn.dogserver.core.io;

import cn.dogserver.core.CoreKernel;
import cn.dogserver.core.DogServerCore;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor.AbortPolicy;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.DumperOptions.FlowStyle;

public final class BatchedYamlIO {
   private static final Map<JavaPlugin, BatchedYamlIO.Service> SERVICES = new IdentityHashMap<>();

   private BatchedYamlIO() {
   }

   public static CompletableFuture<Void> save(JavaPlugin var0, File var1, YamlConfiguration var2) {
      return saveGuarded(var0, var1, var2, null);
   }

   public static CompletableFuture<Void> saveGuarded(JavaPlugin var0, File var1, YamlConfiguration var2, Consumer<String> var3) {
      main();
      BatchedYamlIO.Service var4 = SERVICES.computeIfAbsent(var0, BatchedYamlIO.Service::new);
      return var4.files
         .computeIfAbsent(var1.toPath().toAbsolutePath().normalize(), var1x -> new BatchedYamlIO.State(var4, var1x))
         .request(() -> detach(var2, 0), var0.isEnabled(), var3);
   }

   /** Caller owns an immutable snapshot, including all nested item stacks. Only freeze runs on the pump. */
   public static CompletableFuture<Void> saveSnapshot(JavaPlugin plugin, File file, Map<String, ?> snapshot) {
      main();
      Service service = SERVICES.computeIfAbsent(plugin, Service::new);
      return service.files.computeIfAbsent(file.toPath().toAbsolutePath().normalize(), path -> new State(service, path))
         .request(() -> snapshot, plugin.isEnabled(), null);
   }

   public static void saveNow(JavaPlugin var0, File var1, YamlConfiguration var2) throws IOException {
      main();
      BatchedYamlIO.Service var3 = SERVICES.computeIfAbsent(var0, BatchedYamlIO.Service::new);
      BatchedYamlIO.State var4 = var3.files.computeIfAbsent(var1.toPath().toAbsolutePath().normalize(), var1x -> new BatchedYamlIO.State(var3, var1x));
      CompletableFuture var5 = var4.request(() -> detach(var2, 0), false, null);
      var4.finishOnMain();
      await(var5);
   }

   public static void saveUnchecked(JavaPlugin var0, File var1, YamlConfiguration var2) {
      try {
         saveNow(var0, var1, var2);
      } catch (IOException var4) {
         throw new IllegalStateException("保存数据失败，原文件保留: " + var1.getName(), var4);
      }
   }

   public static void close(JavaPlugin var0) {
      main();
      BatchedYamlIO.Service var1 = SERVICES.remove(var0);
      if (var1 != null) {
         for (BatchedYamlIO.State var3 : var1.files.values()) {
            var3.finishOnMain();
         }

         var1.worker.shutdown();

         try {
            if (!var1.worker.awaitTermination(60L, TimeUnit.SECONDS)) {
               var0.getLogger().severe("Core数据写入未在60秒内结束；请保留进程和原始数据检查磁盘。");
            }
         } catch (InterruptedException var4) {
            Thread.currentThread().interrupt();
         }
      }
   }

   private static void await(CompletableFuture<Void> var0) throws IOException {
      try {
         var0.get(60L, TimeUnit.SECONDS);
      } catch (Exception var2) {
         throw new IOException("YAML snapshot was not committed", var2);
      }
   }

   private static void atomic(Path var0, String var1) throws IOException {
      Files.createDirectories(var0.getParent());
      Path var2 = Files.createTempFile(var0.getParent(), ".core-yaml-", ".tmp");

      try {
         Files.writeString(var2, var1, StandardCharsets.UTF_8);

         try {
            Files.move(var2, var0, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         } catch (AtomicMoveNotSupportedException var7) {
            Files.move(var2, var0, StandardCopyOption.REPLACE_EXISTING);
         }
      } finally {
         Files.deleteIfExists(var2);
      }
   }

   private static Object detach(Object var0, int var1) {
      if (var1 > 128) {
         throw new IllegalArgumentException("YAML nesting exceeds 128");
      } else if (var0 instanceof ConfigurationSection var10) {
         return detach(var10.getValues(false), var1 + 1);
      } else if (var0 instanceof ItemStack var9) {
         return var9.clone();
      } else if (var0 instanceof Map var8) {
         LinkedHashMap var11 = new LinkedHashMap();
         boolean var12 = true;

         for (Entry var14 : (java.lang.Iterable<Entry>) var8.entrySet()) {
            Object var15 = detach(var14.getValue(), var1 + 1);
            var11.put(String.valueOf(var14.getKey()), var15);
            var12 &= plain(var15);
         }

         if (var12) {
            var11.replaceAll((var0x, var1x) -> unwrap(var1x));
            return new BatchedYamlIO.Plain(var11);
         } else {
            return var11;
         }
      } else if (!(var0 instanceof Collection var2)) {
         return var0;
      } else {
         ArrayList var3 = new ArrayList(var2.size());
         boolean var4 = true;

         for (Object var6 : var2) {
            Object var7 = detach(var6, var1 + 1);
            var3.add(var7);
            var4 &= plain(var7);
         }

         if (var4) {
            var3.replaceAll(BatchedYamlIO::unwrap);
            return new BatchedYamlIO.Plain(var3);
         } else {
            return var3;
         }
      }
   }

   private static void freeze(BatchedYamlIO.Capture var0, Object var1, Consumer<Object> var2, int var3) {
      if (var3 > 128) {
         throw new IllegalArgumentException("YAML nesting exceeds 128");
      }

      if (var1 instanceof BatchedYamlIO.Plain var4) {
         var2.accept(var4.value);
      } else if (var1 instanceof ConfigurationSerializable var5) {
         LinkedHashMap var8 = new LinkedHashMap();
         var8.put("==", ConfigurationSerialization.getAlias((Class<? extends ConfigurationSerializable>)var5.getClass()));
         var8.putAll(var5.serialize());
         var0.steps.addLast(() -> freeze(var0, var8, var2, var3 + 1));
      } else if (var1 instanceof Map var6) {
         LinkedHashMap var13 = new LinkedHashMap();
         var2.accept(var13);

         for (Entry var10 : (java.lang.Iterable<Entry>) var6.entrySet()) {
            String var11 = String.valueOf(var10.getKey());
            Object var12 = var10.getValue();
            var13.put(var11, null);
            var0.steps.addLast(() -> freeze(var0, var12, var2xx -> var13.put(var11, var2xx), var3 + 1));
         }
      } else if (var1 instanceof List var7) {
         ArrayList var14 = new ArrayList(Collections.nCopies(var7.size(), null));
         var2.accept(var14);

         for (int var15 = 0; var15 < var7.size(); var15++) {
            int var16 = var15;
            Object var17 = var7.get(var15);
            var0.steps.addLast(() -> freeze(var0, var17, var2xx -> var14.set(var16, var2xx), var3 + 1));
         }
      } else {
         if (var1 != null && !(var1 instanceof String) && !(var1 instanceof Number) && !(var1 instanceof Boolean)) {
            throw new IllegalArgumentException("Unsupported YAML data: " + var1.getClass().getName());
         }

         var2.accept(var1);
      }
   }

   private static boolean plain(Object var0) {
      return var0 == null || var0 instanceof BatchedYamlIO.Plain || var0 instanceof String || var0 instanceof Number || var0 instanceof Boolean;
   }

   private static Object unwrap(Object var0) {
      return var0 instanceof BatchedYamlIO.Plain var1 ? var1.value : var0;
   }

   private static void main() {
      if (!Bukkit.isPrimaryThread()) {
         throw new IllegalStateException("YAML capture must run on main thread");
      }
   }

   private static final class Capture {
      final CompletableFuture<Void> future;
      final Consumer<String> commit;
      final Deque<Runnable> steps = new ArrayDeque<>();
      Map<String, Object> result;

      Capture(Object var1, CompletableFuture<Void> var2, Consumer<String> var3) {
         this.future = var2;
         this.commit = var3;
         this.steps.add(() -> BatchedYamlIO.freeze(this, var1, var1xx -> this.result = (Map<String, Object>)var1xx, 0));
      }
   }

   private record Fragment(Map<String, Object> source, String text) {
   }

   private record Plain(Object value) {
   }

   private static final class Service {
      final JavaPlugin plugin;
      final Map<Path, BatchedYamlIO.State> files = new LinkedHashMap<>();
      final ThreadPoolExecutor worker;

      Service(JavaPlugin var1) {
         this.plugin = var1;
         this.worker = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), var0 -> {
            Thread var1x = new Thread(var0, "DogCore-YamlWriter");
            var1x.setDaemon(true);
            return var1x;
         }, new AbortPolicy());
      }
   }

   private static final class State {
      final BatchedYamlIO.Service service;
      final Path target;
      Supplier<Object> requested;
      CompletableFuture<Void> requestedFuture;
      Consumer<String> requestedCommit;
      BatchedYamlIO.Capture capture;
      CoreKernel.Cancellation pump;
      final Object workLock = new Object();
      BatchedYamlIO.Capture queued;
      final List<CompletableFuture<Void>> queuedFutures = new ArrayList<>();
      boolean writing;
      final Map<List<String>, BatchedYamlIO.Fragment> fragments = new HashMap<>();

      State(BatchedYamlIO.Service var1, Path var2) {
         this.service = var1;
         this.target = var2;
      }

      CompletableFuture<Void> request(Supplier<Object> var1, boolean var2, Consumer<String> var3) {
         this.requested = var1;
         this.requestedCommit = var3;
         if (this.requestedFuture == null) {
            this.requestedFuture = new CompletableFuture<>();
         }

         if (var2 && this.pump == null) {
            if (this.service.plugin instanceof DogServerCore core) {
               this.pump = core.kernel().exact("batched-yaml", this.target.toString(), 1, 1, this::tick);
            } else {
               this.pump = Bukkit.getScheduler().runTaskTimer(this.service.plugin, this::tick, 1L, 1L)::cancel;
            }
         }

         return this.requestedFuture;
      }

      void begin() {
         Supplier<Object> var1 = this.requested;
         CompletableFuture var2 = this.requestedFuture;
         Consumer var3 = this.requestedCommit;
         this.requested = null;
         this.requestedFuture = null;
         this.requestedCommit = null;

         try {
            this.capture = new BatchedYamlIO.Capture(var1.get(), var2, var3);
         } catch (RuntimeException var5) {
            var2.completeExceptionally(var5);
            this.report(var5);
         }
      }

      void tick() {
         long var1 = System.nanoTime();
         if (this.capture == null && this.requested != null) {
            this.begin();
         }

         if (this.capture != null) {
            try {
               int var3 = 0;

               while (!this.capture.steps.isEmpty() && var3++ < 4096 && System.nanoTime() - var1 < 1000000L) {
                  this.capture.steps.removeFirst().run();
               }

               if (this.capture.steps.isEmpty()) {
                  this.submit();
               }
            } catch (RuntimeException var4) {
               this.capture.future.completeExceptionally(var4);
               this.capture = null;
               this.report(var4);
            }
         }

         if (this.capture == null && this.requested == null && this.pump != null) {
            this.pump.cancel();
            this.pump = null;
         }
      }

      void finishOnMain() {
         if (this.pump != null) {
            this.pump.cancel();
            this.pump = null;
         }

         while (this.capture != null || this.requested != null) {
            if (this.capture == null) {
               this.begin();
            }

            if (this.capture != null) {
               try {
                  while (!this.capture.steps.isEmpty()) {
                     this.capture.steps.removeFirst().run();
                  }

                  this.submit();
               } catch (RuntimeException var2) {
                  this.capture.future.completeExceptionally(var2);
                  this.capture = null;
                  this.report(var2);
               }
            }
         }
      }

      void submit() {
         BatchedYamlIO.Capture var1 = this.capture;
         this.capture = null;
         synchronized (this.workLock) {
            if (this.queuedFutures.size() >= 256) {
               var1.future.completeExceptionally(new RejectedExecutionException("YAML save acknowledgements exceeded limit"));
               return;
            }

            this.queued = var1;
            this.queuedFutures.add(var1.future);
            if (this.writing) {
               return;
            }

            this.writing = true;
         }

         try {
            this.service.worker.execute(this::drain);
         } catch (RejectedExecutionException var7) {
            RejectedExecutionException var9 = var7;
            ArrayList var3;
            synchronized (this.workLock) {
               var3 = new ArrayList<>(this.queuedFutures);
               this.queuedFutures.clear();
               this.queued = null;
               this.writing = false;
            }

            for (CompletableFuture var5 : (java.lang.Iterable<CompletableFuture>) var3) {
               var5.completeExceptionally(var9);
            }

            this.report(var9);
         }
      }

      void drain() {
         while (true) {
            BatchedYamlIO.Capture var1;
            ArrayList var2;
            synchronized (this.workLock) {
               var1 = this.queued;
               this.queued = null;
               if (var1 == null) {
                  this.writing = false;
                  return;
               }

               var2 = new ArrayList<>(this.queuedFutures);
               this.queuedFutures.clear();
            }

            try {
               HashSet var10 = new HashSet();
               String var11 = this.render(var1.result, List.of(), var10);
               this.fragments.keySet().retainAll(var10);
               if (var1.commit == null) {
                  BatchedYamlIO.atomic(this.target, var11);
               } else {
                  var1.commit.accept(var11);
               }

               for (CompletableFuture var6 : (java.lang.Iterable<CompletableFuture>) var2) {
                  var6.complete(null);
               }
            } catch (Exception var7) {
               Exception var9 = var7;

               for (CompletableFuture var5 : (java.lang.Iterable<CompletableFuture>) var2) {
                  var5.completeExceptionally(var9);
               }

               this.report(var9);
            }
         }
      }

      String render(Map<String, Object> var1, List<String> var2, Set<List<String>> var3) {
         boolean var4 = !var1.isEmpty() && !var1.containsKey("==") && var1.values().stream().allMatch(var0 -> var0 instanceof Map);
         if (var4) {
            StringBuilder var11 = new StringBuilder();

            for (Entry var13 : var1.entrySet()) {
               ArrayList var8 = new ArrayList(var2);
               var8.add((String)var13.getKey());
               Map var9 = (Map)var13.getValue();
               String var10 = "'" + ((String)var13.getKey()).replace("'", "''") + "'";
               if (var9.isEmpty()) {
                  var11.append(var10).append(": {}\n");
               } else {
                  var11.append(var10).append(":\n").append(this.render(var9, List.copyOf(var8), var3).indent(2));
               }
            }

            return var11.toString();
         } else {
            var3.add(var2);
            BatchedYamlIO.Fragment var5 = this.fragments.get(var2);
            if (var5 != null && var5.source.equals(var1)) {
               return var5.text;
            }

            DumperOptions var6 = new DumperOptions();
            var6.setDefaultFlowStyle(FlowStyle.BLOCK);
            var6.setAllowUnicode(true);
            var6.setWidth(4096);
            var6.setSplitLines(false);
            String var7 = new Yaml(var6).dump(var1);
            this.fragments.put(var2, new BatchedYamlIO.Fragment(var1, var7));
            return var7;
         }
      }

      void report(Throwable var1) {
         this.service.plugin.getLogger().severe("保存 " + this.target.getFileName() + " 失败，原文件保留：" + var1);
      }
   }
}
