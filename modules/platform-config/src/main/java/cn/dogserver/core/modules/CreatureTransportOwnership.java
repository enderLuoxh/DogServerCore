package cn.dogserver.core.modules;

import java.util.UUID;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Tameable;

/**
 * Recovered from the local rc14 bytecode (CFR 0.152): an entity may be transported by the acting
 * player only when it is not tameable, or when the player owns it; an unowned but untamed tameable
 * entity (or a camel) is allowed.
 */
final class CreatureTransportOwnership {
    CreatureTransportOwnership() {
    }

    static boolean allows(UUID playerId, Entity entity) {
        if (!(entity instanceof Tameable tameable)) {
            return true;
        }
        UUID owner = tameable.getOwnerUniqueId();
        if (owner != null) {
            return owner.equals(playerId);
        }
        return entity.getType() == EntityType.CAMEL || !tameable.isTamed();
    }
}