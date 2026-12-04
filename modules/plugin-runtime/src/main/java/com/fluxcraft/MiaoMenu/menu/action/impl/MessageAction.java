package com.fluxcraft.MiaoMenu.menu.action.impl;

import com.fluxcraft.MiaoMenu.menu.action.MenuAction;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public class MessageAction implements MenuAction {
   @Override
   public void execute(Player var1, String var2, Plugin var3) {
      if (var2 != null && !var2.isEmpty()) {
         var1.sendMessage(var2);
      }
   }
}
