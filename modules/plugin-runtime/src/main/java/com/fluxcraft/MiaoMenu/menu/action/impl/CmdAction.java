package com.fluxcraft.MiaoMenu.menu.action.impl;

import com.fluxcraft.MiaoMenu.constants.Constants;
import com.fluxcraft.MiaoMenu.foliacall.FoliaFactory;
import com.fluxcraft.MiaoMenu.menu.action.MenuAction;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public class CmdAction implements MenuAction {
   @Override
   public void execute(Player var1, String var2, Plugin var3) {
      if (var2 != null && !var2.isEmpty()) {
         String var4 = Constants.stripLeadingSlash(var2);
         if (FoliaFactory.isFolia()) {
            Bukkit.getGlobalRegionScheduler().execute(var3, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), var4));
         } else {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), var4);
         }
      }
   }
}
