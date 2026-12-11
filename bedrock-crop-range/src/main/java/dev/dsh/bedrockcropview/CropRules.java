package dev.dsh.bedrockcropview;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Pure crop-identification rules.
 *
 * <p>The primary key is the exact CraftEngine block id from the installed
 * {@code crops_block.yml} / {@code crops_entity.yml}. The display-item id is
 * used only as an additional sanity check for the element that we are about
 * to wrap; it is never used as a blanket "all item displays" rule.</p>
 */
public final class CropRules {
    public static final String ITEM_RENDERER_PREFIX = "entity_renderer/";

    private final Set<String> cropBlockIds;

    public CropRules(Set<String> cropBlockIds) {
        if (cropBlockIds == null || cropBlockIds.isEmpty()) {
            throw new IllegalArgumentException("cropBlockIds must not be empty");
        }
        Set<String> copy = new LinkedHashSet<>();
        for (String id : cropBlockIds) {
            if (id != null && !id.isBlank()) {
                copy.add(id.trim().toLowerCase(Locale.ROOT));
            }
        }
        if (copy.isEmpty()) {
            throw new IllegalArgumentException("cropBlockIds must not be empty");
        }
        this.cropBlockIds = Collections.unmodifiableSet(copy);
    }

    public Set<String> cropBlockIds() {
        return cropBlockIds;
    }

    public boolean isCropBlockId(String id) {
        return id != null && cropBlockIds.contains(id.toLowerCase(Locale.ROOT));
    }

    /**
     * Installed packs name crop renderer items
     * {@code <namespace>:entity_renderer/<crop>_stageN}. The block allow-list
     * remains the primary key; this only rejects renderers that are not the
     * dedicated crop-renderer item family.
     */
    public static boolean isSupportedRendererItemId(String itemId) {
        if (itemId == null) {
            return false;
        }
        int colon = itemId.indexOf(':');
        if (colon <= 0 || colon == itemId.length() - 1) {
            return false;
        }
        String value = itemId.substring(colon + 1);
        return value.startsWith(ITEM_RENDERER_PREFIX)
                && value.length() > ITEM_RENDERER_PREFIX.length();
    }
}