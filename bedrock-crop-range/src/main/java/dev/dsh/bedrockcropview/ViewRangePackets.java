package dev.dsh.bedrockcropview;

import net.momirealms.craftengine.bukkit.entity.data.DisplayData;
import net.momirealms.craftengine.core.entity.player.Player;
import net.momirealms.craftengine.proxy.minecraft.network.protocol.game.ClientboundSetEntityDataPacketProxy;

import java.util.ArrayList;
import java.util.List;

/**
 * Sends the same packet shape CraftEngine itself uses for
 * {@code ItemDisplayBlockEntityElement.setCulled}:
 * {@code ClientboundSetEntityDataPacket(entityId, [ViewRange])}.
 *
 * <p>The packet goes only to the selected CraftEngine player, i.e. the Bedrock
 * viewer's channel. No global state is touched.</p>
 */
final class ViewRangePackets {
    private ViewRangePackets() {
    }

    static void send(Player player, int entityId, float metadataValue) {
        List<Object> data = new ArrayList<>(1);
        DisplayData.ViewRange.addEntityData(Float.valueOf(metadataValue), data, true);
        Object packet = ClientboundSetEntityDataPacketProxy.INSTANCE.newInstance(entityId, data);
        player.sendPacket(packet, false);
    }
}