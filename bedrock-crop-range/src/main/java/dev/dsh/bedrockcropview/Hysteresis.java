package dev.dsh.bedrockcropview;

/**
 * Distance hysteresis for a single crop display.
 *
 * <p>Two thresholds are intentional: a player who is inside
 * {@code nearDistance} is "near" and receives the long (far) range, so walking
 * around the boundary does not flicker. A player who is outside
 * {@code farDistance} becomes "far" and receives the short (near) range; the
 * crop disappears only after crossing the larger threshold.</p>
 */
public final class Hysteresis {
    private final double nearDistance;
    private final double farDistance;
    /**
     * Read by the CraftEngine culling thread via {@code targetRange()}, written
     * by the main-thread hysteresis task.
     */
    private volatile boolean near;

    public Hysteresis(double nearDistance, double farDistance, double initialDistance) {
        if (!(nearDistance > 0.0D) || !(farDistance > nearDistance)) {
            throw new IllegalArgumentException("require 0 < nearDistance < farDistance");
        }
        if (Double.isNaN(initialDistance) || Double.isInfinite(initialDistance) || initialDistance < 0.0D) {
            throw new IllegalArgumentException("initialDistance must be finite and >= 0");
        }
        this.nearDistance = nearDistance;
        this.farDistance = farDistance;
        // Start "visible" while the player is anywhere inside the hide radius.
        // Starting at nearDistance would make a crop pop out between the two
        // thresholds during the first scan.
        this.near = initialDistance < farDistance;
    }

    /**
     * @return true when the state changed
     */
    public boolean update(double distance) {
        if (near) {
            if (distance >= farDistance) {
                near = false;
                return true;
            }
        } else if (distance <= nearDistance) {
            near = true;
            return true;
        }
        return false;
    }

    public boolean isNear() {
        return near;
    }

    /**
     * Range to send for the current state. While near, use the larger range so
     * the crop remains visible until the player is actually far away; while
     * far, use the smaller range so it only reappears on a close approach.
     */
    public double targetRange() {
        return near ? farDistance : nearDistance;
    }

    public double nearDistance() {
        return nearDistance;
    }

    public double farDistance() {
        return farDistance;
    }
}