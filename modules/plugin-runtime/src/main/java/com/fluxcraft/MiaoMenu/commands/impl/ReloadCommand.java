package com.fluxcraft.MiaoMenu.commands.impl;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.commands.PluginCommand;
import com.fluxcraft.MiaoMenu.utils.Lang;
import org.bukkit.command.CommandSender;

public class ReloadCommand implements PluginCommand {
   private final MiaoMenu plugin;

   public ReloadCommand(MiaoMenu var1) {
      this.plugin = var1;
   }

   @Override
   public void execute(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("dgeysermenu.reload")) {
         var1.sendMessage(Lang.get("message.no-permission"));
      } else {
         this.plugin.getConfigManager().loadConfig();
         this.plugin.getJavaMenuManager().loadAllMenus();
         this.plugin.getBedrockMenuManager().loadAllMenus();
         var1.sendMessage(Lang.get("message.reloaded"));
      }
   }
}
