package com.fluxcraft.MiaoMenu.commands.impl;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.commands.PluginCommand;
import com.fluxcraft.MiaoMenu.utils.Lang;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public class OpenCommand implements PluginCommand {
   private final MiaoMenu plugin;

   public OpenCommand(MiaoMenu var1) {
      this.plugin = var1;
   }

   @Override
   public void execute(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("dgeysermenu.use")) {
         var1.sendMessage(Lang.get("message.no-permission"));
      } else if (var2.length < 1) {
         var1.sendMessage(Lang.get("message.usage-open"));
      } else if (!(var1 instanceof Player var3)) {
         var1.sendMessage(Lang.get("message.players-only"));
      } else {
         this.plugin.openSmartMenu(var3, var2[0]);
      }
   }

   @Override
   public List<String> tabComplete(CommandSender var1, String[] var2) {
      ArrayList<String> var3 = new ArrayList();
      var3.addAll(this.plugin.getJavaMenuManager().getMenus().keySet());
      var3.addAll(this.plugin.getBedrockMenuManager().getMenus().keySet());
      return var3.stream().filter(var1x -> var1x.startsWith(var2[0])).collect(Collectors.toList());
   }
}
