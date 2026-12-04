package com.fluxcraft.MiaoMenu.menu.action.impl;

import com.fluxcraft.MiaoMenu.menu.action.MenuAction;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public class DefaultAction implements MenuAction {
   private final PlayerAction playerAction = new PlayerAction();

   @Override
   public void execute(Player var1, String var2, Plugin var3) {
      this.playerAction.execute(var1, var2, var3);
   }
}
