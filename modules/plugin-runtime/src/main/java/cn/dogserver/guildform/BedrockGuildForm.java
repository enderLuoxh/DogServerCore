package cn.dogserver.guildform;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import com.guild.GuildPlugin;
import com.guild.models.Guild;
import com.guild.models.GuildApplication;
import com.guild.models.GuildMember;
import com.guild.models.GuildApplication.ApplicationStatus;
import com.guild.models.GuildMember.Role;
import com.guild.services.GuildService;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class BedrockGuildForm extends LegacyPluginAdapter {
   private GuildService guilds;
   private File warpFile;
   private YamlConfiguration warps;
   private GuildEnhancementService enhancements;

   public BedrockGuildForm(DogServerCore var1) {
      super(var1, "BedrockGuildForm", null, "data/guild");
   }

   @Override
   public void onEnable() {
      this.importLegacyDataFiles("BedrockGuildForm", "warps.yml", "policies.yml");
      this.guilds = GuildPlugin.getInstance().getGuildService();
      this.warpFile = new File(this.getDataFolder(), "warps.yml");
      this.loadWarps();
      this.enhancements = new GuildEnhancementService(this.core(), this, GuildPlugin.getInstance(), this.guilds, this.getDataFolder());
      this.enhancements.start();
      this.getLogger().info("[基岩工会表单] 已加载申请、成员、职位与多个传送点表单。");
   }

   @Override
   public void onDisable() {
      if (this.enhancements != null) {
         this.enhancements.close();
      }

      this.saveYamlNow(this.warps, this.warpFile);
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (!(var1 instanceof Player var5)) {
         return true;
      } else if (!this.isBedrock(var5)) {
         this.enhancements.openJavaMain(var5);
         return true;
      } else {
         this.openMain(var5);
         return true;
      }
   }

   private void openMain(Player var1) {
      Guild var2 = this.guilds.getPlayerGuild(var1.getUniqueId());
      Builder var3 = SimpleForm.builder().title("§a§l工会与联盟");
      ArrayList<Runnable> var4 = new ArrayList();
      if (var2 == null) {
         var3.content("§7你尚未加入工会。可以主动浏览并申请，不必等待会长在线邀请。");
         this.add(var3, var4, "§a浏览工会并申请\n§7主动申请加入", () -> this.openGuildBrowser(var1));
         this.add(var3, var4, "§e我的申请\n§7查看申请状态", () -> this.openMyApplications(var1));
         this.add(var3, var4, "§6创建工会\n§7填写名称、标签和简介", () -> this.openCreate(var1));
      } else {
         GuildMember var5 = this.guilds.getGuildMember(var1.getUniqueId());
         int var6 = this.guilds.getGuildMemberCount(var2.getId());
         String var7 = var5 == null ? "成员" : this.roleName(var5.getRole());
         var3.content(
            "§f工会：§a"
               + var2.getName()
               + " §7["
               + var2.getTag()
               + "]\n§f身份：§e"
               + var7
               + "  §f等级：§b"
               + var2.getLevel()
               + "\n§f成员：§b"
               + var6
               + "/"
               + var2.getMaxMembers()
               + "  §f资产：§6"
               + String.format(Locale.ROOT, "%.2f", var2.getBalance())
               + " 狗头币\n§f简介：§7"
               + this.safe(var2.getDescription())
         );
         this.add(var3, var4, "§b成员列表\n§7查看成员与职位", () -> this.openMembers(var1, var2));
         if (this.manager(var5)) {
            this.add(var3, var4, "§a入会申请\n§7审核玩家申请", () -> this.openApplications(var1, var2));
         }

         if (var5 != null && var5.getRole() == Role.LEADER) {
            this.add(var3, var4, "§d会长设置\n§7申请开关与资金权限", () -> this.openGuildSettings(var1, var2));
         }

         if (this.manager(var5)) {
            this.add(var3, var4, "§e邀请在线玩家\n§7发送加入邀请", () -> this.openInvite(var1));
         }

         this.add(var3, var4, "§d工会传送点\n§7多个命名地点", () -> this.openWarps(var1, var2, var5));
         this.add(var3, var4, "§b工会主传送点\n§7前往主传送点", () -> var1.performCommand("guild home"));
         if (this.manager(var5)) {
            this.add(var3, var4, "§a设置主传送点\n§7保存当前位置", () -> var1.performCommand("guild sethome"));
         }

         this.add(var3, var4, "§6工会经济\n§7查看资产与贡献", () -> this.openEconomy(var1));
         this.add(var3, var4, "§c退出工会\n§7会长需先转让或解散", () -> this.confirmLeave(var1));
      }

      var3.button("§7返回上一页", Type.PATH, "textures/blocks/barrier");
      var4.add(() -> var1.performCommand("dgeysermenu open main"));
      var3.validResultHandler(var2x -> this.sync(() -> {
         int var2xx = var2x.clickedButtonId();
         if (var2xx >= 0 && var2xx < var4.size()) {
            ((Runnable)var4.get(var2xx)).run();
         }
      }));
      this.send(var1, var3.build());
   }

   private void openGuildBrowser(Player var1) {
      ArrayList var2 = new ArrayList<>(this.guilds.getAllGuilds());
      var2.sort(Comparator.comparing(Guild::getName));
      Builder var3 = SimpleForm.builder().title("§a§l申请加入工会").content("§7选择工会后填写申请说明。");

      for (Guild var5 : (java.lang.Iterable<Guild>) var2) {
         boolean var6 = this.enhancements.isAcceptingApplications(var5.getId());
         var3.button((var6 ? "§f" : "§7") + var5.getName() + " §7[" + var5.getTag() + "]", Type.PATH, "textures/items/name_tag");
      }

      var3.button("§7返回", Type.PATH, "textures/blocks/barrier");
      var3.validResultHandler(var3x -> this.sync(() -> {
         int var4 = var3x.clickedButtonId();
         if (var4 == var2.size()) {
            this.openMain(var1);
         } else if (var4 >= 0 && var4 < var2.size()) {
            this.openApply(var1, (Guild)var2.get(var4));
         }
      }));
      this.send(var1, var3.build());
   }

   private void openApply(Player var1, Guild var2) {
      if (!this.enhancements.isAcceptingApplications(var2.getId())) {
         var1.sendMessage("§c该工会当前已暂停接收入会申请。");
         this.openGuildBrowser(var1);
      } else {
         CustomForm var3 = CustomForm.builder().title("§a申请加入 · " + var2.getName()).input("申请说明", "简单介绍一下自己", "").validResultHandler(var3x -> {
            String var4 = this.clean(var3x.asInput(0), 80);
            this.guilds.submitApplicationAsync(var2.getId(), var1.getUniqueId(), var1.getName(), var4).thenAccept(var2xx -> this.sync(() -> {
               var1.sendMessage(var2xx ? "§a申请已提交，请等待工会管理审核。" : "§c申请提交失败，可能已申请或已经加入工会。");
               this.openMain(var1);
            }));
         }).build();
         this.send(var1, var3);
      }
   }

   private void openMyApplications(Player var1) {
      this.guilds
         .getPlayerApplicationsAsync(var1.getUniqueId())
         .thenAccept(
            var2 -> this.sync(
               () -> {
                  StringBuilder var3 = new StringBuilder("§7你的入会申请：\n");
                  if (var2.isEmpty()) {
                     var3.append("§8暂无申请");
                  }

                  for (GuildApplication var5 : var2) {
                     Guild var6 = this.guilds.getGuildById(var5.getGuildId());
                     var3.append("\n§f")
                        .append(var6 == null ? "工会#" + var5.getGuildId() : var6.getName())
                        .append("：")
                        .append(this.statusName(var5.getStatus()));
                  }

                  SimpleForm var7 = SimpleForm.builder()
                     .title("§e§l我的申请")
                     .content(var3.toString())
                     .button("§7返回", Type.PATH, "textures/blocks/barrier")
                     .validResultHandler(var2xx -> this.sync(() -> this.openMain(var1)))
                     .build();
                  this.send(var1, var7);
               }
            )
         );
   }

   private void openApplications(Player var1, Guild var2) {
      this.guilds.getPendingApplicationsAsync(var2.getId()).thenAccept(var3 -> this.sync(() -> {
         Builder var4 = SimpleForm.builder().title("§a§l入会申请").content(var3.isEmpty() ? "§7目前没有待审核申请。" : "§7选择申请人进行审核。");

         for (GuildApplication var6 : var3) {
            var4.button("§f" + var6.getPlayerName() + "\n§7" + this.safe(var6.getMessage()), Type.PATH, "textures/items/paper");
         }

         var4.button("§7返回", Type.PATH, "textures/blocks/barrier");
         var4.validResultHandler(var4x -> this.sync(() -> {
            int var5 = var4x.clickedButtonId();
            if (var5 == var3.size()) {
               this.openMain(var1);
            } else if (var5 >= 0 && var5 < var3.size()) {
               this.openApplicationDecision(var1, var2, (GuildApplication)var3.get(var5));
            }
         }));
         this.send(var1, var4.build());
      }));
   }

   private void openApplicationDecision(Player var1, Guild var2, GuildApplication var3) {
      SimpleForm var4 = SimpleForm.builder()
         .title("§e审核 · " + var3.getPlayerName())
         .content("§f申请说明：§7" + this.safe(var3.getMessage()))
         .button("§a通过", Type.PATH, "textures/items/emerald")
         .button("§c拒绝", Type.PATH, "textures/items/redstone_dust")
         .button("§7返回", Type.PATH, "textures/blocks/barrier")
         .validResultHandler(var4x -> {
            int var5 = var4x.clickedButtonId();
            if (var5 == 2) {
               this.sync(() -> this.openApplications(var1, var2));
            } else {
               ApplicationStatus var6 = var5 == 0 ? ApplicationStatus.APPROVED : ApplicationStatus.REJECTED;
               this.guilds.processApplicationAsync(var3.getId(), var6, var1.getUniqueId()).thenAccept(var3xx -> this.sync(() -> {
                  var1.sendMessage(var3xx ? "§a申请已处理。" : "§c处理失败，请稍后重试。");
                  this.openApplications(var1, var2);
               }));
            }
         })
         .build();
      this.send(var1, var4);
   }

   private void openMembers(Player var1, Guild var2) {
      this.guilds.getGuildMembersAsync(var2.getId()).thenAccept(var3 -> this.sync(() -> {
         var3.sort(Comparator.comparingInt(var0 -> var0.getRole().ordinal()));
         Builder var4 = SimpleForm.builder().title("§b§l成员列表").content("§7共 " + var3.size() + " 名成员；在线玩家以绿色显示。");

         for (GuildMember var6 : var3) {
            boolean var7 = Bukkit.getPlayer(var6.getPlayerUuid()) != null;
            var4.button((var7 ? "§a" : "§7") + var6.getPlayerName() + "\n§e" + this.roleName(var6.getRole()), Type.PATH, "textures/items/name_tag");
         }

         var4.button("§7返回", Type.PATH, "textures/blocks/barrier");
         var4.validResultHandler(var4x -> this.sync(() -> {
            int var5 = var4x.clickedButtonId();
            if (var5 == var3.size()) {
               this.openMain(var1);
            } else if (var5 >= 0 && var5 < var3.size()) {
               this.openMemberManage(var1, var2, (GuildMember)var3.get(var5));
            }
         }));
         this.send(var1, var4.build());
      }));
   }

   private void openMemberManage(Player var1, Guild var2, GuildMember var3) {
      GuildMember var4 = this.guilds.getGuildMember(var1.getUniqueId());
      if (var4 != null && var4.getRole() == Role.LEADER && var3.getRole() != Role.LEADER) {
         SimpleForm var5 = SimpleForm.builder()
            .title("§e管理 · " + var3.getPlayerName())
            .content("§f当前职位：§e" + this.roleName(var3.getRole()))
            .button(var3.getRole() == Role.MEMBER ? "§a设为管理员" : "§e降为普通成员", Type.PATH, "textures/items/name_tag")
            .button("§c移出工会", Type.PATH, "textures/items/redstone_dust")
            .button("§7返回", Type.PATH, "textures/blocks/barrier")
            .validResultHandler(
               var4x -> {
                  int var5x = var4x.clickedButtonId();
                  if (var5x == 2) {
                     this.sync(() -> this.openMembers(var1, var2));
                  } else {
                     CompletableFuture var6 = var5x == 0
                        ? this.guilds
                           .updateMemberRoleAsync(var3.getPlayerUuid(), var3.getRole() == Role.MEMBER ? Role.OFFICER : Role.MEMBER, var1.getUniqueId())
                        : this.guilds.removeGuildMemberAsync(var3.getPlayerUuid(), var1.getUniqueId());
                     var6.thenAccept(var3xx -> this.sync(() -> {
                        var1.sendMessage(Boolean.TRUE.equals(var3xx) ? "§a操作成功。" : "§c操作失败。");
                        this.openMembers(var1, var2);
                     }));
                  }
               }
            )
            .build();
         this.send(var1, var5);
      } else {
         var1.sendMessage("§7只有会长可以调整成员职位。");
         this.openMembers(var1, var2);
      }
   }

   private void openCreate(Player var1) {
      CustomForm var2 = CustomForm.builder()
         .title("§6§l创建工会")
         .input("工会名称", "2-16个字符", "")
         .input("工会标签", "最多6个字符", "")
         .input("工会简介", "可留空", "")
         .validResultHandler(var2x -> this.sync(() -> {
            String var3 = this.clean(var2x.asInput(0), 16);
            String var4 = this.clean(var2x.asInput(1), 6);
            String var5 = this.clean(var2x.asInput(2), 80);
            if (var3.length() < 2) {
               var1.sendMessage("§c工会名称至少2个字符。");
               this.openCreate(var1);
            } else {
               var1.performCommand("guild create \"" + var3 + "\" \"" + var4 + "\" \"" + var5 + "\"");
            }
         }))
         .build();
      this.send(var1, var2);
   }

   private void openInvite(Player var1) {
      List var2 = Bukkit.getOnlinePlayers().stream().filter(var2x -> !var2x.equals(var1) && this.guilds.getPlayerGuild(var2x.getUniqueId()) == null).toList();
      Builder var3 = SimpleForm.builder().title("§e§l邀请在线玩家").content(var2.isEmpty() ? "§7当前没有可邀请的在线玩家。" : "§7选择玩家发送邀请。");

      for (Player var5 : (java.lang.Iterable<Player>) var2) {
         var3.button("§f" + var5.getName(), Type.PATH, "textures/items/name_tag");
      }

      var3.button("§7返回", Type.PATH, "textures/blocks/barrier");
      var3.validResultHandler(var3x -> this.sync(() -> {
         int var4 = var3x.clickedButtonId();
         if (var4 == var2.size()) {
            this.openMain(var1);
         } else if (var4 >= 0 && var4 < var2.size()) {
            var1.performCommand("guild invite " + ((Player)var2.get(var4)).getName());
         }
      }));
      this.send(var1, var3.build());
   }

   private void openEconomy(Player var1) {
      Guild var2 = this.guilds.getPlayerGuild(var1.getUniqueId());
      GuildMember var3 = this.guilds.getGuildMember(var1.getUniqueId());
      if (var2 != null && var3 != null) {
         boolean var4 = this.enhancements.isWithdrawalEnabled(var2.getId(), var3.getRole());
         String[] var5 = var4 ? new String[]{"查看资产", "存入狗头币", "取出狗头币"} : new String[]{"查看资产", "存入狗头币"};
         String var6 = var3.getRole() == Role.LEADER ? "不限" : String.format(Locale.ROOT, "%.2f", this.enhancements.remainingToday(var2.getId(), var3));
         CustomForm var7 = CustomForm.builder()
            .title("§6§l工会经济")
            .label("§f工会资产：§6" + String.format(Locale.ROOT, "%.2f", var2.getBalance()) + " 狗头币\n§f今日还可取：§e" + var6)
            .dropdown("操作", var5)
            .input("金额", "填写正数", "0")
            .validResultHandler(var2x -> this.sync(() -> {
               int var3x = var2x.asDropdown(1);
               String var4x = var2x.asInput(2).trim();
               if (var3x == 0) {
                  var1.performCommand("guild economy info");
               } else if (var3x == 1) {
                  var1.performCommand("guild economy deposit " + var4x);
               } else {
                  try {
                     double var5x = Double.parseDouble(var4x);
                     this.enhancements.requestWithdraw(var1, var5x, () -> this.openEconomy(var1));
                  } catch (NumberFormatException var7x) {
                     var1.sendMessage("§c请输入有效金额。");
                     this.openEconomy(var1);
                  }
               }
            }))
            .build();
         this.send(var1, var7);
      } else {
         this.openMain(var1);
      }
   }

   private void openGuildSettings(Player var1, Guild var2) {
      GuildMember var3 = this.guilds.getGuildMember(var1.getUniqueId());
      if (var3 != null && var3.getRole() == Role.LEADER) {
         boolean var4 = this.enhancements.isAcceptingApplications(var2.getId());
         boolean var5 = this.enhancements.isWithdrawalEnabled(var2.getId(), Role.OFFICER);
         boolean var6 = this.enhancements.isWithdrawalEnabled(var2.getId(), Role.MEMBER);
         CustomForm var7 = CustomForm.builder()
            .title("§d§l会长设置")
            .toggle("接收新的入会申请", var4)
            .toggle("允许管理员取款", var5)
            .input("管理员每日额度", "例如 2000", String.format(Locale.ROOT, "%.0f", this.enhancements.dailyLimit(var2.getId(), Role.OFFICER)))
            .toggle("允许普通成员取款", var6)
            .input("普通成员每日额度", "例如 500", String.format(Locale.ROOT, "%.0f", this.enhancements.dailyLimit(var2.getId(), Role.MEMBER)))
            .validResultHandler(var3x -> this.sync(() -> {
               try {
                  double var4x = Math.max(0.0, Double.parseDouble(var3x.asInput(2).trim()));
                  double var6x = Math.max(0.0, Double.parseDouble(var3x.asInput(4).trim()));
                  this.enhancements.setAcceptingApplications(var2, var3x.asToggle(0));
                  this.enhancements.setWithdrawalEnabled(var2.getId(), Role.OFFICER, var3x.asToggle(1));
                  this.enhancements.setDailyLimit(var2.getId(), Role.OFFICER, var4x);
                  this.enhancements.setWithdrawalEnabled(var2.getId(), Role.MEMBER, var3x.asToggle(3));
                  this.enhancements.setDailyLimit(var2.getId(), Role.MEMBER, var6x);
                  var1.sendMessage("§a工会策略已保存。");
                  this.openMain(var1);
               } catch (NumberFormatException var8) {
                  var1.sendMessage("§c每日额度必须是大于等于 0 的数字。");
                  this.openGuildSettings(var1, var2);
               }
            }))
            .build();
         this.send(var1, var7);
      } else {
         var1.sendMessage("§c只有会长可以修改工会策略。");
         this.openMain(var1);
      }
   }

   private void confirmLeave(Player var1) {
      SimpleForm var2 = SimpleForm.builder()
         .title("§c确认退出工会")
         .content("§7退出后需重新申请才能加入。")
         .button("§c确认退出", Type.PATH, "textures/items/redstone_dust")
         .button("§a取消", Type.PATH, "textures/blocks/barrier")
         .validResultHandler(var2x -> this.sync(() -> {
            if (var2x.clickedButtonId() == 0) {
               var1.performCommand("guild leave");
            } else {
               this.openMain(var1);
            }
         }))
         .build();
      this.send(var1, var2);
   }

   private void openWarps(Player var1, Guild var2, GuildMember var3) {
      List var4 = this.warpNames(var2.getId());
      Builder var5 = SimpleForm.builder().title("§d§l工会传送点").content("§7工会可保存5个命名传送点，目前 " + var4.size() + "/5。");
      ArrayList var6 = new ArrayList();

      for (String var8 : (java.lang.Iterable<String>) var4) {
         this.add(var5, var6, "§f" + var8 + "\n§7点击传送", () -> this.teleportWarp(var1, var2.getId(), var8));
      }

      if (this.manager(var3) && var4.size() < 5) {
         this.add(var5, var6, "§a新增传送点\n§7保存当前位置", () -> this.openSetWarp(var1, var2));
      }

      if (this.manager(var3) && !var4.isEmpty()) {
         this.add(var5, var6, "§c删除传送点\n§7管理已有地点", () -> this.openDeleteWarp(var1, var2));
      }

      this.add(var5, var6, "§7返回", () -> this.openMain(var1));
      var5.validResultHandler(var2x -> this.sync(() -> {
         int var2xx = var2x.clickedButtonId();
         if (var2xx >= 0 && var2xx < var6.size()) {
            ((Runnable)var6.get(var2xx)).run();
         }
      }));
      this.send(var1, var5.build());
   }

   private void openSetWarp(Player var1, Guild var2) {
      CustomForm var3 = CustomForm.builder().title("§a新增工会传送点").input("名称", "例如：大厅、矿区", "大厅").validResultHandler(var3x -> this.sync(() -> {
         String var4 = this.clean(var3x.asInput(0), 16);
         if (!var4.isBlank() && !var4.contains(".")) {
            this.setWarpLocation("guilds." + var2.getId() + "." + var4, var1.getLocation());
            this.saveWarps();
            var1.sendMessage("§a已保存工会传送点：" + var4);
            this.openWarps(var1, var2, this.guilds.getGuildMember(var1.getUniqueId()));
         } else {
            var1.sendMessage("§c名称不能为空且不能包含英文句点。");
            this.openSetWarp(var1, var2);
         }
      })).build();
      this.send(var1, var3);
   }

   private void openDeleteWarp(Player var1, Guild var2) {
      List var3 = this.warpNames(var2.getId());
      Builder var4 = SimpleForm.builder().title("§c§l删除工会传送点").content("§7删除后无法撤销。");

      for (String var6 : (java.lang.Iterable<String>) var3) {
         var4.button("§c删除 " + var6, Type.PATH, "textures/items/redstone_dust");
      }

      var4.button("§7返回", Type.PATH, "textures/blocks/barrier");
      var4.validResultHandler(var4x -> this.sync(() -> {
         int var5 = var4x.clickedButtonId();
         if (var5 == var3.size()) {
            this.openWarps(var1, var2, this.guilds.getGuildMember(var1.getUniqueId()));
         } else {
            if (var5 >= 0 && var5 < var3.size()) {
               this.warps.set("guilds." + var2.getId() + "." + (String)var3.get(var5), null);
               this.saveWarps();
               this.openDeleteWarp(var1, var2);
            }
         }
      }));
      this.send(var1, var4.build());
   }

   private void teleportWarp(Player var1, int var2, String var3) {
      Location var4 = this.getWarpLocation("guilds." + var2 + "." + var3);
      if (var4 != null && var4.getWorld() != null) {
         var1.sendMessage("§e5秒后传送到 §f" + var3 + "§e，请勿移动。");
         Location var5 = var1.getLocation();
         Bukkit.getScheduler().runTaskLater(this, () -> {
            if (var1.isOnline()) {
               if (var1.getWorld().equals(var5.getWorld()) && !(var1.getLocation().distanceSquared(var5) > 0.25)) {
                  var1.teleportAsync(var4);
               } else {
                  var1.sendMessage("§c你移动了，传送已取消。");
               }
            }
         }, 100L);
      } else {
         var1.sendMessage("§c该传送点世界未加载。");
      }
   }

   private List<String> warpNames(int var1) {
      ConfigurationSection var2 = this.warps.getConfigurationSection("guilds." + var1);
      return var2 == null ? new ArrayList<>() : new ArrayList<>(var2.getKeys(false));
   }

   private void saveWarps() {
      this.saveYamlAsync(this.warps, this.warpFile, "guild-warps");
   }

   private void loadWarps() {
      this.warps = new YamlConfiguration();
      if (this.warpFile.isFile()) {
         try {
            String var1 = Files.readString(this.warpFile.toPath(), StandardCharsets.UTF_8);
            boolean var2 = var1.contains("==: org.bukkit.Location") || var1.contains("world_key:");
            if (var2) {
               var1 = var1.replaceAll("(?m)^(\\s*)==:\\s*org\\.bukkit\\.Location\\s*$", "$1format: plain-location-v2")
                  .replaceAll("(?m)^(\\s*)world_key:", "$1world-key:");
            }

            this.warps.loadFromString(var1);
            if (var2) {
               this.saveYamlNow(this.warps, this.warpFile);
               this.getLogger().info("已将工会传送点升级为延迟解析的安全格式。");
            }
         } catch (IOException | InvalidConfigurationException var3) {
            throw new IllegalStateException("读取工会传送点失败", var3);
         }
      }
   }

   private void setWarpLocation(String var1, Location var2) {
      this.warps.set(var1, null);
      this.warps.set(var1 + ".format", "plain-location-v2");
      this.warps.set(var1 + ".world", var2.getWorld().getName());
      this.warps.set(var1 + ".world-key", var2.getWorld().getKey().toString());
      this.warps.set(var1 + ".x", var2.getX());
      this.warps.set(var1 + ".y", var2.getY());
      this.warps.set(var1 + ".z", var2.getZ());
      this.warps.set(var1 + ".yaw", var2.getYaw());
      this.warps.set(var1 + ".pitch", var2.getPitch());
   }

   private Location getWarpLocation(String var1) {
      if (this.warps.get(var1) instanceof Location var7) {
         return var7;
      } else {
         ConfigurationSection var3 = this.warps.getConfigurationSection(var1);
         if (var3 == null) {
            return null;
         }

         World var4 = null;
         String var5 = var3.getString("world", "");
         if (!var5.isBlank()) {
            var4 = Bukkit.getWorld(var5);
         }

         if (var4 == null) {
            NamespacedKey var6 = NamespacedKey.fromString(var3.getString("world-key", ""));
            if (var6 != null) {
               var4 = Bukkit.getWorld(var6);
            }
         }

         return var4 == null
            ? null
            : new Location(var4, var3.getDouble("x"), var3.getDouble("y"), var3.getDouble("z"), (float)var3.getDouble("yaw"), (float)var3.getDouble("pitch"));
      }
   }

   private void add(Builder var1, List<Runnable> var2, String var3, Runnable var4) {
      String var5 = var3.split("\\n", 2)[0];
      String var6 = var5.contains("返回")
         ? "textures/blocks/barrier"
         : (
            var5.contains("申请")
               ? "textures/items/paper"
               : (
                  var5.contains("创建")
                     ? "textures/items/name_tag"
                     : (
                        !var5.contains("成员") && !var5.contains("邀请")
                           ? (
                              var5.contains("传送")
                                 ? "textures/items/ender_pearl"
                                 : (
                                    var5.contains("经济")
                                       ? "textures/items/emerald"
                                       : (
                                          var5.contains("设置")
                                             ? "textures/items/repeater"
                                             : (var5.contains("退出") ? "textures/items/redstone_dust" : "textures/items/book_normal")
                                       )
                                 )
                           )
                           : "textures/items/name_tag"
                     )
               )
         );
      var1.button(var5, Type.PATH, var6);
      var2.add(var4);
   }

   private boolean manager(GuildMember var1) {
      return var1 != null && (var1.getRole() == Role.LEADER || var1.getRole() == Role.OFFICER);
   }

   private String roleName(Role var1) {
      return var1 == Role.LEADER ? "会长" : (var1 == Role.OFFICER ? "管理员" : "成员");
   }

   private String statusName(ApplicationStatus var1) {
      return var1 == ApplicationStatus.PENDING ? "§e待审核" : (var1 == ApplicationStatus.APPROVED ? "§a已通过" : "§c已拒绝");
   }

   private String clean(String var1, int var2) {
      if (var1 == null) {
         return "";
      }

      String var3;
      return (var3 = var1.replace('§', ' ').replace('"', ' ').replace('\n', ' ').replace('\r', ' ').trim()).length() > var2 ? var3.substring(0, var2) : var3;
   }

   private String safe(String var1) {
      return var1 != null && !var1.isBlank() ? var1 : "暂无";
   }

   private boolean isBedrock(Player var1) {
      try {
         return FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (Throwable var3) {
         return false;
      }
   }

   private void sync(Runnable var1) {
      Bukkit.getScheduler().runTask(this, var1);
   }

   private void send(Player var1, Form var2) {
      FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var2);
   }
}
