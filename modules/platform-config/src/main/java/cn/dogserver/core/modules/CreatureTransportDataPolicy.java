package cn.dogserver.core.modules;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;

/**
 * Recovered from the local rc14 bytecode (CFR 0.152). Class visibility and static helper shape are
 * preserved; no server state is read.
 */
final class CreatureTransportDataPolicy {
    private CreatureTransportDataPolicy() {
    }

    static boolean isManaged(Entity entity) {
        if (entity.hasMetadata("NPC") || entity.hasMetadata("CitizensNPC") || entity.hasMetadata("MythicMob")) {
            return true;
        }
        for (NamespacedKey key : entity.getPersistentDataContainer().getKeys()) {
            if (isManagedNamespace(key.getNamespace())) {
                return true;
            }
        }
        return false;
    }

    static boolean isManagedNamespace(String namespace) {
        return switch (namespace) {
            case "citizens", "mythicmobs", "modelengine", "dogwarzone", "dogarena" -> true;
            default -> false;
        };
    }
}