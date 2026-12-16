package cn.dogserver.core.chunks;

import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import com.bekvon.bukkit.residence.protection.CuboidArea;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;

/** Rebinds Residence 6.0.4.2 areas to the live instance of the same world after maintenance. */
final class ResidenceWorldReferences {
    private ResidenceWorldReferences() {}

    static void refresh(World current, Logger logger) {
        if (Bukkit.getWorld(current.getUID()) != current) return;
        var plugin = Residence.getInstance();
        if (plugin == null || !plugin.isEnabled() || plugin.getResidenceManager() == null) return;
        var pending = new ArrayDeque<>(plugin.getResidenceManager().getResidences().values());
        Set<ClaimedResidence> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        int changed = 0;
        int skipped = 0;
        while (!pending.isEmpty()) {
            var claim = pending.removeFirst();
            if (!visited.add(claim)) continue;
            pending.addAll(claim.getSubzonesMap().values());
            for (CuboidArea area : claim.getAreaMap().values()) {
                if (area == null || !current.getName().equals(area.getWorldName())) continue;
                World previous = area.getWorld();
                if (previous == null || previous == current) continue;
                if (!previous.getUID().equals(current.getUID()) || !previous.getKey().equals(current.getKey())) {
                    skipped++;
                    continue;
                }
                // The public setter updates the saved World reference. Keep the exact low vector.
                area.setLowLocation(area.getLowVector().toLocation(current));
                changed++;
            }
        }
        if (changed != 0) logger.info("[区块维护] " + current.getKey() + ": refreshed " + changed + " stale Residence area world references");
        if (skipped != 0) logger.warning("[区块维护] " + current.getKey() + ": skipped " + skipped + " Residence area(s) with different world identity");
    }
}
