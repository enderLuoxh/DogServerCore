package cn.dogserver.pure;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Compares the rc14 bytecode of three recovered pure classes against the compiled sources. */
public final class PureSupportDifferentialTest {
    private static final String[] CLASS_NAMES = {
        "cn.dogserver.buyback.PriceCurve",
        "cn.dogserver.core.modules.BountyPayouts",
        "cn.dogserver.core.modules.BountyPayouts$Settlement",
        "cn.dogserver.core.compat.TransactionWindow"
    };
    private static MessageDigest digest;
    private static int checks;

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("usage: <old-jar> <new-classes-dir>");
        Path oldJar = Path.of(args[0]).toAbsolutePath().normalize();
        Path newDir = Path.of(args[1]).toAbsolutePath().normalize();
        digest = MessageDigest.getInstance("SHA-256");
        try (URLClassLoader oldLoader = new URLClassLoader(new URL[]{oldJar.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
             URLClassLoader newLoader = new URLClassLoader(new URL[]{newDir.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            Map<String, Class<?>> oldClasses = loadAll(oldLoader);
            Map<String, Class<?>> newClasses = loadAll(newLoader);
            for (String name : CLASS_NAMES) {
                String sha = sha256(oldLoader.getResourceAsStream(name.replace('.', '/') + ".class"));
                System.out.println("CLASS " + name + " old_sha256=" + sha);
                shape(name, oldClasses.get(name), newClasses.get(name));
            }
            priceCurve(oldClasses, newClasses);
            bountyPayouts(oldClasses, newClasses);
            transactionWindow(oldClasses, newClasses);
        }
        System.out.println("PURE_SUPPORT_DIFFERENTIAL_PASS checks=" + checks + " digest=" + hex(digest.digest()));
    }

    private static Map<String, Class<?>> loadAll(ClassLoader loader) throws ClassNotFoundException {
        Map<String, Class<?>> classes = new LinkedHashMap<>();
        for (String name : CLASS_NAMES) classes.put(name, Class.forName(name, false, loader));
        return classes;
    }

    private static void shape(String name, Class<?> oldClass, Class<?> newClass) {
        eq(name + ".class-modifiers", oldClass.getModifiers(), newClass.getModifiers());
        eq(name + ".superclass", oldClass.getSuperclass().getName(), newClass.getSuperclass().getName());
        eq(name + ".interfaces", interfaceNames(oldClass), interfaceNames(newClass));
        eq(name + ".fields", fields(oldClass), fields(newClass));
        eq(name + ".constructors", constructors(oldClass), constructors(newClass));
        eq(name + ".methods", methods(oldClass), methods(newClass));
    }

    private static List<String> interfaceNames(Class<?> type) {
        List<String> names = new ArrayList<>();
        for (Class<?> iface : type.getInterfaces()) names.add(iface.getName());
        names.sort(String::compareTo);
        return names;
    }

    private static List<String> fields(Class<?> type) {
        List<String> out = new ArrayList<>();
        for (Field field : type.getDeclaredFields()) {
            if (field.isSynthetic()) continue;
            out.add(Modifier.toString(field.getModifiers()) + " " + field.getType().getName() + " " + field.getName());
        }
        out.sort(String::compareTo);
        return out;
    }

    private static List<String> constructors(Class<?> type) {
        List<String> out = new ArrayList<>();
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (constructor.isSynthetic()) continue;
            out.add(Modifier.toString(constructor.getModifiers()) + " " + parameterNames(constructor.getParameterTypes()));
        }
        out.sort(String::compareTo);
        return out;
    }

    private static List<String> methods(Class<?> type) {
        List<String> out = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) continue;
            out.add(Modifier.toString(method.getModifiers()) + " " + method.getReturnType().getName() + " " + method.getName() + parameterNames(method.getParameterTypes()));
        }
        out.sort(String::compareTo);
        return out;
    }

    private static String parameterNames(Class<?>[] types) {
        StringBuilder builder = new StringBuilder("(");
        for (int i = 0; i < types.length; i++) {
            if (i > 0) builder.append(',');
            builder.append(types[i].getName());
        }
        return builder.append(')').toString();
    }

    private static void priceCurve(Map<String, Class<?>> oldClasses, Map<String, Class<?>> newClasses) throws Exception {
        String name = "cn.dogserver.buyback.PriceCurve";
        Class<?> oldClass = oldClasses.get(name);
        Class<?> newClass = newClasses.get(name);
        double[][] valid = {
            {1, 0.005, 0.95},
            {2, 0.01, 0.5},
            {3, 0.25, 0.75},
            {7, 0.5, 0.1},
            {10, 1.0, 1.0},
            {64, 0.02, 0.2},
            {1000, 0.001, 0.999},
            {1000000, 0.9, 0.05},
            {3, 0.25, 0.75, 0.005, 0.95},
            {1, 1.0, 1.0, 0.0, 1.0},
            {9, 0.33, 0.01, 0.9, 0.02},
            {Long.MAX_VALUE, 0.5, 0.5, 0.5, 0.5}
        };
        double[][] invalidParams = {
            {0, 0.5, 0.5}, {-1, 0.5, 0.5}, {1, 0, 0.5}, {1, -0.1, 0.5}, {1, 1.1, 0.5},
            {1, Double.NaN, 0.5}, {1, Double.POSITIVE_INFINITY, 0.5}, {1, 0.5, 0}, {1, 0.5, -1},
            {1, 0.5, 1.1}, {1, 0.5, Double.NaN}, {1, 0.5, 0.5, -0.1, 0.5}, {1, 0.5, 0.5, 1.1, 0.5},
            {1, 0.5, 0.5, Double.NaN, 0.5}, {1, 0.5, 0.5, 0.5, 0}, {1, 0.5, 0.5, 0.5, -0.2},
            {1, 0.5, 0.5, 0.5, 1.1}, {1, 0.5, 0.5, 0.5, Double.NaN}
        };
        for (double[] params : invalidParams) {
            Class<?>[] types = new Class<?>[params.length];
            Object[] values = new Object[params.length];
            for (int i = 0; i < params.length; i++) {
                if (i == 0) {
                    types[i] = long.class;
                    values[i] = Long.valueOf((long) params[i]);
                } else {
                    types[i] = double.class;
                    values[i] = Double.valueOf(params[i]);
                }
            }
            Throwable oldError = constructError(oldClass, types, values);
            Throwable newError = constructError(newClass, types, values);
            eq("PriceCurve.ctor-invalid" + Arrays.toString(params) + ".error", errorText(oldError), errorText(newError));
        }
        for (double[] params : valid) {
            Class<?>[] types = new Class<?>[params.length];
            Object[] values = new Object[params.length];
            for (int i = 0; i < params.length; i++) {
                if (i == 0) {
                    types[i] = long.class;
                    values[i] = Long.valueOf((long) params[i]);
                } else {
                    types[i] = double.class;
                    values[i] = Double.valueOf(params[i]);
                }
            }
            Object oldCurve = construct(oldClass, types, values);
            Object newCurve = construct(newClass, types, values);
            eq("PriceCurve.ctor" + Arrays.toString(params) + ".state", state(oldCurve), state(newCurve));
            long itemsPerStep = (long) params[0];
            double[] points = {
                Double.NEGATIVE_INFINITY, -10, -1, -0.5, -0.0, 0, 0.5, 1, 2, itemsPerStep * 0.5,
                itemsPerStep, itemsPerStep * 2, 1e9, 1e18, Double.NaN, Double.POSITIVE_INFINITY
            };
            int[] averages = {-5, 0, 1, 2, 3, 5, 10, 100, 1000};
            for (double point : points) {
                eq("PriceCurve.current(" + point + ")", callDouble(oldClass, oldCurve, "current", point), callDouble(newClass, newCurve, "current", point));
                eq("PriceCurve.buyCurrent(" + point + ")", callDouble(oldClass, oldCurve, "buyCurrent", point), callDouble(newClass, newCurve, "buyCurrent", point));
                for (int count : averages) {
                    eq("PriceCurve.average(" + point + "," + count + ")",
                        callDouble(oldClass, oldCurve, "average", point, count),
                        callDouble(newClass, newCurve, "average", point, count));
                }
            }
            eq("PriceCurve.minimumMultiplier", callDouble(oldClass, oldCurve, "minimumMultiplier"), callDouble(newClass, newCurve, "minimumMultiplier"));
        }
        Method oldAdd = oldClass.getDeclaredMethod("saturatingAdd", long.class, long.class);
        Method newAdd = newClass.getDeclaredMethod("saturatingAdd", long.class, long.class);
        oldAdd.setAccessible(true);
        newAdd.setAccessible(true);
        long[] values = {Long.MIN_VALUE, Long.MIN_VALUE + 1, -1, 0, 1, Long.MAX_VALUE - 1, Long.MAX_VALUE};
        for (long left : values) {
            for (long right : values) {
                eq("PriceCurve.saturatingAdd(" + left + "," + right + ")", invoke(oldAdd, null, left, right), invoke(newAdd, null, left, right));
            }
        }
    }

    private static void bountyPayouts(Map<String, Class<?>> oldClasses, Map<String, Class<?>> newClasses) throws Exception {
        String name = "cn.dogserver.core.modules.BountyPayouts";
        Class<?> oldClass = oldClasses.get(name);
        Class<?> newClass = newClasses.get(name);
        Method oldAllocate = oldClass.getDeclaredMethod("allocate", long.class, int.class, Map.class);
        Method newAllocate = newClass.getDeclaredMethod("allocate", long.class, int.class, Map.class);
        oldAllocate.setAccessible(true);
        newAllocate.setAccessible(true);
        List<Object[]> cases = new ArrayList<>();
        long[] budgets = {0, 1, 7, 100, 999, 1000000000000L};
        int[] targets = {1, 2, 3, 10, 7, 100};
        Map<String, Integer> single = map("a", 1);
        Map<String, Integer> even = map("a", 1, "b", 1);
        Map<String, Integer> uneven = map("a", 1, "b", 2, "c", 3);
        Map<String, Integer> five = map("a", 1, "b", 1, "c", 1, "d", 1, "e", 1);
        Map<String, Integer> partial = map("a", 1, "b", 3, "c", 2);
        Map<String, Integer> tie = map("b", 2, "a", 2, "c", 2);
        Map<String, Integer> empty = map();
        Map<String, Integer> zeroContribution = map("a", 0);
        Map<String, Integer> negativeContribution = map("a", -1, "b", 2);
        Map<String, Integer> exceed = map("a", 2, "b", 2);
        for (long budget : budgets) {
            for (int target : targets) {
                for (Map<String, Integer> shares : List.of(single, even, uneven, five, partial, tie)) {
                    int sum = shares.values().stream().mapToInt(Integer::intValue).sum();
                    if (sum <= target) cases.add(new Object[]{budget, target, shares});
                }
            }
        }
        cases.add(new Object[]{100L, 3, empty});
        cases.add(new Object[]{100L, 3, zeroContribution});
        cases.add(new Object[]{100L, 3, negativeContribution});
        cases.add(new Object[]{100L, 3, exceed});
        cases.add(new Object[]{-1L, 3, even});
        cases.add(new Object[]{100L, 0, even});
        cases.add(new Object[]{100L, -5, even});
        for (Object[] testCase : cases) {
            long budget = (Long) testCase[0];
            int target = (Integer) testCase[1];
            @SuppressWarnings("unchecked")
            Map<String, Integer> shares = (Map<String, Integer>) testCase[2];
            Object oldResult = invoke(oldAllocate, null, budget, target, new LinkedHashMap<>(shares));
            Object newResult = invoke(newAllocate, null, budget, target, new LinkedHashMap<>(shares));
            String context = "BountyPayouts.allocate(" + budget + "," + target + "," + shares + ")";
            if (oldResult instanceof Throwable || newResult instanceof Throwable) {
                eq(context + ".error", errorText(asError(oldResult)), errorText(asError(newResult)));
                continue;
            }
            eq(context + ".shares", settlementShares(oldResult), settlementShares(newResult));
            eq(context + ".refund", settlementRefund(oldResult), settlementRefund(newResult));
        }
    }

    private static Map<String, Integer> map(Object... entries) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) map.put((String) entries[i], (Integer) entries[i + 1]);
        return map;
    }

    private static Object settlementShares(Object settlement) throws Exception {
        Method method = settlement.getClass().getDeclaredMethod("shares");
        method.setAccessible(true);
        return method.invoke(settlement);
    }

    private static Object settlementRefund(Object settlement) throws Exception {
        Method method = settlement.getClass().getDeclaredMethod("refundCents");
        method.setAccessible(true);
        return method.invoke(settlement);
    }

    private static void transactionWindow(Map<String, Class<?>> oldClasses, Map<String, Class<?>> newClasses) throws Exception {
        String name = "cn.dogserver.core.compat.TransactionWindow";
        Class<?> oldClass = oldClasses.get(name);
        Class<?> newClass = newClasses.get(name);
        Object oldWindow = oldClass.getDeclaredConstructor().newInstance();
        Object newWindow = newClass.getDeclaredConstructor().newInstance();
        Method oldSnapshot = oldClass.getDeclaredMethod("snapshot", long.class);
        Method newSnapshot = newClass.getDeclaredMethod("snapshot", long.class);
        oldSnapshot.setAccessible(true);
        newSnapshot.setAccessible(true);
        Method oldRecord = oldClass.getDeclaredMethod("record", long.class, boolean.class, boolean.class);
        Method newRecord = newClass.getDeclaredMethod("record", long.class, boolean.class, boolean.class);
        oldRecord.setAccessible(true);
        newRecord.setAccessible(true);
        Field oldEpoch = oldClass.getDeclaredField("epoch");
        Field newEpoch = newClass.getDeclaredField("epoch");
        Field oldCounts = oldClass.getDeclaredField("counts");
        Field newCounts = newClass.getDeclaredField("counts");
        Field oldLastPong = oldClass.getDeclaredField("lastPong");
        Field newLastPong = newClass.getDeclaredField("lastPong");
        for (Field field : List.of(oldEpoch, newEpoch, oldCounts, newCounts, oldLastPong, newLastPong)) field.setAccessible(true);
        eq("TransactionWindow.initial-snapshot", invoke(oldSnapshot, oldWindow, 0L), invoke(newSnapshot, newWindow, 0L));
        long[] special = {-1000, -61, -60, -59, -11, -10, -5, -1, 0, 1, 4, 5, 6, 59, 60, 61, 3599, 3600, 3601, 1000000000000L};
        Random random = new Random(20261203L);
        for (int i = 0; i < 1200; i++) {
            long time = i < special.length ? special[i] : random.nextLong(-10000, 10000);
            boolean first = random.nextBoolean();
            boolean second = random.nextBoolean();
            invoke(oldRecord, oldWindow, time, first, second);
            invoke(newRecord, newWindow, time, first, second);
            eq("TransactionWindow.state#" + i, windowState(oldEpoch, oldCounts, oldLastPong, oldWindow), windowState(newEpoch, newCounts, newLastPong, newWindow));
            if (i % 7 == 0) {
                long at = i % 3 == 0 ? time : time + random.nextLong(-300, 300);
                eq("TransactionWindow.snapshot#" + i + "@" + at, invoke(oldSnapshot, oldWindow, at), invoke(newSnapshot, newWindow, at));
            }
        }
    }

    private static String windowState(Field epoch, Field counts, Field lastPong, Object window) throws Exception {
        long[] epochValues = (long[]) epoch.get(window);
        long[][] countValues = (long[][]) counts.get(window);
        StringBuilder builder = new StringBuilder();
        builder.append(Arrays.toString(epochValues)).append('|');
        builder.append(Arrays.deepToString(countValues)).append('|');
        builder.append(lastPong.get(window));
        return builder.toString();
    }

    private static double callDouble(Class<?> type, Object target, String name, Object... args) throws Exception {
        Class<?>[] types = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) types[i] = args[i] instanceof Integer ? int.class : double.class;
        Method method = type.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return (Double) invoke(method, target, args);
    }

    private static Object construct(Class<?> type, Class<?>[] types, Object[] values) throws Exception {
        Constructor<?> constructor = type.getDeclaredConstructor(types);
        constructor.setAccessible(true);
        return constructor.newInstance(values);
    }

    private static Throwable constructError(Class<?> type, Class<?>[] types, Object[] values) throws Exception {
        try {
            construct(type, types, values);
            return null;
        } catch (InvocationTargetException exception) {
            return exception.getCause();
        }
    }

    private static String state(Object curve) throws Exception {
        StringBuilder builder = new StringBuilder();
        for (Field field : curve.getClass().getDeclaredFields()) {
            if (field.isSynthetic()) continue;
            field.setAccessible(true);
            builder.append(field.getName()).append('=').append(field.get(curve)).append(';');
        }
        return builder.toString();
    }

    private static Object invoke(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException exception) {
            return exception.getCause();
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static Object asError(Object value) {
        return value;
    }

    private static String errorText(Object error) {
        if (error == null) return "<none>";
        return ((Throwable) error).getClass().getName() + ": " + ((Throwable) error).getMessage();
    }

    private static void eq(String context, Object expected, Object actual) {
        boolean equal;
        if (expected instanceof Double || actual instanceof Double) {
            equal = expected != null && actual != null
                && Double.doubleToLongBits((Double) expected) == Double.doubleToLongBits((Double) actual);
        } else if (expected instanceof double[] && actual instanceof double[]) {
            equal = Arrays.equals((double[]) expected, (double[]) actual);
        } else if (expected instanceof long[] && actual instanceof long[]) {
            equal = Arrays.equals((long[]) expected, (long[]) actual);
        } else {
            equal = java.util.Objects.equals(expected, actual);
        }
        checks++;
        digest.update((context + "=" + canonical(expected) + "/" + canonical(actual) + "\n").getBytes(StandardCharsets.UTF_8));
        if (!equal) throw new AssertionError(context + " expected=" + expected + " actual=" + actual);
    }

    /**
     * Stable text form for the digest. Map.copyOf/record toString order depends on the
     * per-JVM immutable-collection salt, so maps, records, iterables and arrays are
     * rendered with sorted keys; equality checks themselves are unaffected.
     */
    private static String canonical(Object value) {
        if (value == null) return "null";
        if (value instanceof java.util.Map<?, ?> map) {
            java.util.TreeMap<String, String> entries = new java.util.TreeMap<>();
            for (java.util.Map.Entry<?, ?> entry : map.entrySet()) {
                entries.put(canonical(entry.getKey()), canonical(entry.getValue()));
            }
            return entries.toString();
        }
        if (value instanceof Iterable<?> iterable) {
            StringBuilder text = new StringBuilder("[");
            for (Object element : iterable) {
                if (text.length() > 1) text.append(',');
                text.append(canonical(element));
            }
            return text.append(']').toString();
        }
        if (value.getClass().isArray()) {
            StringBuilder text = new StringBuilder("[");
            int length = java.lang.reflect.Array.getLength(value);
            for (int i = 0; i < length; i++) {
                if (i > 0) text.append(',');
                text.append(canonical(java.lang.reflect.Array.get(value, i)));
            }
            return text.append(']').toString();
        }
        if (value.getClass().isRecord()) {
            java.util.TreeMap<String, String> parts = new java.util.TreeMap<>();
            for (java.lang.reflect.Field field : value.getClass().getDeclaredFields()) {
                if (field.isSynthetic()) continue;
                try {
                    field.setAccessible(true);
                    parts.put(field.getName(), canonical(field.get(value)));
                } catch (IllegalAccessException error) {
                    throw new IllegalStateException(error);
                }
            }
            return value.getClass().getSimpleName() + parts;
        }
        return String.valueOf(value);
    }

    private static String sha256(java.io.InputStream input) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) >= 0) sha.update(buffer, 0, read);
        input.close();
        return hex(sha.digest());
    }

    private static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) builder.append(String.format("%02x", b));
        return builder.toString();
    }
}