package cn.dogserver.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

public final class ModuleRegistry {
   private final DogServerCore plugin;
   private final Set<String> ids = new LinkedHashSet<>();
   private final Map<String, AbstractModule> modules = new LinkedHashMap<>();
   private final Map<String, Supplier<? extends AbstractModule>> pending = new LinkedHashMap<>();
   private final Map<String, String> stopFailures = new LinkedHashMap<>();
   private final Map<String, String> failures = new LinkedHashMap<>();

   ModuleRegistry(DogServerCore var1) {
      this.plugin = var1;
   }

   public void register(AbstractModule module) {
      addId(module.id());
      this.modules.put(module.id(), module);
   }

   public void registerOptional(String id, Supplier<? extends AbstractModule> factory, String... providers) {
      addId(id);
      this.pending.put(id, () -> {
         for (String provider : providers) {
            if (!this.plugin.getServer().getPluginManager().isPluginEnabled(provider)) {
               throw new IllegalStateException("依赖插件未启用: " + provider);
            }
         }
         return factory.get();
      });
   }

   public void registerOptionalCumulus(String id, Supplier<? extends AbstractModule> factory, String... providers) {
      this.registerOptional(id, () -> {
         requireCumulus(this.plugin.getClass().getClassLoader());
         return factory.get();
      }, providers);
   }

   public static boolean hasCumulus(ClassLoader loader) {
      try {
         requireCumulus(loader);
         return true;
      } catch (MissingCumulus failure) {
         return false;
      }
   }

   private static final class MissingCumulus extends IllegalStateException {
      MissingCumulus(String type, Throwable failure) {
         super("Core 无法加载 Cumulus 表单 API: " + type, failure);
      }
   }

   static void requireCumulus(ClassLoader loader) {
      // Probe modern form classes through the Core loader, without initializing them or the module.
      for (String type : new String[]{
         "org.geysermc.cumulus.form.Form",
         "org.geysermc.cumulus.form.SimpleForm", "org.geysermc.cumulus.form.SimpleForm$Builder",
         "org.geysermc.cumulus.form.CustomForm", "org.geysermc.cumulus.form.CustomForm$Builder",
         "org.geysermc.cumulus.response.SimpleFormResponse", "org.geysermc.cumulus.response.CustomFormResponse",
         "org.geysermc.cumulus.form.ModalForm", "org.geysermc.cumulus.form.ModalForm$Builder",
         "org.geysermc.cumulus.response.ModalFormResponse", "org.geysermc.cumulus.util.FormImage$Type"
      }) {
         try {
            Class.forName(type, false, loader);
         } catch (ClassNotFoundException | LinkageError failure) {
            throw new MissingCumulus(type, failure);
         }
      }
   }

   private void addId(String id) {
      if (!this.ids.add(id)) throw new IllegalArgumentException("重复的模块编号: " + id);
   }

   private AbstractModule resolve(String id) {
      AbstractModule module = this.modules.get(id);
      if (module != null) return module;

      try {
         // 先检查依赖再解析模块类，以免 JVM 记住缺类的链接失败。
         OptionalDependencies.check(id);
         module = this.pending.get(id).get();
         if (!id.equals(module.id())) throw new IllegalArgumentException("模块编号不一致: " + id);
         this.modules.put(id, module);
         this.pending.remove(id);
         return module;
      } catch (RuntimeException | LinkageError failure) {
         this.failures.put(id, failure.getClass().getSimpleName() + ": " + failure.getMessage());
         this.plugin.getLogger().warning("[依赖隔离] " + id + " 未初始化，可在恢复依赖后重载: " + failure);
         return null;
      }
   }

   public void enableConfigured() {
      this.failures.clear();
      this.failures.putAll(this.stopFailures);
      this.stopFailures.clear();

      for (String id : this.ids) {
         if (this.failures.containsKey(id)) continue;
         if (!this.plugin.getConfig().getBoolean("modules." + id, true)) {
            this.plugin.getLogger().info("模块已关闭: " + id);
         } else {
            AbstractModule module = this.resolve(id);
            if (module != null) this.enable(module);
         }
      }
   }

   public boolean reload(String id) {
      if (!this.ids.contains(id)) return false;

      AbstractModule current = this.modules.get(id);
      if (current != null) this.disable(current);
      this.failures.remove(id);
      String failure = this.stopFailures.remove(id);
      if (failure != null) {
         this.failures.put(id, failure);
         return true;
      }
      if (!this.plugin.getConfig().getBoolean("modules." + id, true)) {
         this.plugin.getLogger().info("模块保持关闭: " + id);
      } else {
         AbstractModule module = this.resolve(id);
         if (module != null) this.enable(module);
      }
      return true;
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
      ArrayList<String> ordered = new ArrayList<>(this.ids);
      Collections.reverse(ordered);
      for (String id : ordered) {
         AbstractModule module = this.modules.get(id);
         if (module != null) this.disable(module);
      }
   }

   private void disable(AbstractModule var1) {
      if (var1.isEnabled()) {
         try {
            var1.disable();
         } catch (Throwable var6) {
            this.stopFailures.put(var1.id(), "关闭失败，本轮不重新加载: " + var6.getMessage());
            this.plugin.getLogger().warning("模块 " + var1.id() + " 关闭时出错: " + var6.getMessage());
         } finally {
            var1.markEnabled(false);
            var1.cleanupListeners();
         }
      }
   }

   public Set<String> ids() {
      return Collections.unmodifiableSet(this.ids);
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
