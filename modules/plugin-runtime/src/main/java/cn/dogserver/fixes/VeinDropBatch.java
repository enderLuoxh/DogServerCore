package cn.dogserver.fixes;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.ToIntFunction;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/** Collects only Paper's pre-spawn drop list for the blocks in one vein action. */
final class VeinDropBatch {
   private record Point(UUID world, int x, int y, int z) {
      static Point of(Block block) {
         return new Point(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
      }
   }

   private record DropStyle(int delay, UUID owner, UUID thrower) {
      void apply(Item item) {
         item.setPickupDelay(delay);
         if (owner != null) item.setOwner(owner);
         if (thrower != null) item.setThrower(thrower);
      }
   }

   private record DropKey(DropStyle style, ItemStack stack) {
      boolean canMerge(DropKey other) {
         return style.equals(other.style) && stack.isSimilar(other.stack);
      }
   }

   private record Held(BlockDropItemEvent event, DropKey key, Location origin, Vector velocity) {}
   record StackCount<T>(T key, int amount) {}
   private final UUID playerId;
   private final UUID worldId;
   private Point next;
   private final List<Held> held = new ArrayList<>();

   VeinDropBatch(UUID playerId, Block root) {
      this.playerId = playerId;
      next = Point.of(root);
      worldId = next.world;
   }

   boolean accepts(UUID player, Block block) {
      return playerId.equals(player) && next != null && next.equals(Point.of(block));
   }

   void expect(Block block) {
      next = block == null ? null : Point.of(block);
   }

   void take(BlockDropItemEvent event) {
      if (!accepts(event.getPlayer().getUniqueId(), event.getBlock())) return;
      var iterator = event.getItems().iterator();
      while (iterator.hasNext()) {
         Item item = iterator.next();
         if (!ordinary(item)) continue;
         ItemStack stack = item.getItemStack();
         if (stack.isEmpty() || stack.getAmount() <= 0) continue;
         var saved = new Held(event,
            new DropKey(new DropStyle(item.getPickupDelay(), item.getOwner(), item.getThrower()), stack.clone()),
            item.getLocation(), item.getVelocity());
         // The list is writable and Paper only spawns its remaining entries.
         iterator.remove();
         held.add(saved);
      }
   }

   private static boolean ordinary(Item item) {
      // Already spawned or specially tagged entities retain their own lifecycle and location.
      return !item.isValid() && item.getPersistentDataContainer().isEmpty()
         && item.getScoreboardTags().isEmpty() && item.customName() == null && item.getPassengers().isEmpty()
         && item.canMobPickup() && item.canPlayerPickup() && item.willAge() && !item.isUnlimitedLifetime()
         && !item.isInvulnerable() && !item.isGlowing() && item.hasGravity();
   }

   void finish(Location feet, int secondary) {
      if (held.isEmpty()) return;
      var allowed = held.stream().filter(h -> !h.event.isCancelled()).toList();
      held.clear();
      World world = feet == null ? null : feet.getWorld();
      if (secondary <= 0 || world == null || !worldId.equals(world.getUID())) {
         // Not really a chain, or the player left: preserve original sites and lifecycles.
         for (Held h : allowed) spawn(h.origin, h.key, h.key.stack.getAmount(), h.velocity);
         return;
      }
      var output = pack(allowed.stream().map(h -> new StackCount<>(h.key, h.key.stack.getAmount())).toList(),
         DropKey::canMerge, k -> k.stack.getMaxStackSize());
      for (var part : output) spawn(feet, part.key, part.amount, new Vector(0, 0.08, 0));
   }

   private static void spawn(Location location, DropKey key, int amount, Vector motion) {
      ItemStack stack = key.stack.clone();
      stack.setAmount(amount);
      Objects.requireNonNull(location.getWorld()).dropItem(location, stack, item -> {
         key.style.apply(item);
         item.setVelocity(motion);
      });
   }

   /** Groups identical keys and limits each output to the item's actual stack size. */
   static <T> List<StackCount<T>> pack(List<StackCount<T>> input, BiPredicate<T, T> same,
                                        ToIntFunction<T> maxStackSize) {
      List<StackCount<T>> out = new ArrayList<>();
      for (var entry : input) {
         int remaining = entry.amount;
         int max = Math.max(1, maxStackSize.applyAsInt(entry.key));
         for (int i = 0; i < out.size() && remaining > 0; i++) {
            var part = out.get(i);
            if (!same.test(part.key, entry.key)) continue;
            int extra = Math.min(remaining, Math.max(0, max - part.amount));
            if (extra != 0) {
               out.set(i, new StackCount<>(part.key, part.amount + extra));
               remaining -= extra;
            }
         }
         while (remaining > 0) {
            int take = Math.min(remaining, max);
            out.add(new StackCount<>(entry.key, take));
            remaining -= take;
         }
      }
      return out;
   }
}
