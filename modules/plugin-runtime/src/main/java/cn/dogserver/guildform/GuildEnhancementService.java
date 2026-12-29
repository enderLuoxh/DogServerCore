package cn.dogserver.guildform;

import cn.dogserver.core.DogServerCore;
import com.guild.GuildPlugin;
import com.guild.models.Guild;
import com.guild.models.GuildMember;
import com.guild.models.GuildApplication.ApplicationStatus;
import com.guild.models.GuildMember.Role;
import com.guild.services.GuildService;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

final class GuildEnhancementService implements Listener {
   private static final double[] LIMIT_STEPS = new double[]{0.0, 100.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0, 50000.0};
   private final DogServerCore core;
   private final Plugin owner;
   private final GuildPlugin guildPlugin;
   private final GuildService guilds;
   private final File policyFile;
   private final Object policyLock = new Object();
   private final Object writeLock = new Object();
   private final ConcurrentHashMap<Integer, CompletableFuture<Void>> withdrawalChains = new ConcurrentHashMap<>();
   private final AtomicBoolean enforcingApplications = new AtomicBoolean();
   private final AtomicLong policyGeneration = new AtomicLong();
   private YamlConfiguration policy;
   private static final String APPLICATION_JOB_ID = "guild-closed-applications";

   GuildEnhancementService(DogServerCore var1, Plugin var2, GuildPlugin var3, GuildService var4, File var5) {
      this.core = var1;
      this.owner = var2;
      this.guildPlugin = var3;
      this.guilds = var4;
      this.policyFile = new File(var5, "policies.yml");
      this.load();
   }

   void start() {
      Bukkit.getPluginManager().registerEvents(this, this.owner);
      this.core.kernel().onSecondGrid("bedrock-guild-form", "guild-closed-applications", 200L, this::enforceClosedApplications);
   }

   void close() {
      this.core.kernel().cancel("bedrock-guild-form", "guild-closed-applications");
      this.saveNow();
   }

   boolean isAcceptingApplications(int var1) {
      synchronized (this.policyLock) {
         return this.policy.getBoolean(this.guildPath(var1) + ".applications-open", true);
      }
   }

   void setAcceptingApplications(Guild var1, boolean var2) {
      synchronized (this.policyLock) {
         String var4 = this.guildPath(var1.getId());
         this.policy.set(var4 + ".name", var1.getName());
         this.policy.set(var4 + ".applications-open", var2);
         this.policy.set(var4 + ".applications-closed-at", var2 ? null : LocalDateTime.now().toString());
      }

      this.saveAsync();
   }

   boolean isWithdrawalEnabled(int var1, Role var2) {
      if (var2 == Role.LEADER) {
         return true;
      }

      synchronized (this.policyLock) {
         return this.policy.getBoolean(this.guildPath(var1) + ".withdraw." + this.roleKey(var2) + ".enabled", false);
      }
   }

   void setWithdrawalEnabled(int var1, Role var2, boolean var3) {
      if (var2 != Role.LEADER) {
         synchronized (this.policyLock) {
            this.policy.set(this.guildPath(var1) + ".withdraw." + this.roleKey(var2) + ".enabled", var3);
         }

         this.saveAsync();
      }
   }

   double dailyLimit(int var1, Role var2) {
      if (var2 == Role.LEADER) {
         return Double.POSITIVE_INFINITY;
      }

      double var3 = var2 == Role.OFFICER ? 2000.0 : 500.0;
      synchronized (this.policyLock) {
         return Math.max(0.0, this.policy.getDouble(this.guildPath(var1) + ".withdraw." + this.roleKey(var2) + ".daily-limit", var3));
      }
   }

   void setDailyLimit(int var1, Role var2, double var3) {
      if (var2 != Role.LEADER) {
         synchronized (this.policyLock) {
            this.policy.set(this.guildPath(var1) + ".withdraw." + this.roleKey(var2) + ".daily-limit", Math.max(0.0, var3));
         }

         this.saveAsync();
      }
   }

   double withdrawnToday(int var1, UUID var2) {
      synchronized (this.policyLock) {
         return Math.max(0.0, this.policy.getDouble(this.usagePath(var1, var2), 0.0));
      }
   }

   double remainingToday(int var1, GuildMember var2) {
      return var2 != null && var2.getRole() != Role.LEADER
         ? Math.max(0.0, this.dailyLimit(var1, var2.getRole()) - this.withdrawnToday(var1, var2.getPlayerUuid()))
         : Double.POSITIVE_INFINITY;
   }

   void requestWithdraw(Player var1, double var2, Runnable var4) {
      if (Double.isFinite(var2) && !(var2 <= 0.0)) {
         Guild var5 = this.guilds.getPlayerGuild(var1.getUniqueId());
         GuildMember var6 = this.guilds.getGuildMember(var1.getUniqueId());
         if (var5 != null && var6 != null) {
            if (!this.isWithdrawalEnabled(var5.getId(), var6.getRole())) {
               var1.sendMessage("§c会长尚未允许你的职级从工会资产中取款。");
            } else {
               double var7 = this.remainingToday(var5.getId(), var6);
               if (var2 > var7) {
                  var1.sendMessage("§c超过今日可取额度，当前还可取 " + this.money(var7) + " 狗头币。");
               } else {
                  int var9 = var5.getId();
                  this.withdrawalChains.compute(var9, (var6x, var7x) -> {
                     CompletableFuture var8 = var7x == null ? CompletableFuture.completedFuture(null) : var7x.handle((var0, var1xx) -> null);
                     CompletableFuture var9x = var8.thenCompose(var5xx -> this.performWithdraw(var1, var9, var2));
                     var9x.whenComplete((var4x, var5xx) -> {
                        this.withdrawalChains.remove(var9, var9x);
                        if (var4 != null) {
                           this.sync(var4);
                        }
                     });
                     return var9x;
                  });
               }
            }
         } else {
            var1.sendMessage("§c你尚未加入工会。");
         }
      } else {
         var1.sendMessage("§c请输入大于 0 的有效金额。");
      }
   }

   private CompletableFuture<Void> performWithdraw(Player var1, int var2, double var3) {
      UUID var5 = var1.getUniqueId();
      String var6 = var1.getName();
      return this.guilds
         .getGuildByIdAsync(var2)
         .thenCompose(var6x -> this.onMainThread(() -> this.prepareWithdraw(var5, var6, var6x, var2, var3)))
         .thenCompose(
            var4 -> var4 == null
               ? CompletableFuture.completedFuture(null)
               : this.guilds
                  .updateGuildBalanceAsync(var2, var4.newBalance(), var5.toString(), var6)
                  .handle((var0, var1xx) -> new GuildEnhancementService.BalanceUpdate(Boolean.TRUE.equals(var0), var1xx))
                  .thenCompose(var2xx -> this.onMainThread(() -> {
                     if (var2xx.error() != null) {
                        this.core.getLogger().warning("[工会增强] 更新工会余额失败: " + rootMessage(var2xx.error()));
                     }

                     this.finishWithdraw(var4, var2xx.error() == null && var2xx.updated());
                     return (Void)null;
                  }))
         )
         .exceptionally(var2x -> {
            this.core.getLogger().warning("[工会增强] 取款失败: " + rootMessage(var2x));
            this.sync(() -> {
               Player var1xx = Bukkit.getPlayer(var5);
               if (var1xx != null) {
                  var1xx.sendMessage("§c工会取款失败，请稍后重试。");
               }
            });
            return null;
         });
   }

   private GuildEnhancementService.PreparedWithdraw prepareWithdraw(UUID var1, String var2, Guild var3, int var4, double var5) {
      Player var7 = Bukkit.getPlayer(var1);
      if (var3 != null && var7 != null && var7.isOnline()) {
         GuildMember var8 = this.guilds.getGuildMember(var1);
         if (var8 == null || var8.getGuildId() != var4) {
            var7.sendMessage("§c你的工会身份已发生变化，取款已取消。");
            return null;
         } else if (!this.isWithdrawalEnabled(var4, var8.getRole())) {
            var7.sendMessage("§c当前职级没有工会取款权限。");
            return null;
         } else {
            double var9 = this.remainingToday(var4, var8);
            if (var5 > var9) {
               var7.sendMessage("§c超过今日可取额度，当前还可取 " + this.money(var9) + " 狗头币。");
               return null;
            } else if (var3.getBalance() < var5) {
               var7.sendMessage("§c工会资产不足。");
               return null;
            } else if (!this.guildPlugin.getEconomyManager().deposit(var7, var5)) {
               var7.sendMessage("§c狗头币发放失败，本次没有扣除工会资产。");
               return null;
            } else {
               return new GuildEnhancementService.PreparedWithdraw(var7, var1, var2, var3, var4, var5, var3.getBalance() - var5);
            }
         }
      } else {
         return null;
      }
   }

   private void finishWithdraw(GuildEnhancementService.PreparedWithdraw var1, boolean var2) {
      Player var3 = var1.player();
      if (!var2) {
         boolean var5 = this.guildPlugin.getEconomyManager().withdraw(var3, var1.amount());
         if (var5) {
            if (var3.isOnline()) {
               var3.sendMessage("§c更新工会资产失败，狗头币已回退。");
            }
         } else {
            this.core.getLogger().severe("[工会增强] 玩家 " + var1.playerName() + " 的取款回退失败，请人工核查 " + this.money(var1.amount()) + " 狗头币。");
            if (var3.isOnline()) {
               var3.sendMessage("§c更新工会资产失败且狗头币回退异常，请立即联系管理员。");
            }
         }
      } else {
         Guild var4 = var1.guild();
         var4.setBalance(var1.newBalance());
         this.guildPlugin.getGuildInvestmentService().recordWithdraw(var1.guildId(), var1.playerId(), var1.amount());
         this.guilds.notifyEconomyWithdraw(var1.guildId(), var4.getName(), var1.playerId(), var1.playerName(), var1.amount());
         this.addUsage(var1.guildId(), var1.playerId(), var1.amount());
         if (var3.isOnline()) {
            var3.sendMessage("§a已从工会取出 §e" + this.money(var1.amount()) + " §a狗头币。");
         }
      }
   }

   private <T> CompletableFuture<T> onMainThread(Callable<T> var1) {
      CompletableFuture var2 = new CompletableFuture();
      this.sync(() -> {
         try {
            var2.complete(var1.call());
         } catch (Throwable var3) {
            var2.completeExceptionally(var3);
         }
      });
      return var2;
   }

   private static String rootMessage(Throwable var0) {
      Throwable var1 = var0;

      while (var1.getCause() != null) {
         var1 = var1.getCause();
      }

      return var1.getMessage() == null ? var1.getClass().getSimpleName() : var1.getMessage();
   }

   private void addUsage(int var1, UUID var2, double var3) {
      synchronized (this.policyLock) {
         String var6 = this.usagePath(var1, var2);
         this.policy.set(var6, this.policy.getDouble(var6, 0.0) + var3);
         this.cleanupOldUsage();
      }

      this.saveAsync();
   }

   void openJavaMain(Player var1) {
      Guild var2 = this.guilds.getPlayerGuild(var1.getUniqueId());
      GuildEnhancementService.JavaMenuHolder var3 = new GuildEnhancementService.JavaMenuHolder();
      Inventory var4 = Bukkit.createInventory(var3, 27, "§0工会与联盟");
      var3.inventory = var4;
      this.fill(var4);
      if (var2 == null) {
         this.put(var4, var3, 11, Material.WRITABLE_BOOK, "§a浏览并申请加入工会", List.of("§7查看开放申请的工会", "§7关闭申请的工会会明确标记"), this::openJavaBrowser);
         this.put(var4, var3, 15, Material.OAK_SIGN, "§6创建工会", List.of("§7打开原工会创建界面"), var0 -> var0.performCommand("guild"));
      } else {
         GuildMember var5 = this.guilds.getGuildMember(var1.getUniqueId());
         this.put(
            var4,
            var3,
            4,
            Material.PLAYER_HEAD,
            "§a" + var2.getName() + " §7[" + var2.getTag() + "]",
            List.of(
               "§7身份：§e" + this.roleName(var5 == null ? null : var5.getRole()),
               "§7资产：§6" + this.money(var2.getBalance()) + " 狗头币",
               "§7入会申请：" + (this.isAcceptingApplications(var2.getId()) ? "§a开放" : "§c关闭")
            ),
            null
         );
         this.put(var4, var3, 10, Material.SHIELD, "§b完整工会管理", List.of("§7成员、申请、关系、日志等原有功能"), var0 -> var0.performCommand("guild"));
         this.put(var4, var3, 12, Material.WRITABLE_BOOK, "§e入会申请", List.of("§7查看和审核待处理申请"), var0 -> var0.performCommand("guild applications"));
         this.put(var4, var3, 14, Material.GOLD_INGOT, "§6工会经济", List.of("§7存入、取出和查看每日额度"), this::openJavaEconomy);
         if (var5 != null && var5.getRole() == Role.LEADER) {
            this.put(var4, var3, 16, Material.COMPARATOR, "§d会长设置", List.of("§7申请开关", "§7管理员/成员取款权限与额度"), this::openJavaSettings);
         }
      }

      this.put(var4, var3, 22, Material.BARRIER, "§7返回上一页", List.of(), var0 -> var0.performCommand("dgeysermenu open main"));
      var1.openInventory(var4);
   }

   private void openJavaBrowser(Player var1) {
      var var2 = new ArrayList<>(this.guilds.getAllGuilds());
      var2.sort((var0, var1x) -> var0.getName().compareToIgnoreCase(var1x.getName()));
      GuildEnhancementService.JavaMenuHolder var3 = new GuildEnhancementService.JavaMenuHolder();
      Inventory var4 = Bukkit.createInventory(var3, 54, "§0浏览工会并申请");
      var3.inventory = var4;
      this.fill(var4);
      int var5 = 0;

      for (Guild var7 : (java.lang.Iterable<Guild>) var2) {
         while (var5 < 45 && var5 % 9 == 8) {
            var5++;
         }

         if (var5 >= 45) {
            break;
         }

         boolean var8 = this.isAcceptingApplications(var7.getId());
         this.put(
            var4,
            var3,
            var5++,
            var8 ? Material.LIME_BANNER : Material.GRAY_BANNER,
            (var8 ? "§a" : "§7") + var7.getName() + " §8[" + var7.getTag() + "]",
            List.of(
               "§7成员：" + this.guilds.getGuildMemberCount(var7.getId()) + "/" + var7.getMaxMembers(),
               "§7" + this.safe(var7.getDescription()),
               var8 ? "§e点击提交入会申请" : "§c该工会暂不接收入会申请"
            ),
            var8 ? var2x -> this.submitJavaApplication(var2x, var7) : var0 -> var0.sendMessage("§c该工会当前已关闭入会申请。")
         );
      }

      this.put(var4, var3, 49, Material.BARRIER, "§7返回上一页", List.of(), this::openJavaMain);
      var1.openInventory(var4);
   }

   private void submitJavaApplication(Player var1, Guild var2) {
      if (!this.isAcceptingApplications(var2.getId())) {
         var1.sendMessage("§c该工会当前已关闭入会申请。");
      } else {
         this.guilds.submitApplicationAsync(var2.getId(), var1.getUniqueId(), var1.getName(), "").thenAccept(var2x -> this.sync(() -> {
            var1.sendMessage(Boolean.TRUE.equals(var2x) ? "§a申请已提交，请等待工会管理审核。" : "§c提交失败，你可能已经申请过该工会。");
            this.openJavaMain(var1);
         }));
      }
   }

   private void openJavaEconomy(Player var1) {
      Guild var2 = this.guilds.getPlayerGuild(var1.getUniqueId());
      GuildMember var3 = this.guilds.getGuildMember(var1.getUniqueId());
      if (var2 != null && var3 != null) {
         GuildEnhancementService.JavaMenuHolder var4 = new GuildEnhancementService.JavaMenuHolder();
         Inventory var5 = Bukkit.createInventory(var4, 27, "§0工会经济");
         var4.inventory = var5;
         this.fill(var5);
         double var6 = this.remainingToday(var2.getId(), var3);
         this.put(
            var5,
            var4,
            4,
            Material.GOLD_BLOCK,
            "§6工会资产",
            List.of("§f" + this.money(var2.getBalance()) + " 狗头币", var3.getRole() == Role.LEADER ? "§7会长取款不设每日额度" : "§7今日还可取：§e" + this.money(var6)),
            null
         );
         this.put(var5, var4, 10, Material.HOPPER, "§a存入狗头币", List.of("§7打开原工会经济菜单"), var0 -> var0.performCommand("guild economy"));
         this.put(
            var5,
            var4,
            12,
            Material.GOLD_NUGGET,
            "§e取出 100",
            this.withdrawLore(var2, var3, 100.0),
            var1x -> this.requestWithdraw(var1x, 100.0, () -> this.openJavaEconomy(var1x))
         );
         this.put(
            var5,
            var4,
            13,
            Material.GOLD_INGOT,
            "§e取出 500",
            this.withdrawLore(var2, var3, 500.0),
            var1x -> this.requestWithdraw(var1x, 500.0, () -> this.openJavaEconomy(var1x))
         );
         this.put(
            var5,
            var4,
            14,
            Material.GOLD_BLOCK,
            "§e取出 1000",
            this.withdrawLore(var2, var3, 1000.0),
            var1x -> this.requestWithdraw(var1x, 1000.0, () -> this.openJavaEconomy(var1x))
         );
         this.put(var5, var4, 16, Material.BARRIER, "§7返回上一页", List.of(), this::openJavaMain);
         var1.openInventory(var5);
      } else {
         this.openJavaMain(var1);
      }
   }

   private List<String> withdrawLore(Guild var1, GuildMember var2, double var3) {
      return !this.isWithdrawalEnabled(var1.getId(), var2.getRole()) ? List.of("§c当前职级未开放取款") : List.of("§7点击从工会取出 §e" + this.money(var3) + " 狗头币");
   }

   private void openJavaSettings(Player var1) {
      Guild var2 = this.guilds.getPlayerGuild(var1.getUniqueId());
      GuildMember var3 = this.guilds.getGuildMember(var1.getUniqueId());
      if (var2 != null && var3 != null && var3.getRole() == Role.LEADER) {
         GuildEnhancementService.JavaMenuHolder var4 = new GuildEnhancementService.JavaMenuHolder();
         Inventory var5 = Bukkit.createInventory(var4, 27, "§0会长设置");
         var4.inventory = var5;
         this.fill(var5);
         boolean var6 = this.isAcceptingApplications(var2.getId());
         this.put(
            var5,
            var4,
            10,
            var6 ? Material.LIME_DYE : Material.GRAY_DYE,
            "§e入会申请： " + (var6 ? "§a开放" : "§c关闭"),
            List.of("§7点击切换", "§7关闭后不会影响此前已经提交的申请"),
            var3x -> {
               this.setAcceptingApplications(var2, !var6);
               this.openJavaSettings(var3x);
            }
         );
         this.addRoleSetting(var1, var5, var4, 12, var2, Role.OFFICER, "管理员");
         this.addRoleSetting(var1, var5, var4, 14, var2, Role.MEMBER, "普通成员");
         this.put(var5, var4, 16, Material.BARRIER, "§7返回上一页", List.of(), this::openJavaMain);
         var1.openInventory(var5);
      } else {
         var1.sendMessage("§c只有会长可以修改工会策略。");
         this.openJavaMain(var1);
      }
   }

   private void addRoleSetting(Player var1, Inventory var2, GuildEnhancementService.JavaMenuHolder var3, int var4, Guild var5, Role var6, String var7) {
      boolean var8 = this.isWithdrawalEnabled(var5.getId(), var6);
      double var9 = this.dailyLimit(var5.getId(), var6);
      this.put(
         var2,
         var3,
         var4,
         var8 ? Material.LIME_DYE : Material.RED_DYE,
         "§e" + var7 + "取款： " + (var8 ? "§a允许" : "§c禁止"),
         List.of("§7每日额度：§e" + this.money(var9), "§7左键：切换允许/禁止", "§7右键：切换每日额度"),
         var0 -> {}
      );
      var3.specialClicks.put(var4, var7x -> {
         if (var7x.isRightClick()) {
            this.setDailyLimit(var5.getId(), var6, this.nextLimit(var9));
         } else {
            this.setWithdrawalEnabled(var5.getId(), var6, !var8);
         }

         this.openJavaSettings(var1);
      });
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
   public void onJavaMenuClick(InventoryClickEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof GuildEnhancementService.JavaMenuHolder var2) {
         var1.setCancelled(true);
         if (var1.getWhoClicked() instanceof Player var6 && var1.getRawSlot() >= 0 && var1.getRawSlot() < var1.getView().getTopInventory().getSize()) {
            Consumer var7 = var2.specialClicks.get(var1.getRawSlot());
            if (var7 != null) {
               this.sync(() -> var7.accept(var1));
            } else {
               Consumer var5 = var2.actions.get(var1.getRawSlot());
               if (var5 != null) {
                  this.sync(() -> var5.accept(var6));
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
   public void onJavaMenuDrag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof GuildEnhancementService.JavaMenuHolder) {
         var1.setCancelled(true);
      }
   }

   private void enforceClosedApplications() {
      if (this.enforcingApplications.compareAndSet(false, true)) {
         var var1 = this.guilds.getAllGuilds().stream().filter(var1x -> !this.isAcceptingApplications(var1x.getId())).toList();
         if (var1.isEmpty()) {
            this.enforcingApplications.set(false);
         } else {
            CompletableFuture[] var2 = var1.stream()
               .map(
                  var1x -> this.guilds
                     .getPendingApplicationsAsync(var1x.getId())
                     .thenCompose(
                        var2x -> {
                           LocalDateTime var3 = (LocalDateTime) (this.closedAt(var1x.getId()));
                           var var4 = var2x.stream()
                              .filter(var1xxx -> var3 != null && var1xxx.getCreatedAt() != null && var1xxx.getCreatedAt().isAfter(var3))
                              .map(
                                 var2xx -> this.guilds
                                    .processApplicationAsync(var2xx.getId(), ApplicationStatus.REJECTED, var1x.getLeaderUuid())
                                    .thenApply(var2xxx -> {
                                       if (Boolean.TRUE.equals(var2xxx)) {
                                          this.sync(() -> {
                                             Player var1xxxxx = Bukkit.getPlayer(var2xx.getPlayerUuid());
                                             if (var1xxxxx != null) {
                                                var1xxxxx.sendMessage("§c该工会已暂停接收入会申请，本次申请未提交。");
                                             }
                                          });
                                       }

                                       return (Boolean)var2xxx;
                                    })
                              )
                              .toList();
                           return CompletableFuture.allOf(var4.toArray(CompletableFuture[]::new));
                        }
                     )
               )
               .toArray(CompletableFuture[]::new);
            CompletableFuture.allOf(var2).whenComplete((var1x, var2x) -> this.enforcingApplications.set(false));
         }
      }
   }

   private LocalDateTime closedAt(int var1) {
      String var2;
      synchronized (this.policyLock) {
         var2 = this.policy.getString(this.guildPath(var1) + ".applications-closed-at", "");
      }

      try {
         return var2 != null && !var2.isBlank() ? LocalDateTime.parse(var2) : null;
      } catch (DateTimeParseException var6) {
         return null;
      }
   }

   private void load() {
      synchronized (this.policyLock) {
         this.policy = YamlConfiguration.loadConfiguration(this.policyFile);
         this.cleanupOldUsage();
      }
   }

   private void cleanupOldUsage() {
      if (this.policy != null) {
         String var1 = LocalDate.now().toString();
         ConfigurationSection var2 = this.policy.getConfigurationSection("withdrawals");
         if (var2 != null) {
            for (String var4 : new ArrayList<>(var2.getKeys(false))) {
               if (!var4.equals(var1)) {
                  this.policy.set("withdrawals." + var4, null);
               }
            }
         }
      }
   }

   private void saveAsync() {
      long var1 = this.policyGeneration.incrementAndGet();
      String var3;
      synchronized (this.policyLock) {
         var3 = this.policy.saveToString();
      }

      this.core.asyncTasks().runIo("guild-policy-save", () -> {
         synchronized (this.writeLock) {
            if (var1 == this.policyGeneration.get()) {
               this.writeLocked(var3);
            }
         }
      });
   }

   private void saveNow() {
      this.policyGeneration.incrementAndGet();
      String var1;
      synchronized (this.policyLock) {
         var1 = this.policy.saveToString();
      }

      synchronized (this.writeLock) {
         this.writeLocked(var1);
      }
   }

   private void writeLocked(String var1) {
      try {
         Files.createDirectories(this.policyFile.toPath().getParent());
         File var2 = new File(this.policyFile.getParentFile(), this.policyFile.getName() + ".tmp");
         Files.writeString(var2.toPath(), var1, StandardCharsets.UTF_8);

         try {
            Files.move(var2.toPath(), this.policyFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         } catch (IOException var4) {
            Files.move(var2.toPath(), this.policyFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
         }
      } catch (IOException var5) {
         this.core.getLogger().warning("[工会增强] 保存策略失败: " + var5.getMessage());
      }
   }

   private String guildPath(int var1) {
      return "guilds." + var1;
   }

   private String usagePath(int var1, UUID var2) {
      return "withdrawals." + LocalDate.now() + "." + var1 + "." + var2;
   }

   private String roleKey(Role var1) {
      return var1 == Role.OFFICER ? "officer" : "member";
   }

   private double nextLimit(double var1) {
      for (double var6 : LIMIT_STEPS) {
         if (var6 > var1 + 0.001) {
            return var6;
         }
      }

      return LIMIT_STEPS[0];
   }

   private String roleName(Role var1) {
      if (var1 == Role.LEADER) {
         return "会长";
      } else if (var1 == Role.OFFICER) {
         return "管理员";
      } else {
         return var1 == null ? "未知" : "成员";
      }
   }

   private String safe(String var1) {
      return var1 != null && !var1.isBlank() ? var1 : "暂无简介";
   }

   private String money(double var1) {
      return !Double.isFinite(var1) ? "不限" : String.format(Locale.ROOT, "%.2f", var1);
   }

   private void sync(Runnable var1) {
      Bukkit.getScheduler().runTask(this.owner, var1);
   }

   private void fill(Inventory var1) {
      ItemStack var2 = this.item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, " ", List.of());

      for (int var3 = 0; var3 < var1.getSize(); var3++) {
         var1.setItem(var3, var2);
      }
   }

   private void put(Inventory var1, GuildEnhancementService.JavaMenuHolder var2, int var3, Material var4, String var5, List<String> var6, Consumer<Player> var7) {
      var1.setItem(var3, this.item(var4, var5, var6));
      if (var7 != null) {
         var2.actions.put(var3, var7);
      }
   }

   private ItemStack item(Material var1, String var2, List<String> var3) {
      ItemStack var4 = new ItemStack(var1);
      ItemMeta var5 = var4.getItemMeta();
      if (var5 != null) {
         var5.setDisplayName(var2);
         var5.setLore(var3);
         var4.setItemMeta(var5);
      }

      return var4;
   }

   private record BalanceUpdate(boolean updated, Throwable error) {
   }

   private static final class JavaMenuHolder implements InventoryHolder {
      private final Map<Integer, Consumer<Player>> actions = new HashMap<>();
      private final Map<Integer, Consumer<InventoryClickEvent>> specialClicks = new HashMap<>();
      private Inventory inventory;

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }

   private record PreparedWithdraw(Player player, UUID playerId, String playerName, Guild guild, int guildId, double amount, double newBalance) {
   }
}
