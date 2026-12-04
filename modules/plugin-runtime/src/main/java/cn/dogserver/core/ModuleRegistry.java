package cn.dogserver.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class ModuleRegistry {
   private final DogServerCore plugin;
   private final Map<String, AbstractModule> modules = new LinkedHashMap<>();
   private final Map<String, String> failures = new LinkedHashMap<>();

   ModuleRegistry(DogServerCore var1) {
      this.plugin = var1;
   }

   public void register(AbstractModule var1) {
      if (this.modules.putIfAbsent(var1.id(), var1) != null) {
         throw new IllegalArgumentException("重复的模块编号: " + var1.id());
      }
   }

   public void enableConfigured() {
      this.failures.clear();

      for (AbstractModule var2 : this.modules.values()) {
         if (!this.plugin.getConfig().getBoolean("modules." + var2.id(), true)) {
            this.plugin.getLogger().info("模块已关闭: " + var2.id());
         } else {
            this.enable(var2);
         }
      }
   }

   public boolean reload(String var1) {
      AbstractModule var2 = this.modules.get(var1);
      if (var2 == null) {
         return false;
      } else {
         this.disable(var2);
         this.failures.remove(var1);
         if (!this.plugin.getConfig().getBoolean("modules." + var1, true)) {
            this.plugin.getLogger().info("模块保持关闭: " + var1);
            return true;
         } else {
            this.enable(var2);
            return true;
         }
      }
   }

   private void enable(AbstractModule var1) {
      try {
         OptionalDependencies.check(var1.id());
         var1.prepareTaskScope();
         var1.enable();
         var1.markEnabled(true);
         this.plugin.getLogger().info("模块已启用: " + var1.id());
      } catch (Throwable var10) {
         Throwable var2 = var10;
         var1.markEnabled(false);

         try {
            var1.disable();
         } catch (Throwable var8) {
            if (var8 != var2) {
               var2.addSuppressed(var8);
            }
         } finally {
            var1.cleanupListeners();
         }

         this.failures.put(var1.id(), var10.getClass().getSimpleName() + ": " + var10.getMessage());
         if (var10 instanceof IllegalStateException) {
            this.plugin.getLogger().warning("模块 " + var1.id() + " 未启用，已单独隔离: " + var10.getMessage());
         } else {
            this.plugin.getLogger().severe("模块 " + var1.id() + " 启用失败，已单独隔离: " + var10.getMessage());
            var10.printStackTrace();
         }
      }
   }

   public void disableAll() {
      ArrayList var1 = new ArrayList<>(this.modules.values());
      Collections.reverse(var1);

      for (AbstractModule var3 : (java.lang.Iterable<AbstractModule>) var1) {
         this.disable(var3);
      }
   }

   private void disable(AbstractModule var1) {
      if (var1.isEnabled()) {
         try {
            var1.disable();
         } catch (Throwable var6) {
            this.plugin.getLogger().warning("模块 " + var1.id() + " 关闭时出错: " + var6.getMessage());
         } finally {
            var1.markEnabled(false);
            var1.cleanupListeners();
         }
      }
   }

   public Map<String, AbstractModule> modules() {
      return Collections.unmodifiableMap(this.modules);
   }

   public Map<String, String> failures() {
      return Collections.unmodifiableMap(this.failures);
   }

   public void pauseOptionalModule(AbstractModule var1, String var2) {
      this.disable(var1);
      this.failures.put(var1.id(), var2);
   }
}
