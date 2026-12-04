package cn.dogserver.core;

import java.lang.reflect.Method;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

public final class WarzoneContextBridge {
   private final DogServerCore plugin;
   private volatile Class<?> serviceType;
   private volatile Class<?> providerType;
   private volatile Method isWarzoneWorldMethod;
   private volatile Method activeModeMethod;
   private volatile Method openMainMenuMethod;

   public WarzoneContextBridge(DogServerCore var1) {
      this.plugin = var1;
   }

   public boolean isWarzoneWorld(World var1) {
      if (var1 == null) {
         return false;
      }

      Object var2 = this.service();
      if (var2 == null) {
         return false;
      }

      try {
         Method var3 = this.method(var2, WarzoneContextBridge.MethodKind.WORLD);
         return Boolean.TRUE.equals(var3.invoke(var2, var1));
      } catch (ReflectiveOperationException var4) {
         this.plugin.getLogger().warning("查询战域世界失败：" + var4.getMessage());
         return false;
      }
   }

   public boolean isActive(Player var1) {
      Object var2 = this.service();
      if (var2 == null) {
         return false;
      }

      try {
         Method var3 = this.method(var2, WarzoneContextBridge.MethodKind.ACTIVE);
         return var3.invoke(var2, var1) instanceof Optional var5 && var5.isPresent();
      } catch (ReflectiveOperationException var6) {
         return false;
      }
   }

   public boolean hasActiveSession(Player var1) {
      return this.isActive(var1);
   }

   public boolean isActiveMode(Player var1, String var2) {
      Object var3 = this.service();
      if (var3 == null) {
         return false;
      }

      try {
         if (this.method(var3, WarzoneContextBridge.MethodKind.ACTIVE).invoke(var3, var1) instanceof Optional var5 && !var5.isEmpty()) {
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
      Object var2 = this.service();
      if (var2 == null) {
         return false;
      }

      try {
         this.method(var2, WarzoneContextBridge.MethodKind.MENU).invoke(var2, var1);
         return true;
      } catch (ReflectiveOperationException var4) {
         this.plugin.getLogger().warning("打开战域总菜单失败：" + var4.getMessage());
         return false;
      }
   }

   private Object service() {
      if (!Bukkit.getPluginManager().isPluginEnabled("DogWarzone")) {
         return null;
      }

      try {
         Class var1 = this.serviceType;
         if (var1 == null) {
            var1 = Class.forName(
               "cn.dogserver.warzone.api.WarzonePlatform", true, Bukkit.getPluginManager().getPlugin("DogWarzone").getClass().getClassLoader()
            );
            this.serviceType = var1;
         }

         RegisteredServiceProvider var2 = Bukkit.getServicesManager().getRegistration(var1);
         return var2 == null ? null : var2.getProvider();
      } catch (Throwable var3) {
         return null;
      }
   }

   private Method method(Object var1, WarzoneContextBridge.MethodKind var2) throws NoSuchMethodException {
      Class var3 = var1.getClass();
      if (this.providerType != var3) {
         synchronized (this) {
            if (this.providerType != var3) {
               this.providerType = var3;
               this.isWarzoneWorldMethod = var3.getMethod("isWarzoneWorld", World.class);
               this.activeModeMethod = var3.getMethod("activeMode", Player.class);
               this.openMainMenuMethod = var3.getMethod("openMainMenu", Player.class);
            }
         }
      }
      return switch (var2) {
         case WORLD -> this.isWarzoneWorldMethod;
         case ACTIVE -> this.activeModeMethod;
         case MENU -> this.openMainMenuMethod;
      };
   }

   private enum MethodKind {
      WORLD,
      ACTIVE,
      MENU;
   }
}
