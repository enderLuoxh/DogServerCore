package cn.dogserver.core.modules;

import java.util.Map;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Only identify a failed transfer. Never change passengers, inventories or teleport rules. */
public final class BagTravelHint {
   private static final String PREFIX = "cn.bigblackdog.backpacks.integration.";
   private final Player player;
   private final World from;
   private final ItemDisplay display;

   private BagTravelHint(Player player, World from, ItemDisplay display) {
      this.player = player;
      this.from = from;
      this.display = display;
   }

   private static Object field(Object object, String name) throws ReflectiveOperationException {
      var f = object.getClass().getDeclaredField(name);
      if (!f.trySetAccessible()) return null;
      return f.get(object);
   }

   private static ItemDisplay ownDisplay(Player player) throws ReflectiveOperationException {
      if (!player.isOnline() || !player.isValid() || player.isDead() || player.isInsideVehicle()) return null;
      var passengers = player.getPassengers();
      if (passengers.size() != 1 || !(passengers.get(0) instanceof ItemDisplay item)
            || !item.isValid() || item.getVehicle() != player) return null;

      Plugin bag = player.getServer().getPluginManager().getPlugin("DogBackpacks");
      if (bag == null || !bag.isEnabled()
            || !bag.getClass().getName().equals(PREFIX + "DogBackpacksIntegrationPlugin")) return null;
      Object projection = field(bag, "projection");
      if (projection == null || !projection.getClass().getName().equals(PREFIX + "MountedBackProjection")
            || !(field(projection, "views") instanceof Map<?, ?> views)) return null;
      Object view = views.get(player.getUniqueId());
      if (view == null || !view.getClass().getName().equals(PREFIX + "MountedBackProjection$View")) return null;
      return field(view, "wearer") == player && field(view, "display") == item ? item : null;
   }

   public static BagTravelHint before(Player player, Location to) {
      try {
         if (!player.getServer().isPrimaryThread() || to == null || to.getWorld() == null) return null;
         World from = player.getWorld();
         if (from == null || to.getWorld() == from) return null;
         ItemDisplay item = ownDisplay(player);
         return item == null ? null : new BagTravelHint(player, from, item);
      } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
         return null;
      }
   }

   // A failed future is handled separately and always uses the original message.
   // Recheck the same projection before a later tick can change the passenger list.
   public static boolean confirmed(BagTravelHint hint, Boolean result) {
      if (hint == null || !Boolean.FALSE.equals(result)) return false;
      try {
         return hint.player.getServer().isPrimaryThread() && hint.player.getWorld() == hint.from
            && ownDisplay(hint.player) == hint.display;
      } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
         return false;
      }
   }

   public static String message(String original, boolean confirmed) {
      return confirmed ? "请先取下背包后再尝试使用传送" : original;
   }
}
