package cn.dogserver.core;

import java.lang.reflect.Method;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

public final class WarzoneContextBridge implements org.bukkit.event.Listener {
   private final DogServerCore plugin;
   private record Api(ClassLoader loader, Class<?> type) {}
   private record Binding(Object provider, Method world, Method active, Method menu) {
      static Binding resolve(Object provider) throws NoSuchMethodException {
         Class<?> type = provider.getClass();
         return new Binding(provider, type.getMethod("isWarzoneWorld", World.class),
            type.getMethod("activeMode", Player.class), type.getMethod("openMainMenu", Player.class));
      }
   }

   private Api api;
   private Binding binding;

   @org.bukkit.event.EventHandler
   public synchronized void dependencyDisabled(org.bukkit.event.server.PluginDisableEvent event) {
      if ("DogWarzone".equals(event.getPlugin().getName())) {
         api = null;
         binding = null;
      }
   }

   public WarzoneContextBridge(DogServerCore var1) {
      this.plugin = var1;
   }

   public boolean isWarzoneWorld(World var1) {
      if (var1 == null) {
         return false;
      }

      Binding var2 = this.service();
      if (var2 == null) {
         return false;
      }

      try {
         Method var3 = var2.world();
         return Boolean.TRUE.equals(var3.invoke(var2.provider(), var1));
      } catch (ReflectiveOperationException var4) {
         this.plugin.getLogger().warning("查询战域世界失败：" + var4.getMessage());
         return false;
      }
   }

   public boolean isActive(Player var1) {
      Binding var2 = this.service();
      if (var2 == null) {
         return false;
      }

      try {
         Method var3 = var2.active();
         return var3.invoke(var2.provider(), var1) instanceof Optional var5 && var5.isPresent();
      } catch (ReflectiveOperationException var6) {
         return false;
      }
   }

   public boolean hasActiveSession(Player var1) {
      return this.isActive(var1);
   }

   public boolean isActiveMode(Player var1, String var2) {
      Binding var3 = this.service();
      if (var3 == null) {
         return false;
      }

      try {
         if (var3.active().invoke(var3.provider(), var1) instanceof Optional var5 && !var5.isEmpty()) {
            Object var6 = var5.get();
            return var2.equals(var6.getClass().getMethod("id").invoke(var6));
         } else {
            return false;
         }
      } catch (ReflectiveOperationException var7) {
         return this.isActive(var1);
      }
   }

   public boolean openMain(Player var1) {
      Binding var2 = this.service();
      if (var2 == null) {
         return false;
      }

      try {
         var2.menu().invoke(var2.provider(), var1);
         return true;
      } catch (ReflectiveOperationException var4) {
         this.plugin.getLogger().warning("打开战域总菜单失败：" + var4.getMessage());
         return false;
      }
   }

   @org.bukkit.event.EventHandler
   public synchronized void serviceRemoved(org.bukkit.event.server.ServiceUnregisterEvent event) {
      if (api != null && event.getProvider().getService() == api.type()) {
         api = null;
         binding = null;
      }
   }

   private synchronized Binding service() {
      var dependency = Bukkit.getPluginManager().getPlugin("DogWarzone");
      if (dependency == null || !dependency.isEnabled()) {
         api = null;
         binding = null;
         return null;
      }
      try {
         ClassLoader loader = dependency.getClass().getClassLoader();
         if (api == null || api.loader() != loader) {
            binding = null;
            api = new Api(loader, Class.forName("cn.dogserver.warzone.api.WarzonePlatform", true, loader));
         }
         RegisteredServiceProvider<?> registration = Bukkit.getServicesManager().getRegistration(api.type());
         Object provider = registration == null ? null : registration.getProvider();
         return bind(provider);
      } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
         return null;
      }
   }

   private Binding bind(Object provider) throws NoSuchMethodException {
      if (binding != null && binding.provider() == provider) return binding;
      binding = null;
      if (provider != null) binding = Binding.resolve(provider);
      return binding;
   }
}
