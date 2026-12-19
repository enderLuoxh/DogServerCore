package cn.dogserver.core.modules;

import java.io.IOException;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataContainer;

/** Validates captured data without mutating the newly spawned entity. */
final class CreatureTransportPersistentData {
    private CreatureTransportPersistentData() {
    }

    static boolean isRestored(String encoded, PersistentDataContainer actual, NamespacedKey releaseMarker) throws IOException {
        if (encoded == null || encoded.isBlank()) {
            // Legacy cages have no separate PDC checkpoint. Their snapshot remains authoritative.
            return true;
        }

        PersistentDataContainer expected = actual.getAdapterContext().newPersistentDataContainer();
        expected.readFromBytes(Base64.getDecoder().decode(encoded), true);
        // This single Core-owned flag is bookkeeping, not captured gameplay data. The caller
        // writes the current flag only after successful verification of all other saved data.
        expected.remove(releaseMarker);
        Set<NamespacedKey> savedKeys = expected.getKeys();
        if (savedKeys.isEmpty()) {
            return true;
        }

        PersistentDataContainer capturedPart = actual.getAdapterContext().newPersistentDataContainer();
        actual.copyTo(capturedPart, true);
        for (NamespacedKey key : new HashSet<>(capturedPart.getKeys())) {
            if (!savedKeys.contains(key)) {
                // Spawn listeners may legitimately add data. Keep it on the entity, but do
                // not confuse a new key with missing or changed captured data.
                capturedPart.remove(key);
            }
        }
        // Paper's PDC equality compares typed NBT values, including nested containers and
        // arrays. Raw serialized bytes are not a semantic equality contract.
        return expected.equals(capturedPart);
    }
}
