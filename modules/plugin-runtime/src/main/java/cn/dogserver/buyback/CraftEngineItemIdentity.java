package cn.dogserver.buyback;

import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;

/**
 * Read-only, fail-closed bridge to CraftEngine's public item identity API.
 *
 * <p>DogCore does not compile against CraftEngine. The installed CraftEngine
 * version exposes {@code CraftEngineItems.isCustomItem(ItemStack)} and
 * {@code getCustomItemId(ItemStack)}; this class uses only those public
 * signatures. If CraftEngine is absent, its loaded items cannot exist and the
 * item is treated as vanilla. If CraftEngine is present but the API cannot be
 * resolved or invoked, the identity is UNKNOWN and callers must reject the
 * item rather than fall back to a material-based vanilla price.</p>
 */
final class CraftEngineItemIdentity {
    enum Kind {
        VANILLA,
        CUSTOM,
        UNKNOWN
    }

    private static volatile ClassLoader resolvedLoader;
    private static volatile Method isCustomItem;
    private static volatile Method getCustomItemId;

    private CraftEngineItemIdentity() {
    }

    static Kind identify(ItemStack stack) {
        if (stack == null) {
            return Kind.VANILLA;
        }

        Plugin craftEngine;
        try {
            if (Bukkit.getServer() == null) {
                return Kind.VANILLA;
            }
            craftEngine = Bukkit.getPluginManager().getPlugin("CraftEngine");
        } catch (Throwable unavailable) {
            return Kind.UNKNOWN;
        }
        if (craftEngine == null) {
            return Kind.VANILLA;
        }
        try {
            if (!craftEngine.isEnabled()) {
                return Kind.UNKNOWN;
            }
        } catch (Throwable unavailable) {
            return Kind.UNKNOWN;
        }

        ClassLoader loader = craftEngine.getClass().getClassLoader();
        if (loader == null) {
            return Kind.UNKNOWN;
        }
        if (resolvedLoader != loader || isCustomItem == null) {
            resolve(loader);
        }
        Method custom = isCustomItem;
        if (custom == null) {
            return Kind.UNKNOWN;
        }

        try {
            Object answer = custom.invoke(null, stack);
            if (!(answer instanceof Boolean)) {
                return Kind.UNKNOWN;
            }
            if ((Boolean) answer) {
                return Kind.CUSTOM;
            }
            Method id = getCustomItemId;
            if (id != null) {
                Object customId = id.invoke(null, stack);
                if (customId != null) {
                    return Kind.CUSTOM;
                }
            }
            return Kind.VANILLA;
        } catch (Throwable failed) {
            return Kind.UNKNOWN;
        }
    }

    static boolean sameIdentity(ItemStack actual, ItemStack template) {
        Kind a = identify(actual), b = identify(template);
        if (a == Kind.UNKNOWN || a != b) return false;
        if (a == Kind.VANILLA) return true;
        try {
            Method id = getCustomItemId;
            if (id == null) return false;
            Object left = id.invoke(null, actual), right = id.invoke(null, template);
            return left != null && right != null && left.toString().equals(right.toString());
        } catch (Throwable unavailable) { return false; }
    }
    private static void resolve(ClassLoader loader) {
        synchronized (CraftEngineItemIdentity.class) {
            if (resolvedLoader == loader && isCustomItem != null) {
                return;
            }
            Method custom = null;
            Method id = null;
            try {
                Class<?> api = Class.forName(
                        "net.momirealms.craftengine.bukkit.api.CraftEngineItems", true, loader);
                custom = api.getMethod("isCustomItem", ItemStack.class);
                try {
                    id = api.getMethod("getCustomItemId", ItemStack.class);
                } catch (NoSuchMethodException ignored) {
                    // Older CraftEngine builds only expose isCustomItem.
                }
            } catch (Throwable unavailable) {
                custom = null;
                id = null;
            }
            isCustomItem = custom;
            getCustomItemId = id;
            resolvedLoader = loader;
        }
    }
}