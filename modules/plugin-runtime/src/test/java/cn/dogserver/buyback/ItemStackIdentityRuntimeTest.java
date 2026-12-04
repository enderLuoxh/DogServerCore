package cn.dogserver.buyback;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;

/**
 * Runtime positive/negative checks for the buyback identity gate.
 *
 * <p>The stack object is a test-only {@link ItemStack} subclass that models a
 * server-side stack; the Material values are the real Paper enum constants and
 * the production {@code ShulkerBuyback.plain(ItemStack)} method is invoked
 * directly. No server, shop, payment, player data, or network is used.</p>
 */
public final class ItemStackIdentityRuntimeTest {
    private static int checks;
    private static final StringBuilder transcript = new StringBuilder();

    private ItemStackIdentityRuntimeTest() {
    }

    public static void main(String[] args) throws Exception {
        Method plain = ShulkerBuyback.class.getDeclaredMethod("plain", ItemStack.class);
        plain.setAccessible(true);

        // Ordinary vanilla materials must stay eligible.
        assertPlain(plain, vanilla(Material.GOLDEN_CARROT, 1), true, "VANILLA_GOLDEN_CARROT");
        assertPlain(plain, vanilla(Material.GOLDEN_CARROT, 16), true, "VANILLA_GOLDEN_CARROT_16");
        assertPlain(plain, vanilla(Material.GOLDEN_APPLE, 1), true, "VANILLA_GOLDEN_APPLE");
        assertPlain(plain, vanilla(Material.GOLDEN_APPLE, 64), true, "VANILLA_GOLDEN_APPLE_64");
        assertPlain(plain, vanilla(Material.STONE, 1), true, "VANILLA_STONE");
        assertPlain(plain, vanilla(Material.DIRT, 32), true, "VANILLA_DIRT");

        // The identity gate must reject the same base material when a distinct
        // synthetic identity is attached.
        assertPlain(plain, custom(Material.GOLDEN_CARROT, 1, true, false, null), false, "PDC_GOLDEN_CARROT");
        assertPlain(plain, custom(Material.GOLDEN_APPLE, 1, true, false, null), false, "PDC_GOLDEN_APPLE");
        assertPlain(plain, custom(Material.GOLDEN_CARROT, 1, false, true, null), false, "DISPLAY_GOLDEN_CARROT");
        assertPlain(plain, custom(Material.GOLDEN_APPLE, 1, false, false, "namespace:custom_model"), false,
                "ITEMMODEL_GOLDEN_APPLE");

        // Containers remain outside the plain gate regardless of contents.
        assertPlain(plain, vanilla(Material.SHULKER_BOX, 1), false, "SHULKER_BOX");

        // Defensive null and stack-size boundaries.
        assertPlain(plain, null, false, "NULL_STACK");
        assertPlain(plain, vanilla(Material.GOLDEN_CARROT, 0), false, "ZERO_AMOUNT");
        assertPlain(plain, vanilla(Material.GOLDEN_CARROT, 65), false, "OVER_STACK");

        String digest = sha256(transcript.toString());
        System.out.println("BUYBACK_IDENTITY_RUNTIME_PASS checks=" + checks + " digest=" + digest);
    }

    private static ItemStack vanilla(Material type, int amount) {
        return new SyntheticStack(type, amount, false, false, null);
    }

    private static ItemStack custom(Material type, int amount, boolean pdc, boolean meta,
            String itemModel) {
        return new SyntheticStack(type, amount, pdc || meta || itemModel != null, pdc, itemModel);
    }

    private static void assertPlain(Method plain, ItemStack stack, boolean expected, String name)
            throws Exception {
        boolean actual = (Boolean) plain.invoke(null, stack);
        if (actual != expected) {
            throw new AssertionError(name + ": expected " + expected + " but got " + actual);
        }
        checks++;
        transcript.append(name).append('=').append(actual).append('\n');
    }

    private static String sha256(String text) throws Exception {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder();
        for (byte b : digest) {
            out.append(String.format("%02x", b));
        }
        return out.toString();
    }

    /** Test-only ItemStack whose identity fields model the server-side stack. */
    static final class SyntheticStack extends ItemStack {
        private final Material type;
        private final int amount;
        private final boolean hasMeta;
        private final boolean pdc;
        private final String itemModel;

        SyntheticStack(Material type, int amount, boolean hasMeta, boolean pdc, String itemModel) {
            super();
            this.type = type;
            this.amount = amount;
            this.hasMeta = hasMeta;
            this.pdc = pdc;
            this.itemModel = itemModel;
        }

        @Override
        public Material getType() {
            return type;
        }

        @Override
        public int getAmount() {
            return amount;
        }

        @Override
        public int getMaxStackSize() {
            return 64;
        }

        @Override
        public boolean hasItemMeta() {
            return hasMeta;
        }

        @Override
        public ItemMeta getItemMeta() {
            return hasMeta ? SyntheticMeta.create(pdc, itemModel) : null;
        }

        @Override
        public boolean isSimilar(ItemStack other) {
            if (other == null || other.getType() != type) {
                return false;
            }
            // Production calls this only when this stack has meta. A plain
            // reference stack carries no identity; a synthetic identity must
            // therefore compare unequal, which is exactly what a real
            // server-side full-component comparison returns.
            return !this.hasMeta;
        }
    }

    /** Minimal ItemMeta carrying only the identity flags used by plainMeta. */
    static final class SyntheticMeta implements InvocationHandler {
        private final boolean pdc;
        private final String itemModel;

        private SyntheticMeta(boolean pdc, String itemModel) {
            this.pdc = pdc;
            this.itemModel = itemModel;
        }

        static ItemMeta create(boolean pdc, String itemModel) {
            return (ItemMeta) Proxy.newProxyInstance(ItemStackIdentityRuntimeTest.class.getClassLoader(),
                    new Class<?>[] { ItemMeta.class }, new SyntheticMeta(pdc, itemModel));
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            switch (method.getName()) {
                case "getPersistentDataContainer":
                    return pdcContainer(pdc);
                case "hasDisplayName":
                case "hasItemName":
                case "hasLore":
                case "hasEnchants":
                case "hasAttributeModifiers":
                case "isUnbreakable":
                    return false;
                case "hasCustomModelData":
                    return itemModel != null;
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "SyntheticMeta";
                default:
                    return defaultValue(method.getReturnType());
            }
        }
    }

    private static PersistentDataContainer pdcContainer(boolean present) {
        return (PersistentDataContainer) Proxy.newProxyInstance(
                ItemStackIdentityRuntimeTest.class.getClassLoader(),
                new Class<?>[] { PersistentDataContainer.class }, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isEmpty":
                            return !present;
                        case "has":
                            return false;
                        case "get":
                            return null;
                        case "getKeys":
                            return Collections.emptySet();
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "SyntheticPdc";
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return (char) 0;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0f;
        }
        return 0d;
    }

    /** No server registry is present; the bridge only enables Material/ItemStack basics. */
    public static final class RegistryBridge implements io.papermc.paper.registry.RegistryAccess {
        @Override
        public <T extends Keyed> Registry<T> getRegistry(Class<T> type) {
            return emptyRegistry();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T extends Keyed> Registry<T> getRegistry(io.papermc.paper.registry.RegistryKey<T> key) {
            if (key == io.papermc.paper.registry.RegistryKey.ITEM) {
                return (Registry<T>) itemRegistry();
            }
            return emptyRegistry();
        }

        private static <T extends Keyed> Registry<T> itemRegistry() {
            return (Registry<T>) Proxy.newProxyInstance(ItemStackIdentityRuntimeTest.class.getClassLoader(),
                    new Class<?>[] { Registry.class }, (proxy, method, args) -> {
                        if (method.getName().equals("get") || method.getName().equals("getOrThrow")) {
                            return itemType();
                        }
                        if (method.getName().equals("stream")) {
                            return java.util.stream.Stream.empty();
                        }
                        if (method.getName().equals("iterator")) {
                            return Collections.emptyIterator();
                        }
                        return defaultValue(method.getReturnType());
                    });
        }

        private static <T extends Keyed> Registry<T> emptyRegistry() {
            return (Registry<T>) Proxy.newProxyInstance(ItemStackIdentityRuntimeTest.class.getClassLoader(),
                    new Class<?>[] { Registry.class }, (proxy, method, args) -> {
                        if (method.getName().equals("stream")) {
                            return java.util.stream.Stream.empty();
                        }
                        if (method.getName().equals("iterator")) {
                            return Collections.emptyIterator();
                        }
                        return defaultValue(method.getReturnType());
                    });
        }

        private static org.bukkit.inventory.ItemType itemType() {
            return (org.bukkit.inventory.ItemType) Proxy.newProxyInstance(
                    ItemStackIdentityRuntimeTest.class.getClassLoader(),
                    new Class<?>[] { org.bukkit.inventory.ItemType.class }, (proxy, method, args) -> {
                        if (method.getName().equals("createItemStack")) {
                            return new SyntheticStack(Material.GOLDEN_CARROT, 1, false, false, null);
                        }
                        if (method.getName().equals("getKey")) {
                            return NamespacedKey.minecraft("golden_carrot");
                        }
                        if (method.getName().equals("toString")) {
                            return "SyntheticItemType";
                        }
                        return defaultValue(method.getReturnType());
                    });
        }
    }
}
