package cn.dogserver.core.chunks;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/** Main-thread, bounded before/after observations of real container inventories. No disk access. */
final class ContainerChanges {
    private static final int LIMIT = 16_384;
    private record Position(UUID world, int x, int y, int z, UUID entity) {}
    private record Observation(Inventory inventory, Location location, ItemStack[] contents, org.bukkit.entity.Entity entity) {}
    private record BlockObservation(Location location, String data) {}
    private final Map<Position, Observation> pending = new HashMap<>();
    private final Map<Position, BlockObservation> bucketTargets = new HashMap<>();
    private final Predicate<Location> tracking;
    private final Consumer<Location> protect;
    private final Consumer<Runnable> nextTick;
    private final Runnable lostObservation;
    private boolean scheduled;

    ContainerChanges(Predicate<Location> tracking, Consumer<Location> protect,
                     Consumer<Runnable> nextTick, Runnable lostObservation) {
        this.tracking = tracking;
        this.protect = protect;
        this.nextTick = nextTick;
        this.lostObservation = lostObservation;
    }

    void watch(Block block) {
        if (!tracking.test(block.getLocation())) return;
        // The event supplies an already-loaded block. No neighbouring state lookup.
        if (block.getState(false) instanceof InventoryHolder holder) watch(holder.getInventory());
    }

    void watch(Inventory inventory) {
        if (inventory instanceof DoubleChestInventory chest) {
            // A double chest may cross a chunk boundary; compare each half separately.
            watch(chest.getLeftSide());
            watch(chest.getRightSide());
            return;
        }
        InventoryHolder holder = inventory.getHolder(false);
        var entity = holder instanceof org.bukkit.entity.Entity e ? e : null;
        if (holder instanceof org.bukkit.entity.HumanEntity || (!(holder instanceof BlockState) && entity == null)) return;
        Location location = entity == null ? inventory.getLocation() : entity.getLocation();
        if (location == null || !tracking.test(location)) return;
        if (!loaded(location)) { lostObservation.run(); return; }
        var position = new Position(location.getWorld().getUID(), location.getBlockX(), location.getBlockY(), location.getBlockZ(), null);
        if (entity != null) position = new Position(location.getWorld().getUID(), 0, 0, 0, entity.getUniqueId());
        var previous = pending.get(position);
        if (previous != null) {
            // Catch a successful earlier event even if a later event restores it this tick.
            compare(previous);
            return;
        }
        if (pending.size() + bucketTargets.size() >= LIMIT) { lostObservation.run(); return; }
        pending.put(position, new Observation(inventory, location.clone(), snapshot(inventory), entity));
        schedule();
    }

    private void schedule() {
        if (!scheduled) {
            scheduled = true;
            nextTick.accept(this::flush);
        }
    }

    void watchBucketTarget(Block dispenser) {
        Location origin = dispenser.getLocation();
        if (!tracking.test(origin)) return;
        if (!(dispenser.getBlockData() instanceof org.bukkit.block.data.Directional directional)) return;
        var face = directional.getFacing();
        Location location = origin.add(face.getModX(), face.getModY(), face.getModZ());
        if (!tracking.test(location)) return;
        if (!loaded(location)) {
            // The affected position is known even when its state cannot be inspected.
            // Preserve by coordinates instead of silently leaving a possible candidate.
            protect.accept(location);
            return;
        }
        var position = new Position(location.getWorld().getUID(), location.getBlockX(), location.getBlockY(), location.getBlockZ(), null);
        var previous = bucketTargets.get(position);
        if (previous != null) { compare(previous); return; }
        if (pending.size() + bucketTargets.size() >= LIMIT) { lostObservation.run(); return; }
        bucketTargets.put(position, new BlockObservation(location, data(location)));
        schedule();
    }

    private static String data(Location location) {
        // Called on the main thread only, after isChunkLoaded. Never asks to load a chunk.
        return location.getWorld().getBlockAt(location.getBlockX(), location.getBlockY(), location.getBlockZ())
                .getBlockData().getAsString();
    }

    private void compare(BlockObservation observation) {
        if (!tracking.test(observation.location)) return;
        if (!loaded(observation.location)) { lostObservation.run(); return; }
        if (!observation.data.equals(data(observation.location))) protect.accept(observation.location);
    }
    private static boolean loaded(Location where) {
        return where.getWorld().isChunkLoaded(where.getBlockX() >> 4, where.getBlockZ() >> 4);
    }

    private static ItemStack[] snapshot(Inventory inventory) {
        ItemStack[] contents = inventory.getContents().clone();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            contents[i] = item == null || item.getAmount() <= 0 || item.getType().isAir() ? null : item.clone();
        }
        return contents;
    }

    private void compare(Observation observation) {
        if (!tracking.test(observation.location)) return;
        // An unobservable unload is a tracking gap, never a reason to load a chunk.
        Location current = observation.entity == null ? observation.location : observation.entity.getLocation();
        if (!loaded(current)) { lostObservation.run(); return; }
        if (!Arrays.equals(observation.contents, snapshot(observation.inventory))) {
            protect.accept(observation.location);
            if (observation.entity != null) protect.accept(current);
        }
    }

    void flush() {
        for (Observation observation : pending.values()) compare(observation);
        for (BlockObservation observation : bucketTargets.values()) compare(observation);
        bucketTargets.clear();
        pending.clear();
        scheduled = false;
    }
}