package com.fluxcraft.MiaoMenu.bedrockmenu;

import cn.dogserver.core.homes.PersonalHomes;
import cn.dogserver.experience.ExperienceMenus;
import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.managers.SoundsClock;
import com.fluxcraft.MiaoMenu.menu.action.ActionRegistry;
import com.fluxcraft.MiaoMenu.utils.Lang;
import com.fluxcraft.MiaoMenu.utils.PlaceholderUtils;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.response.SimpleFormResponse;
import org.geysermc.floodgate.api.FloodgateApi;

public class BedrockMenuManager {
   private final MiaoMenu plugin;
   private final ActionRegistry actionRegistry;
   private final SoundsClock soundsClock;
   private final Map<String, BedrockMenu> menus = new ConcurrentHashMap<>();

   public BedrockMenuManager(MiaoMenu var1, ActionRegistry var2, SoundsClock var3) {
      this.plugin = var1;
      this.actionRegistry = var2;
      this.soundsClock = var3;
   }

   public void loadAllMenus() {
      LinkedHashMap var1 = new LinkedHashMap();

      for (String var3 : this.plugin.menuPageNames("bedrock")) {
         YamlConfiguration var4 = this.plugin.menuPage("bedrock", var3);
         if (var4 == null) {
            throw new IllegalStateException("无效的基岩菜单: " + var3);
         }

         var1.put(var3, new BedrockMenu(var3, var4, this.plugin));
      }

      this.menus.clear();
      this.menus.putAll(var1);
   }

   public void openMenu(Player var1, String var2) {
      if (!ExperienceMenus.openPersonal(var1, var2)) {
         ExperienceMenus.menuOpened(var1, var2);
         if (!PersonalHomes.open(var1, var2)) {
            BedrockMenu var3 = this.menus.get(var2);
            if (var3 == null) {
               var1.sendMessage(Lang.get("message.menu-not-found") + var2);
            } else {
               this.soundsClock.playMenuOpenSound(var1);

               try {
                  BedrockMenuManager.FloodgateSender.send(this.plugin, var1, var3, this.actionRegistry, true);
               } catch (Exception var5) {
                  this.plugin.getLogger().log(Level.SEVERE, "Failed to open Bedrock menu " + var2 + " for " + var1.getName(), var5);
                  var1.sendMessage(Lang.get("open.error"));
               }
            }
         }
      }
   }

   public Map<String, BedrockMenu> getMenus() {
      return Collections.unmodifiableMap(this.menus);
   }

   public void shutdown() {
      BedrockMenuManager.FloodgateSender.ACTION_LOCKS.clear();
   }

   private static final class FloodgateSender {
      private static final Map<UUID, Long> ACTION_LOCKS = new ConcurrentHashMap<>();

      private static void send(MiaoMenu var0, Player var1, BedrockMenu var2, ActionRegistry var3, boolean var4) {
         long var5 = var0.generation();
         Builder var7 = var2.buildForm(var1).validResultHandler(var6 -> var0.runLater(() -> {
            if (var0.generation() == var5 && var1.isOnline()) {
               handleResponse(var0, var1, var2, var3, var6);
            }
         }, 1L));
         boolean var8 = FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var7);
         if (!var8 && var4 && var1.isOnline()) {
            long var9 = Math.max(2L, var0.getConfig().getLong("settings.bedrock-form-transition.retry-delay-ticks", 5L));
            var0.runLater(() -> {
               if (var1.isOnline()) {
                  send(var0, var1, var2, var3, false);
               }
            }, var9);
         }
      }

      private static void handleResponse(MiaoMenu var0, Player var1, BedrockMenu var2, ActionRegistry var3, SimpleFormResponse var4) {
         int var5 = var4.clickedButtonId();
         BedrockMenu.BedrockMenuItem selected = var2.choiceAt(var5);
         if (selected != null) {
            String var6 = selected.getCommand();
            if (var6 != null && !var6.isBlank()) {
               UUID var7 = var1.getUniqueId();
               long var8 = System.currentTimeMillis();
               long var10 = Math.max(250L, var0.getConfig().getLong("settings.bedrock-form-transition.click-cooldown-millis", 600L));
               Long var12 = ACTION_LOCKS.get(var7);
               if (var12 == null || var12 <= var8) {
                  long var13 = var8 + var10;
                  ACTION_LOCKS.put(var7, var13);
                  long var15 = Math.max(2L, var0.getConfig().getLong("settings.bedrock-form-transition.delay-ticks", 4L));
                  var0.runLater(() -> {
                     try {
                        if (var1.isOnline()) {
                           var3.dispatch(var1, PlaceholderUtils.parse(var1, var6, var0.owner()));
                        }
                     } finally {
                        ACTION_LOCKS.remove(var7, var13);
                     }
                  }, var15);
               }
            }
         }
      }
   }
}
