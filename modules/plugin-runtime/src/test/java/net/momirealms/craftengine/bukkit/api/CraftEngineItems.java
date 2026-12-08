package net.momirealms.craftengine.bukkit.api;

import org.bukkit.inventory.ItemStack;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Test-only stand-in with the exact public signatures verified in the installed
 * CraftEngine 26.11 pdcompat JAR. It is not packaged and is never used at runtime.
 */
public final class CraftEngineItems {
    public enum Mode {
        OK,
        FAIL
    }

    public static volatile Mode mode = Mode.OK;
    public static final Set<ItemStack> CUSTOM =
            Collections.newSetFromMap(new IdentityHashMap<>());

    public static final java.util.Map<ItemStack, String> IDS = new IdentityHashMap<>();

    private CraftEngineItems() {
    }

    public static boolean isCustomItem(ItemStack stack) {
        if (mode == Mode.FAIL) {
            throw new IllegalStateException("synthetic CraftEngine API failure");
        }
        return CUSTOM.contains(stack);
    }

    public static String getCustomItemId(ItemStack stack) {
        if (mode == Mode.FAIL) {
            throw new IllegalStateException("synthetic CraftEngine API failure");
        }
        return CUSTOM.contains(stack) ? IDS.getOrDefault(stack, "synthetic:custom_crop") : null;
    }
}