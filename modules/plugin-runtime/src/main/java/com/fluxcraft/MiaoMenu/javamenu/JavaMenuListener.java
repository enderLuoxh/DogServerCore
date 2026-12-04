package com.fluxcraft.MiaoMenu.javamenu;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.menu.action.ActionRegistry;
import com.fluxcraft.MiaoMenu.utils.PlaceholderUtils;
import java.util.List;
import cn.dogserver.menu.model.ChoiceSet;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

public class JavaMenuListener implements Listener {
   private final MiaoMenu plugin;
   private final ActionRegistry actionRegistry;

   public JavaMenuListener(MiaoMenu var1, ActionRegistry var2) {
      this.plugin = var1;
      this.actionRegistry = var2;
   }

   @EventHandler
   public void onClick(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2) {
         Inventory var8 = var1.getView().getTopInventory();
         if (var8.getHolder(false) instanceof JavaMenu.MenuHolder var4) {
            var1.setCancelled(true);
            int var9 = var1.getRawSlot();
            if (var9 >= 0 && var9 < var8.getSize() && var8.getItem(var9) != null) {
               JavaMenu$MenuItem var6 = var4.getMenu().getItem(var9);
               if (var6 != null) {
                  List var7 = ChoiceSet.actions(var1.isRightClick(), var1.isLeftClick(), var6.getLeftClickCommands(), var6.getRightClickCommands());
                  if (!var7.isEmpty()) {
                     this.plugin.runLater(() -> {
                        if (var2.isOnline()) {
                           this.executeActions(var2, var7);
                        }
                     }, 1L);
                  }
               }
            }
         }
      }
   }

   @EventHandler
   public void onDrag(InventoryDragEvent var1) {
      if (var1.getInventory().getHolder() instanceof JavaMenu.MenuHolder) {
         var1.setCancelled(true);
      }
   }

   private void executeActions(Player var1, List<String> var2) {
      for (String var4 : var2) {
         if (var4 != null && !var4.trim().isEmpty()) {
            String var5 = PlaceholderUtils.parse(var1, var4, this.plugin.owner());
            this.actionRegistry.dispatch(var1, var5);
         }
      }
   }
}
