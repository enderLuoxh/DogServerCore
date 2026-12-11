package dev.dsh.bedrockcropview;

/**
 * Java display {@code view_range} is expressed in units of 64 blocks.
 * Keep the conversion in one place so tests and the packet sender agree.
 */
public final class RangeMath {
    public static final double BLOCKS_PER_VIEW_RANGE_UNIT = 64.0D;

    private RangeMath() {
    }

    public static double originalBlocks(float viewRange) {
        return viewRange * BLOCKS_PER_VIEW_RANGE_UNIT;
    }

    /**
     * @return metadata value to send, or {@code null} when the original range
     *         is unknown/zero or is already at or below the target. Returning
     *         null means "leave it alone", never "hide it".
     */
    public static Float metadataValue(double targetBlocks, float originalViewRange) {
        if (originalViewRange <= 0.0F || targetBlocks <= 0.0D) {
            return null;
        }
        double original = originalBlocks(originalViewRange);
        if (targetBlocks >= original) {
            return null;
        }
        return (float) (targetBlocks / BLOCKS_PER_VIEW_RANGE_UNIT);
    }
}