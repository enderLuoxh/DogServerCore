package cn.dogserver.qqofficial;

import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class GatewayOutage {
    private GatewayOutage() {
    }

    public static long begin(long current, long candidate) {
        return current == 0L ? (candidate == 0L ? 1L : candidate) : current;
    }

    public static long ready(long beganAt, long nowNanos, int retries, Consumer<String> consumer) {
        if (beganAt != 0L) {
            long offline = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(nowNanos - beganAt));
            consumer.accept("Official WSS recovered; offline=" + offline + "ms; retries=" + retries);
        }
        return 0L;
    }
}