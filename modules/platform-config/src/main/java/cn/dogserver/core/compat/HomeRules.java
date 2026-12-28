package cn.dogserver.core.compat;

import org.bukkit.Location;

public final class HomeRules {
    private HomeRules() {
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