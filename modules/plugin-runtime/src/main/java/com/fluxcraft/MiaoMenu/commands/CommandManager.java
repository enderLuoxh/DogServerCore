package com.fluxcraft.MiaoMenu.commands;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.commands.impl.HelpCommand;
import com.fluxcraft.MiaoMenu.commands.impl.OpenCommand;
import com.fluxcraft.MiaoMenu.commands.impl.ReloadCommand;
import com.fluxcraft.MiaoMenu.utils.Lang;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.stream.Collectors;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NonNull;

public class CommandManager implements CommandExecutor, TabCompleter {
   private static final String CMD_HELP = "help";
   private final Map<String, PluginCommand> commands = new LinkedHashMap<>();
   private final MiaoMenu plugin;

   public CommandManager(@NotNull MiaoMenu var1) {
      this.plugin = var1;
      this.registerCommands();
   }

   private void registerCommands() {
      Map var1 = this.loadHelpDescriptions();
      this.register("open", new OpenCommand(this.plugin));
      this.register("reload", new ReloadCommand(this.plugin));
      this.register("help", new HelpCommand(var1));
   }

   @NotNull
   private Map<String, String> loadHelpDescriptions() {
      LinkedHashMap var1 = new LinkedHashMap();
      ConfigurationSection var2 = this.plugin.getConfig().getConfigurationSection("messages.descriptions");
      if (var2 != null) {
         for (String var4 : var2.getKeys(false)) {
            if (var2.isString(var4)) {
               var1.put(var4, var2.getString(var4));
            }
         }
      } else {
         this.plugin.getLogger().warning("未在 config.yml 中找到 'messages.descriptions' 节点");
      }

      return var1;
   }

   private void register(@NotNull String var1, @NotNull PluginCommand var2) {
      if (var1.isEmpty()) {
         throw new IllegalArgumentException("Command name cannot be empty");
      }

      this.commands.put(var1.toLowerCase(), var2);
   }

   @Override
   public boolean onCommand(@NotNull CommandSender var1, @NotNull Command var2, @NotNull String var3, @NotNull String @NonNull [] var4) {
      if (var4.length == 0) {
         this.dispatchCommand(var1, "help", new String[0]);
         return true;
      } else {
         String var5 = var4[0].toLowerCase();
         String[] var6 = Arrays.copyOfRange(var4, 1, var4.length);
         this.dispatchCommand(var1, var5, var6);
         return true;
      }
   }

   private void dispatchCommand(@NotNull CommandSender var1, @NotNull String var2, @NotNull String[] var3) {
      PluginCommand var4 = this.commands.get(var2);
      if (var4 == null) {
         var1.sendMessage(Lang.get("command.unknown"));
         this.dispatchCommand(var1, "help", new String[0]);
      } else {
         try {
            var4.execute(var1, var3);
         } catch (Exception var6) {
            this.plugin.getLogger().log(Level.SEVERE, "An unexpected error occurred while executing command: /" + var2, var6);
            var1.sendMessage(Lang.get("open.error"));
         }
      }
   }

   @Nullable
   @Override
   public List<String> onTabComplete(@NotNull CommandSender var1, @NotNull Command var2, @NotNull String var3, @NotNull String @NonNull [] var4) {
      if (var4.length == 1) {
         return this.commands.keySet().stream().filter(var1x -> var1x.startsWith(var4[0].toLowerCase())).sorted().collect(Collectors.toList());
      } else {
         PluginCommand var5;
         if (var4.length > 1 && (var5 = this.commands.get(var4[0].toLowerCase())) != null) {
            String[] var6 = Arrays.copyOfRange(var4, 1, var4.length);
            List var7 = var5.tabComplete(var1, var6);
            return var7 != null ? var7 : Collections.emptyList();
         } else {
            return Collections.emptyList();
         }
      }
   }
}
