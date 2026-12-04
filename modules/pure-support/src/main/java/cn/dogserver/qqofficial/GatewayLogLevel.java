package cn.dogserver.qqofficial;

import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GatewayLogLevel {
    private static final long LONG_OFFLINE_MS = 30000L;
    private static final Pattern RECOVERY = Pattern.compile("Official WSS recovered; offline=([0-9]{1,18})ms; retries=[0-9]+");
    private static final Pattern REQUEST = Pattern.compile("server requested reconnect; retry in ([0-9]{1,2})s");

    private GatewayLogLevel() {
    }

    public static void log(Logger logger, String message) {
        Matcher recovery = RECOVERY.matcher(message);
        Matcher request = REQUEST.matcher(message);
        if ("Official WSS ready".equals(message)
                || recovery.matches() && Long.parseLong(recovery.group(1)) < 30000L
                || request.matches() && Integer.parseInt(request.group(1)) < 30) {
            logger.info(message);
        } else {
            logger.warning(message);
        }
    }
}