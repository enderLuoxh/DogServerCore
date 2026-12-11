package dev.dsh.bedrockcropview;

import net.momirealms.craftengine.bukkit.block.entity.renderer.constant.ItemDisplayBlockEntityElement;
import net.momirealms.craftengine.core.block.entity.render.ConstantBlockEntityRenderer;
import net.momirealms.craftengine.core.block.entity.render.element.ConstantBlockEntityElement;
import net.momirealms.craftengine.core.entity.culling.Cullable;
import net.momirealms.craftengine.core.entity.culling.CullingData;
import net.momirealms.craftengine.core.entity.player.Player;
import net.momirealms.craftengine.core.world.BlockPos;

import java.util.ArrayList;
import java.util.List;

/**
 * A per-player wrapper around one CraftEngine constant block renderer.
 *
 * <p>It never changes the shared CraftEngine renderer. All show/hide/cull
 * calls are delegated to the original renderer; after a show/restore we send
 * a crop-specific {@code view_range} override only to this player.</p>
 */
public final class CropCullableView implements Cullable {
    private final ConstantBlockEntityRenderer delegate;
    private final BlockPos pos;
    private final List<ItemDisplayBlockEntityElement> displays;
    private final Hysteresis hysteresis;

    public CropCullableView(
            ConstantBlockEntityRenderer delegate,
            BlockPos pos,
            double nearDistance,
            double farDistance,
            double initialDistance
    ) {
        if (delegate == null) {
            throw new IllegalArgumentException("delegate must not be null");
        }
        if (pos == null) {
            throw new IllegalArgumentException("pos must not be null");
        }
        this.delegate = delegate;
        this.pos = pos;
        List<ItemDisplayBlockEntityElement> items = new ArrayList<>(delegate.elements.length);
        for (ConstantBlockEntityElement element : delegate.elements) {
            if (!(element instanceof ItemDisplayBlockEntityElement display)) {
                throw new IllegalArgumentException("renderer contains a non-item-display element");
            }
            items.add(display);
        }
        if (items.isEmpty()) {
            throw new IllegalArgumentException("renderer has no item display elements");
        }
        this.displays = List.copyOf(items);
        this.hysteresis = new Hysteresis(nearDistance, farDistance, initialDistance);
    }

    public ConstantBlockEntityRenderer delegate() {
        return delegate;
    }

    public BlockPos pos() {
        return pos;
    }

    public boolean matches(ConstantBlockEntityRenderer renderer) {
        return delegate == renderer;
    }

    /**
     * Called by the hysteresis task. Sends only when the near/far state flips.
     */
    public void refresh(Player player) {
        double distance = Math.sqrt(distanceSq(player));
        if (hysteresis.update(distance)) {
            send(player, hysteresis.targetRange());
        }
    }

    /**
     * Force-send the current target. Needed after a spawn/show/restore because
     * the vanilla renderer has just sent the original, longer view_range.
     */
    public void applyCurrent(Player player) {
        send(player, hysteresis.targetRange());
    }

    /**
     * Send the original metadata value before handing the holder back to the
     * unmodified CraftEngine renderer.
     */
    public void restoreOriginal(Player player) {
        double scale = player.displayEntityViewDistance();
        for (ItemDisplayBlockEntityElement display : displays) {
            float original = (float) (display.config.viewRange * scale);
            if (original > 0.0F) {
                ViewRangePackets.send(player, display.entityId, original);
            }
        }
    }

    public boolean isNear() {
        return hysteresis.isNear();
    }

    private void send(Player player, double targetBlocks) {
        for (ItemDisplayBlockEntityElement display : displays) {
            Float value = RangeMath.metadataValue(targetBlocks, display.config.viewRange);
            if (value != null) {
                ViewRangePackets.send(player, display.entityId, value);
            }
        }
    }

    private double distanceSq(Player player) {
        double dx = player.x() - (pos.x() + 0.5D);
        double dy = player.y() - (pos.y() + 0.5D);
        double dz = player.z() - (pos.z() + 0.5D);
        return dx * dx + dy * dy + dz * dz;
    }

    @Override
    public void show(Player player) {
        delegate.show(player);
        applyCurrent(player);
    }

    @Override
    public void hide(Player player) {
        delegate.hide(player);
    }

    @Override
    public boolean cull(Player player) {
        return delegate.cull(player);
    }

    @Override
    public void restore(Player player) {
        delegate.restore(player);
        applyCurrent(player);
    }

    @Override
    public CullingData cullingData() {
        return delegate.cullingData();
    }
}