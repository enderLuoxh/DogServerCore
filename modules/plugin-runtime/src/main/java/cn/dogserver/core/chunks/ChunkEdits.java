package cn.dogserver.core.chunks;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Directional;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.StructureGrowEvent;

/** Event positions only; never requests a chunk or records mere interaction/opening. */
final class ChunkEdits implements Listener {
    private final Consumer<Location> protect;
    private final ContainerChanges containers;

    ChunkEdits(Predicate<Location> tracking, Consumer<Location> protect,
               Consumer<Runnable> nextTick, Runnable lostObservation) {
        this.protect = where -> { if (tracking.test(where)) protect.accept(where); };
        containers = new ContainerChanges(tracking, this.protect, nextTick, lostObservation);
    }

    private void protect(Block block) { protect.accept(block.getLocation()); }
    private void protect(BlockState state) { protect.accept(state.getLocation()); }
    private void offset(Block block, org.bukkit.block.BlockFace face) {
        protect.accept(block.getLocation().add(face.getModX(), face.getModY(), face.getModZ()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void place(BlockPlaceEvent e) { if (e.canBuild()) protect(e.getBlockPlaced()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void multiPlace(BlockMultiPlaceEvent e) {
        if (e.canBuild()) for (BlockState s : e.getReplacedBlockStates()) protect(s);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void destroy(BlockBreakEvent e) { protect(e.getBlock()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void emptyBucket(PlayerBucketEmptyEvent e) { protect(e.getBlock()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void fillBucket(PlayerBucketFillEvent e) { protect(e.getBlock()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void bucketEntity(PlayerBucketEntityEvent e) { protect.accept(e.getEntity().getLocation()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void cauldron(CauldronLevelChangeEvent e) { protect(e.getBlock()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void entityExplode(EntityExplodeEvent e) { for (Block block : e.blockList()) protect(block); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void blockExplode(BlockExplodeEvent e) {
        protect(e.getBlock());
        for (Block block : e.blockList()) protect(block);
    }
    private void piston(Block piston, List<Block> moved, boolean extending) {
        // Read the piston facing, independent of event direction conventions on retract.
        var facing = ((Directional) piston.getBlockData()).getFacing();
        var movement = extending ? facing : facing.getOppositeFace();
        protect(piston);
        offset(piston, facing); // head appears/disappears even when no blocks move
        for (Block block : moved) { protect(block); offset(block, movement); }
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void extend(BlockPistonExtendEvent e) { piston(e.getBlock(), e.getBlocks(), true); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void retract(BlockPistonRetractEvent e) { piston(e.getBlock(), e.getBlocks(), false); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hang(HangingPlaceEvent e) { protect.accept(e.getEntity().getLocation()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void unhang(HangingBreakEvent e) { protect.accept(e.getEntity().getLocation()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void entityChangedBlock(EntityChangeBlockEvent e) { protect(e.getBlock()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void fluidMoved(BlockFromToEvent e) {
        // getToBlock() may call getRelative(), which can load an adjacent chunk.
        if (e.getFace() == org.bukkit.block.BlockFace.SELF) protect(e.getToBlock());
        else offset(e.getBlock(), e.getFace());
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void fluidFormed(BlockFormEvent e) { protect(e.getBlock()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void fertilized(BlockFertilizeEvent e) { for (BlockState s : e.getBlocks()) protect(s); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void grow(StructureGrowEvent e) { for (BlockState s : e.getBlocks()) protect(s); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void interact(PlayerInteractEvent e) {
        if (e.getClickedBlock() != null) containers.watch(e.getClickedBlock());
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void click(InventoryClickEvent e) { containers.watch(e.getView().getTopInventory()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void drag(InventoryDragEvent e) { containers.watch(e.getView().getTopInventory()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void transfer(InventoryMoveItemEvent e) {
        containers.watch(e.getSource());
        containers.watch(e.getDestination());
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pickup(InventoryPickupItemEvent e) { containers.watch(e.getInventory()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dispense(BlockDispenseEvent e) {
        containers.watch(e.getBlock());
        if (e.getItem().getType().name().endsWith("BUCKET")) containers.watchBucketTarget(e.getBlock());
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void cook(BlockCookEvent e) { containers.watch(e.getBlock()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void burn(FurnaceBurnEvent e) { containers.watch(e.getBlock()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void extract(FurnaceExtractEvent e) { protect(e.getBlock()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void brew(BrewEvent e) { containers.watch(e.getContents()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void brewFuel(BrewingStandFuelEvent e) { containers.watch(e.getBlock()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void unloading(ChunkUnloadEvent e) { containers.flush(); }

    void flush() { containers.flush(); }
}