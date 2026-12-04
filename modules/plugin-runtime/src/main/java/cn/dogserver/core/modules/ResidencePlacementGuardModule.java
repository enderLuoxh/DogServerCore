package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;

public final class ResidencePlacementGuardModule extends AbstractModule implements Listener {
   public ResidencePlacementGuardModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "residence-placement-guard";
   }

   @Override
   public void enable() {
      if (!this.plugin.getServer().getPluginManager().isPluginEnabled("Residence")) {
         throw new IllegalStateException("Residence 未加载");
      }

      this.register(this);
   }

   @Override
   public void disable() {
      this.unregister(this);
   }

   private boolean allowed(Player var1, Location var2, String var3) {
      ClaimedResidence var4 = ClaimedResidence.getByLoc(var2);
      return var4 != null && !var4.isOwner(var1) && !var1.hasPermission("residence.admin")
         ? var4.getPermissions().playerHas(var1, var3, true) || var4.getPermissions().playerHas(var1, "build", true)
         : true;
   }

   private void deny(Player var1) {
      this.plugin.language().send(var1, "residence.no-place-permission");
   }

   @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
   public void onBlockPlace(BlockPlaceEvent var1) {
      if (!this.allowed(var1.getPlayer(), var1.getBlockPlaced().getLocation(), "place")) {
         var1.setCancelled(true);
         this.deny(var1.getPlayer());
      }
   }

   @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
   public void onBucket(PlayerBucketEmptyEvent var1) {
      if (!this.allowed(var1.getPlayer(), var1.getBlock().getLocation(), "use")) {
         var1.setCancelled(true);
         this.plugin.language().send(var1.getPlayer(), "residence.no-use-permission");
      }
   }

   @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
   public void onHangingPlace(HangingPlaceEvent var1) {
      Player var2 = var1.getPlayer();
      if (var2 != null && !this.allowed(var2, var1.getEntity().getLocation(), "place")) {
         var1.setCancelled(true);
         this.deny(var2);
      }
   }

   @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
   public void onEntityPlace(EntityPlaceEvent var1) {
      Player var2 = var1.getPlayer();
      if (var2 != null && !this.allowed(var2, var1.getEntity().getLocation(), "place")) {
         var1.setCancelled(true);
         this.deny(var2);
      }
   }
}
