package cn.dogserver.core.homes;

import cn.dogserver.core.DogServerCore;
import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.permissions.PermissionManager.ResPerm;
import com.bekvon.bukkit.residence.protection.PlayerManager;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;

public final class AchievementResidenceLimits implements Listener {
   private static AchievementResidenceLimits instance;
   private final Object module;
   private final DogServerCore core;
   private final Field stateField;
   private final Set<String> ids;
   private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();
   private final Map<UUID, Integer> counts = new HashMap<>();

   private AchievementResidenceLimits(Object var1, DogServerCore var2) throws ReflectiveOperationException {
      this.module = var1;
      this.core = var2;
      this.stateField = var1.getClass().getDeclaredField("state");
      this.stateField.setAccessible(true);
      ConfigurationSection var3 = var2.getConfig().getConfigurationSection("dog-achievements.definitions");
      this.ids = var3 == null ? Set.of() : Set.copyOf(var3.getKeys(false));
   }

   public static int unlocked(int var0) {
      return Math.min(60, 30 + Math.min(15, Math.max(0, var0)) * 2);
   }

   public static int earned(ConfigurationSection var0, UUID var1, Set<String> var2) {
      if (var0 == null) {
         return 0;
      }

      ConfigurationSection var3 = var0.getConfigurationSection("players." + var1);
      if (var3 == null) {
         return 0;
      }

      int var4 = 0;

      for (String var6 : var2) {
         if (var3.getBoolean(var6 + ".earned", false)) {
            var4++;
         }
      }

      return var4;
   }

   public static void start(Object var0, DogServerCore var1) {
      stop();
      if (Bukkit.getPluginManager().isPluginEnabled("Residence")) {
         try {
            instance = new AchievementResidenceLimits(var0, var1);
            Bukkit.getPluginManager().registerEvents(instance, var1);

            for (Player var3 : Bukkit.getOnlinePlayers()) {
               instance.apply(var3);
            }
         } catch (ReflectiveOperationException var4) {
            var1.getLogger().warning("Achievement residence allowance could not start: " + var4.getClass().getSimpleName());
         }
      }
   }

   public static void stop() {
      AchievementResidenceLimits var0 = instance;
      instance = null;
      if (var0 != null) {
         HandlerList.unregisterAll(var0);

         for (UUID var2 : new ArrayList<>(var0.attachments.keySet())) {
            Player var3 = Bukkit.getPlayer(var2);
            if (var3 != null) {
               var0.release(var3);
            }
         }

         var0.attachments.clear();
         var0.counts.clear();
      }
   }

   public static void sync(Object var0, Player var1) {
      AchievementResidenceLimits var2 = instance;
      if (var2 != null && var2.module == var0) {
         var2.apply(var1);
      }
   }

   private void apply(Player var1) {
      if (var1.isOnline() && this.core.isEnabled() && Bukkit.getPluginManager().isPluginEnabled("Residence")) {
         try {
            ConfigurationSection var2 = (ConfigurationSection)this.stateField.get(this.module);
            int var3 = earned(var2, var1.getUniqueId(), this.ids);
            int var4 = Math.max(unlocked(var3), Residence.getInstance().getPlayerManager().getResidenceCount(var1.getUniqueId()));
            Integer var5 = this.counts.put(var1.getUniqueId(), var3);
            PermissionAttachment var6 = this.attachments.get(var1.getUniqueId());
            String var7 = ResPerm.max_res_$1.getPermission(Integer.toString(var4));
            if (var6 != null && var6.getPermissions().containsKey(var7)) {
               return;
            }

            if (var6 != null) {
               var1.removeAttachment(var6);
            }

            this.attachments.put(var1.getUniqueId(), var1.addAttachment(this.core, var7, true));
            Residence.getInstance().getPermissionManager().removeFromCache(var1);
            if (var5 != null && unlocked(var3) > unlocked(var5)) {
               var1.sendMessage("§a服务器成就已增加你的主领地额度，当前最多可拥有 " + Residence.getInstance().getPlayerManager().getResidencePlayer(var1).getMaxRes() + " 个。");
            }
         } catch (ReflectiveOperationException var8) {
            this.core.getLogger().warning("Achievement residence allowance could not refresh: " + var8.getClass().getSimpleName());
         }
      }
   }

   private void release(Player var1) {
      PermissionAttachment var2 = this.attachments.remove(var1.getUniqueId());
      if (var2 != null) {
         var1.removeAttachment(var2);
      }

      this.counts.remove(var1.getUniqueId());
      if (Bukkit.getPluginManager().isPluginEnabled("Residence")) {
         Residence.getInstance().getPermissionManager().removeFromCache(var1);
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      this.release(var1.getPlayer());
   }

   public static String description(Player var0) {
      AchievementResidenceLimits var1 = instance;
      if (var1 != null && Bukkit.getPluginManager().isPluginEnabled("Residence")) {
         PlayerManager var2 = Residence.getInstance().getPlayerManager();
         int var3 = var2.getResidenceCount(var0.getUniqueId());
         int var4 = var2.getResidencePlayer(var0).getMaxRes();
         int var5 = var1.counts.getOrDefault(var0.getUniqueId(), 0);
         return "\n当前主领地 " + var3 + " / " + var4 + " 个\n已获得服务器成就 " + var5 + " 项，每项增加 2 个，成长上限 60 个";
      } else {
         return "";
      }
   }
}
