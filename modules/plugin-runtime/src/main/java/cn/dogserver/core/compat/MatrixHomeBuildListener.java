package cn.dogserver.core.compat;

import cn.dogserver.core.DogServerCore;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import me.rerere.matrix.api.events.PlayerViolationEvent;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;

final class MatrixHomeBuildListener implements Listener, AutoCloseable {
   private final Set<UUID> home;
   private final Set<String> placementWorlds;

   MatrixHomeBuildListener(DogServerCore var1, Set<UUID> var2) {
      this.home = var2;
      this.placementWorlds = var1.getConfig().getStringList("world-placement.bypass-worlds").stream()
         .map(MatrixHomeBuildListener::normalized)
         .filter(world -> !world.isEmpty())
         .collect(Collectors.toUnmodifiableSet());
      Bukkit.getPluginManager().registerEvents(this, var1);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onViolation(PlayerViolationEvent var1) {
      var player = var1.getPlayer();
      String check = var1.getHackType().name();
      String component = var1.getComponent();
      if ((this.home.contains(player.getUniqueId()) && HomeRules.buildViolation(check, component))
          || (!this.placementWorlds.isEmpty() && bypassWorldPlacement(this.placementWorlds, player.getWorld().getName(), check, component))) {
         var1.setCancelled(true);
      }
   }

   static boolean bypassWorldPlacement(Set<String> worlds, String world, String check, String component) {
      if (!worlds.contains(normalized(world))) return false;
      String category = normalized(check);
      if (category.equals("scaffold")) return true;
      if (!category.equals("block")) return false;
      String detail = normalized(component);
      return detail.equals("fastplace") || detail.equals("fast_place") || detail.equals("fast-place")
         || detail.equals("block.fastplace") || detail.equals("block.fast_place") || detail.equals("block.fast-place");
   }

   private static String normalized(String value) {
      return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
   }

   @Override
   public void close() {
      HandlerList.unregisterAll(this);
   }
}
