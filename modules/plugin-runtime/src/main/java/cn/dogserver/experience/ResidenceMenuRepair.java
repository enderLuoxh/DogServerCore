package cn.dogserver.experience;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.event.ResidenceChangedEvent;
import com.bekvon.bukkit.residence.event.ResidenceFlagChangeEvent;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import com.bekvon.bukkit.residence.protection.FlagPermissions.FlagState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

public final class ResidenceMenuRepair implements Listener {
   private static ResidenceMenuRepair listener;

   public static void install() {
      if (listener == null) {
         listener = new ResidenceMenuRepair();
         Bukkit.getPluginManager().registerEvents(listener, Bukkit.getPluginManager().getPlugin("DogServerCore"));
      }
   }

   public static void uninstall() {
      if (listener != null) {
         HandlerList.unregisterAll(listener);
      }

      listener = null;
   }

   public static boolean command(Player var0, String var1) {
      if (!var1.equalsIgnoreCase("reschild")) {
         return var0.performCommand(var1);
      }

      if (!ExperienceMenus.authenticated(var0)) {
         return true;
      }

      DogServerCore var2 = (DogServerCore)Bukkit.getPluginManager().getPlugin("DogServerCore");
      Object var3 = ExperienceMenus.field(var2, "modules");

      try {
         Object var4 = ((Map)var3.getClass().getMethod("modules").invoke(var3)).get("residence-subzone-ui");
         if (var4 instanceof AbstractModule var5 && var5.isEnabled()) {
            var0.closeInventory();
            ExperienceMenus.call(var4, "begin", new Class[]{Player.class}, var0);
         } else {
            var0.sendMessage("§c子领地功能暂不可用，请联系管理员。");
         }

         return true;
      } catch (ReflectiveOperationException var6) {
         throw new IllegalStateException(var6);
      }
   }

   public static void manage(Object var0, Player var1) {
      page(var0, var1, 0);
   }

   public static List<ClaimedResidence> entries(Object var0, Player var1) {
      if (Residence.getInstance().getPermissionManager().isResidenceAdmin(var1)) {
         ArrayList var2 = new ArrayList<>(Residence.getInstance().getResidenceManager().getResidences().values());
         var2.sort(Comparator.comparing(ClaimedResidence::getName));
         return var2;
      } else {
         return (List<ClaimedResidence>)ExperienceMenus.call(var0, "manageable", new Class[]{Player.class}, var1);
      }
   }

   public static int pages(int var0) {
      return Math.max(1, (var0 + 35) / 36);
   }

   public static void teleports(Object var0, Player var1) {
      pageMode(var0, var1, 0, true);
   }

   public static void page(Object var0, Player var1, int var2) {
      pageMode(var0, var1, var2, false);
   }

   private static void pageMode(Object var0, Player var1, int var2, boolean var3) {
      if (ExperienceMenus.authenticated(var1)) {
         List var4 = entries(var0, var1);
         int var5 = pages(var4.size());
         int var6 = Math.max(0, Math.min(var2, var5 - 1));
         ArrayList var7 = new ArrayList();
         ArrayList var8 = new ArrayList();
         ArrayList<Runnable> var9 = new ArrayList();

         for (ClaimedResidence var11 : (java.lang.Iterable<ClaimedResidence>) var4.subList(var6 * 36, Math.min(var4.size(), var6 * 36 + 36))) {
            var7.add(var11.getName() + "\n世界：" + var11.getWorldName());
            var8.add(var3 ? Material.ENDER_PEARL : Material.GRASS_BLOCK);
            var9.add(
               () -> {
                  if (Residence.getInstance().getResidenceManager().getByName(var11.getName()) != var11) {
                     pageMode(var0, var1, var6, var3);
                  } else if (!Residence.getInstance().getPermissionManager().isResidenceAdmin(var1)
                     && !(Boolean)ExperienceMenus.call(var0, "canManage", new Class[]{Player.class, ClaimedResidence.class}, var1, var11)) {
                     var1.sendMessage("§c你已没有管理此领地的权限。");
                     pageMode(var0, var1, var6, var3);
                  } else {
                     ExperienceMenus.call(var0, var3 ? "teleportResidence" : "openFlags", new Class[]{Player.class, ClaimedResidence.class}, var1, var11);
                  }
               }
            );
         }

         if (var6 > 0) {
            var7.add("上一页");
            var8.add(Material.PAPER);
            var9.add(() -> pageMode(var0, var1, var6 - 1, var3));
         }

         if (var6 + 1 < var5) {
            var7.add("下一页");
            var8.add(Material.PAPER);
            var9.add(() -> pageMode(var0, var1, var6 + 1, var3));
         }

         var7.add("返回领地菜单");
         var8.add(Material.BARRIER);
         var9.add(() -> ExperienceMenus.residence(var0, var1));
         ExperienceMenus.menu(var1, (var3 ? "领地传送 " : "领地管理 ") + (var6 + 1) + "/" + var5, "可管理主领地共 " + var4.size() + " 个，每页最多 36 个。", var7, var8, var9);
      }
   }

   private static boolean frozen(ClaimedResidence var0) {
      for (ClaimedResidence var1 = var0; var1 != null; var1 = var1.getParent()) {
         Map var2 = var1.getPermissions().cuboidFlags;
         if (var2 != null && (Boolean.TRUE.equals(var2.get("day")) || Boolean.TRUE.equals(var2.get("night")))) {
            return true;
         }
      }

      return false;
   }

   private static void resetLater(Player var0) {
      Bukkit.getScheduler().runTask(Bukkit.getPluginManager().getPlugin("DogServerCore"), () -> {
         if (var0.isOnline()) {
            var0.resetPlayerTime();
         }
      });
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void timeFlag(ResidenceFlagChangeEvent var1) {
      if ((var1.getFlag().equalsIgnoreCase("day") || var1.getFlag().equalsIgnoreCase("night")) && var1.getNewState() == FlagState.TRUE) {
         var1.setCancelled(true);
         if (var1.getPlayer() != null) {
            var1.getPlayer().sendMessage("§e领地统一使用世界时间，不能设置固定白天或夜晚。");
         }
      }
   }

   @EventHandler
   public void changed(ResidenceChangedEvent var1) {
      if (frozen(var1.getFrom()) || frozen(var1.getTo())) {
         resetLater(var1.getPlayer());
      }
   }

   @EventHandler
   public void joined(PlayerJoinEvent var1) {
      ClaimedResidence var2 = Residence.getInstance().getResidenceManager().getByLoc(var1.getPlayer().getLocation());
      if (frozen(var2)) {
         resetLater(var1.getPlayer());
      }
   }
}
