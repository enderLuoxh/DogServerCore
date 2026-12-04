package cn.dogserver.core.compat;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.ModuleTaskScope;
import io.papermc.paper.event.player.PlayerFailMoveEvent;
import io.papermc.paper.event.player.PlayerFailMoveEvent.FailReason;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public final class HomeNetworkCompatibility implements Listener, AutoCloseable {
   private static final Map<DogServerCore, HomeNetworkCompatibility> INSTANCES = new IdentityHashMap<>();
   private final DogServerCore plugin;
   private final Set<String> worlds;
   private final Set<UUID> homePlayers = ConcurrentHashMap.newKeySet();
   private final ModuleTaskScope tasks;
   private ViaHomePacketPolicy via;
   private AutoCloseable matrix;
   private volatile boolean closed;

   private HomeNetworkCompatibility(DogServerCore var1) {
      this.plugin = var1;
      this.tasks = new ModuleTaskScope(var1);
      HashSet var2 = new HashSet();

      for (String var4 : var1.getConfig().getStringList("matrix-compatibility.home-movement-bypass-worlds")) {
         if (var4 != null && !var4.isBlank()) {
            var2.add(var4.trim().toLowerCase(Locale.ROOT));
         }
      }

      this.worlds = Set.copyOf(var2);
   }

   public static void enable(DogServerCore var0) {
      disable(var0);
      HomeNetworkCompatibility var1 = new HomeNetworkCompatibility(var0);
      INSTANCES.put(var0, var1);
      Bukkit.getPluginManager().registerEvents(var1, var0);
      if (Bukkit.getPluginManager().isPluginEnabled("ViaVersion") && Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
         try {
            var1.via = new ViaHomePacketPolicy(var0);
         } catch (LinkageError | RuntimeException var5) {
            var0.getLogger().warning("家园发包兼容未启用：" + var5.getClass().getSimpleName());
         }
      }

      if (Bukkit.getPluginManager().isPluginEnabled("Matrix")) {
         try {
            var1.matrix = new MatrixHomeBuildListener(var0, var1.homePlayers);
         } catch (LinkageError | RuntimeException var4) {
            var0.getLogger().warning("家园建造告警兼容未启用：" + var4.getClass().getSimpleName());
         }
      }

      for (Player var3 : Bukkit.getOnlinePlayers()) {
         var1.update(var3);
      }

      var0.getLogger().info("家园建造兼容已启用：仅限 " + var1.worlds + "；战斗检测、其他世界和无效数据包校验保留。");
   }

   public static void disable(DogServerCore var0) {
      HomeNetworkCompatibility var1 = INSTANCES.remove(var0);
      if (var1 != null) {
         var1.close();
      }
   }

   private boolean home(Player var1) {
      return this.worlds.contains(var1.getWorld().getName().toLowerCase(Locale.ROOT));
   }

   private void update(Player var1) {
      if (!this.closed) {
         boolean var2 = this.home(var1);
         if (var2) {
            this.homePlayers.add(var1.getUniqueId());
         } else {
            this.homePlayers.remove(var1.getUniqueId());
         }

         if (this.via != null) {
            this.via.update(var1.getUniqueId(), var2);
         }

         HomeTickBoundary.update(this.plugin, var1, var2);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onJoin(PlayerJoinEvent var1) {
      this.update(var1.getPlayer());
      UUID var2 = var1.getPlayer().getUniqueId();
      this.tasks.later(() -> this.refresh(var2), 1L);
      this.tasks.later(() -> this.refresh(var2), 20L);
   }

   private void refresh(UUID var1) {
      Player var2 = Bukkit.getPlayer(var1);
      if (var2 != null && var2.isOnline()) {
         this.update(var2);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onWorld(PlayerChangedWorldEvent var1) {
      this.update(var1.getPlayer());
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onQuit(PlayerQuitEvent var1) {
      this.homePlayers.remove(var1.getPlayer().getUniqueId());
      if (this.via != null) {
         this.via.update(var1.getPlayer().getUniqueId(), false);
      }

      HomeTickBoundary.update(this.plugin, var1.getPlayer(), false);
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onFailMove(PlayerFailMoveEvent var1) {
      if (!this.closed && this.home(var1.getPlayer()) && HomeRules.validLocation(var1.getFrom()) && HomeRules.validLocation(var1.getTo())) {
         if (var1.getFailReason() == FailReason.MOVED_TOO_QUICKLY || var1.getFailReason() == FailReason.MOVED_WRONGLY) {
            if (var1.getFrom().getWorld() == var1.getTo().getWorld() && var1.getTo().getWorld() == var1.getPlayer().getWorld()) {
               var1.setAllowed(true);
               var1.setLogWarning(false);
            }
         }
      }
   }

   @Override
   public void close() {
      this.closed = true;
      HandlerList.unregisterAll(this);
      this.tasks.close();
      if (this.via != null) {
         this.via.close();
      }

      if (this.matrix != null) {
         try {
            this.matrix.close();
         } catch (Exception var2) {
         }
      }

      this.homePlayers.clear();
      HomeTickBoundary.close(this.plugin);
   }
}
