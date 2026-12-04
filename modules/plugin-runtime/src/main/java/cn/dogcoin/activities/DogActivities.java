package cn.dogcoin.activities;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import java.io.Serializable;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.plugin.RegisteredServiceProvider;

public final class DogActivities extends LegacyPluginAdapter implements Listener {
   private Economy economy;
   private final ZoneId zone = ZoneId.of("Asia/Shanghai");
   private final Set<UUID> awaitingCodes = ConcurrentHashMap.newKeySet();
   private final Map<UUID, DogActivities.AdminSession> adminSessions = new ConcurrentHashMap<>();

   public DogActivities(DogServerCore var1) {
      super(var1, "DogActivities", "features.activities", "data/activities", Map.of("codes", "state.yml", "players", "state.yml"));
   }

   @Override
   public void onEnable() {
      this.saveDefaultConfig();
      this.getConfig().options().copyDefaults(true);
      this.flushConfig();
      RegisteredServiceProvider var1 = this.getServer().getServicesManager().getRegistration(Economy.class);
      if (var1 == null) {
         throw new IllegalStateException("未找到 Vault 经济服务");
      }

      this.economy = (Economy)var1.getProvider();
      this.getServer().getPluginManager().registerEvents(this, this);
      this.getLogger().info("[兑换码] 动态创建、次数限制、到期日和后台命令奖励已启用。");
   }

   @Override
   public void onDisable() {
   }

   @EventHandler
   public void onChat(AsyncPlayerChatEvent var1) {
      Player var2 = var1.getPlayer();
      DogActivities.AdminSession var3 = this.adminSessions.get(var2.getUniqueId());
      if (var3 != null) {
         var1.setCancelled(true);
         String var5 = var1.getMessage().trim();
         Bukkit.getScheduler().runTask(this, () -> this.handleAdminInput(var2, var3, var5));
      } else if (this.awaitingCodes.remove(var2.getUniqueId())) {
         var1.setCancelled(true);
         String var4 = var1.getMessage().trim();
         Bukkit.getScheduler().runTask(this, () -> {
            if (!var4.equalsIgnoreCase("cancel") && !var4.equals("取消")) {
               this.redeem(var2, var4);
            } else {
               var2.sendMessage(this.c("&e已取消输入兑换码。"));
            }
         });
      }
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (var2.getName().equalsIgnoreCase("redeemadmin")) {
         return this.manageCodes(var1, var4);
      } else if (!(var1 instanceof Player var5)) {
         var1.sendMessage("该玩家功能只能在游戏内使用。");
         return true;
      } else if (var4.length == 0) {
         this.beginCodeInput(var5);
         return true;
      } else if (var4.length == 1) {
         this.redeem(var5, var4[0]);
         return true;
      } else {
         var5.sendMessage(this.c("&c一次只能领取一个兑换码。"));
         return true;
      }
   }

   private void beginCodeInput(Player var1) {
      this.awaitingCodes.add(var1.getUniqueId());
      var1.closeInventory();
      var1.sendMessage(this.c("&6[兑换码中心] &f请直接在聊天栏输入兑换码。"));
      var1.sendMessage(this.c("&7输入“取消”可退出，兑换码内容不会发送到公共聊天。"));
      Bukkit.getScheduler().runTaskLater(this, () -> {
         if (this.awaitingCodes.remove(var1.getUniqueId()) && var1.isOnline()) {
            var1.sendMessage(this.c("&e兑换码输入已超时，请重新打开兑换码中心。"));
         }
      }, 1200L);
   }

   private void redeem(Player var1, String var2) {
      String var5 = this.normalizeCode(var2);
      if (var5 == null) {
         var1.sendMessage(this.c("&c兑换码格式不正确。"));
      } else {
         String var6 = "codes." + var5;
         ConfigurationSection var7 = this.getConfig().getConfigurationSection(var6);
         if (var7 != null && var7.getBoolean("enabled", true)) {
            String var8 = var7.getString("expires-at", "").trim();
            if (!var8.isEmpty()) {
               try {
                  if (LocalDate.now(this.zone).isAfter(LocalDate.parse(var8))) {
                     var1.sendMessage(this.c("&c这个兑换码已经过期。"));
                     return;
                  }
               } catch (DateTimeParseException var18) {
                  this.getLogger().warning("兑换码 " + var5 + " 的到期日格式无效：" + var8);
                  var1.sendMessage(this.c("&c这个兑换码配置异常，请联系管理员。"));
                  return;
               }
            }

            String var9 = var1.getUniqueId().toString();
            int var10 = var7.getInt("claims." + var9, 0);
            if (var7.getStringList("used").contains(var9)) {
               var10 = Math.max(var10, 1);
            }

            if (var10 >= Math.max(1, var7.getInt("max-uses-per-player", 1))) {
               var1.sendMessage(this.c("&c你已经领取过这个兑换码。"));
            } else {
               int var11 = var7.getInt("total-claimed", var7.getStringList("used").size());
               int var12 = var7.getInt("max-total-uses", -1);
               if (var12 >= 0 && var11 >= var12) {
                  var1.sendMessage(this.c("&c这个兑换码的领取名额已经用完。"));
               } else {
                  double var13 = Math.max(0.0, var7.getDouble("reward", 0.0));
                  EconomyResponse var3;
                  if (var13 > 0.0 && !(var3 = this.economy.depositPlayer(var1, var13)).transactionSuccess()) {
                     var1.sendMessage(this.c("&c狗头币奖励发放失败，请联系管理员。"));
                     this.getLogger().severe("兑换码 " + var5 + " 经济奖励失败：" + var3.errorMessage);
                  } else {
                     for (String var16 : var7.getStringList("commands")) {
                        String var17 = var16.trim();
                        if (var17.startsWith("/")) {
                           var17 = var17.substring(1);
                        }

                        if (!(var17 = var17.replace("{player}", var1.getName()).replace("{uuid}", var9)).isBlank()) {
                           Bukkit.dispatchCommand(Bukkit.getConsoleSender(), var17);
                        }
                     }

                     var7.set("claims." + var9, var10 + 1);
                     var7.set("total-claimed", var11 + 1);
                     this.flushConfigNow();
                     var1.sendMessage(this.c("&a兑换成功！已领取：&e" + var7.getString("description", "兑换码奖励")));
                     if (var13 > 0.0) {
                        var1.sendMessage(this.c("&a获得 &e" + this.money(var13) + " 狗头币&a。"));
                     }
                  }
               }
            }
         } else {
            var1.sendMessage(this.c("&c兑换码不存在、已停用或已失效。"));
         }
      }
   }

   private boolean manageCodes(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("dogactivities.admin")) {
         var1.sendMessage(this.c("&c你没有兑换码管理权限。"));
         return true;
      }

      if (var2.length == 0) {
         this.showAdminHelp(var1);
         return true;
      }

      String var3 = var2[0].toLowerCase(Locale.ROOT);
      if (var3.equals("menu")) {
         if (var1 instanceof Player var11) {
            var11.performCommand("menu codeadmin");
         } else {
            var1.sendMessage(this.c("&e后台请使用 /redeemadmin list 或其他管理子命令。"));
         }

         return true;
      } else if (!var3.equals("wizard") && !var3.equals("inspect") && !var3.equals("remove")) {
         if (!var3.equals("list")) {
            if (var2.length < 2) {
               this.showAdminHelp(var1);
               return true;
            }

            String var10 = this.normalizeCode(var2[1]);
            if (var10 == null) {
               var1.sendMessage(this.c("&c兑换码只能包含3-32位字母、数字、下划线或横线。"));
               return true;
            }

            String var5 = "codes." + var10;
            switch (var3) {
               case "create":
                  this.createCode(var1, var2, var10, var5);
                  break;
               case "addcommand":
                  this.addRewardCommand(var1, var2, var5);
                  break;
               case "setmoney":
                  this.setMoney(var1, var2, var5);
                  break;
               case "setlimit":
                  this.setLimit(var1, var2, var5, false);
                  break;
               case "setperplayer":
                  this.setLimit(var1, var2, var5, true);
                  break;
               case "setexpiry":
                  this.setExpiry(var1, var2, var5);
                  break;
               case "description":
                  this.setDescription(var1, var2, var5);
                  break;
               case "enable":
               case "disable":
                  if (!this.exists(var5, var1)) {
                     return true;
                  }

                  boolean var8 = var3.equals("enable");
                  this.getConfig().set(var5 + ".enabled", var8);
                  this.flushConfigNow();
                  var1.sendMessage(this.c(var8 ? "&a兑换码已启用。" : "&e兑换码已停用。"));
                  break;
               case "delete":
                  if (!this.exists(var5, var1)) {
                     return true;
                  }

                  this.getConfig().set(var5, null);
                  this.flushConfigNow();
                  var1.sendMessage(this.c("&a兑换码已删除：&e" + var10));
                  break;
               case "reset":
                  this.resetClaims(var1, var2, var5);
                  break;
               case "info":
                  if (this.exists(var5, var1)) {
                     this.showCodeInfo(var1, var10, var5);
                  }
                  break;
               default:
                  this.showAdminHelp(var1);
            }

            return true;
         } else {
            ConfigurationSection var9 = this.getConfig().getConfigurationSection("codes");
            if (var9 != null && !var9.getKeys(false).isEmpty()) {
               var1.sendMessage(this.c("&6兑换码列表：&f" + String.join("&7, &f", var9.getKeys(false))));
            } else {
               var1.sendMessage(this.c("&e目前没有兑换码。"));
            }

            return true;
         }
      } else if (!(var1 instanceof Player var4)) {
         var1.sendMessage(this.c("&c交互式管理只能在游戏内使用。"));
         return true;
      } else {
         this.beginAdminInput(var4, var3);
         return true;
      }
   }

   private void createCode(CommandSender var1, String[] var2, String var3, String var4) {
      if (var2.length < 3) {
         var1.sendMessage(this.c("&e用法：/redeemadmin create 兑换码 狗头币 [总次数]"));
      } else if (this.getConfig().isConfigurationSection(var4)) {
         var1.sendMessage(this.c("&c这个兑换码已经存在。"));
      } else {
         Double var5 = this.parseDouble(var2[2]);
         Integer var6 = var2.length >= 4 ? this.parseInteger(var2[3]) : -1;
         if (var5 != null && !(var5 < 0.0) && var6 != null && var6 != 0 && var6 >= -1) {
            this.getConfig().set(var4 + ".description", var5 > 0.0 ? this.money(var5) + " 狗头币" : "自定义奖励");
            this.getConfig().set(var4 + ".enabled", true);
            this.getConfig().set(var4 + ".reward", var5);
            this.getConfig().set(var4 + ".max-total-uses", var6);
            this.getConfig().set(var4 + ".max-uses-per-player", 1);
            this.getConfig().set(var4 + ".expires-at", "");
            this.getConfig().set(var4 + ".commands", new ArrayList());
            this.getConfig().set(var4 + ".total-claimed", 0);
            this.flushConfigNow();
            var1.sendMessage(this.c("&a已创建兑换码 &e" + var3 + "&a，总次数：&f" + (var6 == -1 ? "不限" : var6) + "&a。"));
         } else {
            var1.sendMessage(this.c("&c狗头币必须不小于0；总次数使用正整数或-1不限。"));
         }
      }
   }

   private void addRewardCommand(CommandSender var1, String[] var2, String var3) {
      if (this.exists(var3, var1)) {
         if (var2.length < 3) {
            var1.sendMessage(this.c("&e用法：/redeemadmin addcommand 兑换码 后台命令"));
         } else {
            String var4 = String.join(" ", List.of(var2).subList(2, var2.length));
            if (var4.startsWith("/")) {
               var4 = var4.substring(1);
            }

            ArrayList var5 = new ArrayList<>(this.getConfig().getStringList(var3 + ".commands"));
            var5.add(var4);
            this.getConfig().set(var3 + ".commands", var5);
            this.flushConfigNow();
            var1.sendMessage(this.c("&a已添加奖励命令。可用占位符：&e{player} &7和 &e{uuid}"));
         }
      }
   }

   private void setMoney(CommandSender var1, String[] var2, String var3) {
      if (this.exists(var3, var1) && var2.length == 3) {
         Double var4 = this.parseDouble(var2[2]);
         if (var4 != null && !(var4 < 0.0)) {
            this.getConfig().set(var3 + ".reward", var4);
            this.flushConfigNow();
            var1.sendMessage(this.c("&a狗头币奖励已更新。"));
         } else {
            var1.sendMessage(this.c("&c狗头币必须是不小于0的数字。"));
         }
      }
   }

   private void setLimit(CommandSender var1, String[] var2, String var3, boolean var4) {
      if (this.exists(var3, var1) && var2.length == 3) {
         Integer var5 = this.parseInteger(var2[2]);
         if (var5 == null || (var4 ? var5 < 1 : var5 == 0 || var5 < -1)) {
            var1.sendMessage(this.c(var4 ? "&c单人次数必须是正整数。" : "&c总次数使用正整数或-1不限。"));
         } else {
            this.getConfig().set(var3 + (var4 ? ".max-uses-per-player" : ".max-total-uses"), var5);
            this.flushConfigNow();
            var1.sendMessage(this.c("&a领取次数限制已更新。"));
         }
      }
   }

   private void setExpiry(CommandSender var1, String[] var2, String var3) {
      if (this.exists(var3, var1) && var2.length == 3) {
         String var4 = var2[2].equalsIgnoreCase("none") ? "" : var2[2];
         if (!var4.isEmpty()) {
            try {
               LocalDate.parse(var4);
            } catch (DateTimeParseException var7) {
               var1.sendMessage(this.c("&c日期格式应为 yyyy-MM-dd，清除到期日请填 none。"));
               return;
            }
         }

         this.getConfig().set(var3 + ".expires-at", var4);
         this.flushConfigNow();
         var1.sendMessage(this.c("&a到期日已更新。"));
      }
   }

   private void setDescription(CommandSender var1, String[] var2, String var3) {
      if (this.exists(var3, var1) && var2.length >= 3) {
         this.getConfig().set(var3 + ".description", String.join(" ", List.of(var2).subList(2, var2.length)));
         this.flushConfigNow();
         var1.sendMessage(this.c("&a领取提示已更新。"));
      }
   }

   private void resetClaims(CommandSender var1, String[] var2, String var3) {
      if (this.exists(var3, var1)) {
         if (var2.length >= 3) {
            OfflinePlayer var4 = Bukkit.getOfflinePlayer(var2[2]);
            this.getConfig().set(var3 + ".claims." + var4.getUniqueId(), null);
            ArrayList var5 = new ArrayList<>(this.getConfig().getStringList(var3 + ".used"));
            var5.remove(var4.getUniqueId().toString());
            this.getConfig().set(var3 + ".used", var5);
            var1.sendMessage(this.c("&a已清除该玩家对此兑换码的领取记录。"));
         } else {
            this.getConfig().set(var3 + ".claims", null);
            this.getConfig().set(var3 + ".used", null);
            this.getConfig().set(var3 + ".total-claimed", 0);
            var1.sendMessage(this.c("&a已清除该兑换码的全部领取记录。"));
         }

         this.flushConfigNow();
      }
   }

   private boolean exists(String var1, CommandSender var2) {
      if (this.getConfig().isConfigurationSection(var1)) {
         return true;
      }

      var2.sendMessage(this.c("&c兑换码不存在。"));
      return false;
   }

   private void showCodeInfo(CommandSender var1, String var2, String var3) {
      int var4 = this.getConfig().getInt(var3 + ".max-total-uses", -1);
      var1.sendMessage(this.c("&6[兑换码] &e" + var2 + " &7| " + (this.getConfig().getBoolean(var3 + ".enabled", true) ? "&a启用" : "&c停用")));
      var1.sendMessage(
         this.c(
            "&7狗头币：&e"
               + this.money(this.getConfig().getDouble(var3 + ".reward"))
               + " &7| 已领取：&f"
               + this.getConfig().getInt(var3 + ".total-claimed", 0)
               + "/"
               + (var4 < 0 ? "不限" : var4)
         )
      );
      var1.sendMessage(
         this.c(
            "&7单人次数：&f"
               + this.getConfig().getInt(var3 + ".max-uses-per-player", 1)
               + " &7| 到期日：&f"
               + this.getConfig().getString(var3 + ".expires-at", "无")
               + " &7| 奖励命令：&f"
               + this.getConfig().getStringList(var3 + ".commands").size()
               + "条"
         )
      );
   }

   private void showAdminHelp(CommandSender var1) {
      var1.sendMessage(this.c("&6[兑换码管理] &f实时生效，无需重启"));
      var1.sendMessage(this.c("&e/redeemadmin menu &7打开管理员专用菜单"));
      var1.sendMessage(this.c("&e/redeemadmin create 码 狗头币 [总次数] &7(-1不限)"));
      var1.sendMessage(this.c("&e/redeemadmin addcommand 码 命令 &7(支持 {player}/{uuid})"));
      var1.sendMessage(this.c("&e/redeemadmin setmoney|setlimit|setperplayer 码 数值"));
      var1.sendMessage(this.c("&e/redeemadmin setexpiry 码 yyyy-MM-dd|none"));
      var1.sendMessage(this.c("&e/redeemadmin description 码 领取提示"));
      var1.sendMessage(this.c("&e/redeemadmin enable|disable|delete|info|reset 码 [玩家]"));
      var1.sendMessage(this.c("&e/redeemadmin list"));
   }

   @Override
   public List<String> onTabComplete(CommandSender var1, Command var2, String var3, String[] var4) {
      if (var2.getName().equalsIgnoreCase("redeemadmin") && var1.hasPermission("dogactivities.admin")) {
         if (var4.length == 1) {
            return this.filter(
               List.of(
                  "menu",
                  "wizard",
                  "inspect",
                  "remove",
                  "create",
                  "addcommand",
                  "setmoney",
                  "setlimit",
                  "setperplayer",
                  "setexpiry",
                  "description",
                  "enable",
                  "disable",
                  "delete",
                  "info",
                  "reset",
                  "list"
               ),
               var4[0]
            );
         } else if (var4.length == 2 && !var4[0].equalsIgnoreCase("create")) {
            ConfigurationSection var5 = this.getConfig().getConfigurationSection("codes");
            return this.filter(var5 == null ? Collections.emptyList() : new ArrayList<>(var5.getKeys(false)), var4[1]);
         } else {
            return Collections.emptyList();
         }
      } else {
         return Collections.emptyList();
      }
   }

   private List<String> filter(List<String> var1, String var2) {
      String var3 = var2.toLowerCase(Locale.ROOT);
      return var1.stream().filter(var1x -> var1x.toLowerCase(Locale.ROOT).startsWith(var3)).toList();
   }

   private String normalizeCode(String var1) {
      if (var1 == null) {
         return null;
      }

      String var2 = var1.trim().toUpperCase(Locale.ROOT);
      return var2.matches("[A-Z0-9_-]{3,32}") ? var2 : null;
   }

   private Double parseDouble(String var1) {
      try {
         return Double.parseDouble(var1);
      } catch (NumberFormatException var3) {
         return null;
      }
   }

   private Integer parseInteger(String var1) {
      try {
         return Integer.parseInt(var1);
      } catch (NumberFormatException var3) {
         return null;
      }
   }

   private void beginAdminInput(Player var1, String var2) {
      var1.closeInventory();
      DogActivities.AdminSession var3 = new DogActivities.AdminSession();
      var3.stage = var2.equals("wizard") ? "create-code" : (var2.equals("inspect") ? "inspect" : "delete-code");
      this.adminSessions.put(var1.getUniqueId(), var3);
      var1.sendMessage(
         this.c(
            var2.equals("wizard")
               ? "&6[兑换码管理] &f请在聊天输入新兑换码（3-32位字母、数字、_或-）。"
               : (var2.equals("inspect") ? "&6[兑换码管理] &f请输入要查看的兑换码。" : "&6[兑换码管理] &f请输入要删除的兑换码。")
         )
      );
      var1.sendMessage(this.c("&7输入“取消”可随时退出，输入内容不会发到公共聊天。"));
      Bukkit.getScheduler().runTaskLater(this, () -> {
         if (this.adminSessions.remove(var1.getUniqueId(), var3) && var1.isOnline()) {
            var1.sendMessage(this.c("&e兑换码管理输入已超时。"));
         }
      }, 2400L);
   }

   private void handleAdminInput(Player var1, DogActivities.AdminSession var2, String var3) {
      if (this.adminSessions.containsKey(var1.getUniqueId())) {
         if (!var3.equalsIgnoreCase("cancel") && !var3.equals("取消")) {
            switch (var2.stage) {
               case "inspect":
                  String var15 = this.normalizeCode(var3);
                  if (var15 == null || !this.exists("codes." + var15, var1)) {
                     return;
                  }

                  this.showCodeInfo(var1, var15, "codes." + var15);
                  this.adminSessions.remove(var1.getUniqueId());
                  break;
               case "delete-code":
                  String var14 = this.normalizeCode(var3);
                  if (var14 == null || !this.exists("codes." + var14, var1)) {
                     return;
                  }

                  var2.code = var14;
                  var2.stage = "delete-confirm";
                  var1.sendMessage(this.c("&c将删除兑换码 &e" + var14 + "&c。请输入 &f确认 &c完成删除，或输入取消。"));
                  break;
               case "delete-confirm":
                  if (!var3.equals("确认") && !var3.equalsIgnoreCase("confirm")) {
                     var1.sendMessage(this.c("&c未确认。请输入“确认”或“取消”。"));
                     return;
                  }

                  this.getConfig().set("codes." + var2.code, null);
                  this.flushConfigNow();
                  this.adminSessions.remove(var1.getUniqueId());
                  var1.sendMessage(this.c("&a兑换码已删除：&e" + var2.code));
                  break;
               case "create-code":
                  String var13 = this.normalizeCode(var3);
                  if (var13 == null) {
                     var1.sendMessage(this.c("&c格式不正确，请重新输入。"));
                     return;
                  }

                  if (this.getConfig().isConfigurationSection("codes." + var13)) {
                     var1.sendMessage(this.c("&c该兑换码已存在，请换一个。"));
                     return;
                  }

                  var2.code = var13;
                  var2.stage = "create-money";
                  var1.sendMessage(this.c("&f请输入狗头币奖励，允许填 &e0&f。"));
                  break;
               case "create-money":
                  Double var12 = this.parseDouble(var3);
                  if (var12 == null || var12 < 0.0) {
                     var1.sendMessage(this.c("&c请输入不小于0的数字。"));
                     return;
                  }

                  var2.money = var12;
                  var2.stage = "create-limit";
                  var1.sendMessage(this.c("&f请输入全服总领取次数；填 &e-1 &f表示不限次数。"));
                  break;
               case "create-limit":
                  Integer var11 = this.parseInteger(var3);
                  if (var11 == null || var11 == 0 || var11 < -1) {
                     var1.sendMessage(this.c("&c请输入正整数或-1。"));
                     return;
                  }

                  var2.limit = var11;
                  var2.stage = "create-expiry";
                  var1.sendMessage(this.c("&f请输入到期日（例如 &e2026-08-01&f），永久有效填 &enone&f。"));
                  break;
               case "create-expiry":
                  String var10 = !var3.equalsIgnoreCase("none") && !var3.equals("永久") ? var3 : "";
                  if (!var10.isEmpty()) {
                     try {
                        LocalDate.parse(var10);
                     } catch (DateTimeParseException var9) {
                        var1.sendMessage(this.c("&c日期格式应为 yyyy-MM-dd，或填 none。"));
                        return;
                     }
                  }

                  var2.expiry = var10;
                  var2.stage = "create-description";
                  var1.sendMessage(this.c("&f请输入玩家领取后看到的奖励说明。"));
                  break;
               case "create-description":
                  String var6 = "codes." + var2.code;
                  this.getConfig().set(var6 + ".description", var3.isBlank() ? this.money(var2.money) + " 狗头币" : var3);
                  this.getConfig().set(var6 + ".enabled", true);
                  this.getConfig().set(var6 + ".reward", var2.money);
                  this.getConfig().set(var6 + ".max-total-uses", var2.limit);
                  this.getConfig().set(var6 + ".max-uses-per-player", 1);
                  this.getConfig().set(var6 + ".expires-at", var2.expiry);
                  this.getConfig().set(var6 + ".commands", new ArrayList());
                  this.getConfig().set(var6 + ".total-claimed", 0);
                  this.flushConfigNow();
                  this.adminSessions.remove(var1.getUniqueId());
                  var1.sendMessage(this.c("&a已创建兑换码 &e" + var2.code + "&a，奖励 &e" + this.money(var2.money) + " 狗头币&a。"));
            }
         } else {
            this.adminSessions.remove(var1.getUniqueId());
            var1.sendMessage(this.c("&e已取消兑换码管理。"));
         }
      }
   }

   private String money(double var1) {
      return var1 == Math.rint(var1) ? Long.toString((long)var1) : String.format(Locale.ROOT, "%.2f", var1);
   }

   private String c(String var1) {
      return ChatColor.translateAlternateColorCodes('&', var1);
   }

   private static final class AdminSession {
      String stage;
      String code;
      String expiry = "";
      double money;
      int limit = -1;
   }
}
