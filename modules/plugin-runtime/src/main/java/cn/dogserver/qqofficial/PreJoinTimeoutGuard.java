package cn.dogserver.qqofficial;

import cn.dogserver.core.DogServerCore;
import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import com.destroystokyo.paper.profile.PlayerProfile;
import fr.xephi.authme.api.v3.AuthMeApi;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.scheduler.BukkitTask;

public final class PreJoinTimeoutGuard implements Listener, AutoCloseable {
   private final BukkitTask watchdog;
   private static final long NORMAL_MS = 60000L;
   private static final long MAX_MS = 480000L;
   private static final int MAX_CONNECTIONS = 512;
   private final Map<PlayerConfigurationConnection, PreJoinTimeoutGuard.Record> sessions = Collections.synchronizedMap(new IdentityHashMap<>());
   private final Map<PlayerConfigurationConnection, Long> normalDeadlines = Collections.synchronizedMap(new IdentityHashMap<>());
   private final Set<PlayerConfigurationConnection> applying = Collections.newSetFromMap(new ConcurrentHashMap<>());
   private final PasswordRecoveryService recovery;
   private final Map<PlayerConfigurationConnection, Long> qqFirstUntil = Collections.synchronizedMap(new IdentityHashMap<>());

   public void awaitQQ(PlayerConfigurationConnection var1) {
      this.qqFirstUntil.put(var1, System.currentTimeMillis() + 300000L);
   }

   public void qqVerified(PlayerConfigurationConnection var1) {
      this.qqFirstUntil.remove(var1);
      this.resetNormalDeadline(var1);
   }

   public PreJoinTimeoutGuard(DogServerCore var1, PasswordRecoveryService var2) {
      this.recovery = var2;
      this.watchdog = Bukkit.getScheduler().runTaskTimer(var1, this::check, 20L, 20L);
   }

   @EventHandler(priority = EventPriority.LOWEST)
   public void configured(AsyncPlayerConnectionConfigureEvent var1) {
      PlayerConfigurationConnection var2 = var1.getConnection();
      PlayerProfile var3 = var2.getProfile();
      if (var3 != null && var3.getId() != null && var3.getName() != null && !var3.getName().startsWith(".")) {
         try {
            AuthMeApi var4 = AuthMeApi.getInstance();
            if (var4 == null || !var4.isRegistered(var3.getName())) {
               return;
            }
         } catch (Exception var8) {
            var2.disconnect(Component.text("账号状态无法确认，请稍后重连。"));
            return;
         }

         boolean var9;
         synchronized (this.sessions) {
            var9 = this.sessions.size() >= 512;
            if (!var9) {
               this.sessions.putIfAbsent(var2, new PreJoinTimeoutGuard.Record(var3.getId(), var2, System.currentTimeMillis()));
               this.normalDeadlines.putIfAbsent(var2, System.currentTimeMillis() + 60000L);
            }
         }

         if (var9) {
            var2.disconnect(Component.text("登录队列已满，请稍后再试。"));
         }
      }
   }

   public void applying(PlayerConfigurationConnection var1, boolean var2) {
      if (var2) {
         this.applying.add(var1);
      } else {
         this.applying.remove(var1);
      }
   }

   public void resetNormalDeadline(PlayerConfigurationConnection var1) {
      if (this.sessions.containsKey(var1)) {
         this.normalDeadlines.put(var1, System.currentTimeMillis() + 60000L);
      }
   }

   @EventHandler
   public void joined(PlayerJoinEvent var1) {
      UUID var2 = var1.getPlayer().getUniqueId();
      synchronized (this.sessions) {
         this.sessions.entrySet().removeIf(var2x -> {
            if (!var2x.getValue().uuid().equals(var2)) {
               return false;
            }

            this.normalDeadlines.remove(var2x.getKey());
            this.applying.remove(var2x.getKey());
            this.qqFirstUntil.remove(var2x.getKey());
            return true;
         });
      }
   }

   @EventHandler
   public void closed(PlayerConnectionCloseEvent var1) {
      UUID var2 = var1.getPlayerUniqueId();
      synchronized (this.sessions) {
         this.sessions.entrySet().removeIf(var2x -> {
            if (var2x.getValue().uuid().equals(var2) && !var2x.getKey().isConnected()) {
               this.normalDeadlines.remove(var2x.getKey());
               this.applying.remove(var2x.getKey());
               this.qqFirstUntil.remove(var2x.getKey());
               return true;
            } else {
               return false;
            }
         });
      }
   }

   private void check() {
      long var1 = System.currentTimeMillis();
      ArrayList var3;
      synchronized (this.sessions) {
         var3 = new ArrayList<>(this.sessions.values());
      }

      for (PreJoinTimeoutGuard.Record var5 : (java.lang.Iterable<PreJoinTimeoutGuard.Record>) var3) {
         PlayerConfigurationConnection var6 = var5.connection();
         if (!var6.isConnected()) {
            this.sessions.remove(var6);
            this.normalDeadlines.remove(var6);
            this.applying.remove(var6);
            this.qqFirstUntil.remove(var6);
            this.recovery.disconnect(var6);
         } else {
            boolean var7 = this.recovery.phase(var5.uuid(), var6) != null || this.applying.contains(var6);
            Long var8 = this.qqFirstUntil.get(var6);
            boolean var9 = var8 != null && var1 < var8;
            long var10 = this.normalDeadlines.getOrDefault(var6, var5.startedAt() + 60000L);
            if (var1 - var5.startedAt() >= 480000L || var8 != null && var1 >= var8 || !var7 && !var9 && var1 >= var10) {
               this.sessions.remove(var6);
               this.normalDeadlines.remove(var6);
               this.applying.remove(var6);
               this.qqFirstUntil.remove(var6);
               this.recovery.disconnect(var6);
               var6.disconnect(Component.text("身份验证超时，请重新连接。"));
            }
         }
      }
   }

   @Override
   public void close() {
      this.watchdog.cancel();
      synchronized (this.sessions) {
         this.sessions.clear();
         this.normalDeadlines.clear();
         this.applying.clear();
         this.qqFirstUntil.clear();
      }
   }

   private record Record(UUID uuid, PlayerConfigurationConnection connection, long startedAt) {
   }
}
