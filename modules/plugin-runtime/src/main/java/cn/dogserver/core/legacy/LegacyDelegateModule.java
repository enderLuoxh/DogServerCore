package cn.dogserver.core.legacy;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.event.HandlerList;

public final class LegacyDelegateModule extends AbstractModule {
   private final String id;
   private final Supplier<? extends LegacyPluginAdapter> factory;
   private final List<String> requiredPlugins;
   private LegacyPluginAdapter delegate;
   private LegacyPluginAdapter pendingFlush;

   public LegacyDelegateModule(DogServerCore var1, String var2, Supplier<? extends LegacyPluginAdapter> var3) {
      this(var1, var2, var3, new String[0]);
   }

   public LegacyDelegateModule(DogServerCore var1, String var2, Supplier<? extends LegacyPluginAdapter> var3, String... var4) {
      super(var1);
      this.id = var2;
      this.factory = var3;
      this.requiredPlugins = List.copyOf(Arrays.asList(var4));
   }

   @Override
   public String id() {
      return this.id;
   }

   @Override
   public void enable() {
      for (String var2 : this.requiredPlugins) {
         if (!this.plugin.getServer().getPluginManager().isPluginEnabled(var2)) {
            throw new IllegalStateException("缺少或未启用依赖插件 " + var2);
         }
      }

      // A failed save must never be followed by loading the older file.
      finishPendingFlush();
      this.delegate = this.factory.get();
      this.delegate.setModuleEnabled(true);

      try {
         this.delegate.onEnable();
      } catch (Throwable var9) {
         Throwable var10 = var9;

         try {
            this.delegate.onDisable();
         } catch (Throwable var7) {
            var10.addSuppressed(var7);
         } finally {
            this.cleanup();
         }

         throw var9;
      }
   }

   @Override
   public void disable() {
      if (this.delegate != null) {
         try {
            this.delegate.onDisable();
         } finally {
            this.cleanup();
         }
      }
   }

   public <T> T activeDelegate(Class<T> type) {
      return isEnabled() && type.isInstance(delegate) && delegate.isEnabled() ? type.cast(delegate) : null;
   }

   public boolean execute(CommandSender var1, Command var2, String var3, String[] var4) {
      return this.delegate != null && this.delegate.onCommand(var1, var2, var3, var4);
   }

   public List<String> complete(CommandSender var1, Command var2, String var3, String[] var4) {
      return this.delegate == null ? List.of() : this.delegate.onTabComplete(var1, var2, var3, var4);
   }

   private void cleanup() {
      if (this.delegate != null) {
         this.plugin.getServer().getScheduler().cancelTasks(this.delegate);
         HandlerList.unregisterAll(this.delegate);
         this.delegate.setModuleEnabled(false);
         this.pendingFlush = this.delegate;
         this.delegate = null;
         finishPendingFlush();
      }
   }

   private void finishPendingFlush() {
      if (pendingFlush != null) {
         pendingFlush.flushBeforeReplacement();
         pendingFlush = null;
      }
   }
}
