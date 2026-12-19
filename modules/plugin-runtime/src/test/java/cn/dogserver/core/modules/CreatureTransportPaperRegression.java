package cn.dogserver.core.modules;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.YamlDataFile;
import java.lang.reflect.*;
import java.util.*;
import java.util.logging.Level;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.*;
import org.bukkit.plugin.java.JavaPlugin;

/** Runs on the existing local Paper instance, with generated test-only plugin data. */
public final class CreatureTransportPaperRegression extends JavaPlugin implements Listener {
    private static final NamespacedKey MARK = new NamespacedKey("dogservercore", "creature_cage_released");
    private static final NamespacedKey VALUE = new NamespacedKey("cagetest", "value");
    private static final NamespacedKey ADDED = new NamespacedKey("cagetest", "spawn_added");
    private static final String SAVED_MARK = "CgAAAQAkZG9nc2VydmVyY29yZTpjcmVhdHVyZV9jYWdlX3JlbGVhc2VkAQA=";
    // Affected chicken shape with source coordinates, source-world UUID and old cage ID
    // replaced by synthetic values. No player or production record IDs are included.
    private static final String AFFECTED_SNAPSHOT = "{AbsorptionAmount:0.0f,Age:0,AgeLocked:0b,Air:300s,Brain:{memories:{}},Bukkit.Aware:1b,Bukkit.updateLevel:2,BukkitValues:{\"dogservercore:creature_cage_released\":1b},CanPickUpLoot:0b,DeathTime:0s,EggLayTime:3507,FallFlying:0b,Fire:0s,ForcedAge:0,Health:4.0f,HurtTime:0s,InLove:0,Invulnerable:0b,IsChickenJockey:0b,LeftHanded:0b,Motion:[0.010745324180308808d,-0.10593753590173306d,0.0074148570804944205d],OnGround:0b,Paper.Origin:[0.5d,64.0d,0.5d],Paper.OriginWorld:[I;0,0,0,1],Paper.SpawnReason:\"EGG\",PersistenceRequired:0b,PortalCooldown:0,Rotation:[17.388779f,0.0f],Spigot.ticksLived:1222377,Tags:[\"dog_cage_00000000000040008000000000000001\"],attributes:[{base:0.25d,id:\"minecraft:movement_speed\"}],current_impulse_context_reset_grace_time:0,fall_distance:0.3094391040503979d,id:\"minecraft:chicken\",sound_variant:\"minecraft:classic\",variant:\"minecraft:temperate\"}";
    private final Set<Entity> temporary = new HashSet<>();
    private final List<String> messages = new ArrayList<>();
    private DogServerCore core;
    private CreatureTransportModule module;
    private YamlDataFile state;
    private Method verify;
    private ItemStack hand;
    private Player player;
    private PlayerInventory inventory;
    private Location location;
    private String mode = "none";
    private int checks;

    @Override public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskLater(this, this::run, 5L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void spawn(CreatureSpawnEvent event) {
        if (event.getEntityType() != EntityType.CHICKEN || mode.equals("none")) return;
        PersistentDataContainer p = event.getEntity().getPersistentDataContainer();
        switch (mode) {
            case "remove-marker" -> p.remove(MARK);
            case "add-key" -> p.set(ADDED, PersistentDataType.STRING, "spawn-listener");
            case "remove-value" -> p.remove(VALUE);
            case "change-value" -> p.set(VALUE, PersistentDataType.INTEGER, 88);
            default -> throw new AssertionError("unknown test mode");
        }
    }

    private void run() {
        boolean success = false;
        try {
            core = (DogServerCore) Bukkit.getPluginManager().getPlugin("DogServerCore");
            require(core != null && core.isEnabled(), "Core enabled");
            module = (CreatureTransportModule) core.module("creature-transport");
            require(module != null && module.isEnabled(), "transport enabled");
            state = (YamlDataFile) field(module, "state");
            Class<?> helper = Class.forName("cn.dogserver.core.modules.CreatureTransportPersistentData", true, core.getClass().getClassLoader());
            verify = helper.getDeclaredMethod("isRestored", String.class, PersistentDataContainer.class, NamespacedKey.class);
            verify.setAccessible(true);
            World world = Bukkit.getWorlds().getFirst();
            location = world.getSpawnLocation().add(0.5, 4, 0.5);
            location.getChunk().load();
            buildPlayer(world);
            directDataChecks();
            roundTripChecks();
            affectedCageChecks();
            getLogger().info("CAGE_PAPER_REGRESSION_PASS checks=" + checks);
            success = true;
        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "CAGE_PAPER_REGRESSION_FAIL checks=" + checks, t);
        } finally {
            mode = "none";
            for (Entity e : temporary) try { e.remove(); } catch (Throwable ignored) { }
            if (state != null) { state.data().set("cages", null); state.saveNow(); }
            try { getDataFolder().mkdirs(); java.nio.file.Files.writeString(getDataFolder().toPath().resolve("result.txt"), (success ? "PASS" : "FAIL") + " checks=" + checks); } catch (Exception ignored) { }
            Bukkit.shutdown();
        }
    }

    private void directDataChecks() throws Exception {
        Chicken chicken = spawnChicken();
        PersistentDataContainer actual = chicken.getPersistentDataContainer();
        PersistentDataContainer expected = empty(actual);
        expected.set(MARK, PersistentDataType.BYTE, (byte) 1);
        String encoded = encode(expected);
        require(!Arrays.equals(Base64.getDecoder().decode(encoded), actual.serializeToBytes()), "old raw marker check refuses a missing internal flag");
        require(ok(encoded, actual), "internal marker can be rebuilt");
        actual.set(ADDED, PersistentDataType.STRING, "new-data");
        require(ok(encoded, actual), "marker-only saved data allows new keys");
        require(actual.has(ADDED, PersistentDataType.STRING), "verification never mutates actual keys");
        expected.set(VALUE, PersistentDataType.INTEGER, 7);
        encoded = encode(expected);
        require(!ok(encoded, actual), "missing captured value rejected");
        actual.set(VALUE, PersistentDataType.INTEGER, 7);
        expected.set(new NamespacedKey("cagetest", "text"), PersistentDataType.STRING, "测试鸡");
        expected.set(new NamespacedKey("cagetest", "long"), PersistentDataType.LONG, 9000000000L);
        expected.set(new NamespacedKey("cagetest", "double"), PersistentDataType.DOUBLE, 0.125);
        expected.set(new NamespacedKey("cagetest", "float"), PersistentDataType.FLOAT, 0.5F);
        expected.set(new NamespacedKey("cagetest", "short"), PersistentDataType.SHORT, (short) 900);
        expected.set(new NamespacedKey("dogservercore", "other_gameplay_data"), PersistentDataType.STRING, "must-keep");
        require(ok(encoded, actual), "value with added key retained");
        actual.set(VALUE, PersistentDataType.INTEGER, 8);
        require(!ok(encoded, actual), "changed captured value rejected");
        actual.set(VALUE, PersistentDataType.STRING, "7");
        require(!ok(encoded, actual), "changed primitive type rejected");
        actual.set(VALUE, PersistentDataType.INTEGER, 7);
        PersistentDataContainer child = empty(actual);
        child.set(new NamespacedKey("cagetest", "bytes"), PersistentDataType.BYTE_ARRAY, new byte[]{1, 2, 3});
        child.set(new NamespacedKey("cagetest", "ints"), PersistentDataType.INTEGER_ARRAY, new int[]{4, 5});
        child.set(new NamespacedKey("cagetest", "longs"), PersistentDataType.LONG_ARRAY, new long[]{6L, 7L});
        expected.set(new NamespacedKey("cagetest", "nested"), PersistentDataType.TAG_CONTAINER, child);
        expected.copyTo(actual, true);
        encoded = encode(expected);
        require(ok(encoded, actual), "nested arrays retained");
        PersistentDataContainer changedChild = empty(actual);
        child.copyTo(changedChild, true);
        changedChild.set(new NamespacedKey("cagetest", "ints"), PersistentDataType.INTEGER_ARRAY, new int[]{4, 6});
        actual.set(new NamespacedKey("cagetest", "nested"), PersistentDataType.TAG_CONTAINER, changedChild);
        require(!ok(encoded, actual), "nested changed value rejected");
        expected.copyTo(actual, true);
        actual.remove(new NamespacedKey("dogservercore", "other_gameplay_data"));
        require(!ok(encoded, actual), "other Core-namespaced gameplay key is not exempt");
        PersistentDataContainer a = empty(actual), b = empty(actual);
        NamespacedKey an = new NamespacedKey("cagetest", "an"), c0 = new NamespacedKey("cagetest", "c0");
        a.set(an, PersistentDataType.STRING, "first"); a.set(c0, PersistentDataType.STRING, "second");
        b.set(c0, PersistentDataType.STRING, "second"); b.set(an, PersistentDataType.STRING, "first");
        require(!Arrays.equals(a.serializeToBytes(), b.serializeToBytes()), "equivalent PDC has different serialized order");
        require(ok(encode(a), b), "semantic equality ignores order");
        require(ok(null, actual) && ok(" ", actual), "legacy missing checkpoint supported");
        expectInvalid("not base64!", actual, "invalid Base64 refused");
        expectInvalid(Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}), actual, "invalid NBT refused");
    }

    private void roundTripChecks() throws Exception {
        Chicken c = spawnChicken();
        c.addScoreboardTag("keep_user_tag");
        String id = capture(c);
        Entity released = release(id, true);
        require(released.getPersistentDataContainer().has(MARK, PersistentDataType.BYTE), "released entity has Core flag");
        require(released.getScoreboardTags().contains("keep_user_tag"), "ordinary tag retained");
        for (int i = 0; i < 3; i++) {
            id = capture(released);
            mode = "remove-marker";
            released = release(id, true);
            mode = "none";
            require(released.getPersistentDataContainer().get(MARK, PersistentDataType.BYTE) == (byte) 1, "recaptured flag rebuilt " + i);
        }
        released.getPersistentDataContainer().set(VALUE, PersistentDataType.INTEGER, 7);
        id = capture(released);
        String savedPdc = state.data().getString("cages." + id + ".pdc");
        mode = "remove-value"; release(id, false); mode = "none";
        require(Objects.equals(savedPdc, state.data().getString("cages." + id + ".pdc")), "rollback preserves checkpoint");
        mode = "change-value"; release(id, false); mode = "none";
        mode = "add-key"; released = release(id, true); mode = "none";
        require(released.getPersistentDataContainer().get(VALUE, PersistentDataType.INTEGER) == 7, "captured custom value retained");
        require("spawn-listener".equals(released.getPersistentDataContainer().get(ADDED, PersistentDataType.STRING)), "new spawn data retained");
        id = capture(released);
        String good = state.data().getString("cages." + id + ".pdc");
        state.data().set("cages." + id + ".pdc", "bad base64!");
        release(id, false);
        state.data().set("cages." + id + ".pdc", good);
        released = release(id, true);
        id = capture(released);
        state.data().set("cages." + id + ".pdc", null);
        released = release(id, true);
        require(released.getPersistentDataContainer().get(VALUE, PersistentDataType.INTEGER) == 7, "legacy checkpoint absence does not erase snapshot data");
        id = capture(released);
        state.data().set("cages." + id + ".snapshot", "invalid snapshot");
        release(id, false);
    }

    private void affectedCageChecks() throws Exception {
        Chicken chicken = spawnChicken();
        String id = capture(chicken);
        state.data().set("cages." + id + ".snapshot", AFFECTED_SNAPSHOT);
        state.data().set("cages." + id + ".pdc", SAVED_MARK);
        mode = "remove-marker";
        Entity restored = release(id, true);
        mode = "none";
        require(restored instanceof Chicken, "affected saved chicken type retained");
        require(((Chicken) restored).getHealth() == 4.0, "affected saved chicken health retained");
        require(restored.getPersistentDataContainer().get(MARK, PersistentDataType.BYTE) == (byte) 1, "affected saved marker rebuilt");
        require(!restored.getScoreboardTags().contains("dog_cage_00000000000040008000000000000001"), "old recovery tag replaced");
        id = capture(restored);
        restored = release(id, true);
        require(restored instanceof Chicken, "affected chicken can be captured and released again");
    }

    private String capture(Entity entity) throws Exception {
        hand = (ItemStack) invoke(module, "createEmptyCage", new Class<?>[]{int.class}, 1);
        resetCooldown(); messages.clear();
        module.onCapture(new PlayerInteractEntityEvent(player, entity, EquipmentSlot.HAND));
        String id = hand.getItemMeta().getPersistentDataContainer().get(new NamespacedKey(core, "creature_cage_id"), PersistentDataType.STRING);
        require(id != null, "capture produces filled cage: " + messages);
        require(!entity.isValid(), "capture removes exactly original entity");
        require("ACTIVE".equals(state.data().getString("cages." + id + ".status")), "captured record active");
        return id;
    }

    private Entity release(String id, boolean success) throws Exception {
        resetCooldown(); messages.clear();
        Block clicked = location.clone().add(0, -1, 0).getBlock();
        module.onRelease(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, hand, clicked, BlockFace.UP, EquipmentSlot.HAND));
        String tag = "dog_cage_" + id.replace("-", "");
        List<Entity> found = location.getChunk().getEntities() == null ? List.of() : Arrays.stream(location.getChunk().getEntities()).filter(e -> e.getScoreboardTags().contains(tag) && e.isValid()).toList();
        temporary.addAll(found);
        if (success) {
            require(state.data().getConfigurationSection("cages." + id) == null, "release removes consumed record: " + messages);
            require(found.size() == 1, "release creates one entity, no duplicates");
            require(hand.getItemMeta().getPersistentDataContainer().has(new NamespacedKey(core, "creature_cage_empty"), PersistentDataType.BYTE), "release returns one empty cage");
            return found.getFirst();
        }
        require("ACTIVE".equals(state.data().getString("cages." + id + ".status")), "failed release leaves active record: " + messages);
        require(id.equals(hand.getItemMeta().getPersistentDataContainer().get(new NamespacedKey(core, "creature_cage_id"), PersistentDataType.STRING)), "failed release retains filled cage");
        require(found.isEmpty(), "failed release leaves no published entity");
        return null;
    }

    private Chicken spawnChicken() { Chicken c = location.getWorld().spawn(location, Chicken.class); temporary.add(c); return c; }
    private PersistentDataContainer empty(PersistentDataContainer p) { return p.getAdapterContext().newPersistentDataContainer(); }
    private String encode(PersistentDataContainer p) throws Exception { return Base64.getEncoder().encodeToString(p.serializeToBytes()); }
    private boolean ok(String s, PersistentDataContainer p) throws Exception {
        try { return (boolean) verify.invoke(null, s, p, MARK); } catch (InvocationTargetException e) { throw (Exception) e.getCause(); }
    }
    private void expectInvalid(String s, PersistentDataContainer p, String name) throws Exception { try { ok(s, p); throw new AssertionError(name); } catch (IllegalArgumentException | java.io.IOException expected) { checks++; } }
    private void require(boolean value, String name) { if (!value) throw new AssertionError(name); checks++; }
    private static Object field(Object o, String name) throws Exception { Field f=o.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(o); }
    private static Object invoke(Object o,String n,Class<?>[] types,Object... args)throws Exception { Method m=o.getClass().getDeclaredMethod(n,types);m.setAccessible(true);return m.invoke(o,args); }
    private void resetCooldown() throws Exception { ((Map<?, ?>) field(module, "interactionCooldown")).clear(); }
    private static Object zero(Class<?> type) { if (!type.isPrimitive()) return null; if (type == boolean.class) return false; if (type == char.class) return '\0'; if (type == long.class) return 0L; if (type == double.class) return 0D; if (type == float.class) return 0F; if (type == byte.class) return (byte) 0; if (type == short.class) return (short) 0; return 0; }

    private void buildPlayer(World world) {
        inventory = (PlayerInventory) Proxy.newProxyInstance(getClassLoader(), new Class<?>[]{PlayerInventory.class}, (p,m,a) -> switch(m.getName()) {
            case "getItemInMainHand" -> hand;
            case "setItemInMainHand" -> { hand=(ItemStack)a[0]; yield null; }
            case "addItem" -> { ItemStack[] items=(ItemStack[])a[0]; if(items.length != 1 || hand != null) throw new AssertionError("unexpected inventory mutation"); hand=items[0]; yield new HashMap<Integer,ItemStack>(); }
            case "firstEmpty" -> 1;
            case "getStorageContents" -> new ItemStack[]{hand};
            default -> zero(m.getReturnType());
        });
        UUID uuid=UUID.fromString("00000000-0000-4000-8000-000000000002");
        player=(Player)Proxy.newProxyInstance(getClassLoader(),new Class<?>[]{Player.class},(p,m,a)->switch(m.getName()) {
            case "getUniqueId" -> uuid;
            case "getName" -> "CageRegression";
            case "getInventory" -> inventory;
            case "getWorld" -> world;
            case "getLocation" -> location.clone();
            case "getServer" -> getServer();
            case "hasPermission", "isOnline", "isValid" -> true;
            case "sendMessage" -> { if(a != null) for(Object v:a) if(v instanceof String s) messages.add(s); yield null; }
            case "hashCode" -> uuid.hashCode();
            case "equals" -> p == a[0];
            case "toString" -> "CageRegressionPlayer";
            default -> zero(m.getReturnType());
        });
    }
}
