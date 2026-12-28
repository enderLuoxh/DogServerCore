package cn.dogserver.core.compat;

import org.bukkit.Location;

/** Public API smoke checks for the shared Paper movement rule. */
public final class HomeRulesDifferentialTest {
    public static void main(String[] args) {
        if (HomeRules.validLocation(null) || !HomeRules.validLocation(new Location(null,1,2,3))
                || HomeRules.validLocation(new Location(null,Double.NaN,2,3))
                || HomeRules.validLocation(new Location(null,1,2,3,Float.POSITIVE_INFINITY,0))) {
            throw new AssertionError("Home location validation");
        }
    }
}