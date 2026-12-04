package com.fluxcraft.MiaoMenu.javamenu;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.integration.CraftEngineIntegration;
import com.fluxcraft.MiaoMenu.utils.PlaceholderUtils;
import cn.dogserver.menu.model.ChoiceSet;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

public class JavaMenu {
   private final String title;
   private final int size;
   private final MiaoMenu plugin;
   private final CraftEngineIntegration craftEngineIntegration;
   private final List<JavaMenu$MenuItem> items;
   private final ChoiceSet<JavaMenu$MenuItem> choices;

   public JavaMenu(FileConfiguration var1, MiaoMenu var2, CraftEngineIntegration var3) {
      this.plugin = var2;
      this.craftEngineIntegration = var3;
      this.title = var1.getString("menu_title", var1.getString("title", "&6Menu"));
      this.size = Math.min(Math.max(var1.getInt("rows", 3), 1), 6) * 9;
      this.items = new ArrayList<>();
      this.loadItems(var1);
      this.choices = new ChoiceSet<>(this.items.stream().map(item -> new ChoiceSet.Entry<>(item.getSlot(), item)).toList());
   }

   private void loadItems(FileConfiguration var1) {
      ConfigurationSection var2 = var1.getConfigurationSection("items");
      if (var2 != null) {
         for (String var4 : var2.getKeys(false)) {
            String var5 = "items." + var4;
            List var6 = var1.getStringList(var5 + ".left_click_commands");
            List var7 = var1.getStringList(var5 + ".right_click_commands");
            this.items
               .add(
                  new JavaMenu$MenuItem(
                     var1.getInt(var5 + ".slot", 0),
                     var1.getString(var5 + ".material", "STONE"),
                     var1.getString(var5 + ".display_name", "&fItem"),
                     var1.getStringList(var5 + ".lore"),
                     var6,
                     var7
                  )
               );
         }
      }
   }

   public void open(Player var1) {
      String var2 = PlaceholderUtils.parse(var1, this.title, this.plugin.owner());
      if (var2.length() > 32) {
         var2 = var2.substring(0, 32);
      }

      TextComponent var3 = LegacyComponentSerializer.legacySection().deserialize(var2);
      JavaMenu.MenuHolder var4 = new JavaMenu.MenuHolder(this);
      Inventory var5 = Bukkit.createInventory(var4, this.size, var3);
      var4.setInventory(var5);
      this.items.forEach(var3x -> {
         ItemStack var4x = var3x.createItemStack(var1, this.plugin, this.craftEngineIntegration);
         if (var4x != null) {
            var5.setItem(var3x.getSlot(), var4x);
         }
      });
      var1.openInventory(var5);
   }

   public JavaMenu$MenuItem getItem(int var1) {
      return this.choices.byKey(var1);
   }

   public static class MenuHolder implements InventoryHolder {
      private Inventory inventory;
      private final JavaMenu menu;

      public MenuHolder(JavaMenu var1) {
         this.menu = var1;
      }

      @NotNull
      @Override
      public Inventory getInventory() {
         return this.inventory;
      }

      public void setInventory(Inventory var1) {
         this.inventory = var1;
      }

      public JavaMenu getMenu() {
         return this.menu;
      }
   }
}
