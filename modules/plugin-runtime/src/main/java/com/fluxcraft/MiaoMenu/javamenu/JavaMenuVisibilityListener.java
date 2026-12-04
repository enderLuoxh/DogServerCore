package com.fluxcraft.MiaoMenu.javamenu;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import java.util.Map.Entry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;

public final class JavaMenuVisibilityListener implements Listener {
   private final MiaoMenu plugin;

   public JavaMenuVisibilityListener(MiaoMenu var1) {
      this.plugin = var1;
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onInventoryOpen(InventoryOpenEvent var1) {
      if (var1.getPlayer() instanceof Player) {
         Inventory var2 = var1.getInventory();
         if (var2.getHolder(false) instanceof JavaMenu.MenuHolder var3) {
            String var11 = this.findMenuName(var3.getMenu());
            if (var11 != null) {
               YamlConfiguration var5 = this.plugin.menuPage("java", var11);
               if (var5 != null) {
                  ConfigurationSection var6 = var5.getConfigurationSection("items");
                  if (var6 != null) {
                     for (String var8 : var6.getKeys(false)) {
                        ConfigurationSection var9 = var6.getConfigurationSection(var8);
                        if (var9 != null && (!var9.getBoolean("enabled", true) || var9.getBoolean("hidden", false))) {
                           int var10 = var9.getInt("slot", -1);
                           if (var10 >= 0 && var10 < var2.getSize()) {
                              var2.setItem(var10, null);
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private String findMenuName(JavaMenu var1) {
      if (var1 != null && this.plugin.getJavaMenuManager() != null) {
         for (Entry var3 : this.plugin.getJavaMenuManager().getMenus().entrySet()) {
            if (var3.getValue() == var1) {
               return (String)var3.getKey();
            }
         }

         return null;
      } else {
         return null;
      }
   }
}
