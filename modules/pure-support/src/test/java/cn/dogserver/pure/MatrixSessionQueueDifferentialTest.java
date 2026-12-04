package cn.dogserver.pure;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Real old/new differential test for the pure JDK class
 * {@code cn.dogserver.core.compat.MatrixSessionQueue} and its four nested types.
 *
 * <p>Loads the original class from baseline/rc14.jar and the recovered class from
 * the freshly compiled module output in two isolated class loaders, verifies the
 * reflective shape, then drives the exact same scripted scheduling scenarios
 * through both implementations and compares the full observable event trace.</p>
 *
 * <p>Only bootstrap JDK types cross the class-loader boundary, so lambdas and
 * {@link Proxy} instances implement each side's own {@code Scheduler}, {@code
 * Ticket}, {@code Action}, {@code Function}, {@code Predicate} and {@code
 * Consumer} types.</p>
 */
public final class MatrixSessionQueueDifferentialTest {
    private static final String QUEUE = "cn.dogserver.core.compat.MatrixSessionQueue";
    private static final String[] NESTED = {"Scheduler", "Action", "Ticket", "Job"};

    private static final MessageDigest DIGEST = sha256();
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path oldJar = Paths.get(args[0]).toAbsolutePath().normalize();
        Path newClasses = Paths.get(args[1]).toAbsolutePath().normalize();
        try (URLClassLoader oldLoader = loader(oldJar);
             URLClassLoader newLoader = loader(newClasses)) {
            Class<?> oldQueue = load(oldLoader, QUEUE);
            Class<?> newQueue = load(newLoader, QUEUE);
            compareShape("MatrixSessionQueue", oldQueue, newQueue);
            for (String nested : NESTED) {
                compareShape(QUEUE + "$" + nested,
                        load(oldLoader, QUEUE + "$" + nested),
                        load(newLoader, QUEUE + "$" + nested));
            }
            for (int scenario = 0; scenario < Scenarios.COUNT; scenario++) {
                List<String> oldTrace = runScenario(oldQueue, oldLoader, scenario);
                List<String> newTrace = runScenario(newQueue, newLoader, scenario);
                check("scenario[" + scenario + "]", oldTrace, newTrace);
            }
            checkStatics(oldQueue, newQueue);
        }
        System.out.println("MATRIX_QUEUE_DIFFERENTIAL_PASS checks=" + checks
                + " digest=" + hex(DIGEST.digest()));
    }

    // ------------------------------------------------------------------ shape

    private static void compareShape(String label, Class<?> oldType, Class<?> newType) throws Exception {
        check(label + ".modifiers", Modifier.toString(oldType.getModifiers()), Modifier.toString(newType.getModifiers()));
        check(label + ".superclass", name(oldType.getSuperclass()), name(newType.getSuperclass()));
        check(label + ".interfaces", interfaceNames(oldType), interfaceNames(newType));
        check(label + ".fields", fields(oldType), fields(newType));
        check(label + ".constructors", constructors(oldType), constructors(newType));
        check(label + ".methods", methods(oldType), methods(newType));
        if (oldType == oldType.getDeclaringClass() && "MatrixSessionQueue".equals(oldType.getSimpleName())) {
            check(label + ".declaredClasses", nestedNames(oldType), nestedNames(newType));
        }
    }

    private static Map<String, String> fields(Class<?> type) {
        Map<String, String> result = new TreeMap<>();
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
            result.add(Modifier.toString(ctor.getModifiers()) + " (" + parameterNames(ctor.getParameterTypes()) + ")");
        }
        return result;
    }

    private static Map<String, String> methods(Class<?> type) {
        Map<String, String> result = new TreeMap<>();
        for (Method method : type.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) continue;
            String key = method.getName() + "(" + parameterNames(method.getParameterTypes()) + ")";
            result.put(key, Modifier.toString(method.getModifiers()) + " " + name(method.getReturnType()));
        }
        return result;
    }

    private static Set<String> interfaceNames(Class<?> type) {
        Set<String> result = new TreeSet<>();
        for (Class<?> iface : type.getInterfaces()) result.add(name(iface));
        return result;
    }

    private static Set<String> nestedNames(Class<?> type) {
        Set<String> result = new TreeSet<>();
        for (Class<?> nested : type.getDeclaredClasses()) result.add(nested.getSimpleName());
        return result;
    }

    private static String parameterNames(Class<?>[] types) {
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

    // --------------------------------------------------------------- scenario

    private static List<String> runScenario(Class<?> queueType, ClassLoader loader, int scenario) throws Exception {
        List<String> events = new ArrayList<>();
        List<Runnable> pending = new ArrayList<>();
        AtomicBoolean current = new AtomicBoolean(true);
        AtomicBoolean retry = new AtomicBoolean(true);
        int behaviour = Scenarios.behaviour(scenario);
        if (Scenarios.notCurrent(scenario)) current.set(false);

        Class<?> schedulerType = load(loader, QUEUE + "$Scheduler");
        Class<?> ticketType = load(loader, QUEUE + "$Ticket");
        Class<?> actionType = load(loader, QUEUE + "$Action");

        Object scheduler = Proxy.newProxyInstance(loader, new Class<?>[]{schedulerType}, (proxy, method, args) -> {
            if ("later".equals(method.getName())) {
                long delay = (Long) args[1];
                events.add("later:" + delay);
                pending.add((Runnable) args[0]);
                return Proxy.newProxyInstance(loader, new Class<?>[]{ticketType}, (ticket, action, ticketArgs) -> {
                    if ("cancel".equals(action.getName())) {
                        events.add("ticket-cancel");
                        return null;
                    }
                    return objectMethod(ticket, action, ticketArgs);
                });
            }
            return objectMethod(proxy, method, args);
        });

        Object action = Proxy.newProxyInstance(loader, new Class<?>[]{actionType}, (proxy, method, args) -> {
            if ("run".equals(method.getName())) {
                events.add("run:" + args[0]);
                switch (behaviour) {
                    case Scenarios.RUNTIME -> throw new RuntimeException("boom");
                    case Scenarios.NPE -> throw new NullPointerException("not ready");
                    case Scenarios.REFLECT -> throw new ReflectiveOperationException("reflective");
                    default -> { return null; }
                }
            }
            return objectMethod(proxy, method, args);
        });

        Function<Object, UUID> key = player -> UUID.nameUUIDFromBytes(("key:" + player).getBytes(StandardCharsets.UTF_8));
        Predicate<Object> isCurrent = player -> current.get();
        Predicate<Throwable> isRetryable = error -> retry.get();
        Consumer<Throwable> failure = error -> events.add("failure:" + error.getClass().getSimpleName() + ":" + error.getMessage());

        Constructor<?> ctor = queueType.getConstructor(schedulerType, Function.class, Predicate.class, actionType, Predicate.class, Consumer.class);
        Object queue = ctor.newInstance(scheduler, key, isCurrent, action, isRetryable, failure);
        Method request = queueType.getMethod("request", Object.class, long.class);
        Method cancel = queueType.getMethod("cancel", UUID.class);
        Method size = queueType.getMethod("size");
        Method close = queueType.getMethod("close");

        switch (scenario) {
            case Scenarios.SUCCESS -> {
                request.invoke(queue, "a", 7L);
                events.add("size:" + size.invoke(queue));
            }
            case Scenarios.NOT_CURRENT -> {
                request.invoke(queue, "a", 7L);
                events.add("size:" + size.invoke(queue));
            }
            case Scenarios.CANCEL -> {
                request.invoke(queue, "a", 7L);
                cancel.invoke(queue, key.apply("a"));
                events.add("size:" + size.invoke(queue));
            }
            case Scenarios.REPLACE -> {
                request.invoke(queue, "a", 7L);
                request.invoke(queue, "a", 9L);
                events.add("size:" + size.invoke(queue));
            }
            case Scenarios.RETRY_RUNTIME, Scenarios.NO_RETRY -> {
                retry.set(scenario == Scenarios.RETRY_RUNTIME);
                request.invoke(queue, "a", 7L);
                events.add("size:" + size.invoke(queue));
            }
            case Scenarios.CLOSE -> {
                request.invoke(queue, "a", 7L);
                close.invoke(queue);
                events.add("size:" + size.invoke(queue));
            }
            case Scenarios.NPE_RETRY -> {
                request.invoke(queue, "a", 7L);
                events.add("size:" + size.invoke(queue));
            }
            case Scenarios.REFLECT_RETRY -> {
                request.invoke(queue, "a", 7L);
                events.add("size:" + size.invoke(queue));
            }
            case Scenarios.STALE_AFTER_REQUEST -> {
                request.invoke(queue, "a", 7L);
                current.set(false);
                events.add("size:" + size.invoke(queue));
            }
            default -> throw new IllegalArgumentException("scenario " + scenario);
        }

        for (int guard = 0; guard < 32 && !pending.isEmpty(); guard++) {
            Runnable task = pending.remove(0);
            task.run();
            events.add("size:" + size.invoke(queue));
        }
        return events;
    }

    private static void checkStatics(Class<?> oldQueue, Class<?> newQueue) throws Exception {
        Method oldRoot = oldQueue.getMethod("root", Throwable.class);
        Method newRoot = newQueue.getMethod("root", Throwable.class);
        Method oldReady = oldQueue.getMethod("playerNotReady", Throwable.class);
        Method newReady = newQueue.getMethod("playerNotReady", Throwable.class);

        Throwable leaf = new IllegalStateException("leaf");
        Throwable middle = new RuntimeException("middle", leaf);
        Throwable top = new Exception("top", middle);
        check("root.chain.old", oldRoot.invoke(null, top), leaf);
        check("root.chain.new", newRoot.invoke(null, top), leaf);

        Throwable cycleA = new RuntimeException("cycle-a");
        Throwable cycleB = new RuntimeException("cycle-b", cycleA);
        cycleA.initCause(cycleB);
        check("root.cycle.old", oldRoot.invoke(null, cycleA), cycleA);
        check("root.cycle.new", newRoot.invoke(null, cycleA), cycleA);

        check("playerNotReady.npe.old", oldReady.invoke(null, new NullPointerException("x")), Boolean.TRUE);
        check("playerNotReady.npe.new", newReady.invoke(null, new NullPointerException("x")), Boolean.TRUE);
        check("playerNotReady.initialized.old",
                oldReady.invoke(null, new RuntimeException("player has not been initialized")), Boolean.TRUE);
        check("playerNotReady.initialized.new",
                newReady.invoke(null, new RuntimeException("player has not been initialized")), Boolean.TRUE);
        check("playerNotReady.other.old",
                oldReady.invoke(null, new RuntimeException("something else")), Boolean.FALSE);
        check("playerNotReady.other.new",
                newReady.invoke(null, new RuntimeException("something else")), Boolean.FALSE);
        check("playerNotReady.wrapped.old",
                oldReady.invoke(null, new RuntimeException("wrapper", new NullPointerException("x"))), Boolean.TRUE);
        check("playerNotReady.wrapped.new",
                newReady.invoke(null, new RuntimeException("wrapper", new NullPointerException("x"))), Boolean.TRUE);
    }

    private static Object objectMethod(Object proxy, Method method, Object[] args) {
        if ("toString".equals(method.getName())) return "proxy";
        if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
        if ("equals".equals(method.getName())) return proxy == args[0];
        throw new UnsupportedOperationException(method.getName());
    }

    // -------------------------------------------------------------- plumbing

    private static final class Scenarios {
        static final int SUCCESS = 0;
        static final int NOT_CURRENT = 1;
        static final int CANCEL = 2;
        static final int REPLACE = 3;
        static final int RETRY_RUNTIME = 4;
        static final int NO_RETRY = 5;
        static final int CLOSE = 6;
        static final int NPE_RETRY = 7;
        static final int REFLECT_RETRY = 8;
        static final int STALE_AFTER_REQUEST = 9;
        static final int COUNT = 10;

        static final int OK = 0;
        static final int RUNTIME = 1;
        static final int NPE = 2;
        static final int REFLECT = 3;

        static int behaviour(int scenario) {
            return switch (scenario) {
                case RETRY_RUNTIME, NO_RETRY -> RUNTIME;
                case NPE_RETRY -> NPE;
                case REFLECT_RETRY -> REFLECT;
                default -> OK;
            };
        }

        static boolean notCurrent(int scenario) {
            return scenario == NOT_CURRENT;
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