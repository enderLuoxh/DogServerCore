package com.fluxcraft.MiaoMenu.commands;

import java.util.List;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;

public interface PluginCommand {
   void execute(CommandSender var1, String[] var2);

   @Nullable
   default List<String> tabComplete(CommandSender var1, String[] var2) {
      return null;
   }
}
