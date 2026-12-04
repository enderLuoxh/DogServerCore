package cn.dogserver.core.homes;

import cn.dogserver.core.DogServerCore;
import com.earth2me.essentials.User;
import fr.xephi.authme.api.v3.AuthMeApi;
import net.essentialsx.api.v2.events.HomeModifyEvent;
import net.essentialsx.api.v2.events.HomeModifyEvent.HomeModifyCause;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;

public final class HomeMutationGuard {
   public static void guard(DogServerCore var0, HomeModifyEvent var1) {
      HomeModifyCause var2 = var1.getCause();
      if (var2 == HomeModifyCause.CREATE || var2 == HomeModifyCause.UPDATE) {
         if (var1.getHomeOwner() instanceof User var3) {
            Player var6 = Bukkit.getPlayer(var3.getUUID());
            if (var6 != null && Bukkit.getPluginManager().isPluginEnabled("AuthMe") && !AuthMeApi.getInstance().isAuthenticated(var6)) {
               var1.setCancelled(true);
               var6.sendMessage("§c请先完成登录。");
            } else if (var2 == HomeModifyCause.CREATE
               && var6 != null
               && var3.getHomes().size() >= PersonalHomes.unlocked(var6.getStatistic(Statistic.PLAY_ONE_MINUTE))) {
               var1.setCancelled(true);
               var6.sendMessage("§c已达到当前可设置数量：" + PersonalHomes.unlocked(var6.getStatistic(Statistic.PLAY_ONE_MINUTE)) + " 个。每游玩30分钟解锁5个，最多50个。");
            } else {
               Location var5 = var1.getNewLocation();
               if (var5 == null || var5.getWorld() == null || var0.warzone().isWarzoneWorld(var5.getWorld())) {
                  var1.setCancelled(true);
                  if (var6 != null) {
                     var6.sendMessage("§c此世界不能设置或移动个人家园。");
                  }
               }
            }
         }
      }
   }
}
