package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import net.coreprotect.CoreProtect;
import net.coreprotect.CoreProtectAPI;
import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;

public final class SelectiveAuditModule extends AbstractModule implements Listener {
   private CoreProtectAPI coreProtect;

   public SelectiveAuditModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "selective-audit";
   }

   @Override
   public void enable() {
      if (this.plugin.getServer().getPluginManager().getPlugin("CoreProtect") instanceof CoreProtect var2) {
         this.coreProtect = var2.getAPI();
         if (this.coreProtect.isEnabled() && this.coreProtect.APIVersion() >= 11) {
            this.register(this);
         } else {
            throw new IllegalStateException("CoreProtect API 不可用或版本过旧");
         }
      } else {
         throw new IllegalStateException("CoreProtect 未加载");
      }
   }

   @Override
   public void disable() {
      this.unregister(this);
      this.coreProtect = null;
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onPlace(BlockPlaceEvent var1) {
      Material var2 = var1.getBlockPlaced().getType();
      if (this.isAudited(var2) && this.coreProtect != null) {
         BlockState var3 = var1.getBlockPlaced().getState();
         this.coreProtect.logPlacement(var1.getPlayer().getName(), var3);
      }
   }

   private boolean isAudited(Material var1) {
      String var2 = var1.name();
      return var1 == Material.TNT || var1 == Material.RESPAWN_ANCHOR || var2.endsWith("_BED") || var2.endsWith("_SIGN") || var2.endsWith("_HANGING_SIGN");
   }
}
