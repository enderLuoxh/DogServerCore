package cn.dogserver.core.compat;

import java.util.Arrays;

public final class TransactionWindow {
    private final long[] epoch = new long[12];
    private final long[][] counts = new long[12][4];
    private long lastPong = Long.MIN_VALUE;

    public TransactionWindow() {
        Arrays.fill(this.epoch, Long.MIN_VALUE);
    }

    public synchronized void record(long l, boolean bl, boolean bl2) {
        long l2 = Math.floorDiv(l, 5);
        int n = Math.floorMod(l2, 12);
        if (this.epoch[n] != l2) {
            this.epoch[n] = l2;
            Arrays.fill(this.counts[n], 0L);
        }
        long[] lArray = this.counts[n];
        int n2 = bl ? 1 : 0;
        lArray[n2] = lArray[n2] + 1L;
        if (bl2) {
            long[] lArray2 = this.counts[n];
            int n3 = bl ? 3 : 2;
            lArray2[n3] = lArray2[n3] + 1L;
        }
        if (bl && !bl2) {
            this.lastPong = l;
        }
    }

    public synchronized long[] snapshot(long l) {
        long l2 = Math.floorDiv(l, 5);
        long[] lArray = new long[5];
        for (int i = 0; i < 12; ++i) {
            if (this.epoch[i] > l2 || this.epoch[i] <= l2 - 12L) continue;
            for (int j = 0; j < 4; ++j) {
                int n = j;
                lArray[n] = lArray[n] + this.counts[i][j];
            }
        }
        lArray[4] = this.lastPong == Long.MIN_VALUE ? -1L : Math.max(0L, l - this.lastPong);
        return lArray;
    }
}