package cn.dogserver.buyback;

public final class PriceCurve {
    private final long itemsPerStep;
    private final double dropPerStep;
    private final double minimum;
    private final double buyDropPerStep;
    private final double buyMinimum;

    public PriceCurve(long l, double d, double d2) {
        this(l, d, d2, 0.005, 0.95);
    }

    public PriceCurve(long l, double d, double d2, double d3, double d4) {
        if (l < 1L || !Double.isFinite(d) || d <= 0.0 || d > 1.0 || !Double.isFinite(d2) || d2 <= 0.0 || d2 > 1.0 || !Double.isFinite(d3) || d3 < 0.0 || d3 > 1.0 || !Double.isFinite(d4) || d4 <= 0.0 || d4 > 1.0) {
            throw new IllegalArgumentException("Invalid buyback price curve");
        }
        this.itemsPerStep = l;
        this.dropPerStep = d;
        this.minimum = d2;
        this.buyDropPerStep = d3;
        this.buyMinimum = d4;
    }

    public double current(double d) {
        return Math.max(this.minimum, 1.0 - Math.max(0.0, d) * this.dropPerStep / (double)this.itemsPerStep);
    }

    public double minimumMultiplier() {
        return this.minimum;
    }

    public double buyCurrent(double d) {
        return Math.max(this.buyMinimum, 1.0 - Math.max(0.0, d) * this.buyDropPerStep / (double)this.itemsPerStep);
    }

    public double average(double d, int n) {
        double d2;
        double d3;
        if (n <= 0) {
            return this.current(d);
        }
        double d4 = Math.max(0.0, d);
        if (d4 >= (d3 = (1.0 - this.minimum) / (d2 = this.dropPerStep / (double)this.itemsPerStep))) {
            return this.minimum;
        }
        double d5 = Math.min((double)n, d3 - d4);
        double d6 = d5 * (1.0 - d2 * d4) - d2 * d5 * d5 / 2.0;
        double d7 = ((double)n - d5) * this.minimum;
        return Math.max(this.minimum, Math.min(1.0, (d6 + d7) / (double)n));
    }

    static long saturatingAdd(long l, long l2) {
        if (l2 > Long.MAX_VALUE - l) {
            return Long.MAX_VALUE;
        }
        return l + l2;
    }
}