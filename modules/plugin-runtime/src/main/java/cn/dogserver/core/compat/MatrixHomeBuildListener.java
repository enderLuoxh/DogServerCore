package cn.dogserver.core.compat;

import cn.dogserver.core.DogServerCore;
import java.util.Set;
import java.util.UUID;
import me.rerere.matrix.api.events.PlayerViolationEvent;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;

final class MatrixHomeBuildListener implements Listener, AutoCloseable {
   private final Set<UUID> home;

   MatrixHomeBuildListener(DogServerCore var1, Set<UUID> var2) {
      this.home = var2;
      Bukkit.getPluginManager().registerEvents(this, var1);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onViolation(PlayerViolationEvent var1) {
      if (this.home.contains(var1.getPlayer().getUniqueId()) && HomeRules.buildViolation(var1.getHackType().name(), var1.getComponent())) {
         var1.setCancelled(true);
      }
   }

   @Override
   public void close() {
      HandlerList.unregisterAll(this);
   }
}
