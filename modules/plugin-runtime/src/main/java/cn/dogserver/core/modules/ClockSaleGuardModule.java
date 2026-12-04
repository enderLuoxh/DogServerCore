package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import com.economyshop.event.ShopSellEvent;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

public final class ClockSaleGuardModule extends AbstractModule implements Listener {
   public ClockSaleGuardModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "clock-sale-guard";
   }

   @Override
   public void enable() {
      if (this.plugin.getServer().getPluginManager().getPlugin("EconomyShop") != null) {
         this.register(this);
      }
   }

   @Override
   public void disable() {
   }

   public static boolean blocked(Material var0) {
      return var0 == Material.CLOCK;
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onSell(ShopSellEvent var1) {
      if (var1.getShopItem() != null && blocked(var1.getShopItem().getMaterial())) {
         var1.setCancelled(true);
         if (var1.getPlayer() != null) {
            var1.getPlayer().sendMessage("§c钟表禁止出售或回收，请保留在背包中。");
         }
      }
   }
}
