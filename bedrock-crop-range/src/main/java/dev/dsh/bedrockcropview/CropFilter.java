package dev.dsh.bedrockcropview;

import net.momirealms.craftengine.bukkit.block.entity.renderer.constant.ItemDisplayBlockEntityElement;
import net.momirealms.craftengine.core.block.ImmutableBlockState;
import net.momirealms.craftengine.core.block.entity.render.ConstantBlockEntityRenderer;
import net.momirealms.craftengine.core.block.entity.render.element.ConstantBlockEntityElement;
import net.momirealms.craftengine.core.util.Key;

/**
 * Accepts only the exact configured crop block ids, and only when the whole
 * renderer is made of item-display elements from a dedicated
 * {@code entity_renderer/} item family with a known, longer-than-target view
 * range.
 *
 * <p>Anything unknown is rejected, which leaves the original renderer in
 * place. That is the safe default required by the task.</p>
 */
public final class CropFilter {
    private final CropRules rules;

    public CropFilter(CropRules rules) {
        this.rules = rules;
    }

    public boolean isCropBlock(ImmutableBlockState state) {
        if (state == null || state.isEmpty()) {
            return false;
        }
        var owner = state.owner();
        if (owner == null || owner.value() == null) {
            return false;
        }
        Key id = owner.value().id();
        return id != null && rules.isCropBlockId(id.asString());
    }

    public static boolean isSupportedRenderer(ConstantBlockEntityRenderer renderer, double farDistance) {
        if (renderer == null || renderer.elements == null || renderer.elements.length == 0) {
            return false;
        }
        if (renderer.cullingData == null || renderer.cullingData.maxDistance() <= farDistance) {
            return false;
        }
        for (ConstantBlockEntityElement element : renderer.elements) {
            if (!(element instanceof ItemDisplayBlockEntityElement display)) {
                return false;
            }
            if (display.config == null || display.config.itemId == null) {
                return false;
            }
            if (display.entityId <= 0) {
                return false;
            }
            if (!CropRules.isSupportedRendererItemId(display.config.itemId.asString())) {
                return false;
            }
            if (RangeMath.originalBlocks(display.config.viewRange) <= farDistance) {
                // Already short enough, or an unknown/zero range. Leave it alone.
                return false;
            }
        }
        return true;
    }
}