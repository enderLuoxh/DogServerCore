package cn.dogserver.core.compat;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.bukkit.Location;

/**
 * Recovered from the local rc14 bytecode (CFR 0.152) and verified cell by cell against the original
 * class by {@code HomeRulesDifferentialTest}. Pure rule logic over Bukkit's Location value type; it
 * performs no I/O, scheduling or player-state change.
 */
public final class HomeRules {
    private static final Set<String> BUILD_CHECKS = Set.of("MOVE", "BADPACKETS", "BLOCK", "SCAFFOLD");

    private HomeRules() {
    }

    public static Set<String> buildingChecks(Set<String> checks, boolean scaffold) {
        if (!scaffold || checks.contains("scaffold")) {
            return checks;
        }
        HashSet<String> augmented = new HashSet<>(checks);
        augmented.add("scaffold");
        return Set.copyOf(augmented);
    }

    public static boolean buildViolation(String check, String detail) {
        if (check == null) {
            return false;
        }
        if (BUILD_CHECKS.contains(check.toUpperCase(Locale.ROOT))) {
            return true;
        }
        return check.equalsIgnoreCase("DELAY") && "delay.inv".equals(detail);
    }

    public static boolean validLocation(Location location) {
        return location != null
                && Double.isFinite(location.getX())
                && Double.isFinite(location.getY())
                && Double.isFinite(location.getZ())
                && Float.isFinite(location.getYaw())
                && Float.isFinite(location.getPitch());
    }
}