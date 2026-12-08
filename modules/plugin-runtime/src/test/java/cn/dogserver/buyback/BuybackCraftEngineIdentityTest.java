package cn.dogserver.buyback;

import com.economyshop.EconomyShopPlugin;
import com.economyshop.config.ShopConfig;
import com.economyshop.engine.PricingService;
import com.economyshop.engine.RecipePriceGuard;
import com.economyshop.manager.CategoryManager;
import com.economyshop.manager.ShopItemManager;
import com.economyshop.model.ShopCategory;
import com.economyshop.model.ShopItem;
import com.economyshop.model.StockMode;
import com.economyshop.storage.StorageProvider;
import net.momirealms.craftengine.bukkit.api.CraftEngineItems;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.block.BlockState;
import org.bukkit.block.ShulkerBox;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Synthetic, in-memory normal-item quote check for the shulker buyback path.
 *
 * <p>This does not call buyback commit and never debits/credits an account. It also invokes the Core form sell rejection entry with a counting fake economy. It exercises the
 * production quote() code with an EconomyShop instance whose storage, pricing and
 * category objects are inert local fakes. No server implementation, plugin jar,
 * network, real player or production data is involved. The CraftEngine class in
 * the test tree is a stand-in with the exact public signatures verified on the
 * installed 26.11 pdcompat jar; it is not the real plugin.</p>
 */
public final class BuybackCraftEngineIdentityTest {
    private static int checks;
    private static final List<String> transcript = new ArrayList<>();
    private static Object unsafe;
    private static boolean ceEnabled = true;

    public static void main(String[] args) throws Exception {
        unsafe = unsafe();
        EconomyShopPlugin shop = shop();
        ShulkerBuyback buyback = buyback(shop);
        installServer(null);

        check("no-ce.vanilla-carrot", true, ShulkerBuyback.plain(stack(Material.GOLDEN_CARROT, 10)));
        check("no-ce.vanilla-apple", true, ShulkerBuyback.plain(stack(Material.GOLDEN_APPLE, 4)));

        Plugin craftEngine = craftEngine();
        installServer(craftEngine);
        CraftEngineItems.mode = CraftEngineItems.Mode.OK;
        CraftEngineItems.CUSTOM.clear();

        ItemStack vanillaCarrot = stack(Material.GOLDEN_CARROT, 10);
        ItemStack vanillaApple = stack(Material.GOLDEN_APPLE, 4);
        ItemStack customCarrot = stack(Material.GOLDEN_CARROT, 5);
        CraftEngineItems.CUSTOM.add(customCarrot);

        check("ce.vanilla-carrot", true, ShulkerBuyback.plain(vanillaCarrot));
        check("ce.vanilla-apple", true, ShulkerBuyback.plain(vanillaApple));
        check("ce.custom-carrot", false, ShulkerBuyback.plain(customCarrot));

        ItemStack customNoMeta = stack(Material.GOLDEN_CARROT, 3);
        CraftEngineItems.CUSTOM.add(customNoMeta);
        check("ce.custom-no-meta", false, ShulkerBuyback.plain(customNoMeta));

        Player backpack = player(new ItemStack[]{customCarrot, vanillaCarrot, vanillaApple});
        ShulkerBuyback.Quote backpackQuote = buyback.quote(backpack, false);
        check("backpack.lines", 2, backpackQuote.lines().size());
        check("backpack.count", 14, backpackQuote.count());
        check("backpack.boxes", 0, backpackQuote.boxes());
        check("backpack.carrot-qty", 10, line(backpackQuote, Material.GOLDEN_CARROT).quantity());
        check("backpack.carrot-gross", new BigDecimal("30.00"), line(backpackQuote, Material.GOLDEN_CARROT).gross());
        check("backpack.apple-qty", 4, line(backpackQuote, Material.GOLDEN_APPLE).quantity());
        check("backpack.net", new BigDecimal("58.90"), backpackQuote.net());

        ItemStack boxCustomCarrot = stack(Material.GOLDEN_CARROT, 5);
        CraftEngineItems.CUSTOM.add(boxCustomCarrot);
        BoxStack box = box(new ItemStack[]{boxCustomCarrot, stack(Material.GOLDEN_CARROT, 7)});
        Player shulker = player(new ItemStack[]{box});
        ShulkerBuyback.Quote boxQuote = buyback.quote(shulker, false);
        check("box.lines", 1, boxQuote.lines().size());
        check("box.count", 7, boxQuote.count());
        check("box.boxes", 1, boxQuote.boxes());
        check("box.carrot-qty", 7, line(boxQuote, Material.GOLDEN_CARROT).quantity());

        ShulkerBuyback.Quote again = buyback.quote(shulker, false);
        check("preview.same", true, ShulkerBuyback.same(boxQuote, again));
        check("confirm.valid", true, validQuote(buyback, shulker, boxQuote));

        CraftEngineItems.mode = CraftEngineItems.Mode.FAIL;
        check("api-failure.vanilla", false, ShulkerBuyback.plain(vanillaCarrot));
        ShulkerBuyback.Quote failed = buyback.quote(backpack, false);
        check("api-failure.count", 0, failed.count());
        CraftEngineItems.mode = CraftEngineItems.Mode.OK;

        ceEnabled = false;
        check("ce.disabled.vanilla", false, ShulkerBuyback.plain(vanillaCarrot));
        check("ce.disabled.quote-count", 0, buyback.quote(backpack, false).count());
        ceEnabled = true;
        check("ce.reenabled.vanilla", true, ShulkerBuyback.plain(vanillaCarrot));

        installServer(craftEngine, true);
        check("ce.lookup-failure.vanilla", false, ShulkerBuyback.plain(vanillaCarrot));
        check("ce.lookup-failure.quote-count", 0, buyback.quote(backpack, false).count());
        installServer(craftEngine, false);
        check("ce.lookup-recovered.vanilla", true, ShulkerBuyback.plain(vanillaCarrot));

        confirmRejects(buyback);
        boxConfirmRejects(buyback);
        outerBoxRejects(buyback);
        formRejects(shop);

        System.out.println("BUYBACK_CRAFTENGINE_PASS checks=" + checks);
        for (String line : transcript) System.out.println("  " + line);
    }

    private static ShulkerBuyback.Line line(ShulkerBuyback.Quote quote, Material material) {
        for (ShulkerBuyback.Line line : quote.lines()) if (line.material() == material) return line;
        throw new AssertionError("missing line " + material);
    }

    private static boolean validQuote(ShulkerBuyback buyback, Player player, ShulkerBuyback.Quote quote) throws Exception {
        Method method = ShulkerBuyback.class.getDeclaredMethod("validQuote", Player.class, ShulkerBuyback.Quote.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(buyback, player, quote);
    }

    private static void confirmRejects(ShulkerBuyback buyback) throws Exception {
        ItemStack[] storage = {stack(Material.GOLDEN_CARROT, 10)};
        List<String> messages = new ArrayList<>();
        Player player = player(storage, messages);
        ShulkerBuyback.Quote quote = buyback.quote(player, false);
        check("confirm.revalidate.quote-lines", 1, quote.lines().size());

        SyntheticStack custom = stack(Material.GOLDEN_CARROT, 10);
        CraftEngineItems.CUSTOM.add(custom);
        storage[0] = custom;
        check("confirm.revalidate.valid-quote", false, validQuote(buyback, player, quote));

        pending(buyback).put(player.getUniqueId(), quote);
        buyback.confirm(player, quote.token());
        check("confirm.revalidate.pending-empty", true, pending(buyback).isEmpty());
        check("confirm.revalidate.item-unchanged", true, storage[0] == custom && custom.getAmount() == 10);
        check("confirm.revalidate.rejected-message", 1, messages.size());
    }

    private static void boxConfirmRejects(ShulkerBuyback buyback) throws Exception {
        SyntheticStack vanilla = stack(Material.GOLDEN_CARROT, 7);
        BoxStack box = box(new ItemStack[]{vanilla});
        ItemStack[] storage = {box};
        Player player = player(storage);
        ShulkerBuyback.Quote quote = buyback.quote(player, false);
        check("confirm.box.quote-boxes", 1, quote.boxes());

        SyntheticStack custom = stack(Material.GOLDEN_CARROT, 7);
        CraftEngineItems.CUSTOM.add(custom);
        box.contents.put(0, custom);
        check("confirm.box.valid-quote", false, validQuote(buyback, player, quote));
    }

    private static void outerBoxRejects(ShulkerBuyback buyback) throws Exception {
        BoxStack box = box(new ItemStack[]{stack(Material.GOLDEN_CARROT, 7)});
        Player player = player(new ItemStack[]{box});
        ShulkerBuyback.Quote quote = buyback.quote(player, true);
        check("outer.vanilla-held.count", 7, quote.count());
        CraftEngineItems.CUSTOM.add(box);
        check("outer.custom-held.count", 0, buyback.quote(player, true).count());
        check("outer.custom-backpack.count", 0, buyback.quote(player, false).count());
        check("outer.changed-before-commit", false, validQuote(buyback, player, quote));
        CraftEngineItems.CUSTOM.remove(box);
        check("outer.restored-valid", true, validQuote(buyback, player, quote));
    }

    private static void formRejects(EconomyShopPlugin shop) throws Exception {
        var type = cn.dogserver.shopform.BedrockEconomyShopForm.class;
        Object form = allocate(type);
        set(form, "shop", shop);
        set(form, "menuClockKey", new org.bukkit.NamespacedKey("test", "menu"));
        int[] credits = {0};
        set(shop, "economyProvider", proxy(com.economyshop.economy.EconomyProvider.class, (p,m,a) -> {
            if (m.getName().equals("deposit")) credits[0]++;
            return defaultValue(m.getReturnType());
        }));
        Method count = type.getDeclaredMethod("countPlain", Player.class, Material.class);
        Method remove = type.getDeclaredMethod("removePlain", Player.class, Material.class, int.class);
        Method sell = type.getDeclaredMethod("sell", Player.class, ShopCategory.class, ShopItem.class, int.class, int.class);
        Method confirm = type.getDeclaredMethod("confirmSell", Player.class, ShopCategory.class, ShopItem.class, int.class, int.class);
        for (Method m : new Method[]{count, remove, sell, confirm}) m.setAccessible(true);
        SyntheticStack custom = stack(Material.GOLDEN_CARROT, 10);
        CraftEngineItems.CUSTOM.add(custom);
        ItemStack[] storage = {custom, stack(Material.GOLDEN_CARROT, 4)};
        Player player = player(storage);
        check("form.quote-only-vanilla", 4, count.invoke(form, player, Material.GOLDEN_CARROT));
        check("form.insufficient-no-deduct", false, remove.invoke(form, player, Material.GOLDEN_CARROT, 5));
        check("form.partial-not-applied", 4, storage[1].getAmount());
        check("form.custom-unchanged", 10, custom.getAmount());
        check("form.vanilla-remove", true, remove.invoke(form, player, Material.GOLDEN_CARROT, 4));
        check("form.vanilla-removed", null, storage[1]);
        check("form.custom-still-same", true, custom.equals(storage[0]) && !ShulkerBuyback.plain(storage[0]));
        ShopItem product = item(101, Material.GOLDEN_CARROT, "3.00");
        confirm.invoke(form, player, null, product, 0, 10);
        sell.invoke(form, player, null, product, 0, 10);
        check("form.actual-sell-zero-deposit", 0, credits[0]);
        check("form.actual-sell-no-deduction", 10, custom.getAmount());
    }
    @SuppressWarnings("unchecked")
    private static Map<UUID, ShulkerBuyback.Quote> pending(ShulkerBuyback buyback) throws Exception {
        return (Map<UUID, ShulkerBuyback.Quote>) field(ShulkerBuyback.class, "pending").get(buyback);
    }

    private static EconomyShopPlugin shop() throws Exception {
        EconomyShopPlugin plugin = allocate(EconomyShopPlugin.class);

        YamlConfiguration config = new YamlConfiguration();
        config.set("modules.sales-tax", true);
        config.set("shop.sales-tax", 5.0);
        config.set("shop.blacklisted-materials", List.of());

        ShopConfig shopConfig = allocate(ShopConfig.class);
        field(ShopConfig.class, "config").set(shopConfig, config);

        ShopCategory category = new ShopCategory(1, "crops", "Crops", Material.GOLDEN_CARROT, 0, null, 0, true);
        CategoryManager categories = allocate(CategoryManager.class);
        set(categories, "plugin", plugin);
        set(categories, "cache", new HashMap<>(Map.of(1, category)));

        ShopItem carrot = item(101, Material.GOLDEN_CARROT, "3.00");
        ShopItem apple = item(102, Material.GOLDEN_APPLE, "8.00");
        ShopItemManager items = allocate(ShopItemManager.class);
        set(items, "plugin", plugin);
        set(items, "itemCache", new HashMap<>(Map.of(101, carrot, 102, apple)));
        set(items, "categoryIndex", new HashMap<>());

        set(plugin, "shopConfig", shopConfig);
        set(plugin, "categoryManager", categories);
        set(plugin, "shopItemManager", items);
        set(plugin, "storage", proxy(StorageProvider.class, (p, m, a) -> defaultValue(m.getReturnType())));
        PricingService pricing = proxy(PricingService.class, (p, m, a) -> {
            Class<?> type = m.getReturnType();
            if (type == double.class) return 1.0d;
            if (type == int.class) return 0;
            if (type == boolean.class) return false;
            return null;
        });
        set(plugin, "proFeatures", proxy(com.economyshop.ProFeatures.class, (p, m, a) -> {
            if (m.getName().equals("getPricingService")) return pricing;
            return defaultValue(m.getReturnType());
        }));

        RecipePriceGuard guard = allocate(RecipePriceGuard.class);
        setStatic(guard, "caps", new HashMap<>());
        setStatic(guard, "floors", new HashMap<>());
        return plugin;
    }

    private static ShopItem item(int id, Material material, String price) {
        ShopItem item = new ShopItem();
        item.setId(id);
        item.setCategoryId(1);
        item.setMaterial(material);
        item.setEnabled(true);
        item.setSellPrice(new BigDecimal(price));
        item.setSellPriceExpr(null);
        item.setStockMode(StockMode.INFINITE);
        item.setItemData(null);
        item.setPermission(null);
        return item;
    }

    private static ShulkerBuyback buyback(EconomyShopPlugin shop) throws Exception {
        ShulkerBuyback buyback = allocate(ShulkerBuyback.class);
        set(buyback, "shop", shop);
        set(buyback, "pending", new HashMap<>());
        set(buyback, "busy", new HashSet<>());
        set(buyback, "blocked", new HashSet<>());
        set(buyback, "auditLock", new Object());
        set(buyback, "unresolved", new HashMap<>());
        return buyback;
    }

    private static Plugin craftEngine() {
        return proxy(Plugin.class, (p, m, a) -> switch (m.getName()) {
            case "getName" -> "CraftEngine";
            case "isEnabled" -> ceEnabled;
            default -> defaultValue(m.getReturnType());
        });
    }

    private static void installServer(Plugin craftEngine) throws Exception {
        installServer(craftEngine, false);
    }

    private static void installServer(Plugin craftEngine, boolean failLookup) throws Exception {
        PluginManager manager = proxy(PluginManager.class, (p, m, a) -> switch (m.getName()) {
            case "getPlugin" -> {
                if (failLookup) throw new IllegalStateException("synthetic lookup failure");
                yield "CraftEngine".equals(a == null ? null : a[0]) ? craftEngine : null;
            }
            case "isPluginEnabled" -> craftEngine != null && ceEnabled;
            default -> defaultValue(m.getReturnType());
        });
        Server server = proxy(Server.class, (p, m, a) -> switch (m.getName()) {
            case "getPluginManager" -> manager;
            case "isPrimaryThread" -> true;
            case "getScheduler" -> proxy(org.bukkit.scheduler.BukkitScheduler.class, (q,n,b) -> defaultValue(n.getReturnType()));
            default -> defaultValue(m.getReturnType());
        });
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        field.set(null, server);
    }

    private static Player player(ItemStack[] storage) {
        return player(storage, new ArrayList<>());
    }

    private static Player player(ItemStack[] storage, List<String> messages) {
        PlayerInventory inventory = proxy(PlayerInventory.class, (p, m, a) -> switch (m.getName()) {
            case "getStorageContents" -> storage;
            case "setStorageContents" -> { System.arraycopy((ItemStack[]) a[0], 0, storage, 0, storage.length); yield null; }
            case "getItem" -> storage[(Integer) a[0]];
            case "setItem" -> { storage[(Integer) a[0]] = (ItemStack) a[1]; yield null; }
            case "getHeldItemSlot" -> 0;
            default -> defaultValue(m.getReturnType());
        });
        UUID id = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
        return proxy(Player.class, (p, m, a) -> switch (m.getName()) {
            case "getUniqueId" -> id;
            case "getName" -> "synthetic-player";
            case "isOnline" -> true;
            case "getGameMode" -> GameMode.SURVIVAL;
            case "getInventory" -> inventory;
            case "hasPermission" -> true;
            case "isOp" -> false;
            case "sendMessage" -> {
                if (a != null) for (Object value : a) if (value instanceof String text) messages.add(text);
                yield null;
            }
            default -> defaultValue(m.getReturnType());
        });
    }

    private static SyntheticStack stack(Material material, int amount) {
        SyntheticStack stack = new SyntheticStack();
        stack.type = material;
        stack.amount = amount;
        return stack;
    }

    private static BoxStack box(ItemStack[] contents) {
        BoxStack box = new BoxStack(new LinkedHashMap<>());
        for (int i = 0; i < contents.length; i++) box.contents.put(i, contents[i]);
        return box;
    }

    private static class SyntheticStack extends ItemStack {
        Material type;
        int amount;

        @Override public Material getType() { return type; }
        @Override public int getAmount() { return amount; }
        @Override public void setAmount(int amount) { this.amount = amount; }
        @Override public int getMaxStackSize() { return 64; }
        @Override public boolean hasItemMeta() { return false; }
        @Override public ItemMeta getItemMeta() { return null; }
        @Override public boolean isSimilar(ItemStack other) {
            return other != null && other.getType() == type && !other.hasItemMeta();
        }
        @Override public ItemStack clone() {
            SyntheticStack copy = new SyntheticStack();
            copy.type = type;
            copy.amount = amount;
            if (CraftEngineItems.CUSTOM.contains(this)) CraftEngineItems.CUSTOM.add(copy);
            return copy;
        }
        @Override public boolean equals(Object other) {
            return other instanceof SyntheticStack s && s.type == type && s.amount == amount;
        }
        @Override public int hashCode() { return type.hashCode() * 31 + amount; }
    }

    private static final class BoxStack extends SyntheticStack {
        final Map<Integer, ItemStack> contents;
        ItemMeta meta;

        BoxStack(Map<Integer, ItemStack> contents) {
            this.contents = contents;
            this.type = Material.SHULKER_BOX;
            this.amount = 1;
            this.meta = boxMeta(contents);
        }

        @Override public boolean hasItemMeta() { return true; }
        @Override public ItemMeta getItemMeta() { return meta; }
        @Override public boolean setItemMeta(ItemMeta meta) { this.meta = meta; return true; }
        @Override public int getMaxStackSize() { return 1; }
        @Override public ItemStack clone() {
            Map<Integer, ItemStack> copy = new LinkedHashMap<>();
            for (Map.Entry<Integer, ItemStack> entry : contents.entrySet()) {
                copy.put(entry.getKey(), entry.getValue() == null ? null : entry.getValue().clone());
            }
            return new BoxStack(copy);
        }
        @Override public boolean equals(Object other) {
            return other instanceof BoxStack b && b.contents.equals(contents);
        }
        @Override public int hashCode() { return contents.hashCode(); }
    }

    private static ItemMeta boxMeta(Map<Integer, ItemStack> contents) {
        Inventory inventory = proxy(Inventory.class, (p, m, a) -> switch (m.getName()) {
            case "getItem" -> contents.get(a[0]);
            case "setItem" -> {
                contents.put((Integer) a[0], (ItemStack) a[1]);
                yield null;
            }
            case "getSize" -> 27;
            default -> defaultValue(m.getReturnType());
        });
        ShulkerBox box = proxy(ShulkerBox.class, (p, m, a) -> switch (m.getName()) {
            case "getInventory" -> inventory;
            case "getPersistentDataContainer" -> emptyPdc();
            case "isLocked" -> false;
            case "getLootTable" -> null;
            default -> defaultValue(m.getReturnType());
        });
        return proxy(BlockStateMeta.class, (p, m, a) -> switch (m.getName()) {
            case "getBlockState" -> box;
            case "setBlockState" -> {
                if (a != null && a[0] instanceof BlockState) {
                    // The quote only rebuilds the same box; contents live in the map.
                }
                yield null;
            }
            case "getPersistentDataContainer" -> emptyPdc();
            case "hasEnchants" -> false;
            case "isUnbreakable" -> false;
            default -> defaultValue(m.getReturnType());
        });
    }

    private static PersistentDataContainer emptyPdc() {
        return proxy(PersistentDataContainer.class, (p, m, a) -> switch (m.getName()) {
            case "isEmpty" -> true;
            case "getKeys" -> Set.of();
            default -> defaultValue(m.getReturnType());
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = field(target.getClass(), name);
        field.setAccessible(true);
        unsafePut(target, field, value);
    }

    private static void setStatic(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    private static Object unsafe() throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field field = unsafeClass.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return field.get(null);
    }

    private static void unsafePut(Object target, Field field, Object value) throws Exception {
        Method method = unsafe.getClass().getMethod("putObject", Object.class, long.class, Object.class);
        long offset = (Long) unsafe.getClass().getMethod("objectFieldOffset", Field.class).invoke(unsafe, field);
        method.invoke(unsafe, target, offset, value);
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Method method = unsafe.getClass().getMethod("allocateInstance", Class.class);
        return (T) method.invoke(unsafe, type);
    }

    private static void check(String name, Object expected, Object actual) {
        String line = name + "=" + actual;
        transcript.add(line);
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(name + ": expected=" + expected + " actual=" + actual);
        }
    }
}