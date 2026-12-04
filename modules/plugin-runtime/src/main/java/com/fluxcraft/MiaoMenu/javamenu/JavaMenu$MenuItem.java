package com.fluxcraft.MiaoMenu.javamenu;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.integration.CraftEngineIntegration;
import com.fluxcraft.MiaoMenu.utils.PlaceholderUtils;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

public class JavaMenu$MenuItem {
   private final int slot;
   private final String material;
   private final String name;
   private final List<String> lore;
   private final List<String> leftClickCommands;
   private final List<String> rightClickCommands;

   public JavaMenu$MenuItem(int var1, String var2, String var3, List<String> var4, List<String> var5, List<String> var6) {
      this.slot = var1;
      this.material = var2;
      this.name = var3;
      this.lore = var4 == null ? List.of() : var4;
      this.leftClickCommands = var5 == null ? List.of() : var5;
      this.rightClickCommands = var6 == null ? List.of() : var6;
   }

   public ItemStack createItemStack(Player var1, MiaoMenu var2, CraftEngineIntegration var3) {
      ItemStack var4 = var3 != null ? var3.getItemStack(this.material) : this.getVanillaItemStack(this.material);
      ItemMeta var5 = var4.getItemMeta();
      if (var5 != null) {
         if (var4.getType() == Material.PLAYER_HEAD && var5 instanceof SkullMeta var7) {
            var7.setOwningPlayer(var1);
            var5 = var7;
         }

         String var6 = PlaceholderUtils.parse(var1, this.name, var2.owner());
         var5.displayName(LegacyComponentSerializer.legacySection().deserialize(var6));
         ArrayList var10 = new ArrayList();

         for (String var9 : this.lore) {
            var10.add(LegacyComponentSerializer.legacySection().deserialize(PlaceholderUtils.parse(var1, var9, var2.owner())));
         }

         var5.lore(var10);
         var4.setItemMeta(var5);
      }

      return var4;
   }

   private ItemStack getVanillaItemStack(String var1) {
      Material var2 = Material.matchMaterial(var1);
      return new ItemStack(var2 == null ? Material.STONE : var2);
   }

   public int getSlot() {
      return this.slot;
   }

   public List<String> getLeftClickCommands() {
      return this.leftClickCommands;
   }

   public List<String> getRightClickCommands() {
      return this.rightClickCommands;
   }
}
