package com.fluxcraft.MiaoMenu.bedrockmenu;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.utils.Lang;
import com.fluxcraft.MiaoMenu.utils.PlaceholderUtils;
import cn.dogserver.menu.model.ChoiceSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage;
import org.geysermc.cumulus.util.FormImage.Type;

public class BedrockMenu {
   private final String name;
   private final FileConfiguration config;
   private final List<BedrockMenu.BedrockMenuItem> menuItems = new ArrayList<>();
   private final MiaoMenu plugin;
   private final ChoiceSet<BedrockMenu.BedrockMenuItem> choices;

   public BedrockMenu(String var1, FileConfiguration var2, MiaoMenu var3) {
      this.name = var1;
      this.config = var2;
      this.plugin = var3;
      this.loadMenuItems();
      List<ChoiceSet.Entry<BedrockMenuItem>> entries = new ArrayList<>();
      for (int i = 0; i < this.menuItems.size(); i++) entries.add(new ChoiceSet.Entry<>(i, this.menuItems.get(i)));
      this.choices = new ChoiceSet<>(entries);
   }

   private void loadMenuItems() {
      this.menuItems.clear();
      if (this.config.contains("menu.items")) {
         List var1 = this.config.getList("menu.items");
         if (var1 != null) {
            for (Object var3 : var1) {
               if (var3 instanceof Map var4) {
                  String var5 = var4.get("text") != null ? var4.get("text").toString() : BedrockMenu.ConfigKeys.DEFAULT_TEXT;
                  String var6 = var4.get("icon") != null ? var4.get("icon").toString() : "";
                  String var7 = var4.get("icon_type") != null ? var4.get("icon_type").toString() : "path";
                  String var8 = var4.get("command") != null ? var4.get("command").toString() : "";
                  this.menuItems.add(new BedrockMenu.BedrockMenuItem(var5, var6, var7, var8));
               }
            }
         }
      }
   }

   public Builder buildForm(Player var1) {
      String var2 = PlaceholderUtils.parse(var1, this.getMenuTitle(), this.plugin.owner());
      Builder var3 = SimpleForm.builder().title(var2).content("");

      for (BedrockMenu.BedrockMenuItem var5 : this.menuItems) {
         String var6 = PlaceholderUtils.parse(var1, var5.text(), this.plugin.owner());
         if (var5.hasIcon()) {
            Type var7 = this.parseImageType(var5.iconType());
            var3.button(var6, FormImage.of(var7, var5.icon()));
         } else {
            var3.button(var6);
         }
      }

      return var3;
   }

   private Type parseImageType(String var1) {
      return "url".equalsIgnoreCase(var1) ? Type.URL : Type.PATH;
   }

   private String getMenuTitle() {
      return this.config.getString("menu.title", "菜单");
   }

   public String getName() {
      return this.name;
   }

   public List<BedrockMenu.BedrockMenuItem> getMenuItems() {
      return this.choices.values();
   }

   BedrockMenuItem choiceAt(int index) {
      return this.choices.byIndex(index);
   }

   public record BedrockMenuItem(String text, String icon, String iconType, String command) {
      public BedrockMenuItem(String text, String icon, String iconType, String command) {
         if (text == null) {
            text = BedrockMenu.ConfigKeys.DEFAULT_TEXT;
         }

         if (icon == null) {
            icon = "";
         }

         if (iconType == null) {
            iconType = "path";
         }

         if (command == null) {
            command = "";
         }

         this.text = text;
         this.icon = icon;
         this.iconType = iconType;
         this.command = command;
      }

      public String getCommand() {
         return this.command;
      }

      public boolean hasIcon() {
         return !this.icon.isEmpty();
      }
   }

   private static class ConfigKeys {
      public static final String MENU_ITEMS = "menu.items";
      public static final String MENU_TITLE = "menu.title";
      public static final String DEFAULT_TITLE = "菜单";
      public static final String TEXT = "text";
      public static final String ICON = "icon";
      public static final String ICON_TYPE = "icon_type";
      public static final String COMMAND = "command";
      public static final String DEFAULT_TEXT = Lang.get("default-item-name");
      public static final String DEFAULT_ICON_TYPE = "path";
      public static final String ICON_TYPE_URL = "url";
   }
}
