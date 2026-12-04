package com.fluxcraft.MiaoMenu.javamenu;

import cn.dogserver.core.homes.PersonalHomes;
import cn.dogserver.experience.ExperienceMenus;
import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.integration.CraftEngineIntegration;
import com.fluxcraft.MiaoMenu.managers.SoundsClock;
import com.fluxcraft.MiaoMenu.utils.Lang;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

public class JavaMenuManager {
   private final MiaoMenu plugin;
   private final CraftEngineIntegration craftEngineIntegration;
   private final SoundsClock soundsClock;
   private volatile Map<String, JavaMenu> menus = Collections.emptyMap();

   public JavaMenuManager(MiaoMenu var1, CraftEngineIntegration var2, SoundsClock var3) {
      this.plugin = var1;
      this.craftEngineIntegration = var2;
      this.soundsClock = var3;
   }

   public void loadAllMenus() {
      LinkedHashMap var1 = new LinkedHashMap();

      for (String var3 : this.plugin.menuPageNames("java")) {
         YamlConfiguration var4 = this.plugin.menuPage("java", var3);
         if (var4 == null) {
            throw new IllegalStateException("无效的 Java 菜单: " + var3);
         }

         var1.put(var3, new JavaMenu(var4, this.plugin, this.craftEngineIntegration));
      }

      this.menus = Collections.unmodifiableMap(var1);
   }

   public void openMenu(Player var1, String var2) {
      ExperienceMenus.menuOpened(var1, var2);
      if (!PersonalHomes.open(var1, var2)) {
         JavaMenu var3 = this.menus.get(var2);
         if (var3 == null) {
            var1.sendMessage(Lang.get("message.menu-not-found") + var2);
         } else {
            this.soundsClock.playMenuOpenSound(var1);

            try {
               var3.open(var1);
            } catch (Exception var5) {
               var1.sendMessage(Lang.get("open.error"));
               this.plugin.getLogger().severe("Error opening menu " + var2 + ": " + var5.getMessage());
            }
         }
      }
   }

   public Map<String, JavaMenu> getMenus() {
      return Collections.unmodifiableMap(this.menus);
   }
}
