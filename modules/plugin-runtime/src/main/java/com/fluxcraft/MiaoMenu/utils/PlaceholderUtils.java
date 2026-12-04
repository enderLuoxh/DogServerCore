package com.fluxcraft.MiaoMenu.utils;

import java.util.logging.Level;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public final class PlaceholderUtils {
   private PlaceholderUtils() {
      throw new UnsupportedOperationException("Utility class");
   }

   public static String parse(Player var0, String var1, Plugin var2) {
      if (var1 == null) {
         return "";
      }

      if (var0 != null) {
         var1 = var1.replace("%player_name%", var0.getName());
         var1 = var1.replace("%player%", var0.getName());
      }

      var1 = var1.replace('&', '§');
      if (var0 != null && var2 != null && Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
         try {
            var1 = PlaceholderAPI.setPlaceholders(var0, var1);
         } catch (Exception var4) {
            if (var2.getLogger().isLoggable(Level.FINE)) {
               var2.getLogger().fine("PlaceholderAPI parse error: " + var4.getMessage());
            }
         }
      }

      return var1;
   }
}
