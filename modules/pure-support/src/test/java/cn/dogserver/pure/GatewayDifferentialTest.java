package cn.dogserver.pure;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Old/new differential test for three further pure-JDK rc14 classes:
 * {@code cn.dogserver.core.CoreModule}, {@code cn.dogserver.qqofficial.GatewayLogLevel}
 * and {@code cn.dogserver.qqofficial.GatewayOutage}.
 *
 * <p>No network, authentication, binding or credential code is touched: the gateway
 * helpers only classify log messages and compute an outage duration.</p>
 */
public final class GatewayDifferentialTest {
    private static final MessageDigest DIGEST = sha256();
    private static final AtomicInteger LOGGER_IDS = new AtomicInteger();
    private static int checks;

    public static void main(String[] args) throws Throwable {
        Path oldJar = Paths.get(args[0]).toAbsolutePath().normalize();
        Path newClasses = Paths.get(args[1]).toAbsolutePath().normalize();
        try (URLClassLoader oldLoader = loader(oldJar);
             URLClassLoader newLoader = loader(newClasses)) {
            Class<?> oldModule = load(oldLoader, "cn.dogserver.core.CoreModule");
            Class<?> newModule = load(newLoader, "cn.dogserver.core.CoreModule");
            Class<?> oldLog = load(oldLoader, "cn.dogserver.qqofficial.GatewayLogLevel");
            Class<?> newLog = load(newLoader, "cn.dogserver.qqofficial.GatewayLogLevel");
            Class<?> oldOutage = load(oldLoader, "cn.dogserver.qqofficial.GatewayOutage");
            Class<?> newOutage = load(newLoader, "cn.dogserver.qqofficial.GatewayOutage");

            compareShape("CoreModule", oldModule, newModule);
            compareShape("GatewayLogLevel", oldLog, newLog);
            compareShape("GatewayOutage", oldOutage, newOutage);

            compareLogging(oldLog, newLog);
            compareOutage(oldOutage, newOutage);
            compareReload(oldModule, newModule);
        }
        System.out.println("GATEWAY_DIFFERENTIAL_PASS checks=" + checks
                + " digest=" + hex(DIGEST.digest()));
    }

    private static void compareLogging(Class<?> oldLog, Class<?> newLog) throws Exception {
        String[] messages = {
            "Official WSS ready",
            "Official WSS ready ",
            "official wss ready",
            "Official WSS recovered; offline=0ms; retries=0",
            "Official WSS recovered; offline=29999ms; retries=12",
            "Official WSS recovered; offline=30000ms; retries=12",
            "Official WSS recovered; offline=999999999999999999ms; retries=1",
            "Official WSS recovered; offline=1234567890123456789ms; retries=1",
            "Official WSS recovered; offline=abcms; retries=1",
            "server requested reconnect; retry in 0s",
            "server requested reconnect; retry in 29s",
            "server requested reconnect; retry in 30s",
            "server requested reconnect; retry in 99s",
            "server requested reconnect; retry in 100s",
            "server requested reconnect; retry in 000029s",
            "Official WSS disconnected; retry later",
            "",
            "\u0130stanbul ba\u011flant\u0131s\u0131 koptu",
            "Official WSS recovered; offline=30ms; retries=999999999999999999999",
            "server requested reconnect; retry in 3s extra"
        };
        for (String message : messages) {
            check("log[" + message + "].old", log(oldLog, message), log(oldLog, message));
            check("log[" + message + "]", log(oldLog, message), log(newLog, message));
        }
    }

    private static List<String> log(Class<?> type, String message) throws Exception {
        Logger logger = Logger.getLogger("dogcore.b5." + LOGGER_IDS.incrementAndGet());
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        Capture capture = new Capture();
        logger.addHandler(capture);
        try {
            Method method = type.getMethod("log", Logger.class, String.class);
            method.invoke(null, logger, message);
        } finally {
            logger.removeHandler(capture);
        }
        return capture.rows;
    }

    private static void compareOutage(Class<?> oldOutage, Class<?> newOutage) throws Exception {
        Method oldBegin = oldOutage.getMethod("begin", long.class, long.class);
        Method newBegin = newOutage.getMethod("begin", long.class, long.class);
        long[][] pairs = {
            {0L, 0L}, {0L, 5L}, {0L, -3L}, {7L, 9L}, {-5L, 0L},
            {Long.MIN_VALUE, Long.MAX_VALUE}, {0L, Long.MIN_VALUE}
        };
        for (long[] pair : pairs) {
            check("begin[" + pair[0] + "," + pair[1] + "]", oldBegin.invoke(null, pair[0], pair[1]),
                    newBegin.invoke(null, pair[0], pair[1]));
        }

        Method oldReady = oldOutage.getMethod("ready", long.class, long.class, int.class, Consumer.class);
        Method newReady = newOutage.getMethod("ready", long.class, long.class, int.class, Consumer.class);
        long[][] readyCases = {
            {0L, 0L}, {0L, 5_000_000L}, {1L, 1L}, {1L, 1_500_000L}, {5L, 2L},
            {1_000_000_000L, 12_345_678_901L}, {Long.MIN_VALUE, Long.MAX_VALUE}
        };
        int[] retries = {0, 3, -1, Integer.MAX_VALUE};
        for (long[] readyCase : readyCases) {
            for (int retry : retries) {
                List<String> oldMessages = new ArrayList<>();
                List<String> newMessages = new ArrayList<>();
                Object oldValue = oldReady.invoke(null, readyCase[0], readyCase[1], retry, (Consumer<String>) oldMessages::add);
                Object newValue = newReady.invoke(null, readyCase[0], readyCase[1], retry, (Consumer<String>) newMessages::add);
                check("ready[" + readyCase[0] + "," + readyCase[1] + "," + retry + "].value", oldValue, newValue);
                check("ready[" + readyCase[0] + "," + readyCase[1] + "," + retry + "].messages", oldMessages, newMessages);
            }
        }
    }

    private static void compareReload(Class<?> oldModule, Class<?> newModule) throws Throwable {
        List<String> oldCalls = invokeReload(oldModule, false);
        List<String> newCalls = invokeReload(newModule, false);
        check("reload.success.calls", oldCalls, newCalls);

        Object[] oldFailure = invokeReloadFailure(oldModule);
        Object[] newFailure = invokeReloadFailure(newModule);
        check("reload.failure.calls", oldFailure[0], newFailure[0]);
        check("reload.failure.error", oldFailure[1], newFailure[1]);
    }

    private static List<String> invokeReload(Class<?> moduleType, boolean fail) throws Throwable {
        List<String> calls = new ArrayList<>();
        Object proxy = Proxy.newProxyInstance(moduleType.getClassLoader(), new Class<?>[]{moduleType},
                (instance, method, args) -> {
                    calls.add(method.getName());
                    if ("id".equals(method.getName())) return "test-module";
                    if (fail && "enable".equals(method.getName())) throw new Exception("enable-failed");
                    return null;
                });
        InvocationHandler.invokeDefault(proxy, moduleType.getMethod("reload"), new Object[0]);
        return calls;
    }

    private static Object[] invokeReloadFailure(Class<?> moduleType) throws Throwable {
        List<String> calls = new ArrayList<>();
        Object proxy = Proxy.newProxyInstance(moduleType.getClassLoader(), new Class<?>[]{moduleType},
                (instance, method, args) -> {
                    calls.add(method.getName());
                    if ("id".equals(method.getName())) return "test-module";
                    if ("enable".equals(method.getName())) throw new Exception("enable-failed");
                    return null;
                });
        Object error = "<none>";
        try {
            InvocationHandler.invokeDefault(proxy, moduleType.getMethod("reload"), new Object[0]);
        } catch (Throwable throwable) {
            Throwable cause = unwrap(throwable);
            error = cause.getClass().getName() + ":" + cause.getMessage();
        }
        return new Object[]{calls, error};
    }

    private static Throwable unwrap(Throwable throwable) {
        while (throwable instanceof InvocationTargetException && throwable.getCause() != null) {
            throwable = throwable.getCause();
        }
        return throwable;
    }

    // ------------------------------------------------------------------ shape

    private static void compareShape(String label, Class<?> oldType, Class<?> newType) throws Exception {
        check(label + ".modifiers", Modifier.toString(oldType.getModifiers()), Modifier.toString(newType.getModifiers()));
        check(label + ".superclass", name(oldType.getSuperclass()), name(newType.getSuperclass()));
        check(label + ".interfaces", interfaceNames(oldType), interfaceNames(newType));
        check(label + ".fields", fields(oldType), fields(newType));
        check(label + ".constructors", constructors(oldType), constructors(newType));
        check(label + ".methods", methods(oldType), methods(newType));
    }

    private static TreeMap<String, String> fields(Class<?> type) {
        TreeMap<String, String> result = new TreeMap<>();
        for (java.lang.reflect.Field field : type.getDeclaredFields()) {
            if (field.isSynthetic()) continue;
            result.put(field.getName(), Modifier.toString(field.getModifiers()) + " " + name(field.getType()));
        }
        return result;
    }

    private static Set<String> constructors(Class<?> type) {
        Set<String> result = new TreeSet<>();
        for (Constructor<?> ctor : type.getDeclaredConstructors()) {
            if (ctor.isSynthetic()) continue;
            result.add(Modifier.toString(ctor.getModifiers()) + " (" + parameters(ctor.getParameterTypes()) + ")");
        }
        return result;
    }

    private static TreeMap<String, String> methods(Class<?> type) {
        TreeMap<String, String> result = new TreeMap<>();
        for (Method method : type.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) continue;
            String key = method.getName() + "(" + parameters(method.getParameterTypes()) + ")";
            result.put(key, Modifier.toString(method.getModifiers()) + " " + name(method.getReturnType()));
        }
        return result;
    }

    private static Set<String> interfaceNames(Class<?> type) {
        Set<String> result = new TreeSet<>();
        for (Class<?> iface : type.getInterfaces()) result.add(name(iface));
        return result;
    }

    private static String parameters(Class<?>[] types) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < types.length; i++) {
            if (i > 0) text.append(',');
            text.append(name(types[i]));
        }
        return text.toString();
    }

    private static String name(Class<?> type) {
        return type == null ? "null" : type.getName();
    }

    // --------------------------------------------------------------- plumbing

    private static final class Capture extends Handler {
        final List<String> rows = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            rows.add(record.getLevel().getName() + ":" + record.getMessage());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    private static URLClassLoader loader(Path path) throws IOException {
        return new URLClassLoader(new URL[]{path.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
    }

    private static Class<?> load(ClassLoader loader, String name) throws ClassNotFoundException {
        return Class.forName(name, true, loader);
    }

    private static void check(String label, Object oldValue, Object newValue) {
        checks++;
        if (!Objects.equals(oldValue, newValue)) {
            throw new AssertionError(label + "\n  old=" + oldValue + "\n  new=" + newValue);
        }
        DIGEST.update((label + "=" + oldValue + "\n").getBytes(StandardCharsets.UTF_8));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) text.append(String.format("%02x", value));
        return text.toString();
    }
}