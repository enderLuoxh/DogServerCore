package cn.dogserver.qq;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.features.FeatureService;
import cn.dogserver.qqofficial.BindingRegistry;
import cn.dogserver.qqofficial.GatewayLogLevel;
import cn.dogserver.qqofficial.OfficialGateway;
import cn.dogserver.qqofficial.OfficialGroupAi;
import cn.dogserver.qqofficial.OfficialRemoteConsole;
import cn.dogserver.qqofficial.PasswordRecoveryService;
import cn.dogserver.qqofficial.PreJoinBindingService;
import cn.dogserver.qqofficial.PreJoinRecoveryDialog;
import cn.dogserver.qqofficial.PreJoinTimeoutGuard;
import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent.Result;
import org.bukkit.plugin.Plugin;

public final class QQWhitelistBridge extends FeatureService implements Listener {
   private final SecureRandom random = new SecureRandom();
   private final PasswordRecoveryService recovery = new PasswordRecoveryService();
   private final PreJoinBindingService preJoinBinding = new PreJoinBindingService();
   private volatile PreJoinRecoveryDialog recoveryUi;
   private volatile PreJoinTimeoutGuard recoveryGuard;
   private volatile OfficialGroupAi groupAi;
   private volatile OfficialRemoteConsole remoteConsole;
   private final ConcurrentHashMap<String, QQWhitelistBridge.Code> codes = new ConcurrentHashMap<>();
   private final ConcurrentHashMap<UUID, String> codeByUuid = new ConcurrentHashMap<>();
   private final Map<UUID, QQWhitelistBridge.StatsCache> statsCache = new HashMap<>();
   private final Map<String, long[]> failures = new HashMap<>();
   private final LinkedHashMap<String, Long> seen = new LinkedHashMap<>();
   private final Map<String, Long> cooldown = new HashMap<>();
   private final Map<String, Long> welcomeCooldown = new HashMap<>();
   private volatile boolean closed;
   private volatile BindingRegistry bindings;
   private volatile OfficialGateway gateway;
   private Set<String> groups = Set.of();
   private ConfigurationSection settings;
   private volatile boolean authMeAvailable;
   private String app;
   private Path stats;
   private long codeLife;
   private boolean kickOnLeave;

   public BindingRegistry.Member boundPreJoinOwner(UUID var1, String var2) {
      BindingRegistry var3 = this.bindings;
      if (var3 != null && this.authorized(var1) && var2 != null) {
         BindingRegistry.Binding var4 = var3.get(var1);
         return var4 != null && var4.name().equalsIgnoreCase(var2) ? var4.owner() : null;
      } else {
         return null;
      }
   }

   public boolean isFloodgateIdentity(UUID var1) {
      return this.floodgate(var1);
   }

   public PasswordRecoveryService.Request beginPreJoinRecovery(UUID var1, String var2, Object var3, String var4) {
      if (!this.closed && !this.floodgate(var1) && this.gateway != null && "ready".equalsIgnoreCase(this.gateway.state()) && this.recoveryUi != null) {
         BindingRegistry.Member var5 = this.boundPreJoinOwner(var1, var2);
         return var5 == null ? null : this.recovery.begin(var1, var2, var3, var4, var5);
      } else {
         return null;
      }
   }

   public PasswordRecoveryService recoveryService() {
      return this.recovery;
   }

   public synchronized PreJoinBindingService.Request beginPreJoinBinding(UUID var1, String var2, Object var3) {
      if (!this.closed && this.bindings != null && this.gateway != null && this.recoveryUi != null && !this.authorized(var1) && !this.floodgate(var1)) {
         PreJoinBindingService.Request var4;
         for (var4 = this.preJoinBinding.begin(var1, var2, var3);
            var4 != null && this.codes.containsKey(var4.code());
            var4 = this.preJoinBinding.begin(var1, var2, var3)
         ) {
            this.preJoinBinding.cancel(var1);
         }

         return var4;
      } else {
         return null;
      }
   }

   public BindingRegistry.Member verifiedPreJoinBinding(UUID var1, String var2, Object var3) {
      return this.preJoinBinding.verified(var1, var2, var3);
   }

   public String preJoinBindingCode(UUID var1, Object var2) {
      return this.preJoinBinding.code(var1, var2);
   }

   public void cancelPreJoinBinding(UUID var1) {
      this.preJoinBinding.cancel(var1);
   }

   public boolean requiresPreJoinBinding(UUID var1) {
      return !this.authorized(var1) && !this.floodgate(var1);
   }

   public QQWhitelistBridge(DogServerCore var1) {
      super(var1, "QQWhitelistBridge");
   }

   @Override
   public void onEnable() {
      this.closed = false;
      this.listen(this);
      this.hookAuthentication();

      try {
         this.settings = this.core().getConfig().getConfigurationSection("features.qq.official");
         if (this.settings == null) {
            throw new IllegalStateException("Missing features.qq.official configuration");
         }

         this.app = this.settings.getString("app-id", "").trim();
         this.groups = Set.copyOf(this.settings.getStringList("main-groups"));
         this.codeLife = Math.max(60L, Math.min(600L, this.settings.getLong("binding.code-valid-seconds", 600L))) * 1000L;
         this.kickOnLeave = this.settings.getBoolean("binding.kick-on-last-membership-lost", true);
         this.stats = Bukkit.getWorldContainer()
            .toPath()
            .resolve(this.settings.getString("statistics.stats-folder", "home_world/players/stats"))
            .toAbsolutePath()
            .normalize();
         this.bindings = new BindingRegistry(
            this.core().getDataFolder().toPath().resolve("data/qq-official/bindings.properties"),
            Math.max(1, this.settings.getInt("binding.max-accounts-per-member", 2))
         );

         try {
            Plugin var1 = Bukkit.getPluginManager().getPlugin("AuthMe");
            if (var1 != null && var1.isEnabled()) {
               YamlConfiguration var2 = YamlConfiguration.loadConfiguration(var1.getDataFolder().toPath().resolve("config.yml").toFile());
               if (var2.getInt("settings.restrictions.loginTimeout", 60) > 60) {
                  this.recoveryGuard = new PreJoinTimeoutGuard(this.core(), this.recovery);
                  this.listen(this.recoveryGuard);
               }
            }
         } catch (RuntimeException var5) {
            this.getLogger().severe("预加入普通登录60秒安全兜底无法初始化：" + var5.getClass().getSimpleName());
         }

         if (!this.settings.getBoolean("enabled", false) || this.app.isEmpty() || this.settings.getString("app-secret", "").isBlank()) {
            this.getLogger().warning("官方 QQ 尚未配置：普通玩家登录门禁保持关闭；请配置 config.yml 内 features.qq.official，旧绑定不会被读取或删除。");
            return;
         }

         if (this.groups.isEmpty()) {
            this.getLogger().warning("官方 QQ 尚未配置服务器主群，暂不接受群绑定和命令。");
         }

         this.gateway = new OfficialGateway(
            this.app,
            this.settings.getString("app-secret"),
            this.settings.getInt("wss.intents", 50331648),
            this::event,
            var1x -> GatewayLogLevel.log(this.getLogger(), var1x)
         );
         this.gateway.start();

         try {
            this.remoteConsole = new OfficialRemoteConsole(this.core(), this.app, this::main);
         } catch (Exception var4) {
            this.getLogger().warning("官方 QQ 远程命令未启用：管理员身份文件不可用，未授予任何权限。");
         }

         if (this.core().getConfig().getBoolean("features.qq.ai.enabled", false)) {
            this.groupAi = new OfficialGroupAi(this.core());
         }

         if (this.settings.getBoolean("recovery.prejoin-enabled", false)) {
            try {
               if (this.recoveryGuard == null) {
                  throw new IllegalStateException("Missing normal-login watchdog");
               }

               this.recoveryUi = new PreJoinRecoveryDialog(this.core(), this, this.recoveryGuard);
               this.listen(this.recoveryUi);
               this.getLogger().info("AuthMe 预加入 QQ 找回适配器已启用");
            } catch (Exception var3) {
               this.recoveryUi = null;
               this.getLogger().severe("AuthMe 预加入找回适配器拒绝启动：" + var3.getClass().getSimpleName() + "（核对 AuthMe 版本及超时配置）");
            }
         }
      } catch (Exception var6) {
         this.bindings = null;
         this.getLogger().severe("官方 QQ 初始化失败，保留登录门禁；错误类型=" + var6.getClass().getSimpleName());
      }
   }

   @Override
   public void onDisable() {
      this.closed = true;
      if (this.remoteConsole != null) {
         this.remoteConsole.close();
      }

      if (this.recoveryUi != null) {
         this.recoveryUi.close();
      }

      if (this.recoveryGuard != null) {
         this.recoveryGuard.close();
      }

      if (this.groupAi != null) {
         this.groupAi.close();
      }

      if (this.gateway != null) {
         this.gateway.close();
      }

      this.codes.clear();
      this.codeByUuid.clear();
      this.preJoinBinding.clear();
      this.recovery.clearAll();
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public synchronized void onPreLogin(AsyncPlayerPreLoginEvent var1) {
      if (!this.closed && var1.getLoginResult() == Result.ALLOWED) {
         BindingRegistry var2 = this.bindings;
         if (var2 == null || !this.authorized(var1.getUniqueId())) {
            if (var2 != null && this.gateway != null) {
               if (!this.authMeAvailable && !this.floodgate(var1.getUniqueId())) {
                  var1.disallow(Result.KICK_WHITELIST, "Java 身份验证服务不可用，请联系管理员。");
               }
            } else {
               var1.disallow(Result.KICK_WHITELIST, "服务器 QQ 绑定服务尚未配置，请联系管理员。");
            }
         }
      }
   }

   private boolean authorized(UUID var1) {
      BindingRegistry var2 = this.bindings;
      if (var2 == null) {
         return false;
      }

      BindingRegistry.Binding var3 = var2.get(var1);
      return var3 != null && var3.owner().app().equals(this.app) && var2.activeGroups(var1).stream().anyMatch(this.groups::contains);
   }

   private boolean floodgate(UUID var1) {
      try {
         Class var2 = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
         Object var3 = var2.getMethod("getInstance").invoke(null);
         return var3 == null ? false : (Boolean)var2.getMethod("isFloodgatePlayer", UUID.class).invoke(var3, var1);
      } catch (ReflectiveOperationException | LinkageError var4) {
         return false;
      }
   }

   private void hookAuthentication() {
      Plugin var1 = Bukkit.getPluginManager().getPlugin("AuthMe");
      this.authMeAvailable = var1 != null && var1.isEnabled();
      if (this.authMeAvailable) {
         for (String var3 : List.of("LoginEvent", "RegisterEvent")) {
            try {
               Class var4 = Class.forName("fr.xephi.authme.events." + var3, true, var1.getClass().getClassLoader());
               Bukkit.getPluginManager().registerEvent(var4, this, EventPriority.MONITOR, (var2, var3x) -> {
                  try {
                     Player var4x = (Player)var4.getMethod("getPlayer").invoke(var3x);
                     this.recovery.disconnect(var4x);
                     this.issueVerifiedCode(var4x);
                  } catch (ReflectiveOperationException var5x) {
                     this.getLogger().warning("QQ 绑定身份核验失败；未生成绑定码。");
                  }
               }, this.core(), true);
            } catch (ReflectiveOperationException var5) {
               this.authMeAvailable = false;
               this.getLogger().severe("无法挂接 AuthMe 登录事件，Java 新绑定已阻止。");
            }
         }
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      this.recovery.disconnect(var1.getPlayer());
      this.preJoinBinding.cancel(var1.getPlayer().getUniqueId());
   }

   @EventHandler
   public void onConnectionClose(PlayerConnectionCloseEvent var1) {
      this.recovery.revokeBinding(var1.getPlayerUniqueId());
      this.preJoinBinding.cancel(var1.getPlayerUniqueId());
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent var1) {
      Player var2 = var1.getPlayer();
      if (!this.closed && this.bindings != null && this.gateway != null && !this.authorized(var2.getUniqueId())) {
         if (this.floodgate(var2.getUniqueId())) {
            this.issueVerifiedCode(var2);
         } else {
            try {
               Plugin var3 = Bukkit.getPluginManager().getPlugin("AuthMe");
               if (var3 == null || !var3.isEnabled()) {
                  var2.kickPlayer("身份验证服务不可用。");
                  return;
               }

               Class var4 = Class.forName("fr.xephi.authme.api.v3.AuthMeApi", true, var3.getClass().getClassLoader());
               Object var5 = var4.getMethod("getInstance").invoke(null);
               if ((Boolean)var4.getMethod("isAuthenticated", Player.class).invoke(var5, var2)) {
                  this.issueVerifiedCode(var2);
               }
            } catch (Exception var6) {
               var2.kickPlayer("QQ 绑定身份核验失败，请联系管理员。");
            }
         }
      }
   }

   private synchronized void issueVerifiedCode(Player var1) {
      if (!this.closed && this.bindings != null && this.gateway != null && !this.authorized(var1.getUniqueId())) {
         BindingRegistry.Member var2 = this.preJoinBinding.consumeVerified(var1.getUniqueId(), var1.getName());
         if (var2 != null) {
            try {
               this.bindings.bind(var1.getUniqueId(), var1.getName(), var2);
               String var8 = this.codeByUuid.remove(var1.getUniqueId());
               if (var8 != null) {
                  this.codes.remove(var8);
               }

               var1.kickPlayer("QQ 绑定成功！请重新进入服务器。");
            } catch (Exception var7) {
               this.getLogger().warning("QQ 绑定未写入：" + var7.getClass().getSimpleName());
               var1.kickPlayer("QQ 绑定写入失败，请联系管理员。");
            }
         } else {
            long var3 = System.currentTimeMillis();
            this.codes.entrySet().removeIf(var2x -> var2x.getValue().expires < var3);
            this.codeByUuid.entrySet().removeIf(var1x -> !this.codes.containsKey(var1x.getValue()));
            if (this.codes.size() >= 10000) {
               var1.kickPlayer("绑定请求过多，请稍后再试。");
            } else {
               String var5 = this.codeByUuid.get(var1.getUniqueId());
               if (var5 != null && this.codes.containsKey(var5)) {
                  var1.kickPlayer(this.bindingPrompt(var5));
               } else {
                  String var6;
                  do {
                     var6 = String.format(Locale.ROOT, "%06d", this.random.nextInt(1000000));
                  } while (this.codes.containsKey(var6) || this.preJoinBinding.containsCodeForBind(var6));

                  this.codes.put(var6, new QQWhitelistBridge.Code(var1.getUniqueId(), var1.getName(), var3 + this.codeLife));
                  this.codeByUuid.put(var1.getUniqueId(), var6);
                  var1.kickPlayer(this.bindingPrompt(var6));
               }
            }
         }
      }
   }

   private String bindingPrompt(String var1) {
      String var2 = String.join(" / ", this.core().getConfig().getStringList("features.qq.main-group-ids"));
      if (var2.isBlank()) {
         var2 = "请查看群公告或官网";
      }

      String var3 = this.core()
         .getConfig()
         .getString(
            "features.qq.messages.login-denied",
            "§c你还没有完成 QQ 白名单绑定。\n§f请先加入任一玩家主群：§b%groups%\n§e进入服务器取得验证码后，在任一主群发送：§6%code% §7（%minutes%分钟内有效）\n§a绑定成功后重新进入服务器，全程通常约 1 分钟。"
         );
      if (!var3.contains("%code%")) {
         var3 = var3 + "\n§e请在任一玩家主群发送验证码：§6%code%";
      }

      return ChatColor.translateAlternateColorCodes(
         '&',
         var3.replace("%code%", var1)
            .replace("%minutes%", Long.toString(Math.max(1L, this.codeLife / 60000L)))
            .replace("%groups%", var2)
            .replace("%group%", var2)
      );
   }

   private static String text(JsonObject var0, String var1) {
      JsonElement var2 = var0.get(var1);
      return var2 != null && !var2.isJsonNull() ? var2.getAsString() : "";
   }

   private static JsonObject object(JsonObject var0, String var1) {
      return var0.has(var1) && var0.get(var1).isJsonObject() ? var0.getAsJsonObject(var1) : new JsonObject();
   }

   private void event(JsonObject var1) {
      if (!this.closed) {
         String var2 = text(var1, "t");
         JsonObject var3 = object(var1, "d");
         String var4 = text(var3, "group_openid");
         String var5 = text(var1, "id");
         if (var5.isEmpty()) {
            var5 = var2 + ":" + text(var3, "id") + ":" + var4 + ":" + text(var3, "member_openid") + ":" + text(var3, "timestamp");
         }

         if (!this.seen.containsKey(var5)) {
            try {
               if (var4.isEmpty() || this.groups.contains(var4)) {
                  if (var2.equals("GROUP_MEMBER_REMOVE") && this.groups.contains(var4)) {
                     String var17 = text(var3, "member_openid");
                     long var19 = Long.parseLong(text(var3, "timestamp"));
                     if (var19 < 100000000000L) {
                        var19 *= 1000L;
                     }

                     if (var19 > System.currentTimeMillis() + 300000L) {
                        throw new IllegalArgumentException("Future removal event");
                     }

                     BindingRegistry.Member var24 = new BindingRegistry.Member(this.app, var4, var17);
                     var var26 = this.bindings.owned(var24).stream().map(BindingRegistry.Binding::uuid).toList();
                     List var28 = this.bindings.removeDeparted(var24, var19);
                     var26.forEach(this.recovery::revokeBinding);
                     this.preJoinBinding.cancelMember(var24);
                     this.revoke(var26);
                     this.getLogger().info("官方 QQ 成员退出：撤销 " + var28.size() + " 个游戏账号资格。");
                  } else if (var2.equals("GROUP_DEL_ROBOT") && this.groups.contains(var4)) {
                     long var16 = Long.parseLong(text(var3, "timestamp"));
                     if (var16 < 100000000000L) {
                        var16 *= 1000L;
                     }

                     if (var16 > System.currentTimeMillis() + 300000L) {
                        throw new IllegalArgumentException("Future group removal event");
                     }

                     var var21 = this.bindings.removeGroupAt(this.app, var4, var16);
                     var21.forEach(this.recovery::revokeBinding);
                     this.revoke(var21);
                     this.getLogger().warning("官方机器人被移出配置主群：已撤销该群绑定来源。");
                  } else if (var2.equals("GROUP_MEMBER_ADD") && this.groups.contains(var4)) {
                     String var15 = text(var3, "member_openid");
                     if (var15.matches("[A-Za-z0-9_-]{1,128}")) {
                        this.bindings.observeMember(new BindingRegistry.Member(this.app, var4, var15), System.currentTimeMillis());
                     }

                     if (!this.settings.getBoolean("welcome.enabled", true)) {
                        return;
                     }

                     String var18 = text(var3, "member_openid");
                     String var20 = var4 + ":" + var18;
                     long var23 = System.currentTimeMillis();
                     if (var18.isBlank() || var23 - this.welcomeCooldown.getOrDefault(var20, 0L) >= 60000L) {
                        if (this.welcomeCooldown.size() >= 10000) {
                           this.welcomeCooldown.entrySet().removeIf(var2x -> var23 - var2x.getValue() > 60000L);
                        }

                        if (this.welcomeCooldown.size() < 10000) {
                           this.welcomeCooldown.put(var20, var23);
                           String var27 = this.core()
                              .getConfig()
                              .getString(
                                 "features.qq.messages.group-welcome",
                                 "欢迎加入大黑狗服务器！请先阅读群公告，服务器地址、版本、玩法说明和官网入口都在群公告里。\n首次游玩：先按群公告确认入口站点并连接服务器，取得六位验证码后，在任一玩家主群发送验证码；绑定成功后重新连接。\nQQ 绑定通常约需 1 分钟，感谢理解，祝你玩得开心！"
                              );

                           try {
                              this.reply(new QQWhitelistBridge.Reply(true, var4, text(var1, "id"), true), var27);
                           } catch (Exception var13) {
                              this.getLogger().warning("入群欢迎发送失败，请检查官方事件回复权限：" + var13.getClass().getSimpleName());
                           }
                        }
                     }
                  } else if (!var2.equals("GROUP_AT_MESSAGE_CREATE") && !var2.equals("GROUP_MESSAGE_CREATE")) {
                     if (var2.equals("C2C_MESSAGE_CREATE")) {
                     }
                  } else if (this.groups.contains(var4)) {
                     String var6 = text(var3, "id");
                     if (var6.isBlank()) {
                        return;
                     }

                     String var7 = "business:" + var4 + ":" + var6;
                     if (!this.seen.containsKey(var7)) {
                        this.groupMessage(var4, var3);
                        this.markSeen(var7);
                     }

                     boolean var8 = OfficialGroupAi.isMentionEvent(var2, var3);
                     if (!var8 && this.groupAi != null && var2.equals("GROUP_MESSAGE_CREATE") && OfficialGroupAi.hasMentionEvidence(var3)) {
                        var8 = OfficialGroupAi.isMentionEvent(var2, var3, this.gateway.selfMember(var4));
                     }

                     if (!var8 && var2.equals("GROUP_MESSAGE_CREATE") && this.groupAi != null) {
                        JsonObject var9 = object(var3, "author");
                        String var10 = text(var9, "member_openid");
                        if (var10.isBlank()) {
                           var10 = text(var9, "id");
                        }

                        if (var10.matches("[A-Za-z0-9_-]{1,128}")) {
                           this.groupAi.noteGroupImage(var4, var10, var3);
                        }
                     }

                     if (var8 && this.groupAi != null) {
                        String var22 = text(var3, "content").replaceAll("<@!?[^>]+>", "").trim();
                        boolean var25 = var22.matches("(?i)^(?:[0-9]{6}|找回\\s+[0-9]{6}|cf|统计|帮助|绑定|进服|重置密码|赞我|解绑定?(?:\\s+(?:java|基岩|bedrock|全部))?)$");
                        if (this.remoteConsole != null && this.remoteConsole.isCommand(var22)) {
                           var25 = true;
                        }

                        if (!var25) {
                           JsonObject var11 = object(var3, "author");
                           String var12 = text(var11, "member_openid");
                           if (var12.isBlank()) {
                              var12 = text(var11, "id");
                           }

                           if (var12.matches("[A-Za-z0-9_-]{1,128}")) {
                              this.groupAi.mention(this.gateway, var4, var12, text(var3, "id"), var3);
                           }
                        }
                     }
                  }

                  this.markSeen(var5);
               }
            } catch (Exception var14) {
               this.getLogger()
                  .warning(
                     "官方 QQ 事件未完成："
                        + var2
                        + "，错误类型="
                        + var14.getClass().getSimpleName()
                        + (var14 instanceof OfficialGateway.ApiFailure ? " " + var14.getMessage() : "")
                  );
               throw new IllegalStateException("Official business event failed", var14);
            }
         }
      }
   }

   private void markSeen(String var1) {
      this.seen.put(var1, System.currentTimeMillis());

      while (this.seen.size() > 5000) {
         this.seen.remove(this.seen.keySet().iterator().next());
      }
   }

   private void groupMessage(String var1, JsonObject var2) throws Exception {
      JsonObject var3 = object(var2, "author");
      String var4 = text(var3, "member_openid");
      if (var4.isEmpty()) {
         var4 = text(var3, "id");
      }

      if (var4.matches("[A-Za-z0-9_-]{1,128}")) {
         BindingRegistry.Member var5 = new BindingRegistry.Member(this.app, var1, var4);
         this.bindings.observeMember(var5, System.currentTimeMillis());
         QQWhitelistBridge.Reply var6 = new QQWhitelistBridge.Reply(true, var1, text(var2, "id"), false);
         String var7 = text(var2, "content").replaceAll("<@!?[^>]+>", "").trim();
         OfficialRemoteConsole var8 = this.remoteConsole;
         if (var8 != null && var8.isCommand(var7)) {
            this.markSeen("business:" + var1 + ":" + text(var2, "id"));
            OfficialRemoteConsole.Result var27 = var8.handle(var1, var4, var7);
            if (var27.reply() != null) {
               try {
                  this.reply(var6, var27.reply());
               } catch (Exception var21) {
                  this.getLogger().warning("QQ 远程命令回执发送失败。");
               }
            }
         } else {
            boolean var9 = var7.matches("(?i)^解绑定?(?:\\s+(?:java|基岩|bedrock|全部))?$");
            boolean var10 = var7.matches("找回\\s+[0-9]{6}");
            if (var7.matches("\\d{6}") || var7.equalsIgnoreCase("cf") || Set.of("统计", "帮助", "绑定", "进服", "重置密码").contains(var7) || var9 || var10) {
               String var11 = var1 + ":" + var4;
               long var12 = System.currentTimeMillis();
               if (this.cooldown.size() >= 10000) {
                  this.cooldown.entrySet().removeIf(var2x -> var12 - var2x.getValue() > 600000L);
               }

               if (this.cooldown.size() < 10000 || this.cooldown.containsKey(var11)) {
                  if (var12 - this.cooldown.getOrDefault(var11, 0L) >= 2000L) {
                     this.cooldown.put(var11, var12);
                     if (this.cooldown.size() > 10000) {
                        this.cooldown.entrySet().removeIf(var2x -> var12 - var2x.getValue() > 600000L);
                     }

                     if (var7.matches("\\d{6}")) {
                        String var29 = "bind-attempt:" + var11;
                        if (this.failures.size() >= 10000) {
                           this.failures.entrySet().removeIf(var2x -> var12 - var2x.getValue()[0] > 600000L);
                        }

                        if (this.failures.size() >= 10000 && !this.failures.containsKey(var29)) {
                           return;
                        }

                        long[] var31 = this.failures.computeIfAbsent(var29, var2x -> new long[]{var12, 0L});
                        if (var12 - var31[0] > 600000L) {
                           var31[0] = var12;
                           var31[1] = 0L;
                        }

                        if (var31[1]++ >= 5L) {
                           return;
                        }

                        if (this.failures.size() > 10000) {
                           this.failures.entrySet().removeIf(var2x -> var12 - var2x.getValue()[0] > 600000L);
                        }

                        Object var33 = this.preJoinBinding.verify(var7, var5);
                        if (var33 != null) {
                           PreJoinRecoveryDialog var35 = this.recoveryUi;
                           if (var35 != null) {
                              var35.bindingApproved(var33);
                           }

                           try {
                              this.reply(var6, "QQ 身份验证通过，请返回游戏登录原账号或完成新账号注册，验证完成后才能正式绑定。");
                           } catch (Exception var22) {
                              this.getLogger().warning("QQ 群验证已通过，但确认消息发送失败：" + var22.getClass().getSimpleName());
                           }

                           return;
                        }

                        QQWhitelistBridge.Code var34;
                        synchronized (this) {
                           var34 = this.codes.get(var7);
                           if (var34 == null || var34.expires < var12) {
                              return;
                           }

                           this.codes.remove(var7, var34);
                           this.codeByUuid.remove(var34.uuid, var7);
                        }

                        try {
                           this.bindings.bind(var34.uuid, var34.name, var5);
                        } catch (IllegalStateException var24) {
                           this.reply(var6, "绑定未完成：账号已有其他绑定，或当前群成员已达到账号数量上限。请联系管理员核对，重新进服获取验证码。");
                           return;
                        } catch (IOException var25) {
                           synchronized (this) {
                              if (!this.codeByUuid.containsKey(var34.uuid) && var34.expires > System.currentTimeMillis()) {
                                 this.codes.putIfAbsent(var7, var34);
                                 this.codeByUuid.putIfAbsent(var34.uuid, var7);
                              }
                           }

                           throw var25;
                        }

                        this.reply(var6, "绑定成功：" + var34.name + "（" + platform(var34.name) + "）。现在可以重新进入服务器。");
                     } else if (var10) {
                        String var14 = var7.substring(2).trim();
                        boolean var15 = this.main(
                           () -> this.recovery
                              .approveVerifiedGroup(
                                 var14,
                                 var5,
                                 var2xx -> {
                                    BindingRegistry.Binding var3x = this.bindings.get(var2xx);
                                    return var3x != null
                                       && var3x.owner().app().equals(var5.app())
                                       && var3x.owner().member().equals(var5.member())
                                       && this.bindings.activeGroups(var2xx).contains(var5.group());
                                 },
                                 var0 -> var0 instanceof Player var2xx && var2xx.isOnline() && Bukkit.getPlayer(var2xx.getUniqueId()) == var2xx
                                    || var0 instanceof PlayerConfigurationConnection var1xx && var1xx.isConnected()
                              )
                        );
                        if (var15) {
                           PreJoinRecoveryDialog var16 = this.recoveryUi;
                           if (var16 != null) {
                              var16.approved(var14);
                           }

                           this.reply(var6, "身份验证成功！请返回刚才的游戏登录界面设置新密码。\n原密码尚未修改，请在有效期内完成设置。\n仅本人刚刚在游戏内申请并核对验证码时才应确认找回。");
                        }
                     } else if (var7.equalsIgnoreCase("cf")) {
                        this.reply(var6, this.main(this::serverStatus));
                     } else if (var7.equals("统计")) {
                        this.reply(var6, this.statistics(this.bindings.owned(var5)));
                     } else if (var9) {
                        String var28 = var7.toLowerCase(Locale.ROOT);
                        boolean var30 = var28.endsWith("java");
                        boolean var32 = var28.endsWith("基岩") || var28.endsWith("bedrock");
                        var var17 = this.bindings
                           .owned(var5)
                           .stream()
                           .filter(var2x -> !var30 && !var32 || (var30 ? !platform(var2x.name()).equals("基岩版") : platform(var2x.name()).equals("基岩版")))
                           .toList();
                        if (var17.isEmpty()) {
                           this.reply(var6, "当前没有可解除的" + (var30 ? "Java版绑定" : (var32 ? "基岩版绑定" : "游戏绑定")) + "。");
                           return;
                        }

                        var var18 = this.bindings.unbindSelected(var5, var17.stream().map(BindingRegistry.Binding::uuid).collect(Collectors.toSet()));
                        var18.forEach(this.recovery::revokeBinding);
                        this.revoke(var18);
                        this.reply(
                           var6,
                           "已解除："
                              + var17.stream().map(var0 -> var0.name() + "（" + platform(var0.name()) + "）").collect(Collectors.joining("、"))
                              + "。如需重新进入，请重新连接服务器获取验证码。"
                        );
                     } else if (var7.equals("重置密码")) {
                        this.reply(var6, "请在 Java 登录界面点击忘记密码，随后在你绑定的主群发送：找回 六位验证码。不要为他人的请求验证。");
                     } else if (var7.equals("进服") || var7.equals("帮助") || var7.equals("绑定")) {
                        this.reply(
                           var6,
                           "请先看群公告或官网的服务器信息，连接服务器取得六位验证码后，直接发送到本群即可绑定，通常约需 1 分钟。"
                              + (var7.equals("帮助") ? "\n可直接发送 cf、统计、解绑定。密码找回须从 Java 登录界面发起，并在本群发送 找回 六位验证码。" : "")
                        );
                     }
                  }
               }
            }
         }
      }
   }

   private static String platform(String var0) {
      return var0.startsWith(".") ? "基岩版" : "Java版";
   }

   private String serverStatus() {
      int var1 = Bukkit.getOnlinePlayers().size();
      int var2 = 0;
      int var3 = 0;
      ArrayList var4 = new ArrayList();

      for (Player var6 : Bukkit.getOnlinePlayers()) {
         if (var6.getName().startsWith(".")) {
            var3++;
         } else {
            var2++;
         }

         if (var4.size() < 15) {
            var4.add(var6.getName());
         }
      }

      return "大黑狗服务器正常运行\n在线："
         + var1
         + "/"
         + Bukkit.getMaxPlayers()
         + "（Java "
         + var2
         + " / 基岩 "
         + var3
         + "）\nTPS："
         + String.format(Locale.ROOT, "%.1f", Math.min(20.0, Bukkit.getTPS()[0]))
         + "  MSPT："
         + String.format(Locale.ROOT, "%.1f", Bukkit.getAverageTickTime())
         + "ms\n玩家："
         + (var4.isEmpty() ? "暂无玩家在线" : String.join("、", var4));
   }

   private String statistics(List<BindingRegistry.Binding> var1) throws Exception {
      if (var1.isEmpty()) {
         return "你还没有绑定游戏账号，无法查询个人统计。";
      }

      StringBuilder var2 = new StringBuilder("个人统计");

      for (BindingRegistry.Binding var4 : var1) {
         var2.append("\n\n").append(var4.name()).append("（").append(platform(var4.name())).append("）");
         QQWhitelistBridge.StatsCache var5 = this.statsCache.get(var4.uuid());
         if (var5 != null && var5.expires > System.currentTimeMillis()) {
            var2.append(var5.text);
         } else {
            Path var6 = this.stats.resolve(var4.uuid() + ".json");
            if (Files.isRegularFile(var6) && Files.size(var6) <= 16777216L) {
               try {
                  JsonObject var7;
                  try (BufferedReader var8 = Files.newBufferedReader(var6)) {
                     var7 = JsonParser.parseReader(var8).getAsJsonObject();
                  }

                  JsonObject var22 = object(var7, "stats");
                  JsonObject var9 = object(var22, "minecraft:custom");
                  long var10 = number(var9, "minecraft:play_time");
                  long var12 = number(var9, "minecraft:deaths");
                  long var14 = number(var9, "minecraft:walk_one_cm")
                     + number(var9, "minecraft:sprint_one_cm")
                     + number(var9, "minecraft:swim_one_cm")
                     + number(var9, "minecraft:fly_one_cm");
                  long var16 = var10 / 1200L;
                  String var18 = "\n游戏时长："
                     + (var16 / 1440L > 0L ? var16 / 1440L + "天" : "")
                     + var16 % 1440L / 60L
                     + "小时"
                     + var16 % 60L
                     + "分\n挖掘方块："
                     + sum(object(var22, "minecraft:mined"))
                     + "  使用物品："
                     + sum(object(var22, "minecraft:used"))
                     + "\n击杀生物："
                     + number(var9, "minecraft:mob_kills")
                     + "  击杀玩家："
                     + number(var9, "minecraft:player_kills")
                     + "\n死亡："
                     + var12
                     + "  移动："
                     + String.format(Locale.ROOT, "%.1fkm", var14 / 100000.0);
                  var2.append(var18);
                  if (this.statsCache.size() >= 512) {
                     this.statsCache.clear();
                  }

                  this.statsCache.put(var4.uuid(), new QQWhitelistBridge.StatsCache(var18, System.currentTimeMillis() + 60000L));
               } catch (IOException | RuntimeException var21) {
                  var2.append("\n统计文件暂时不可用。");
               }
            } else {
               var2.append("\n统计文件暂时不可用。");
            }
         }
      }

      return var2.toString();
   }

   private static long number(JsonObject var0, String var1) {
      try {
         return var0.has(var1) ? Math.max(0L, var0.get(var1).getAsLong()) : 0L;
      } catch (RuntimeException var3) {
         return 0L;
      }
   }

   private static long sum(JsonObject var0) {
      long var1 = 0L;

      for (String var4 : var0.keySet()) {
         var1 += number(var0, var4);
      }

      return var1;
   }

   private void reply(QQWhitelistBridge.Reply var1, String var2) throws Exception {
      if (this.gateway != null && !this.closed) {
         try {
            this.gateway.reply(var1.group, var1.target, var1.source, var1.event, var2);
         } catch (Exception var4) {
            if (var4 instanceof InterruptedException) {
               Thread.currentThread().interrupt();
               if (this.closed) {
                  return;
               }
            }

            this.getLogger()
               .warning(
                  "官方 QQ 回复未送达：" + (var4 instanceof OfficialGateway.ApiFailure ? var4.getMessage() : var4.getClass().getSimpleName()) + "；不会因此重新执行绑定或密码操作。"
               );
         }
      }
   }

   private void revoke(List<UUID> var1) throws Exception {
      if (this.kickOnLeave && !var1.isEmpty()) {
         this.main(() -> {
            for (UUID var3 : var1) {
               Player var4 = Bukkit.getPlayer(var3);
               if (var4 != null && !this.authorized(var3)) {
                  var4.kickPlayer("QQ 主群绑定资格已撤销，请重新绑定后进入。");
               }
            }

            return true;
         });
      }
   }

   private <T> T main(Callable<T> var1) throws Exception {
      if (Bukkit.isPrimaryThread()) {
         return var1.call();
      }

      CompletableFuture<T> var2 = new CompletableFuture();
      AtomicBoolean var3 = new AtomicBoolean();
      Bukkit.getScheduler().runTask(this.core(), () -> {
         if (!this.closed && var3.compareAndSet(false, true)) {
            try {
               var2.complete(var1.call());
            } catch (Exception var5x) {
               var2.completeExceptionally(var5x);
            }
         } else {
            var2.completeExceptionally(new IllegalStateException("Module stopped"));
         }
      });

      try {
         return var2.get(8L, TimeUnit.SECONDS);
      } catch (TimeoutException var5) {
         var3.compareAndSet(false, true);
         throw var5;
      }
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (!var1.hasPermission("dogservercore.admin")) {
         var1.sendMessage("没有权限。");
         return true;
      }

      if (var4.length != 2 || !var4[0].equalsIgnoreCase("admincode") && !var4[0].equalsIgnoreCase("adminremove")) {
         var1.sendMessage(
            "官方 QQ："
               + (this.gateway == null ? "未配置，普通玩家门禁关闭" : this.gateway.diagnostics())
               + "；授权群 "
               + this.groups.size()
               + " 个；预加入找回 "
               + (this.recoveryUi == null ? "未启用" : "已启用")
               + "；普通登录超时保护 "
               + (this.recoveryGuard == null ? "未启用" : "已启用")
               + "；接入方式 WSS；旧绑定未自动导入。"
         );
         return true;
      }

      if (var1 != Bukkit.getConsoleSender()) {
         var1.sendMessage("管理员登记与撤销只能在服务器本机控制台操作。");
         return true;
      }

      if (this.remoteConsole == null) {
         var1.sendMessage("官方远程命令模块尚未就绪。");
         return true;
      }

      try {
         if (var4[0].equalsIgnoreCase("admincode")) {
            var1.sendMessage("私有登记文件已生成：" + this.remoteConsole.admins().issue(var4[1]) + "。10分钟有效，请只交给对应管理员。");
         } else {
            var1.sendMessage("管理员身份撤销结果：" + this.remoteConsole.admins().remove(var4[1]));
         }
      } catch (Exception var6) {
         var1.sendMessage("操作未完成，核对 owner/admin1/admin2 槽位和目录权限；未输出身份或令牌。");
      }

      return true;
   }

   @Override
   public List<String> onTabComplete(CommandSender var1, Command var2, String var3, String[] var4) {
      return List.of();
   }

   private record Code(UUID uuid, String name, long expires) {
   }

   private record Reply(boolean group, String target, String source, boolean event) {
   }

   private record StatsCache(String text, long expires) {
   }
}
