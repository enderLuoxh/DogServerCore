package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import fr.xephi.authme.api.v3.AuthMeApi;
import fr.xephi.authme.events.RestoreSessionEvent;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import cn.dogserver.core.CoreKernel;
import org.geysermc.floodgate.api.FloodgateApi;

public final class BedrockAuthenticationModule extends AbstractModule implements Listener {
   private final Map<UUID, BedrockAuthenticationModule.Pending> pending = new HashMap<>();
   private final Map<UUID, Player> restoringSessions = new ConcurrentHashMap<>();
   private final SecureRandom random = new SecureRandom();
   private CoreKernel.Cancellation pulse;
   private long timeoutNanos;
   private long settleNanos;
   private long lastWarning;

   public BedrockAuthenticationModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "bedrock-auth";
   }

   @Override
   public void enable() {
      for (String var2 : List.of("AuthMe", "floodgate")) {
         if (!this.plugin.getServer().getPluginManager().isPluginEnabled(var2)) {
            throw new IllegalStateException("基岩认证缺少依赖: " + var2);
         }
      }

      if (this.plugin.getServer().getPluginManager().isPluginEnabled("FloodgateAuthBridge")) {
         throw new IllegalStateException("独立认证插件仍在运行，禁止重复认证。");
      }

      this.timeoutNanos = TimeUnit.SECONDS.toNanos(Math.max(5, Math.min(60, this.plugin.getConfig().getInt("bedrock-auth.timeout-seconds", 15))));
      this.settleNanos = TimeUnit.MILLISECONDS.toNanos(50L * Math.max(5, Math.min(100, this.plugin.getConfig().getInt("bedrock-auth.retry-ticks", 20))));
      this.register(this);

      for (Player var4 : this.plugin.getServer().getOnlinePlayers()) {
         this.enqueue(var4);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void join(PlayerJoinEvent var1) {
      this.enqueue(var1.getPlayer());
   }

   private void enqueue(Player var1) {
      long var2 = System.nanoTime();
      this.pending.put(var1.getUniqueId(), new BedrockAuthenticationModule.Pending(var1, var2 + this.timeoutNanos, var2 + this.settleNanos, false, false));
      if (this.pulse == null) {
         this.pulse = this.tasks().repeating(this::tick, 1L, 5L);
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      Player var2 = var1.getPlayer();
      this.pending.remove(var2.getUniqueId());
      this.restoringSessions.remove(var2.getUniqueId(), var2);
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onSessionRestore(RestoreSessionEvent var1) {
      Player var2 = var1.getPlayer();
      this.restoringSessions.put(var2.getUniqueId(), var2);
   }

   private void tick() {
      long var1 = System.nanoTime();

      for (Entry var4 : new ArrayList<>(this.pending.entrySet())) {
         UUID var5 = (UUID)var4.getKey();
         BedrockAuthenticationModule.Pending var6 = (BedrockAuthenticationModule.Pending)var4.getValue();
         Player var7 = var6.player();
         if (var7.isOnline() && this.plugin.getServer().getPlayer(var5) == var7 && var1 < var6.deadline()) {
            try {
               FloodgateApi var8 = FloodgateApi.getInstance();
               if (var8.isFloodgatePlayer(var5) && var8.getPlayer(var5) != null) {
                  AuthMeApi var9 = AuthMeApi.getInstance();
                  if (var9.isAuthenticated(var7)) {
                     this.pending.remove(var5);
                     this.restoringSessions.remove(var5, var7);
                  } else {
                     if (!var6.verified()) {
                        var6 = var6.withVerifiedIdentity();
                        this.pending.put(var5, var6);
                     }

                     if (var6.canSubmit(var1, this.restoringSessions.get(var5) == var7)) {
                        this.pending.put(var5, var6.withSubmittedRequest());
                        if (!var9.isRegistered(var7.getName())) {
                           byte[] var10 = new byte[24];
                           this.random.nextBytes(var10);
                           var9.forceRegister(var7, Base64.getUrlEncoder().withoutPadding().encodeToString(var10), true);
                        } else {
                           var9.forceLogin(var7);
                        }
                     }
                  }
               }
            } catch (LinkageError | RuntimeException var11) {
               this.warn(var1, "基岩认证暂未完成；保留 AuthMe 保护。请检查认证依赖状态。");
            }
         } else {
            if (var7.isOnline() && var6.verified() && var1 >= var6.deadline()) {
               this.warn(var1, "基岩认证等待超时：" + var7.getName() + "；未跳过 AuthMe，请检查认证日志与登录表单兼容性。");
            }

            this.pending.remove(var5);
            this.restoringSessions.remove(var5, var7);
         }
      }

      if (this.pending.isEmpty() && this.pulse != null) {
         this.tasks().cancel(this.pulse);
         this.pulse = null;
      }
   }

   private void warn(long var1, String var3) {
      if (this.lastWarning == 0L || var1 - this.lastWarning > TimeUnit.MINUTES.toNanos(5L)) {
         this.plugin.getLogger().warning(var3);
         this.lastWarning = var1;
      }
   }

   @Override
   public void disable() {
      this.tasks().cancel(this.pulse);
      this.pulse = null;
      this.pending.clear();
      this.restoringSessions.clear();
   }

   private record Pending(Player player, long deadline, long earliestSubmit, boolean verified, boolean submitted) {
      BedrockAuthenticationModule.Pending withVerifiedIdentity() {
         return new BedrockAuthenticationModule.Pending(this.player, this.deadline, this.earliestSubmit, true, this.submitted);
      }

      BedrockAuthenticationModule.Pending withSubmittedRequest() {
         return new BedrockAuthenticationModule.Pending(this.player, this.deadline, this.earliestSubmit, this.verified, true);
      }

      boolean canSubmit(long var1, boolean var3) {
         return this.verified && !this.submitted && !var3 && var1 >= this.earliestSubmit && var1 < this.deadline;
      }
   }
}
