package cn.dogserver.core.modules;

import cn.dogserver.core.*;
import cn.dogserver.core.io.BatchedYamlIO;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.milkbowl.vault.economy.*;
import org.bukkit.*;
import org.bukkit.block.Hopper;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.event.server.PluginDisableEvent;

import static cn.dogserver.core.modules.AchievementReloadTest.*;

/** Standalone Bukkit doubles, real module dispatch, kernel, YAML writer and disk acknowledgements. */
public final class CoreMaintenanceTest {
    static int checks;
    static void expect(boolean value, String why) {
        if (!value) throw new AssertionError(why);
        checks++;
    }

    static void set(Object instance, String key, Object value) throws Exception {
        field(instance, key).set(instance, value);
    }

    static void step() throws Exception {
        Method m = CoreKernel.class.getDeclaredMethod("step");
        m.setAccessible(true);
        m.invoke(core.kernel());
        var batch = List.copyOf(delays);
        delays.clear();
        batch.forEach(Runnable::run);
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("core-regression-");
        bootstrap(root);
        try {
            var kernel = core.kernel();
            List<Integer> slots = new ArrayList<>();
            for (var slot : CoreKernel.Slot.values())
                kernel.onSecondGrid("slots", slot.name(), slot, 20, () -> slots.add(slot.ordinal()));
            for (int i = 0; i < 36; i++) step();
            expect(slots.equals(List.of(0,1,2,3)), "slot order");
            kernel.cancelOwner("slots");
            class Failing extends AbstractModule {
                boolean fail;
                int starts;
                Failing() { super(core); }
                public String id() { return "stop-fixture"; }
                public void enable() { starts++; }
                public void disable() { if (fail) throw new IllegalStateException("disk failure"); }
            }
            var module = new Failing();
            registry.register(module);
            registry.enableConfigured();
            module.fail = true;
            reload(module.id());
            expect(module.starts == 1 && !module.isEnabled() && registry.failures().containsKey(module.id()), "failed stop");
            module.fail = false;
            reload(module.id());
            expect(module.starts == 2 && module.isEnabled(), "retry");
            module.fail = true;
            registry.disableAll();
            registry.enableConfigured();
            expect(module.starts == 2 && !module.isEnabled(), "full reload");
            testRegistry();
            testBounty(root);
            testTrash(root);
            testBinding();
            testHopper();
            testTravelHint();
            testRetainedPaths(root);
            System.out.println("CORE_MAINTENANCE_PASS checks=" + checks);
        } finally {
            BatchedYamlIO.close(core);
            core.kernel().close();
            core.asyncTasks().close();
        }
    }

    @SuppressWarnings("unchecked")
    static void testRegistry() throws Exception {
        var create = ModuleRegistry.class.getDeclaredConstructor(DogServerCore.class);
        create.setAccessible(true);
        var modules = create.newInstance(core);
        set(core, "modules", modules);
        var register = DogServerCore.class.getDeclaredMethod("registerModules");
        register.setAccessible(true);
        register.invoke(core);
        var resources = Path.of("../plugin-resources/src/main/resources");
        var config = read(resources.resolve("config.yml")).getConfigurationSection("modules");
        var missing = new TreeSet<>(config.getKeys(false));
        missing.removeAll(modules.ids());
        expect(missing.isEmpty(), "unregistered: " + missing);
        var commands = (List<String>) field(core, "BOUND_COMMANDS").get(null);
        try (var in = Files.newInputStream(resources.resolve("plugin.yml"))) {
            var description = new org.bukkit.plugin.PluginDescriptionFile(in);
            for (String label : commands) expect(description.getCommands().containsKey(label), "missing /" + label);
        }
        // Exercise the registry's disabled path without starting actual integrations.
        for (var id : modules.ids()) core.getConfig().set("modules." + id, false);
        modules.enableConfigured();
        for (var id : modules.ids()) expect(modules.reload(id) && !modules.failures().containsKey(id), "disabled reload " + id);
        modules.disableAll();
        expect(modules.modules().values().stream().noneMatch(AbstractModule::isEnabled), "all disabled");
        var loader = core.getClass().getClassLoader();
        Class.forName("me.rerere.matrix.api.MatrixAPIProvider",false,loader).getMethod("getAPI");
        var api = Class.forName("me.rerere.matrix.api.MatrixAPI", false, loader);
        api.getMethod("reloadPermissionCache", Player.class);
        api.getMethod("markAsBedrockPlayer", Player.class);
        System.out.println("REGISTERED modules=" + modules.ids().size() + " commands=" + commands.size() + " Matrix7 API OK");
        set(core, "modules", registry);
    }

    static void scope(AbstractModule module) throws Exception {
        Method m = AbstractModule.class.getDeclaredMethod("prepareTaskScope");
        m.setAccessible(true);
        m.invoke(module);
    }

    static void testBounty(Path root) throws Exception {
        expect(BountyMarketModule.itemLimit("POOL_ITEM") == 1000000 && BountyMarketModule.itemLimit("ITEM") == 2304, "limits");
        var market = new BountyMarketModule(core);
        scope(market);
        var file = root.resolve("market.yml");
        var data = new YamlConfiguration();
        set(market, "file", file);
        set(market, "data", data);
        String pool = "listings.job.";
        data.set(pool+"status", "POOL_SETTLING");
        data.set(pool+"type", "POOL_ITEM");
        data.set(pool+"submitted", 2);
        data.set(pool+"owner", UUID.randomUUID().toString());
        var recipients = List.of(new UUID(1,10), new UUID(1,11));
        for (UUID id : recipients) {
            data.set(pool+"contributors."+id+".payout-status", "DUE");
            data.set(pool+"contributors."+id+".payout-cents", 150L);
        }
        var calls = new AtomicInteger();
        var thread = Thread.currentThread();
        set(market, "economy", mock(Economy.class, (p,m,a) -> {
            if (!m.getName().equals("depositPlayer")) throw new AssertionError(m);
            int index = calls.getAndIncrement();
            var persisted = read(file);
            expect(thread == Thread.currentThread(), "Vault thread");
            expect("PAYING".equals(persisted.getString(pool+"contributors."+recipients.get(index)+".payout-status")), "journal before payment");
            if (index > 0) expect("PAID".equals(persisted.getString(pool+"contributors."+recipients.get(0)+".payout-status")), "previous acknowledgement");
            return new EconomyResponse(1.5, 10, EconomyResponse.ResponseType.SUCCESS, "");
        }));
        String[] resume = {"admin","resumepool","job"};
        market.execute(player, resume);
        market.execute(player, resume);
        expect(calls.get() == 1, "duplicate resume");
        for (int i = 0; i < 500 && !"COMPLETE".equals(data.getString(pool+"status")); i++) {
            step();
            Thread.sleep(3);
        }
        expect("COMPLETE".equals(read(file).getString(pool+"status")) && calls.get() == 2, "two payouts committed");
        data.set(pool+"status", "POOL_SETTLING");
        data.set(pool+"contributors."+recipients.get(0)+".payout-status", "PAYING");
        market.execute(player, resume);
        expect(calls.get() == 2, "unknown payment requires reconciliation");
        // Simulate an administrator confirming an unpaid row, then stopping during the PAID write.
        market.execute(player,new String[]{"admin","resolvepoolpayout","job",recipients.get(0).toString(),"DUE"});
        calls.set(0);
        market.execute(player,resume);
        expect(calls.get()==1,"resumed one confirmed unpaid row");
        market.disable();
        expect("PAID".equals(read(file).getString(pool+"contributors."+recipients.get(0)+".payout-status")), "stop drained payment");
        step();
        expect(calls.get()==1 && "POOL_SETTLING".equals(data.getString(pool+"status")), "stale callback inert");
        set(market, "file", file.resolve("blocked"));
        data.set(pool+"contributors."+recipients.get(0)+".payout-status", "DUE");
        market.execute(player,resume);
        expect(calls.get()==1 && field(market,"readOnly").getBoolean(market), "failed journal prevents payment");
    }
    public static final class DummyItem extends org.bukkit.inventory.ItemStack {
        @Override public Map<String,Object> serialize() { return Map.of("fixture", 42); }
        @Override public DummyItem clone() { return new DummyItem(); }
        public static DummyItem deserialize(Map<String,Object> data) { return new DummyItem(); }
    }

    @SuppressWarnings("unchecked")
    static void testTrash(Path root) throws Exception {
        var trash = new TrashRecoveryModule(core);
        scope(trash);
        var file = root.resolve("trash.yml");
        set(trash, "dataFile", file.toFile());
        set(trash, "loaded", true);
        var entries = (Map<UUID,List<?>>) field(trash,"entries").get(trash);
        var changed = (Set<UUID>) field(trash,"changed").get(trash);
        var constructor = Class.forName(TrashRecoveryModule.class.getName()+"$Entry").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        org.bukkit.configuration.serialization.ConfigurationSerialization.registerClass(DummyItem.class);
        for (int i = 0; i < 40; i++) {
            var owner = new UUID(2,i);
            changed.add(owner);
            entries.put(owner, List.of(constructor.newInstance(1000L+i, new DummyItem())));
            trash.flushRecovered();
        }
        expect(delays.size() == 1, "one scheduled snapshot");
        step();
        expect(changed.size() >= 24, "bounded capture");
        for (int i = 0; i < 500 && !delays.isEmpty(); i++) {
            step();
            Thread.sleep(3);
        }
        expect(read(file).getKeys(false).size() == 40, "all owner rows");
        var values = read(file);
        for (int i = 0; i < 40; i++) {
            var row = values.getMapList(new UUID(2,i).toString()).getFirst();
            expect(((Number)row.get("time")).longValue() == 1000L+i && row.get("item") instanceof DummyItem, "lossless row " + i);
        }
        set(trash, "dataFile", file.resolve("blocked").toFile());
        try {
            trash.disable();
            throw new AssertionError("expected failed save");
        } catch (IllegalStateException expected) {
            expect(entries.size() == 40, "failed save retains memory");
        }
        set(trash,"dataFile",file.toFile());
        trash.disable();
        expect(entries.isEmpty() && read(file).getKeys(false).size() == 40,"retry flush");
        var invalid = UUID.randomUUID() + ": [broken]\n";
        Files.writeString(file,invalid);
        var load = TrashRecoveryModule.class.getDeclaredMethod("load");
        load.setAccessible(true);
        try {
            load.invoke(trash);
            throw new AssertionError("invalid row accepted");
        } catch (InvocationTargetException expected) {
            expect(expected.getCause() instanceof IllegalStateException,"abort partial import");
        }
        trash.disable();
        expect(Files.readString(file).equals(invalid), "preserve unreadable record");
    }

    public static class Partial {
        public boolean isWarzoneWorld(World world) { return true; }
    }
    public static class Complete extends Partial {
        public Optional<?> activeMode(Player p) { return Optional.empty(); }
        public void openMainMenu(Player p) {}
    }
    static void testBinding() throws Exception {
        var bridge = new WarzoneContextBridge(core);
        var lookup = WarzoneContextBridge.class.getDeclaredMethod("bind", Object.class);
        lookup.setAccessible(true);
        try {
            lookup.invoke(bridge, new Partial());
            throw new AssertionError("partial binding");
        } catch (InvocationTargetException e) {
            expect(e.getCause() instanceof NoSuchMethodException && field(bridge,"binding").get(bridge) == null, "atomic binding");
        }
        expect(lookup.invoke(bridge,new Complete()) != null, "rebinding");
        expect(field(bridge,"binding").get(bridge) != null, "complete binding cached");
        bridge.dependencyDisabled(new PluginDisableEvent(mock(Plugin.class,(p,m,a)-> "DogWarzone")));
        expect(field(bridge,"binding").get(bridge) == null,"disabled binding");
    }

    private static void testRetainedPaths(Path root) throws Exception {
        var file = new YamlDataFile(core, root.resolve("state.yml").toFile());
        file.data().set("counter", 1);
        file.saveAsync("state");
        file.data().set("counter", 2);
        file.saveNow();
        file.reload();
        expect(file.data().getInt("counter") == 2, "sync flush supersedes pending async save");
        var skin = allocate(cn.dogserver.skins.DogSkinSync.class);
        var help = skin.getClass().getDeclaredMethod("openBedrockSkinMenu", Player.class);
        help.setAccessible(true);
        var text = new ArrayList<String>();
        help.invoke(skin, mock(Player.class, (p,m,a) -> {
            if (!m.getName().equals("sendMessage")) throw new AssertionError(m);
            text.add((String)a[0]);
            return null;
        }));
        expect(text.size() == 1 && text.getFirst().contains("客户端更衣室"), "native skin help");
    }

    private static void testTravelHint() throws Exception {
        var bag = allocate(cn.bigblackdog.backpacks.integration.DogBackpacksIntegrationPlugin.class);
        set(bag, "isEnabled", true);
        var manager = mock(org.bukkit.plugin.PluginManager.class, (p,m,a) ->
            m.getName().equals("getPlugin") && a[0].equals("DogBackpacks") ? bag : null);
        boolean[] primary = {true};
        var server = mock(Server.class, (p,m,a) -> switch (m.getName()) {
            case "getPluginManager" -> manager;
            case "isPrimaryThread" -> primary[0];
            default -> throw new AssertionError(m);
        });
        World from = mock(World.class, (p,m,a) -> null);
        World to = mock(World.class, (p,m,a) -> null);
        World[] current = {from};
        var id = UUID.randomUUID();
        var passengers = new ArrayList<org.bukkit.entity.Entity>();
        var messages = new ArrayList<String>();
        var wearer = mock(Player.class, (p,m,a) -> switch (m.getName()) {
            case "getServer" -> server;
            case "getWorld" -> current[0];
            case "getUniqueId" -> id;
            case "getPassengers" -> passengers;
            case "isOnline", "isValid" -> true;
            case "isDead", "isInsideVehicle" -> false;
            case "sendMessage" -> { messages.add((String)a[0]); yield null; }
            default -> throw new AssertionError(m);
        });
        var display = mock(org.bukkit.entity.ItemDisplay.class, (p,m,a) -> switch (m.getName()) {
            case "isValid" -> true;
            case "getVehicle" -> wearer;
            default -> throw new AssertionError(m);
        });
        var target = new Location(to, 1, 2, 3);
        bag.show(id, wearer, display);
        expect(BagTravelHint.before(wearer, target) == null, "no passengers");
        passengers.add(display);
        expect(BagTravelHint.before(wearer, new Location(from, 1, 2, 3)) == null, "same world");
        var hint = BagTravelHint.before(wearer, target);
        expect(hint != null && BagTravelHint.confirmed(hint,false), "confirmed backpack");
        expect(!BagTravelHint.confirmed(hint,true) && !BagTravelHint.confirmed(hint,null), "only false");
        primary[0] = false;
        expect(!BagTravelHint.confirmed(hint,false) && BagTravelHint.before(wearer,target)==null, "primary thread");
        primary[0] = true;
        current[0] = to;
        expect(!BagTravelHint.confirmed(hint,false), "world changed");
        current[0] = from;
        passengers.add(player);
        expect(!BagTravelHint.confirmed(hint,false), "multiple passengers");
        passengers.removeLast();
        bag.show(id,player,display);
        expect(!BagTravelHint.confirmed(hint,false), "different wearer");
        bag.show(id,wearer,display);
        var travel = new WorldTravelModule(core);
        var callback = Arrays.stream(WorldTravelModule.class.getDeclaredMethods())
            .filter(m -> m.isSynthetic() && Arrays.equals(m.getParameterTypes(),
                new Class<?>[]{BagTravelHint.class,Player.class,Boolean.class,Throwable.class})).findFirst().orElseThrow();
        callback.setAccessible(true);
        callback.invoke(travel,hint,wearer,false,null);
        callback.invoke(travel,hint,wearer,false,new IllegalStateException());
        callback.invoke(travel,hint,wearer,true,null);
        callback.invoke(travel,null,wearer,false,null);
        passengers.clear();
        callback.invoke(travel,hint,wearer,false,null);
        while (!callbacks.isEmpty()) callbacks.removeFirst().run();
        String original = "§c传送失败，原位置和物品状态保持不变。";
        expect(messages.equals(List.of("请先取下背包后再尝试使用传送", original, original, original)), "completion messages " + messages);
    }

    static void testHopper() throws Exception {
        var module = new ChunkHopperModule(core);
        var target = new String[]{"NONE"};
        var pdc = mock(PersistentDataContainer.class,(p,m,a)-> target[0]);
        var block = mock(org.bukkit.block.data.type.Hopper.class,(p,m,a)-> true);
        var hopper = mock(Hopper.class,(p,m,a)-> m.getName().equals("getBlockData") ? block : pdc);
        var scans = new AtomicInteger();
        var chunk = mock(Chunk.class,(p,m,a)-> switch(m.getName()) {
            case "isEntitiesLoaded" -> true;
            case "getEntities" -> {scans.incrementAndGet(); yield new org.bukkit.entity.Entity[1024];}
            default -> throw new AssertionError(m);
        });
        var list = List.of(hopper);
        var unavailable = mock(Chunk.class,(p,m,a)-> {
            if (!m.getName().equals("isEntitiesLoaded")) throw new AssertionError("forced entity load");
            return false;
        });
        expect(module.collectibleEntities(unavailable,list,Long.MAX_VALUE)==null,"unloaded entities skipped");
        for(int i=0;i<100;i++) module.collectibleEntities(chunk,list,Long.MAX_VALUE);
        expect(scans.get()==0,"no target");
        target[0]="ALL";
        module.collectibleEntities(chunk,list,System.nanoTime()-1);
        expect(scans.get()==0,"expired budget");
        var entities = module.collectibleEntities(chunk,list,Long.MAX_VALUE);
        expect(scans.get()==1 && entities.length==1024,"single full API enumeration");
        System.out.println("HOPPER_FIXTURE noTarget=0/100 activeCalls=" + scans.get() + " arrayLength=" + entities.length);
    }
}
