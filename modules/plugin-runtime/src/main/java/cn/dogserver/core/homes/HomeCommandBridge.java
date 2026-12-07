package cn.dogserver.core.homes;

import cn.dogserver.core.DogServerCore;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.permissions.PermissionAttachment;

public final class HomeCommandBridge implements CommandExecutor {
   private static final List<HomeCommandBridge> INSTALLED = new ArrayList<>();
   private final PersonalHomes homes;
   private final DogServerCore core;
   private final PluginCommand command;
   private final CommandExecutor delegate;
   private final TabCompleter tabDelegate;
   private final TabCompleter homeCompleter = this::completeHome;

   private HomeCommandBridge(DogServerCore var1, PluginCommand var2, PersonalHomes var3) {
      this.homes = var3;
      this.core = var1;
      this.command = var2;
      this.delegate = var2.getExecutor();
      this.tabDelegate = var2.getTabCompleter();
   }

   public static void install(DogServerCore var0, PersonalHomes var1) {
      uninstall();
      if (var1 != null) {
         ArrayList var2 = new ArrayList();

         for (String var4 : List.of("sethome", "home", "delhome")) {
            PluginCommand var5 = Bukkit.getPluginCommand("essentials:" + var4);
            if (var5 == null || !var5.getPlugin().getName().equals("Essentials")) {
               var0.getLogger().warning("个人家园命令接入失败：Essentials命令缺失 " + var4);
               return;
            }

            var2.add(var5);
         }

         for (PluginCommand var7 : (java.lang.Iterable<PluginCommand>) var2) {
            HomeCommandBridge var8 = new HomeCommandBridge(var0, var7, var1);
            var7.setExecutor(var8);
            if (var7.getName().equals("home")) {
               var7.setTabCompleter(var8.homeCompleter);
            }
            INSTALLED.add(var8);
         }
      }
   }

   public static void uninstall() {
      for (HomeCommandBridge var1 : INSTALLED) {
         if (var1.command.getTabCompleter() == var1.homeCompleter) {
            var1.command.setTabCompleter(var1.tabDelegate);
         }
         if (var1.command.getExecutor() == var1) {
            var1.command.setExecutor(var1.delegate);
         }
      }

      INSTALLED.clear();
   }

   private List<String> completeHome(CommandSender sender, Command command, String alias, String[] args) {
      if (sender instanceof Player player && args.length == 1 && !args[0].contains(":")) {
         return this.homes.homeSuggestions(player, args[0]);
      }

      List<String> suggestions = this.tabDelegate == null ? null : this.tabDelegate.onTabComplete(sender, command, alias, args);
      if (suggestions == null && this.delegate instanceof TabCompleter completer) {
         suggestions = completer.onTabComplete(sender, command, alias, args);
      }
      return suggestions;
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (!(var1 instanceof Player var5)) {
         return this.delegate.onCommand(var1, var2, var3, var4);
      } else {
         String[] var6 = var4;
         if (this.homes == null) {
            return this.delegate.onCommand(var1, var2, var3, var4);
         }

         if (var4.length == 1 && !var4[0].contains(":")) {
            PlayerCommandPreprocessEvent var7 = new PlayerCommandPreprocessEvent(var5, "/essentials:" + this.command.getName() + " " + var4[0]);
            this.homes.command(var7);
            if (var7.isCancelled()) {
               return true;
            }

            int var8 = var7.getMessage().indexOf(32);
            if (var8 >= 0) {
               var6 = new String[]{var7.getMessage().substring(var8 + 1)};
            }
         }

         if (this.command.getName().equals("sethome") && var4.length <= 1 && (var4.length != 1 || !var4[0].contains(":"))) {
            PermissionAttachment var12 = var5.addAttachment(this.core);

            try {
               var12.setPermission("essentials.sethome.multiple.unlimited", true);
               return this.delegate.onCommand(var1, var2, var3, var6);
            } finally {
               var5.removeAttachment(var12);
            }
         } else {
            return this.delegate.onCommand(var1, var2, var3, var6);
         }
      }
   }
}
