package com.fluxcraft.MiaoMenu.menu.action;

import com.fluxcraft.MiaoMenu.menu.action.impl.CloseAction;
import com.fluxcraft.MiaoMenu.menu.action.impl.CmdAction;
import com.fluxcraft.MiaoMenu.menu.action.impl.DefaultAction;
import com.fluxcraft.MiaoMenu.menu.action.impl.MessageAction;
import com.fluxcraft.MiaoMenu.menu.action.impl.PlayerAction;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public class ActionRegistry {
   private final Map<String, MenuAction> actions = new HashMap<>();
   private final Plugin plugin;
   private final MenuAction defaultAction;

   public ActionRegistry(Plugin var1) {
      this.plugin = var1;
      this.defaultAction = new DefaultAction();
      this.registerDefaults();
   }

   private void registerDefaults() {
      this.register("player", new PlayerAction());
      this.register("message", new MessageAction());
      this.register("close", new CloseAction());
      this.register("cmd", new CmdAction());
   }

   public void register(String var1, MenuAction var2) {
      this.actions.put(var1.toLowerCase(), var2);
   }

   public void dispatch(Player var1, String var2) {
      if (var2 != null && !var2.trim().isEmpty()) {
         var2 = var2.trim();
         String var4 = null;
         String var5 = var2;
         int var6 = var2.indexOf("[");
         int var7 = var2.indexOf("]");
         if (var6 == 0 && var7 > var6) {
            var4 = var2.substring(1, var7).toLowerCase().trim();
            var5 = var2.substring(var7 + 1).trim();
         }

         MenuAction var3 = var4 != null ? this.actions.get(var4) : null;
         if (var3 == null) {
            var3 = this.defaultAction;
         }

         try {
            var3.execute(var1, var5, this.plugin);
         } catch (Exception var11) {
            String var10 = String.format("Failed to execute action '%s' for player '%s': %s", var2, var1.getName(), var11.getMessage());
            this.plugin.getLogger().log(Level.SEVERE, var10, var11);
         }
      }
   }
}
