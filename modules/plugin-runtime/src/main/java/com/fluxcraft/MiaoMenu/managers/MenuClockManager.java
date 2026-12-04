package com.fluxcraft.MiaoMenu.managers;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.utils.Lang;
import java.util.HashMap;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

public class MenuClockManager {
   private final MiaoMenu plugin;
   private final NamespacedKey clockKey;

   public MenuClockManager(MiaoMenu var1, NamespacedKey var2) {
      this.plugin = var1;
      this.clockKey = var2;
   }

   public ItemStack createClock() {
      ItemStack var1 = new ItemStack(Material.CLOCK);
      ItemMeta var2 = var1.getItemMeta();
      if (var2 != null) {
         String var3 = Lang.get("menu.clock.name");
         Component var4 = Component.text(var3).decoration(TextDecoration.ITALIC, false);
         var2.displayName(var4);
         var2.addEnchant(Enchantment.UNBREAKING, 1, true);
         PersistentDataContainer var5 = var2.getPersistentDataContainer();
         var5.set(this.clockKey, PersistentDataType.BYTE, (byte)1);
         var1.setItemMeta(var2);
      }

      return var1;
   }

   public boolean isMenuClock(ItemStack var1) {
      if (var1 != null && var1.getType() == Material.CLOCK) {
         ItemMeta var2 = var1.getItemMeta();
         return var2 != null && var2.getPersistentDataContainer().has(this.clockKey, PersistentDataType.BYTE);
      } else {
         return false;
      }
   }

   public boolean playerHasClock(Player var1) {
      for (ItemStack var5 : var1.getInventory().getStorageContents()) {
         if (this.isMenuClock(var5)) {
            return true;
         }
      }

      return false;
   }

   public boolean playerHasNoClock(Player var1) {
      return !this.playerHasClock(var1);
   }

   public void giveClockToPlayer(Player var1) {
      if (this.playerHasNoClock(var1)) {
         ItemStack var2 = this.createClock();
         HashMap var3 = var1.getInventory().addItem(var2);
         if (!var3.isEmpty()) {
            Location var4 = var1.getLocation();

            for (ItemStack var6 : (java.lang.Iterable<ItemStack>) var3.values()) {
               var1.getWorld().dropItemNaturally(var4, var6);
            }
         }

         var1.sendMessage(Lang.get("menu.clock.given"));
      }
   }

   public void openMenuWithClock(Player var1) {
      String var2 = this.plugin.getConfig().getString("settings.default-menu", "test");
      this.plugin.openSmartMenu(var1, var2);
   }

   public void removeClockFromDrops(Player var1, List<ItemStack> var2) {
   }

   public void ensureClock(Player var1) {
      this.giveClockToPlayer(var1);
   }
}
