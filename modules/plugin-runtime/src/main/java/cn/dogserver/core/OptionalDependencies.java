package cn.dogserver.core;

import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;

public final class OptionalDependencies {
   private OptionalDependencies() {
   }

   private static List<String> required(String var0) {
      if ("daily-tasks".equals(var0)) {
         return List.of("Vault");
      }

      return switch (var0) {
         case "bedrock-auth" -> List.of("AuthMe", "floodgate");
         case "bedrock-advancements", "staff-menu", "warp-menu", "skin-sync", "ExperienceMenus" -> List.of("Geyser-Spigot");
         case "creature-transport", "stock-market", "paid-flight", "activities", "red-packet" -> List.of("Vault");
         case "titles" -> List.of("LuckPerms");
         case "shop-buyback-pricing", "ShulkerBuyback" -> List.of("EconomyShop");
         case "bedrock-shop-form", "CageShop" -> List.of("EconomyShop", "Geyser-Spigot");
         case "bedrock-guild-form" -> List.of("GuildPlugin", "Geyser-Spigot");
         case "PersonalHomes" -> List.of("Essentials");
         case "matrix-compatibility" -> List.of("Matrix");
         case "survival-features" -> List.of("Vault", "Residence");
         case "player-shop-bridge" -> List.of("QuickShop-Hikari", "Residence");
         default -> List.of();
      };
   }

   public static void check(String var0) {
      for (String var2 : required(var0)) {
         if (!Bukkit.getPluginManager().isPluginEnabled(var2)) {
            throw new IllegalStateException("依赖插件未启用: " + var2);
         }
      }
   }

   public static void watch(final DogServerCore var0, final ModuleRegistry var1) {
      Bukkit.getPluginManager().registerEvents(new Listener() {
         @EventHandler
         public void dependencyDisabled(PluginDisableEvent var1x) {
            if (var1x.getPlugin() != var0 && var0.isEnabled()) {
               String var2 = var1x.getPlugin().getName();

               for (AbstractModule var4 : List.copyOf(var1.modules().values())) {
                  if (var4.isEnabled() && OptionalDependencies.required(var4.id()).contains(var2)) {
                     String var5 = "依赖插件已停用 " + var2 + "。恢复依赖后执行 /dogcore reload " + var4.id() + "。";
                     var1.pauseOptionalModule(var4, var5);
                     var0.getLogger().warning("[依赖隔离] " + var4.id() + " 已暂停：依赖插件已停用 " + var2);
                  }
               }
            }
         }
      }, var0);
   }
}
