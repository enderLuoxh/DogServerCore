package com.fluxcraft.MiaoMenu.menu.action.impl;

import cn.dogserver.core.DogServerCore;
import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.constants.Constants;
import com.fluxcraft.MiaoMenu.menu.action.MenuAction;
import com.fluxcraft.MiaoMenu.proxy.ProxyManager;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public class PlayerAction implements MenuAction {
   @Override
   public void execute(Player var1, String var2, Plugin var3) {
      if (var2 != null && !var2.isEmpty()) {
         String var4 = Constants.stripLeadingSlash(var2);
         if (var3 instanceof DogServerCore var5 && var5.menuModule() != null) {
            MiaoMenu var6 = var5.menuModule();
            String[] var7 = var4.split("\\s+", 2);
            if (var7.length > 1 && var7[0].equalsIgnoreCase("server")) {
               String var8 = var7[1].trim();
               ProxyManager var9 = var6.getProxyManager();
               if (var9 != null && var9.isProxyConnected() && var9.sendServerCommand(var1, var8)) {
                  return;
               }
            }
         }

         var1.performCommand(var4);
      }
   }
}
