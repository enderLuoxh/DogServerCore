package cn.dogserver.qqofficial;

import cn.dogserver.core.CoreKernel;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.qq.QQWhitelistBridge;
import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import com.destroystokyo.paper.profile.PlayerProfile;
import fr.xephi.authme.platform.DialogWindowSpec;
import fr.xephi.authme.platform.PaperDialogActionKeys;
import fr.xephi.authme.platform.PaperDialogHelper;
import fr.xephi.authme.process.register.RegisterSecondaryArgument;
import fr.xephi.authme.process.register.RegistrationType;
import fr.xephi.authme.service.DialogWindowService;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;

public final class PreJoinRecoveryDialog implements Listener, AutoCloseable {
   private volatile boolean closed;
   private final CoreKernel.Cancellation watchdog;
   private static final Key BACK = Key.key("dogcore:password-recovery/back");
   private static final Key CHECK = Key.key("dogcore:password-recovery/check");
   private static final Key SUBMIT = Key.key("dogcore:password-recovery/submit");
   private static final Key BIND_CHECK = Key.key("dogcore:qq-binding/check");
   private static final long NORMAL_LIMIT_MS = 60000L;
   private static final long WHOLE_LIMIT_MS = 480000L;
   private static final int MAX_CONNECTIONS = 256;
   private final DogServerCore core;
   private final QQWhitelistBridge bridge;
   private final AuthMePasswordAdapter authMe;
   private final PreJoinTimeoutGuard guard;
   private final DialogWindowService originalDialogService;
   private final RegisteredListener authConfigure;
   private final RegisteredListener filteredAuthConfigure;
   private final Map<?, ?> authConnectionSessions;
   private final Map<?, ?> authPendingLogins;
   private final Map<?, ?> authPendingRegistrations;
   private final Map<PlayerConfigurationConnection, PreJoinRecoveryDialog.ConnectionState> contexts = Collections.synchronizedMap(new IdentityHashMap<>());
   private final Map<UUID, AtomicBoolean> transactions = new ConcurrentHashMap<>();

   public PreJoinRecoveryDialog(DogServerCore var1, QQWhitelistBridge var2, PreJoinTimeoutGuard var3) throws Exception {
      this.core = var1;
      this.bridge = var2;
      this.guard = var3;
      Plugin var4 = Bukkit.getPluginManager().getPlugin("AuthMe");
      this.authMe = AuthMePasswordAdapter.validated(var4);
      DialogWindowService var5 = null;
      Map var6 = null;
      Map var7 = null;
      Map var8 = null;

      for (RegisteredListener var12 : PlayerCustomClickEvent.getHandlerList().getRegisteredListeners()) {
         if (var12.getPlugin() == var4 && var12.getListener().getClass().getName().equals("fr.xephi.authme.listener.PaperDialogFlowListener")) {
            if (var12.getPriority() != EventPriority.NORMAL) {
               throw new IllegalStateException("AuthMe click priority changed");
            }

            Field var13 = var12.getListener().getClass().getDeclaredField("dialogWindowService");
            var13.setAccessible(true);
            var5 = (DialogWindowService)var13.get(var12.getListener());
            Field var14 = var12.getListener().getClass().getDeclaredField("connectionSessions");
            var14.setAccessible(true);
            var6 = (Map)var14.get(var12.getListener());
            Field var15 = var12.getListener().getClass().getDeclaredField("pendingLoginResponses");
            var15.setAccessible(true);
            var7 = (Map)var15.get(var12.getListener());
            Field var16 = var12.getListener().getClass().getDeclaredField("pendingRegisterResponses");
            var16.setAccessible(true);
            var8 = (Map)var16.get(var12.getListener());
            break;
         }
      }

      if (var5 == null) {
         throw new IllegalStateException("Original AuthMe Dialog service absent");
      }

      this.originalDialogService = var5;
      this.authConnectionSessions = var6;
      this.authPendingLogins = var7;
      this.authPendingRegistrations = var8;
      HandlerList var17 = AsyncPlayerConnectionConfigureEvent.getHandlerList();
      RegisteredListener var18 = null;

      for (RegisteredListener var22 : var17.getRegisteredListeners()) {
         if (var22.getPlugin() == var4 && var22.getListener().getClass().getName().equals("fr.xephi.authme.listener.PaperDialogFlowListener")) {
            if (var18 != null) {
               throw new IllegalStateException("Multiple AuthMe pre-join listeners");
            }

            var18 = var22;
         }
      }

      if (var18 == null) {
         throw new IllegalStateException("AuthMe pre-join listener absent");
      }

      this.authConfigure = var18;
      this.filteredAuthConfigure = new RegisteredListener(var18.getListener(), (var2x, var3x) -> {
         PlayerProfile var4x = ((AsyncPlayerConnectionConfigureEvent)var3x).getConnection().getProfile();
         if (var4x == null || var4x.getId() == null || !var2.isFloodgateIdentity(var4x.getId())) {
            this.authConfigure.callEvent(var3x);
         }
      }, var18.getPriority(), var4, var18.isIgnoringCancelled());
      this.watchdog = var1.kernel().exact("qq-bridge", "prejoin-recovery", 1, 4, this::checkTimeouts);
      var17.unregister(this.authConfigure);
      var17.register(this.filteredAuthConfigure);
   }

   @EventHandler(priority = EventPriority.LOWEST)
   public void onConfigure(AsyncPlayerConnectionConfigureEvent var1) {
      PlayerConfigurationConnection var2 = var1.getConnection();
      PlayerProfile var3 = var2.getProfile();
      if (var3 != null && var3.getId() != null && var3.getName() != null) {
         String var4 = var3.getName();
         UUID var5 = var3.getId();
         if (!var4.startsWith(".") && !this.bridge.isFloodgateIdentity(var5) && var4.matches("[A-Za-z0-9_]{3,16}")) {
            boolean var6;
            try {
               var6 = this.authMe.isRegistered(var4);
            } catch (RuntimeException var13) {
               var2.disconnect(Component.text("无法确认账号注册状态，请稍后重试。"));
               return;
            }

            ArrayList var7 = new ArrayList();
            boolean var8;
            synchronized (this.contexts) {
               var8 = this.contexts.size() >= 256;
               if (!var8) {
                  for (PreJoinRecoveryDialog.ConnectionState var11 : this.contexts.values()) {
                     if (var11.uuid.equals(var5) && var11.connection != var2 && var11.connection.isConnected()) {
                        var7.add(var11);
                     }
                  }

                  if (var7.isEmpty()) {
                     PreJoinRecoveryDialog.ConnectionState var17 = new PreJoinRecoveryDialog.ConnectionState(var5, var4, var2);
                     var17.registered = var6;
                     var17.bindingFirst = this.bridge.requiresPreJoinBinding(var5);
                     this.contexts.putIfAbsent(var2, var17);
                  } else {
                     for (PreJoinRecoveryDialog.ConnectionState var19 : (java.lang.Iterable<PreJoinRecoveryDialog.ConnectionState>) var7) {
                        this.contexts.remove(var19.connection);
                     }
                  }
               }
            }

            if (var8) {
               var2.disconnect(Component.text("登录队列已满，请稍后再试。"));
            } else {
               if (!var7.isEmpty()) {
                  for (PreJoinRecoveryDialog.ConnectionState var18 : (java.lang.Iterable<PreJoinRecoveryDialog.ConnectionState>) var7) {
                     this.bridge.recoveryService().disconnect(var18.connection);
                     var18.connection.disconnect(Component.text("账号存在并发登录请求，请重新连接。"));
                  }

                  var2.disconnect(Component.text("账号存在并发登录请求，请重新连接。"));
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.LOWEST)
   public void checkResetLogin(PlayerCustomClickEvent var1) {
      if (var1.getCommonConnection() instanceof PlayerConfigurationConnection var2) {
         PreJoinRecoveryDialog.ConnectionState var8 = this.contexts.get(var2);
         if (var8 != null
            && var8.bindingFirst
            && !var8.bindingApproved
            && (
               PaperDialogActionKeys.PRE_JOIN_LOGIN_SUBMIT.equals(var1.getIdentifier())
                  || PaperDialogActionKeys.PRE_JOIN_LOGIN_RECOVERY.equals(var1.getIdentifier())
                  || PaperDialogActionKeys.PRE_JOIN_REGISTER_SUBMIT.equals(var1.getIdentifier())
            )) {
            this.bridge.cancelPreJoinBinding(var8.uuid);
            var2.disconnect(Component.text("必须先完成 QQ 身份验证，不能提前提交账号密码。"));
            return;
         }
      }

      if (PaperDialogActionKeys.PRE_JOIN_LOGIN_SUBMIT.equals(var1.getIdentifier()) && var1.getCommonConnection() instanceof PlayerConfigurationConnection var7) {
         PreJoinRecoveryDialog.ConnectionState var10 = this.contexts.get(var7);
         if (var10 != null && var10.passwordWasReset) {
            DialogResponseView var4 = var1.getDialogResponseView();

            try {
               if (var10.resetting || var4 == null || !this.authMe.passwordMatches(var10.name, var4.getText("password"))) {
                  this.bridge.recoveryService().disconnect(var7);
                  var7.disconnect(Component.text("密码不正确，请使用重置后的新密码重新连接。"));
               }
            } catch (RuntimeException var6) {
               var7.disconnect(Component.text("暂时无法核对新密码，请重新连接。"));
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onClick(PlayerCustomClickEvent var1) {
      if (var1.getCommonConnection() instanceof PlayerConfigurationConnection var2) {
         PreJoinRecoveryDialog.ConnectionState var5 = this.contexts.get(var2);
         if (var5 != null && var2.isConnected() && !var5.resetting) {
            if (var5.bindingFirst && !var5.bindingApproved) {
               if (BIND_CHECK.equals(var1.getIdentifier())) {
                  if (this.bridge.verifiedPreJoinBinding(var5.uuid, var5.name, var2) != null) {
                     this.bindingApproved(var2);
                  } else {
                     this.showBindingState(var5);
                  }
               } else if (PaperDialogActionKeys.PRE_JOIN_LOGIN_SUBMIT.equals(var1.getIdentifier())
                  || PaperDialogActionKeys.PRE_JOIN_LOGIN_RECOVERY.equals(var1.getIdentifier())
                  || PaperDialogActionKeys.PRE_JOIN_REGISTER_SUBMIT.equals(var1.getIdentifier())) {
                  var2.disconnect(Component.text("请先完成 QQ 身份验证，然后重新连接。"));
               }
            } else {
               Key var4 = var1.getIdentifier();
               if (PaperDialogActionKeys.PRE_JOIN_LOGIN_SUBMIT.equals(var4)) {
                  var5.initialLoginPatched = false;
               } else if (PaperDialogActionKeys.PRE_JOIN_LOGIN_RECOVERY.equals(var4)) {
                  this.startRecovery(var5);
               } else if (BACK.equals(var4)) {
                  this.bridge.recoveryService().disconnect(var2);
                  this.showOriginalLogin(var5);
               } else if (CHECK.equals(var4)) {
                  this.showCurrent(var5);
               } else if (SUBMIT.equals(var4)) {
                  this.submit(var5, var1.getDialogResponseView());
               }
            }
         }
      }
   }

   public void bindingApproved(Object var1) {
      if (var1 instanceof PlayerConfigurationConnection var2) {
         Bukkit.getScheduler().runTask(this.core, () -> {
            PreJoinRecoveryDialog.ConnectionState var2x = this.contexts.get(var2);
            if (var2x != null && var2x.bindingFirst && !var2x.bindingApproved && var2.isConnected()) {
               if (this.bridge.verifiedPreJoinBinding(var2x.uuid, var2x.name, var2) != null) {
                  var2x.bindingApproved = true;
                  var2x.normalUntil = System.currentTimeMillis() + (var2x.registered ? 60000L : 90000L);
                  this.guard.qqVerified(var2);
                  var2x.initialLoginPatched = true;
                  if (var2x.registered) {
                     this.showOriginalLogin(var2x);
                  } else {
                     this.showOriginalRegister(var2x);
                  }
               }
            }
         });
      }
   }

   public void approved(String var1) {
      Bukkit.getScheduler().runTask(this.core, () -> {
         if (this.bridge.recoveryService().approvedConnection(var1) instanceof PlayerConfigurationConnection var3) {
            PreJoinRecoveryDialog.ConnectionState var4 = this.contexts.get(var3);
            if (var4 != null && var3.isConnected() && this.bridge.recoveryService().phase(var4.uuid, var3) == PasswordRecoveryService.Phase.READY_TO_SET) {
               this.showNewPassword(var4, "QQ 身份验证已通过，请设置新密码。");
            }
         }
      });
   }

   @EventHandler
   public void joined(PlayerJoinEvent var1) {
      this.bridge.recoveryService().revokeBinding(var1.getPlayer().getUniqueId());
      synchronized (this.contexts) {
         this.contexts.values().removeIf(var1x -> var1x.uuid.equals(var1.getPlayer().getUniqueId()));
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      this.bridge.recoveryService().revokeBinding(var1.getPlayer().getUniqueId());
   }

   @EventHandler
   public void closed(PlayerConnectionCloseEvent var1) {
      UUID var2 = var1.getPlayerUniqueId();
      synchronized (this.contexts) {
         this.contexts.values().removeIf(var2x -> {
            if (var2x.uuid.equals(var2) && !var2x.connection.isConnected()) {
               this.bridge.recoveryService().disconnect(var2x.connection);
               return true;
            } else {
               return false;
            }
         });
      }
   }

   private void checkTimeouts() {
      long var1 = System.currentTimeMillis();
      ArrayList var3;
      synchronized (this.contexts) {
         var3 = new ArrayList<>(this.contexts.values());
      }

      for (PreJoinRecoveryDialog.ConnectionState var5 : (java.lang.Iterable<PreJoinRecoveryDialog.ConnectionState>) var3) {
         if (!this.closed && !var5.initialLoginPatched && !var5.recovering && !var5.resetting && var5.connection.isConnected()) {
            Object var6 = this.authConnectionSessions.get(var5.connection);
            if (var6 != null && (this.authPendingLogins.containsKey(var6) || this.authPendingRegistrations.containsKey(var6))) {
               var5.initialLoginPatched = true;
               if (var5.bindingFirst) {
                  this.showBindingState(var5);
               } else if (var5.registered) {
                  var5.connection
                     .getAudience()
                     .showDialog(
                        PaperDialogHelper.createPreJoinLoginDialog(this.withRecoveryButton(this.originalDialogService.createPreJoinLoginDialog(var5.name)))
                     );
               }
            }
         }

         if (!var5.connection.isConnected()) {
            this.contexts.remove(var5.connection);
            this.bridge.recoveryService().disconnect(var5.connection);
         } else if (var1 - var5.startedAt >= 480000L
            || var5.bindingFirst && !var5.bindingApproved && var5.initialLoginPatched && this.bridge.preJoinBindingCode(var5.uuid, var5.connection) == null
            || (!var5.bindingFirst || var5.bindingApproved) && !var5.recovering && var1 >= var5.normalUntil) {
            this.contexts.remove(var5.connection);
            this.bridge.recoveryService().disconnect(var5.connection);
            var5.connection.disconnect(Component.text("身份验证等待超时，请重新连接。"));
         }
      }
   }

   private void showBindingState(PreJoinRecoveryDialog.ConnectionState var1) {
      if (var1.connection.isConnected() && var1.bindingFirst && !var1.bindingApproved) {
         PreJoinBindingService.Request var2 = this.bridge.beginPreJoinBinding(var1.uuid, var1.name, var1.connection);
         if (var2 == null) {
            var1.connection.disconnect(Component.text("QQ 身份验证暂不可用，请稍后重试。"));
         } else {
            this.guard.awaitQQ(var1.connection);
            var1.connection
               .getAudience()
               .showDialog(
                  Dialog.create(
                     var2x -> var2x.empty()
                        .base(
                           DialogBase.builder(Component.text("大黑狗服务器 - QQ 身份绑定"))
                              .canCloseWithEscape(false)
                              .body(
                                 List.of(
                                    DialogBody.plainMessage(
                                       Component.text(
                                          "当前游戏账号尚未绑定 QQ。\n请在任一玩家主群发送六位验证码：" + var2.code() + "\n验证码有效 5 分钟，请勿将验证码转发给其他人。\nQQ群验证通过后，再输入已有账号密码或注册新账号。"
                                       )
                                    )
                                 )
                              )
                              .build()
                        )
                        .type(DialogType.notice(this.button("检查 QQ 验证状态", BIND_CHECK)))
                  )
               );
         }
      }
   }

   private void showOriginalRegister(PreJoinRecoveryDialog.ConnectionState var1) {
      if (var1.connection.isConnected()) {
         var1.connection
            .getAudience()
            .showDialog(
               PaperDialogHelper.createPreJoinRegisterDialog(
                  this.originalDialogService.createPreJoinRegisterDialog(var1.name, RegistrationType.PASSWORD, RegisterSecondaryArgument.CONFIRMATION)
               )
            );
      }
   }

   private void startRecovery(PreJoinRecoveryDialog.ConnectionState var1) {
      if (!var1.resetting) {
         if (this.bridge.recoveryService().phase(var1.uuid, var1.connection) != null) {
            var1.recovering = true;
            this.showCurrent(var1);
         } else {
            InetSocketAddress var2 = var1.connection.getClientAddress();
            String var3 = var2 != null && var2.getAddress() != null ? var2.getAddress().getHostAddress() : "unknown";
            PasswordRecoveryService.Request var4 = this.bridge.beginPreJoinRecovery(var1.uuid, var1.name, var1.connection, var3);
            if (var4 == null) {
               var1.recovering = false;
               var1.normalUntil = System.currentTimeMillis() + 60000L;
               this.guard.resetNormalDeadline(var1.connection);
               this.showNotice(var1, "QQ 找回暂不可用或申请频率过高，请稍后再试。", "返回原登录界面");
            } else {
               var1.recovering = true;
               this.showCode(var1, var4.code());
            }
         }
      }
   }

   private void showCurrent(PreJoinRecoveryDialog.ConnectionState var1) {
      PasswordRecoveryService.Phase var2 = this.bridge.recoveryService().phase(var1.uuid, var1.connection);
      if (var2 == PasswordRecoveryService.Phase.READY_TO_SET) {
         this.showNewPassword(var1, "QQ 身份验证已通过，请设置新密码。");
      } else if (var2 == PasswordRecoveryService.Phase.WAITING_GROUP) {
         String var3 = this.bridge.recoveryService().pendingCode(var1.uuid, var1.connection);
         if (var3 == null) {
            this.showOriginalLogin(var1);
            return;
         }

         this.showCode(var1, var3);
      } else {
         this.showOriginalLogin(var1);
      }
   }

   private void showCode(PreJoinRecoveryDialog.ConnectionState var1, String var2) {
      var1.connection
         .getAudience()
         .showDialog(
            Dialog.create(
               var2x -> var2x.empty()
                  .base(
                     DialogBase.builder(Component.text("大黑狗服务器 - 密码找回"))
                        .canCloseWithEscape(false)
                        .body(List.of(DialogBody.plainMessage(Component.text("请在原绑定的 QQ 主群发送：找回 " + var2 + "\n验证码有效 5 分钟，请勿为别人确认。\n原密码在设置新密码之前保持有效。"))))
                        .build()
                  )
                  .type(DialogType.confirmation(this.button("检查验证状态", CHECK), this.button("返回登录", BACK)))
            )
         );
   }

   private void showNewPassword(PreJoinRecoveryDialog.ConnectionState var1, String var2) {
      var1.connection
         .getAudience()
         .showDialog(
            Dialog.create(
               var2x -> var2x.empty()
                  .base(
                     DialogBase.builder(Component.text("大黑狗服务器 - 设置新密码"))
                        .canCloseWithEscape(false)
                        .body(List.of(DialogBody.plainMessage(Component.text(var2 + "\n输入两次新密码。此操作不会自动登录。\n注意：Minecraft 原生文本框不提供密码遮挡，注意周围环境。"))))
                        .inputs(
                           List.of(
                              DialogInput.text("new_password", Component.text("新密码")).maxLength(72).build(),
                              DialogInput.text("confirm_password", Component.text("再次输入密码")).maxLength(72).build()
                           )
                        )
                        .build()
                  )
                  .type(DialogType.confirmation(this.button("确定修改", SUBMIT), this.button("返回登录", BACK)))
            )
         );
   }

   private void showNotice(PreJoinRecoveryDialog.ConnectionState var1, String var2, String var3) {
      var1.connection
         .getAudience()
         .showDialog(
            Dialog.create(
               var3x -> var3x.empty()
                  .base(
                     DialogBase.builder(Component.text("大黑狗服务器 - 身份验证"))
                        .canCloseWithEscape(false)
                        .body(List.of(DialogBody.plainMessage(Component.text(var2))))
                        .build()
                  )
                  .type(DialogType.notice(this.button(var3, BACK)))
            )
         );
   }

   private ActionButton button(String var1, Key var2) {
      return ActionButton.builder(Component.text(var1)).action(DialogAction.customClick(var2, null)).build();
   }

   private void showOriginalLogin(PreJoinRecoveryDialog.ConnectionState var1) {
      var1.recovering = false;
      var1.resetting = false;
      var1.normalUntil = System.currentTimeMillis() + 60000L;
      this.guard.resetNormalDeadline(var1.connection);
      this.guard.applying(var1.connection, false);
      if (var1.connection.isConnected()) {
         var1.initialLoginPatched = true;
         DialogWindowSpec var2 = this.withRecoveryButton(this.originalDialogService.createPreJoinLoginDialog(var1.name));
         var1.connection.getAudience().showDialog(PaperDialogHelper.createPreJoinLoginDialog(var2));
      }
   }

   private DialogWindowSpec withRecoveryButton(DialogWindowSpec var1) {
      return new DialogWindowSpec(
         var1.title(), var1.inputs(), var1.primaryButtonLabel(), "忘记密码", true, var1.canCloseWithEscape(), "forgot_password", var1.body()
      );
   }

   private void submit(PreJoinRecoveryDialog.ConnectionState var1, DialogResponseView var2) {
      if (!var1.resetting && var2 != null) {
         if (this.bridge.recoveryService().phase(var1.uuid, var1.connection) != PasswordRecoveryService.Phase.READY_TO_SET) {
            this.showOriginalLogin(var1);
         } else {
            String var3 = var2.getText("new_password");
            String var4 = var2.getText("confirm_password");
            if (var3 != null && !var3.isBlank() && var3.length() <= 72 && var3.equals(var4)) {
               BindingRegistry.Member var5 = this.bridge.boundPreJoinOwner(var1.uuid, var1.name);
               if (var5 == null) {
                  var1.connection.disconnect(Component.text("账号的 QQ 绑定已失效。"));
               } else if (this.transactions.computeIfAbsent(var1.uuid, var0 -> new AtomicBoolean()).compareAndSet(false, true)) {
                  PasswordRecoveryService.Claim var6 = this.bridge.recoveryService().consume(var1.uuid, var1.connection, var5);
                  if (var6 == null) {
                     this.transactions.remove(var1.uuid);
                     this.showOriginalLogin(var1);
                  } else {
                     var1.resetting = true;
                     this.guard.applying(var1.connection, true);
                     Bukkit.getScheduler()
                        .runTaskAsynchronously(
                           this.core,
                           () -> {
                              if (!this.closed
                                 && var1.connection.isConnected()
                                 && this.contexts.get(var1.connection) == var1
                                 && var5.equals(this.bridge.boundPreJoinOwner(var1.uuid, var1.name))) {
                                 AuthMePasswordAdapter.Result var5x = this.authMe.updateAndRevoke(var6.name(), var3);
                                 Bukkit.getScheduler().runTask(this.core, () -> {
                                    this.transactions.remove(var1.uuid);
                                    if (var1.connection.isConnected() && this.contexts.get(var1.connection) == var1) {
                                       if (var5x.success()) {
                                          try {
                                             this.authMe.logoutAnyLivePlayer(var1.name);
                                          } catch (RuntimeException var4xx) {
                                             this.core.getLogger().severe("[QQ 找回] 无法强制退出当前账号的其他登录状态：" + var4xx.getClass().getSimpleName());
                                             var1.connection.disconnect(Component.text("会话撤销未确认，请联系管理员核对。"));
                                             return;
                                          }

                                          var1.passwordWasReset = true;
                                          this.bridge.recoveryService().completed(var1.uuid);
                                          var1.resetting = false;
                                          var1.recovering = false;
                                          var1.normalUntil = System.currentTimeMillis() + 60000L;
                                          this.guard.applying(var1.connection, false);
                                          this.guard.resetNormalDeadline(var1.connection);
                                          this.showNotice(var1, "密码已修改成功，旧密码及旧 IP 会话已撤销。\n请返回登录页，使用新密码登录。", "返回原登录界面");
                                       } else {
                                          this.core.getLogger().severe("[QQ 找回] AuthMe 密码事务未确认：account=" + var1.name + ", reason=" + var5x.reason());
                                          var1.connection.disconnect(Component.text("改密结果未确认，无法继续操作，请联系管理员核对。"));
                                       }
                                    }
                                 });
                              } else {
                                 this.transactions.remove(var1.uuid);
                              }
                           }
                        );
                  }
               }
            } else {
               this.showNewPassword(var1, "两次密码不一致或不符合格式，请重新输入。");
            }
         }
      }
   }

   @Override
   public void close() {
      this.closed = true;
      this.watchdog.cancel();
      HandlerList var1 = AsyncPlayerConnectionConfigureEvent.getHandlerList();
      var1.unregister(this.filteredAuthConfigure);
      if (this.authConfigure.getPlugin().isEnabled()) {
         var1.register(this.authConfigure);
      }

      synchronized (this.contexts) {
         for (PreJoinRecoveryDialog.ConnectionState var4 : this.contexts.values()) {
            this.bridge.recoveryService().disconnect(var4.connection);
         }

         this.contexts.clear();
      }

      this.transactions.clear();
   }

   private static final class ConnectionState {
      final UUID uuid;
      final String name;
      final PlayerConfigurationConnection connection;
      final long startedAt;
      volatile long normalUntil;
      volatile boolean recovering;
      volatile boolean resetting;
      volatile boolean initialLoginPatched;
      volatile boolean passwordWasReset;
      volatile boolean bindingFirst;
      volatile boolean bindingApproved;
      volatile boolean registered;

      ConnectionState(UUID var1, String var2, PlayerConfigurationConnection var3) {
         this.uuid = var1;
         this.name = var2;
         this.connection = var3;
         this.startedAt = System.currentTimeMillis();
         this.normalUntil = this.startedAt + 60000L;
      }
   }
}
