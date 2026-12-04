package cn.dogserver.core.chunks;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;

/** Executes production listeners with real Paper events and strict, in-memory API doubles. */
public final class ChunkEditsTest {
    private static final UUID ID = UUID.randomUUID();
    private static boolean loaded = true;
    private static final Set<String> unloadedChunks = new HashSet<>();
    private static int blockReads;
    private static int checks;
    private static final Map<String, String> blockData = new HashMap<>();
    private static final World WORLD = proxy(World.class, (p,m,a) -> switch (m.getName()) {
        case "getUID" -> ID;
        case "getKey" -> new NamespacedKey("minecraft", "survival_world");
        case "isChunkLoaded" -> loaded && !unloadedChunks.contains(a[0] + "," + a[1]);
        case "getBlockAt" -> {
            check(loaded && !unloadedChunks.contains(((int) a[0] >> 4) + "," + ((int) a[2] >> 4)), "guard block lookup with loaded check");
            blockReads++;
            String position = a[0] + "," + a[1] + "," + a[2];
            yield proxy(Block.class, (q,n,b) -> {
                if (n.getName().equals("getBlockData")) return proxy(org.bukkit.block.data.BlockData.class, (r,k,c) -> {
                    if (k.getName().equals("getAsString")) return blockData.getOrDefault(position, "air");
                    throw new AssertionError(k.getName());
                });
                throw new AssertionError(n.getName());
            });
        }
        default -> throw new AssertionError("Unexpected world access: " + m.getName());
    });
    private static final Player PLAYER = proxy(Player.class, (p,m,a) -> { throw new AssertionError(m.getName()); });
    private final Set<String> kept = new HashSet<>();
    private final List<Runnable> tasks = new ArrayList<>();
    private int gaps;
    private final ChunkEdits edits = new ChunkEdits(l -> l.getWorld() == WORLD,
            l -> kept.add((l.getBlockX() >> 4) + "," + (l.getBlockZ() >> 4)), tasks::add, () -> gaps++);

    public static void main(String[] args) throws Exception {
        var test = new ChunkEditsTest();
        test.startup();
        test.scope();
        test.blocks();
        test.containers();
        System.out.println("Chunk edit regression OK checks=" + checks);
    }

    private void startup() throws Exception {
        // Only allocate the plugin object: no constructor/onEnable, Bukkit server, or world files.
        var unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        for (boolean enabled : List.of(true, false)) {
            var folder = java.nio.file.Files.createTempDirectory("dogcore-startup-window-test");
            var indexFolder = folder.resolve("data/chunk-maintenance");
            long now = 2_000_000_000_000L;
            long old = now - ChunkIndex.QUIET_AGE_MS - 1;
            var indexed = new ChunkIndex.Key("survival_world", 0, 0);
            try (var db = new ChunkIndex(indexFolder, "startup-test-world")) {
                db.flush(Map.of(indexed, new ChunkIndex.Change(old, old, 1, false)));
                check(db.scan(now, List.of("survival_world")).listed() == 1, "startup fixture has an old candidate");
                db.finish(true);
            }
            var listeners = new ArrayList<Listener>();
            var scheduled = new ArrayList<Runnable>();
            Thread caller = Thread.currentThread();
            var manager = proxy(org.bukkit.plugin.PluginManager.class, (p,m,a) -> {
                if (!m.getName().equals("registerEvents")) throw new AssertionError(m.getName());
                check(Thread.currentThread() == caller, "listener registration stays synchronous");
                check(java.nio.file.Files.exists(indexFolder.resolve("gap.flag")), "durable fence precedes registration");
                listeners.add((Listener) a[0]);
                if (a[0] instanceof ChunkEdits edits) {
                    // Edit an already indexed chunk immediately, before bootstrap can run.
                    edits.destroy(new BlockBreakEvent(block(0, 0), PLAYER));
                }
                return null;
            });
            var scheduler = proxy(org.bukkit.scheduler.BukkitScheduler.class, (p,m,a) -> {
                if (!m.getName().equals("runTaskLater")) throw new AssertionError("Unexpected deferred startup: " + m.getName());
                check(Thread.currentThread() == caller && (long) a[2] == 20L, "only original index bootstrap is deferred");
                scheduled.add((Runnable) a[1]);
                return proxy(org.bukkit.scheduler.BukkitTask.class, (q,n,b) -> {
                    if (n.getName().equals("cancel")) return null;
                    throw new AssertionError(n.getName());
                });
            });
            var server = proxy(Server.class, (p,m,a) -> switch (m.getName()) {
                case "getPluginManager" -> manager;
                case "getScheduler" -> scheduler;
                case "getOnlinePlayers" -> List.of();
                case "isStopping" -> true;
                default -> throw new AssertionError(m.getName());
            });
            var plugin = (cn.dogserver.core.DogServerCore) unsafe.allocateInstance(cn.dogserver.core.DogServerCore.class);
            var config = new org.bukkit.configuration.file.YamlConfiguration();
            config.set("chunk-maintenance.enabled", enabled);
            setField(plugin, "unifiedConfiguration", config);
            setField(plugin, "server", server);
            setField(plugin, "dataFolder", folder.toFile());
            setField(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
            var tracker = new ChunkMaintenance(plugin);
            var io = (java.util.concurrent.ScheduledExecutorService) field(tracker, "io").get(tracker);
            var entered = new java.util.concurrent.CountDownLatch(1);
            var release = new java.util.concurrent.CountDownLatch(1);
            io.execute(() -> {
                entered.countDown();
                try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            check(entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "database worker is deliberately blocked");
            Map<ChunkIndex.Key, ChunkIndex.Change> buffered;
            try {
                tracker.start();
                check(java.nio.file.Files.exists(indexFolder.resolve("gap.flag")), "startup/disabled fence exists before start returns");
                check(!java.nio.file.Files.exists(indexFolder.resolve("preview.tsv")), "startup invalidates stale preview synchronously");
                check(listeners.size() == (enabled ? 2 : 0), "both listeners registered before return only when enabled");
                check(scheduled.size() == (enabled ? 1 : 0), "only SQLite bootstrap is scheduled");
                @SuppressWarnings("unchecked")
                var pending = (Map<ChunkIndex.Key, ChunkIndex.Change>) field(tracker, "pending").get(tracker);
                buffered = Map.copyOf(pending);
                check(!enabled || buffered.get(indexed).protect(), "startup edit buffered despite blocked database worker");
            } finally {
                release.countDown();
                tracker.close();
            }
            if (enabled) {
                try (var db = new ChunkIndex(indexFolder, "startup-test-world")) {
                    db.flush(buffered);
                    check(db.scan(now, List.of("survival_world")).listed() == 0, "startup edit removes existing SQLite candidate");
                    db.finish(true);
                }
            }
        }
    }

    private static java.lang.reflect.Field field(Object target, String name) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                var field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(name);
    }
    private static void setField(Object target, String name, Object value) throws Exception {
        field(target, name).set(target, value);
    }
    private void scope() throws Exception {
        var allowed = ChunkMaintenance.class.getDeclaredMethod("allowedDimension", World.class);
        allowed.setAccessible(true);
        for (String name : List.of("survival_world", "survival_world_nether", "survival_world_the_end", "home_world", "war_world")) {
            World world = proxy(World.class, (p,m,a) -> {
                if (m.getName().equals("getKey")) return new NamespacedKey("minecraft", name);
                throw new AssertionError(m.getName());
            });
            check(Objects.equals(allowed.invoke(null, world), name.startsWith("survival_world") ? name : null),
                    "production world scope: " + name);
        }
        World custom = proxy(World.class, (p,m,a) -> new NamespacedKey("custom", "survival_world"));
        check(allowed.invoke(null, custom) == null, "namespace must match too");
    }
    private void blocks() throws Exception {
        Block a = block(15, 0), b = block(16, 0), negative = block(-1, -17);
        dispatch(new BlockBreakEvent(a, PLAYER));
        expect(Set.of("0,0"), "successful mining");
        var cancelled = new BlockBreakEvent(b, PLAYER); cancelled.setCancelled(true);
        dispatch(cancelled); expect(Set.of(), "cancelled mining");
        var place = new BlockPlaceEvent(b, state(b), a, null, PLAYER, false, EquipmentSlot.HAND);
        dispatch(place); expect(Set.of(), "canBuild=false placement");
        place.setBuild(true); dispatch(place); expect(Set.of("1,0"), "single placement");
        dispatch(new BlockMultiPlaceEvent(List.of(state(a), state(b), state(negative)), a, null, PLAYER, true, EquipmentSlot.HAND));
        expect(Set.of("0,0", "1,0", "-1,-2"), "multi placement includes all replaced states");
        dispatch(new PlayerBucketEmptyEvent(PLAYER, b, a, BlockFace.EAST, Material.WATER_BUCKET, null, EquipmentSlot.HAND));
        expect(Set.of("1,0"), "bucket affects target, not clicked neighbour");
        dispatch(new PlayerBucketFillEvent(PLAYER, negative, a, BlockFace.EAST, Material.BUCKET, null, EquipmentSlot.HAND));
        expect(Set.of("-1,-2"), "bucket fill negative coordinate");
        var bucket = new PlayerBucketEmptyEvent(PLAYER, b, a, BlockFace.EAST, Material.LAVA_BUCKET, null, EquipmentSlot.HAND);
        bucket.setCancelled(true); dispatch(bucket); expect(Set.of(), "cancelled bucket");
        var cauldronState = proxy(BlockState.class, (p,m,x) -> {
            if (m.getName().equals("getBlockData")) return proxy(org.bukkit.block.data.Levelled.class, (q,n,y) -> {
                if (n.getName().equals("getLevel")) return 1;
                throw new AssertionError(n.getName());
            });
            throw new AssertionError(m.getName());
        });
        dispatch(new CauldronLevelChangeEvent(b, PLAYER, CauldronLevelChangeEvent.ChangeReason.BUCKET_EMPTY, cauldronState));
        expect(Set.of("1,0"), "cauldron bucket operation");
        dispatch(new PlayerBucketEntityEvent(PLAYER, PLAYER, new Stack(1), new Stack(1), EquipmentSlot.HAND) {
            @Override public org.bukkit.entity.Entity getEntity() {
                return proxy(org.bukkit.entity.Entity.class, (p,m,x) -> new Location(WORLD, -1, 64, -17));
            }
        });
        expect(Set.of("-1,-2"), "entity bucket location");
        dispatch(new BlockPistonExtendEvent(a, List.of(a), BlockFace.EAST));
        expect(Set.of("0,0", "1,0"), "piston source, head and destination without relative access");
        dispatch(new BlockPistonRetractEvent(block(13, 0), List.of(b), BlockFace.WEST));
        expect(Set.of("0,0", "1,0"), "retract destination uses piston facing");
        dispatch(new BlockFromToEvent(a, BlockFace.EAST));
        expect(Set.of("1,0"), "fluid marks destination only, without getToBlock loading");
        dispatch(new BlockFromToEvent(a, negative));
        expect(Set.of("-1,-2"), "explicit fluid target");
        dispatch(new BlockExplodeEvent(a, state(a), List.of(b, negative), 1, ExplosionResult.DESTROY));
        expect(Set.of("0,0", "1,0", "-1,-2"), "explosion final affected block list");
        for (var method : ChunkEdits.class.getDeclaredMethods()) {
            var annotation = method.getAnnotation(EventHandler.class);
            if (annotation != null) check(annotation.priority() == EventPriority.MONITOR && annotation.ignoreCancelled(),
                    "mutation handler cancellation and priority: " + method.getName());
        }
    }

    private void containers() throws Exception {
        var a = new Box(15, 0);
        var b = new Box(16, 0);
        InventoryView view = proxy(InventoryView.class, (p,m,x) -> switch (m.getName()) {
            case "getTopInventory" -> a.inventory;
            case "convertSlot" -> x[0];
            default -> throw new AssertionError(m.getName());
        });
        dispatch(new org.bukkit.event.inventory.InventoryClickEvent(view,
                org.bukkit.event.inventory.InventoryType.SlotType.CONTAINER, 0,
                org.bukkit.event.inventory.ClickType.LEFT, org.bukkit.event.inventory.InventoryAction.NOTHING));
        tick(); expect(Set.of(), "no-op click does not preserve");
        dispatch(new org.bukkit.event.inventory.InventoryDragEvent(view, null, new Stack(2), false, Map.of(0, new Stack(1))));
        a.items[0] = new Stack(1); tick(); expect(Set.of("0,0"), "drag content change");
        var clicks = List.of(org.bukkit.event.inventory.ClickType.LEFT,
                org.bukkit.event.inventory.ClickType.RIGHT, org.bukkit.event.inventory.ClickType.SHIFT_LEFT,
                org.bukkit.event.inventory.ClickType.NUMBER_KEY, org.bukkit.event.inventory.ClickType.SWAP_OFFHAND,
                org.bukkit.event.inventory.ClickType.DOUBLE_CLICK, org.bukkit.event.inventory.ClickType.DROP);
        var actions = List.of(org.bukkit.event.inventory.InventoryAction.PICKUP_ALL,
                org.bukkit.event.inventory.InventoryAction.PLACE_ONE, org.bukkit.event.inventory.InventoryAction.MOVE_TO_OTHER_INVENTORY,
                org.bukkit.event.inventory.InventoryAction.HOTBAR_SWAP, org.bukkit.event.inventory.InventoryAction.HOTBAR_SWAP,
                org.bukkit.event.inventory.InventoryAction.COLLECT_TO_CURSOR, org.bukkit.event.inventory.InventoryAction.DROP_ONE_SLOT);
        for (int i = 0; i < clicks.size(); i++) {
            var click = new org.bukkit.event.inventory.InventoryClickEvent(view,
                    org.bukkit.event.inventory.InventoryType.SlotType.CONTAINER,
                    i == 2 ? 2 : 0, clicks.get(i), actions.get(i), i == 3 ? 0 : -1);
            dispatch(click);
            a.items[0] = new Stack(10 + i);
            tick(); expect(Set.of("0,0"), "actual contents observed for " + clicks.get(i));
        }
        var cancelledClick = new org.bukkit.event.inventory.InventoryClickEvent(view,
                org.bukkit.event.inventory.InventoryType.SlotType.CONTAINER, 0,
                org.bukkit.event.inventory.ClickType.LEFT, org.bukkit.event.inventory.InventoryAction.PICKUP_ALL);
        cancelledClick.setCancelled(true);
        dispatch(cancelledClick); tick(); expect(Set.of(), "cancelled player click does not preserve");
        a.items[0] = null;
        // Hopper transaction: cancellation and failed/full transfers leave no mark.
        var cancelled = new InventoryMoveItemEvent(a.inventory, new Stack(1), b.inventory, true);
        cancelled.setCancelled(true); dispatch(cancelled); tick(); expect(Set.of(), "cancelled container transfer");
        dispatch(new InventoryMoveItemEvent(a.inventory, new Stack(1), b.inventory, true)); tick();
        expect(Set.of(), "no actual transfer leaves both chunks eligible");
        a.items[0] = new Stack(2);
        dispatch(new InventoryMoveItemEvent(a.inventory, new Stack(1), b.inventory, true));
        a.items[0].setAmount(1); b.items[0] = new Stack(1); tick();
        expect(Set.of("0,0", "1,0"), "actual transfer marks both changed inventories; snapshots clone stacks");
        // Two events in the same tick: observe intermediate change before restoration.
        dispatch(new InventoryMoveItemEvent(a.inventory, new Stack(1), b.inventory, true));
        a.items[0] = new Stack(2);
        dispatch(new InventoryMoveItemEvent(a.inventory, new Stack(1), b.inventory, true));
        a.items[0] = new Stack(1); tick();
        expect(Set.of("0,0"), "restoring contents never erases an observed change");
        Inventory doubleChest = proxy(DoubleChestInventory.class, (p,m,x) -> switch (m.getName()) {
            case "getLeftSide" -> a.inventory;
            case "getRightSide" -> b.inventory;
            default -> throw new AssertionError("Combined chest contents must not be read");
        });
        dispatch(new InventoryMoveItemEvent(doubleChest, new Stack(1), b.inventory, true));
        b.items[0] = new Stack(3); tick();
        expect(Set.of("1,0"), "double chest preserves only changed half across boundary");
        // Ordinary right-click: block access stays loaded; only changed container contents matter.
        dispatch(new PlayerInteractEvent(PLAYER, Action.RIGHT_CLICK_BLOCK, null, a.block, BlockFace.UP)); tick();
        expect(Set.of(), "opening a container does not preserve it");
        dispatch(new PlayerInteractEvent(PLAYER, Action.RIGHT_CLICK_BLOCK, null, a.block, BlockFace.UP));
        a.items[0] = new Stack(5); tick(); expect(Set.of("0,0"), "direct container insertion observed");
        // Dispenser buckets: failed action changes nothing; successful action preserves target too.
        dispatch(new BlockDispenseEvent(a.block, new Stack(Material.WATER_BUCKET, 1), new org.bukkit.util.Vector()));
        tick(); expect(Set.of(), "failed dispenser bucket does not preserve");
        dispatch(new BlockDispenseEvent(a.block, new Stack(Material.WATER_BUCKET, 1), new org.bukkit.util.Vector()));
        a.items[0] = new Stack(Material.BUCKET, 1);
        blockData.put("16,64,0", "water");
        tick(); expect(Set.of("0,0", "1,0"), "dispenser bucket content and cross-chunk target");
        int readsBefore = blockReads;
        int gapsBefore = gaps;
        unloadedChunks.add("1,0");
        dispatch(new BlockDispenseEvent(a.block, new Stack(Material.LAVA_BUCKET, 1), new org.bukkit.util.Vector()));
        expect(Set.of("1,0"), "unloaded cross-chunk bucket target is preserved immediately by coordinates");
        tick(); expect(Set.of(), "unchanged loaded source is not preserved");
        check(blockReads == readsBefore && gaps == gapsBefore, "unloaded target is never read or loaded and needs no tracking gap");
        var cancelledDispense = new BlockDispenseEvent(a.block, new Stack(Material.WATER_BUCKET, 1), new org.bukkit.util.Vector());
        cancelledDispense.setCancelled(true);
        dispatch(cancelledDispense); tick(); expect(Set.of(), "cancelled dispense does not preserve unloaded target");
        unloadedChunks.clear();
        var negativeDispenser = new Box(-1, -17);
        unloadedChunks.add("0,-2");
        dispatch(new BlockDispenseEvent(negativeDispenser.block, new Stack(Material.BUCKET, 1), new org.bukkit.util.Vector()));
        expect(Set.of("0,-2"), "negative-coordinate dispenser preserves unloaded neighbouring chunk");
        tick(); unloadedChunks.clear();
        check(blockReads == readsBefore, "negative boundary also avoids target block lookup");
        // Entity containers have stable identities even when they move across a chunk boundary.
        Location[] cartLocation = { new Location(WORLD, 15, 64, 0) };
        UUID cartId = UUID.randomUUID();
        var cart = proxy(org.bukkit.entity.minecart.StorageMinecart.class, (p,m,x) -> switch (m.getName()) {
            case "getLocation" -> cartLocation[0].clone();
            case "getUniqueId" -> cartId;
            default -> throw new AssertionError(m.getName());
        });
        ItemStack[] cartContents = {new Stack(1)};
        Inventory cartInventory = proxy(Inventory.class, (p,m,x) -> switch (m.getName()) {
            case "getHolder" -> cart;
            case "getContents" -> cartContents;
            default -> throw new AssertionError(m.getName());
        });
        dispatch(new InventoryMoveItemEvent(cartInventory, new Stack(1), b.inventory, true));
        cartContents[0] = new Stack(2);
        cartLocation[0] = new Location(WORLD, 16, 64, 0);
        tick(); expect(Set.of("0,0", "1,0"), "entity container change crossing chunk boundary");
        Inventory personal = proxy(Inventory.class, (p,m,x) -> {
            if (m.getName().equals("getHolder")) return PLAYER;
            throw new AssertionError("Personal inventory contents must not be read");
        });
        dispatch(new InventoryMoveItemEvent(personal, new Stack(1), b.inventory, true));
        tick(); expect(Set.of(), "personal inventory excluded");
        dispatch(new InventoryMoveItemEvent(a.inventory, new Stack(1), b.inventory, true));
        loaded = false; tick(); loaded = true;
        check(gaps > 0, "unobservable unloaded container fails closed without loading");
        expect(Set.of(), "unloaded inventories are not accessed");
    }

    private void dispatch(Event event) throws Exception {
        for (var method : ChunkEdits.class.getDeclaredMethods()) {
            var handler = method.getAnnotation(EventHandler.class);
            if (handler == null || !method.getParameterTypes()[0].isInstance(event)) continue;
            if (handler.ignoreCancelled() && event instanceof Cancellable c && c.isCancelled()) continue;
            method.invoke(edits, event);
        }
    }
    private void tick() { var copy = List.copyOf(tasks); tasks.clear(); copy.forEach(Runnable::run); }
    private void expect(Set<String> expected, String message) {
        check(kept.equals(expected), message + ": got " + kept + " expected " + expected); kept.clear();
    }
    private static void check(boolean success, String message) {
        checks++; if (!success) throw new AssertionError(message);
    }
    private static Block block(int x, int z) {
        return proxy(Block.class, (p,m,a) -> switch (m.getName()) {
            case "getLocation" -> new Location(WORLD, x, 64, z);
            case "getWorld" -> WORLD;
            case "getX" -> x;
            case "getZ" -> z;
            case "getY" -> 64;
            case "getBlockData" -> proxy(Directional.class, (q,n,b) -> {
                if (n.getName().equals("getFacing")) return BlockFace.EAST;
                throw new AssertionError(n.getName());
            });
            default -> throw new AssertionError("Block must never load a neighbour: " + m.getName());
        });
    }
    private static BlockState state(Block block) {
        return proxy(BlockState.class, (p,m,a) -> switch (m.getName()) {
            case "getLocation" -> block.getLocation();
            case "getBlock" -> block;
            default -> throw new AssertionError(m.getName());
        });
    }
    private static final class Box {
        final ItemStack[] items = new ItemStack[2];
        Inventory inventory;
        final Block block;
        Box(int x, int z) {
            Location location = new Location(WORLD, x, 64, z);
            var holder = proxy(Container.class, (p,m,a) -> switch (m.getName()) {
                case "getLocation" -> location.clone();
                case "getInventory" -> this.inventory;
                default -> throw new AssertionError(m.getName());
            });
            inventory = proxy(Inventory.class, (p,m,a) -> switch (m.getName()) {
                case "getHolder" -> holder;
                case "getLocation" -> location.clone();
                case "getContents" -> { check(loaded, "no unloaded inventory read"); yield items; }
                default -> throw new AssertionError(m.getName());
            });
            block = proxy(Block.class, (p,m,a) -> switch (m.getName()) {
                case "getLocation" -> location.clone();
                case "getState" -> holder;
                case "getBlockData" -> proxy(Directional.class, (q,n,b) -> {
                    if (n.getName().equals("getFacing")) return BlockFace.EAST;
                    throw new AssertionError(n.getName());
                });
                default -> throw new AssertionError(m.getName());
            });
        }
    }
    private static final class Stack extends ItemStack {
        private int amount;
        private final Material type;
        Stack(int amount) { this(Material.STONE, amount); }
        Stack(Material type, int amount) { this.type = type; this.amount = amount; }
        @Override public Material getType() { return type; }
        @Override public int getAmount() { return amount; }
        @Override public void setAmount(int amount) { this.amount = amount; }
        @Override public ItemStack clone() { return new Stack(type, amount); }
        @Override public boolean equals(Object other) { return other instanceof Stack s && s.amount == amount && s.type == type; }
        @Override public int hashCode() { return amount; }
    }
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p,m,a) -> {
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            if (m.getName().equals("equals")) return p == a[0];
            if (m.getName().equals("toString")) return "synthetic-" + type.getSimpleName();
            return handler.invoke(p,m,a);
        }));
    }
}