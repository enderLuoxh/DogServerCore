package cn.dogserver.core.compat;

import java.io.File;
import java.lang.reflect.Constructor;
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
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Differential verification of {@link HomeRules} against the original rc14 bytecode. Both sides are
 * loaded by isolated class loaders over the same official Paper API jars; the test only exercises the
 * pure rule surface (no server, no player, no network or persistence).
 */
public final class HomeRulesDifferentialTest {
    private static final List<String> LINES = new ArrayList<>();
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path rc14 = Path.of(args[0]);
        Path compiled = Path.of(args[1]);
        List<URL> platform = new ArrayList<>();
        for (String entry : System.getProperty("config.api.jars").split(File.pathSeparator)) {
            if (!entry.isBlank()) {
                platform.add(Path.of(entry).toUri().toURL());
            }
        }
        List<URL> oldUrls = new ArrayList<>(platform);
        oldUrls.add(rc14.toUri().toURL());
        List<URL> newUrls = new ArrayList<>(platform);
        newUrls.add(compiled.toUri().toURL());

        try (Loader oldSide = new Loader(oldUrls); Loader newSide = new Loader(newUrls)) {
            compareShape(oldSide.type("cn.dogserver.core.compat.HomeRules"), newSide.type("cn.dogserver.core.compat.HomeRules"));
            compareBuildingChecks(oldSide, newSide);
            compareBuildViolation(oldSide, newSide);
            compareValidLocation(oldSide, newSide);
        }
        String digest = sha256(String.join("\n", LINES));
        System.out.println("HOME_RULES_DIFFERENTIAL_PASS checks=" + checks + " digest=" + digest);
    }

    private static void compareShape(Class<?> oldType, Class<?> newType) {
        shape("modifiers", oldType.getModifiers(), newType.getModifiers());
        shape("superclass", oldType.getSuperclass() == null ? "<none>" : oldType.getSuperclass().getName(),
                newType.getSuperclass() == null ? "<none>" : newType.getSuperclass().getName());
        shape("interfaces", Arrays.toString(Arrays.stream(oldType.getInterfaces()).map(Class::getName).sorted().toArray()),
                Arrays.toString(Arrays.stream(newType.getInterfaces()).map(Class::getName).sorted().toArray()));
        for (String field : List.of("BUILD_CHECKS")) {
            try {
                var oldField = oldType.getDeclaredField(field);
                var newField = newType.getDeclaredField(field);
                shape("field:" + field, Modifier.toString(oldField.getModifiers()) + ":" + oldField.getType().getName(),
                        Modifier.toString(newField.getModifiers()) + ":" + newField.getType().getName());
                oldField.setAccessible(true);
                newField.setAccessible(true);
                shape("field-value:" + field, sorted((Set<?>) oldField.get(null)), sorted((Set<?>) newField.get(null)));
            } catch (ReflectiveOperationException e) {
                shape("field:" + field, "missing", e.getClass().getName());
            }
        }
        for (var constructor : oldType.getDeclaredConstructors()) {
            shape("ctor", Modifier.toString(constructor.getModifiers()) + Arrays.toString(constructor.getParameterTypes()),
                    findConstructor(newType, constructor.getParameterTypes()) == null
                            ? "<missing>" : Modifier.toString(findConstructor(newType, constructor.getParameterTypes()).getModifiers())
                            + Arrays.toString(constructor.getParameterTypes()));
        }
        List<Method> oldMethods = new ArrayList<>(Arrays.asList(oldType.getDeclaredMethods()));
        oldMethods.sort(java.util.Comparator.comparing(m -> m.getName() + Arrays.toString(m.getParameterTypes())));
        for (Method method : oldMethods) {
            if (method.isSynthetic() || method.isBridge()) {
                continue;
            }
            StringBuilder oldSig = new StringBuilder(method.getName()).append('(')
                    .append(String.join(",", Arrays.stream(method.getParameterTypes()).map(Class::getName).toArray(String[]::new)))
                    .append("):").append(method.getReturnType().getName()).append(':').append(Modifier.toString(method.getModifiers()));
            try {
                Method other = findMethod(newType, method.getName(), method.getParameterTypes());
                if (other == null) {
                    throw new NoSuchMethodException(method.getName());
                }
                shape("method:" + method.getName(), oldSig.toString(),
                        other.getName() + "(" + String.join(",", Arrays.stream(other.getParameterTypes()).map(Class::getName).toArray(String[]::new)) + "):"
                                + other.getReturnType().getName() + ':' + Modifier.toString(other.getModifiers()));
            } catch (NoSuchMethodException e) {
                shape("method:" + method.getName(), oldSig.toString(), "<missing>");
            }
        }
    }

    private static Constructor<?> findConstructor(Class<?> type, Class<?>[] parameters) {
        try {
            return type.getDeclaredConstructor(parameters);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static Method findMethod(Class<?> type, String name, Class<?>[] parameters) {
        for (Method method : type.getDeclaredMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != parameters.length) {
                continue;
            }
            boolean match = true;
            for (int i = 0; i < parameters.length; i++) {
                if (!method.getParameterTypes()[i].getName().equals(parameters[i].getName())) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return method;
            }
        }
        return null;
    }

    private static void compareBuildingChecks(Loader oldSide, Loader newSide) throws ReflectiveOperationException {
        Method oldCall = oldSide.method("buildingChecks", Set.class, boolean.class);
        Method newCall = newSide.method("buildingChecks", Set.class, boolean.class);
        List<Set<String>> inputs = new ArrayList<>();
        inputs.add(Set.of());
        inputs.add(Set.of("move"));
        inputs.add(Set.of("scaffold"));
        inputs.add(Set.of("SCAFFOLD"));
        inputs.add(Set.of("move", "block"));
        inputs.add(Set.of("move", "block", "badpackets", "delay"));
        for (boolean scaffold : new boolean[]{false, true}) {
            for (Set<String> input : inputs) {
                for (boolean copy : new boolean[]{true, false}) {
                    Set<String> left = copy ? new java.util.HashSet<>(input) : input;
                    Set<String> right = copy ? new java.util.HashSet<>(input) : input;
                    String oldValue = invoke(oldCall, null, left, scaffold);
                    String newValue = invoke(newCall, null, right, scaffold);
                    shape("buildingChecks:" + scaffold + ":" + sorted(input) + ":" + copy, oldValue, newValue);
                }
            }
        }
        shape("buildingChecks:null-false", invoke(oldCall, null, null, false), invoke(newCall, null, null, false));
        shape("buildingChecks:null-true", invoke(oldCall, null, null, true), invoke(newCall, null, null, true));
        java.util.HashSet<String> withNull = new java.util.HashSet<>();
        withNull.add("move");
        withNull.add(null);
        shape("buildingChecks:null-element", invoke(oldCall, null, withNull, true), invoke(newCall, null, new java.util.HashSet<>(withNull), true));
    }

    private static void compareBuildViolation(Loader oldSide, Loader newSide) throws ReflectiveOperationException {
        Method oldCall = oldSide.method("buildViolation", String.class, String.class);
        Method newCall = newSide.method("buildViolation", String.class, String.class);
        String[] checks = {null, "MOVE", "move", "Move", " MOVE", "MOVE ", "BADPACKETS", "block", "SCAFFOLD", "scaffold",
                "DELAY", "delay", "Delay", "DELAY ", "OTHER", "", "İMOVE", "ımove"};
        String[] details = {null, "delay.inv", "delay.inv ", "DELAY.INV", "", "move"};
        for (String check : checks) {
            for (String detail : details) {
                shape("buildViolation:" + check + ":" + detail,
                        invoke(oldCall, null, check, detail), invoke(newCall, null, check, detail));
            }
        }
    }

    private static void compareValidLocation(Loader oldSide, Loader newSide) throws ReflectiveOperationException {
        Method oldCall = oldSide.method("validLocation", oldSide.type("org.bukkit.Location"));
        Method newCall = newSide.method("validLocation", newSide.type("org.bukkit.Location"));
        double[][] coordinates = {
                {0, 64, 0},
                {-100.5, 300, 1e7},
                {Double.NaN, 64, 0},
                {0, Double.NaN, 0},
                {0, 64, Double.NaN},
                {Double.POSITIVE_INFINITY, 64, 0},
                {0, Double.NEGATIVE_INFINITY, 0},
                {0, 64, Double.POSITIVE_INFINITY},
                {Double.MAX_VALUE, -Double.MAX_VALUE, 0},
                {-0.0, 0.0, -0.0}
        };
        float[][] directions = {
                {0f, 0f},
                {90f, -30f},
                {Float.NaN, 0f},
                {0f, Float.NaN},
                {Float.POSITIVE_INFINITY, 0f},
                {0f, Float.NEGATIVE_INFINITY},
                {Float.MAX_VALUE, -Float.MAX_VALUE}
        };
        shape("validLocation:null", invoke(oldCall, null, new Object[]{null}), invoke(newCall, null, new Object[]{null}));
        for (double[] coordinate : coordinates) {
            for (float[] direction : directions) {
                Object oldLocation = newLocation(oldSide, coordinate, direction);
                Object newLocation = newLocation(newSide, coordinate, direction);
                shape("validLocation:" + Arrays.toString(coordinate) + ":" + Arrays.toString(direction),
                        invoke(oldCall, null, oldLocation), invoke(newCall, null, newLocation));
            }
        }
    }

    private static Object newLocation(Loader side, double[] coordinate, float[] direction) throws ReflectiveOperationException {
        Class<?> world = side.type("org.bukkit.World");
        Class<?> location = side.type("org.bukkit.Location");
        Constructor<?> constructor = location.getDeclaredConstructor(world, double.class, double.class, double.class, float.class, float.class);
        constructor.setAccessible(true);
        return constructor.newInstance(null, coordinate[0], coordinate[1], coordinate[2], direction[0], direction[1]);
    }

    private static String invoke(Method method, Object receiver, Object... arguments) {
        try {
            method.setAccessible(true);
            Object result = method.invoke(receiver, arguments);
            if (result instanceof Set<?> set) {
                return sorted(set);
            }
            return String.valueOf(result);
        } catch (InvocationTargetException e) {
            return exception(e.getCause());
        } catch (ReflectiveOperationException e) {
            return exception(e);
        }
    }

    private static String exception(Throwable throwable) {
        if (throwable instanceof NullPointerException) {
            return "NullPointerException";
        }
        return throwable.getClass().getName() + "(" + throwable.getMessage() + ")";
    }

    private static String sorted(Set<?> set) {
        if (set == null) {
            return "<null>";
        }
        return new TreeSet<>(set.stream().map(String::valueOf).toList()).toString();
    }

    private static void shape(String label, Object oldValue, Object newValue) {
        checks++;
        String oldText = String.valueOf(oldValue);
        String newText = String.valueOf(newValue);
        if (!oldText.equals(newText)) {
            throw new AssertionError("MISMATCH " + label + "\n old=" + oldText + "\n new=" + newText);
        }
        LINES.add(label + "=" + oldText);
    }

    private static String sha256(String text) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder builder = new StringBuilder();
        for (byte value : digest) {
            builder.append(String.format("%02x", value));
        }
        return builder.toString();
    }

    private static final class Loader implements AutoCloseable {
        private final URLClassLoader delegate;

        Loader(List<URL> urls) {
            delegate = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
        }

        Class<?> type(String name) throws ClassNotFoundException {
            return Class.forName(name, true, delegate);
        }

        Method method(String name, Class<?>... parameters) throws ReflectiveOperationException {
            return type("cn.dogserver.core.compat.HomeRules").getDeclaredMethod(name, parameters);
        }

        @Override
        public void close() throws Exception {
            delegate.close();
        }
    }
}