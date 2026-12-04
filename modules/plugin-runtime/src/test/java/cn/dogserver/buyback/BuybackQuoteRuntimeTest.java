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
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Synthetic, in-memory normal-item quote check for the shulker buyback path.
 *
 * <p>This does not call commit and never debits/credits an account. It exercises the
 * production quote() code with an EconomyShop instance whose storage, pricing and
 * category objects are inert local fakes. No server, plugin, real player or production
 * data is involved.</p>
 */
public final class BuybackQuoteRuntimeTest {
    private static int checks;
    private static final List<String> transcript = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        unsafe = unsafe();

        EconomyShopPlugin shop = shop();
        ShulkerBuyback buyback = buyback(shop);
        Player player = player(new ItemStack[]{stack(Material.GOLDEN_CARROT, 10), stack(Material.GOLDEN_APPLE, 4)});

        ShulkerBuyback.Quote taxed = buyback.quote(player, false);
        check("taxed.lines", 2, taxed.lines().size());
        check("taxed.count", 14, taxed.count());
        check("taxed.boxes", 0, taxed.boxes());
        check("taxed.slots", 2, taxed.slots().size());
        check("slot0.index", 0, taxed.slots().get(0).index());
        check("slot1.index", 1, taxed.slots().get(1).index());
        check("taxed.hand", false, taxed.hand());
        check("slot0.before", 10, taxed.slots().get(0).before().getAmount());
        check("slot1.before", 4, taxed.slots().get(1).before().getAmount());

        Map<Material, ShulkerBuyback.Line> byMaterial = new HashMap<>();
        for (ShulkerBuyback.Line line : taxed.lines()) byMaterial.put(line.material(), line);
        ShulkerBuyback.Line carrot = byMaterial.get(Material.GOLDEN_CARROT);
        ShulkerBuyback.Line apple = byMaterial.get(Material.GOLDEN_APPLE);
        notNull("carrot.line", carrot);
        notNull("apple.line", apple);
        check("carrot.quantity", 10, carrot.quantity());
        check("carrot.unit", new BigDecimal("3.00"), carrot.unit());
        check("carrot.gross", new BigDecimal("30.00"), carrot.gross());
        check("carrot.tax", new BigDecimal("1.50"), carrot.tax());
        check("carrot.net", new BigDecimal("28.50"), carrot.net());
        check("apple.quantity", 4, apple.quantity());
        check("apple.unit", new BigDecimal("8.00"), apple.unit());
        check("apple.gross", new BigDecimal("32.00"), apple.gross());
        check("apple.tax", new BigDecimal("1.60"), apple.tax());
        check("apple.net", new BigDecimal("30.40"), apple.net());
        check("quote.gross", new BigDecimal("62.00"), carrot.gross().add(apple.gross()));
        check("quote.tax", new BigDecimal("3.10"), carrot.tax().add(apple.tax()));
        check("quote.net", new BigDecimal("58.90"), taxed.net());

        // quote() is intentionally deterministic for identical inputs; switching the module off
        // exercises the configuration branch without touching the item or pricing data.
        setSalesTax(shop, false, 5.0);
        ShulkerBuyback.Quote noTax = buyback.quote(player, false);
        check("noTax.lines", 2, noTax.lines().size());
        check("noTax.net", new BigDecimal("62.00"), noTax.net());
        check("noTax.tax", new BigDecimal("0.00"), line(noTax, Material.GOLDEN_CARROT).tax().add(line(noTax, Material.GOLDEN_APPLE).tax()));

        // The source arrays must not be mutated by quote().
        check("source.carrot.amount", 10, player.getInventory().getStorageContents()[0].getAmount());
        check("source.apple.amount", 4, player.getInventory().getStorageContents()[1].getAmount());

        System.out.println("BUYBACK_QUOTE_RUNTIME_PASS checks=" + checks + " digest=" + digest());
        for (String line : transcript) System.out.println("  " + line);
    }

    private static ShulkerBuyback.Line line(ShulkerBuyback.Quote quote, Material material) {
        for (ShulkerBuyback.Line line : quote.lines()) if (line.material() == material) return line;
        throw new AssertionError("missing line " + material);
    }

    private static void setSalesTax(EconomyShopPlugin shop, boolean enabled, double percent) throws Exception {
        YamlConfiguration config = (YamlConfiguration) field(ShopConfig.class, "config").get(shop.getShopConfig());
        config.set("modules.sales-tax", enabled);
        config.set("shop.sales-tax", percent);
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

    private static Player player(ItemStack[] storage) {
        PlayerInventory inventory = proxy(PlayerInventory.class, (p, m, a) -> {
            if (m.getName().equals("getStorageContents")) return storage;
            return defaultValue(m.getReturnType());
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
            default -> defaultValue(m.getReturnType());
        });
    }

    private static ItemStack stack(Material material, int amount) {
        SyntheticStack stack = new SyntheticStack();
        stack.type = material;
        stack.amount = amount;
        return stack;
    }

    private static final class SyntheticStack extends ItemStack {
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
            return copy;
        }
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
        unsafe.putObject(target, unsafe.objectFieldOffset(field), value);
    }

    private static void setStatic(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        return type.cast(unsafe.allocateInstance(type));
    }

    private static sun.misc.Unsafe unsafe() throws Exception {
        Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (sun.misc.Unsafe) field.get(null);
    }

    private static sun.misc.Unsafe unsafe;

    private static final class UnsafeHolder { Object placeholder; }

    private static void check(String name, Object expected, Object actual) {
        checks++;
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        transcript.add((ok ? "ok " : "FAIL ") + name + "=" + actual);
        if (!ok) throw new AssertionError(name + ": expected=" + expected + " actual=" + actual);
    }

    private static void notNull(String name, Object value) {
        checks++;
        transcript.add((value != null ? "ok " : "FAIL ") + name + "=" + value);
        if (value == null) throw new AssertionError(name + " was null");
    }

    private static String digest() throws Exception {
        StringBuilder text = new StringBuilder();
        for (String line : transcript) text.append(line).append('\n');
        byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                .digest(text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return java.util.HexFormat.of().formatHex(hash);
    }
}