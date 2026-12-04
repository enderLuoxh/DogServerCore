package cn.dogserver.core.config;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Old/new differential test for the rc14 configuration adapter.
 *
 * <p>The old side loads {@code baseline/rc14.jar}; the new side loads this module's compiled
 * classes. Both sides see the same official Paper API jars (paper-api 26.3 build 271,
 * Adventure 5.2.0, SnakeYAML 2.2, annotations 26.1.0) taken from the local Paper runtime.
 * Every YAML document is created inside its own side, so no Bukkit object crosses the
 * loaders. Results are compared as transcript strings, plus file bytes for the document
 * writer.</p>
 */
public final class ConfigDifferentialTest {

    private static final String[] CLASS_NAMES = {
            "cn.dogserver.core.config.ConfigUpgradeStep",
            "cn.dogserver.core.config.ConfigUpgradePipeline",
            "cn.dogserver.core.config.ConfigurationDocument"
    };

    private static final String PIPELINE = "cn.dogserver.core.config.ConfigUpgradePipeline";
    private static final String DOCUMENT = "cn.dogserver.core.config.ConfigurationDocument";
    private static final String YAML = "org.bukkit.configuration.file.YamlConfiguration";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("usage: ConfigDifferentialTest <rc14.jar> <compiled-classes>");
        }
        List<Path> api = new ArrayList<>();
        for (String entry : System.getProperty("config.api.jars", "").split(File.pathSeparator)) {
            if (!entry.isBlank()) {
                api.add(Path.of(entry).toAbsolutePath());
            }
        }
        if (api.isEmpty()) {
            throw new IllegalStateException("config.api.jars is empty");
        }
        Path rc14 = Path.of(args[0]).toAbsolutePath();
        Path compiled = Path.of(args[1]).toAbsolutePath();

        List<String> transcript = new ArrayList<>();
        try (Loader oldSide = new Loader(api, rc14); Loader newSide = new Loader(api, compiled)) {
            List<String> oldShape = shape(oldSide);
            List<String> newShape = shape(newSide);
            compare("shape", oldShape, newShape, transcript);

            Map<String, String> oldResults = scenarios(oldSide);
            Map<String, String> newResults = scenarios(newSide);
            if (!oldResults.keySet().equals(newResults.keySet())) {
                throw new AssertionError("scenario labels differ");
            }
            for (Map.Entry<String, String> entry : oldResults.entrySet()) {
                String label = entry.getKey();
                String expected = entry.getValue();
                String actual = newResults.get(label);
                if (!expected.equals(actual)) {
                    throw new AssertionError("mismatch at " + label + "\nold=" + expected + "\nnew=" + actual);
                }
                transcript.add(label + "=" + actual);
            }
        }

        String joined = String.join("\n", transcript);
        System.out.println("CONFIG_DIFFERENTIAL_PASS checks=" + transcript.size()
                + " digest=" + sha256(joined));
    }

    private static List<String> shape(Loader loader) throws Exception {
        List<String> out = new ArrayList<>();
        for (String name : CLASS_NAMES) {
            Class<?> type = loader.load(name);
            out.add(name + "|" + Modifier.toString(type.getModifiers()) + "|"
                    + (type.getSuperclass() == null ? "<none>" : type.getSuperclass().getName())
                    + "|" + Arrays.toString(type.getInterfaces()));
            Field[] fields = type.getDeclaredFields();
            Arrays.sort(fields, (left, right) -> left.getName().compareTo(right.getName()));
            for (Field field : fields) {
                if (field.isSynthetic()) {
                    continue;
                }
                out.add(name + "#field|" + field.getName() + ":" + field.getType().getName()
                        + ":" + Modifier.toString(field.getModifiers()));
            }
            Constructor<?>[] constructors = type.getDeclaredConstructors();
            Arrays.sort(constructors, (left, right) -> Arrays.toString(left.getParameterTypes())
                    .compareTo(Arrays.toString(right.getParameterTypes())));
            for (Constructor<?> constructor : constructors) {
                out.add(name + "#ctor|" + signature(constructor.getParameterTypes()) + ":"
                        + Modifier.toString(constructor.getModifiers()) + ":"
                        + Arrays.toString(constructor.getExceptionTypes()));
            }
            Method[] methods = type.getDeclaredMethods();
            Arrays.sort(methods, (left, right) -> (left.getName() + Arrays.toString(left.getParameterTypes()))
                    .compareTo(right.getName() + Arrays.toString(right.getParameterTypes())));
            for (Method method : methods) {
                if (method.isSynthetic() || method.isBridge()) {
                    continue;
                }
                out.add(name + "#method|" + method.getName() + signature(method.getParameterTypes())
                        + "->" + method.getReturnType().getName() + ":"
                        + Modifier.toString(method.getModifiers()) + ":"
                        + Arrays.toString(method.getExceptionTypes()));
            }
        }
        return out;
    }

    private static String signature(Class<?>[] parameters) {
        StringBuilder builder = new StringBuilder("(");
        for (int index = 0; index < parameters.length; index++) {
            if (index > 0) {
                builder.append(',');
            }
            builder.append(parameters[index].getName());
        }
        return builder.append(')').toString();
    }

    private static Map<String, String> scenarios(Loader loader) throws Exception {
        Map<String, String> results = new LinkedHashMap<>();

        // Constructor validation of the upgrade pipeline.
        results.put("pipeline.empty", call(() -> {
            pipeline(loader, List.of());
            return "built";
        }));
        results.put("pipeline.fromZero", call(() -> {
            buildPipeline(loader, 0, 1);
            return "built";
        }));
        results.put("pipeline.skipVersion", call(() -> {
            buildPipeline(loader, 1, 3);
            return "built";
        }));
        results.put("pipeline.duplicate", call(() -> {
            buildPipeline(loader, 1, 2, 1, 2);
            return "built";
        }));
        results.put("pipeline.badOrder", call(() -> {
            buildPipeline(loader, 2, 3, 1, 2);
            return "built";
        }));

        // Upgrade behaviour.
        results.put("upgrade.identity", call(() -> upgrade(loader, "schema-version: 1\na: 1\n", 1, List.of())));
        results.put("upgrade.twoSteps", call(() -> upgrade(loader,
                "schema-version: 1\n# header comment\na: 1\nnested:\n  b: two # inline\n", 3,
                List.of(stepProxy(loader, 1, 2, "add"), stepProxy(loader, 2, 3, "add")))));
        results.put("upgrade.missingStep", call(() -> upgrade(loader, "schema-version: 1\n", 4,
                List.of(stepProxy(loader, 1, 2, "add")))));
        results.put("upgrade.downgrade", call(() -> upgrade(loader, "schema-version: 2\n", 1,
                List.of(stepProxy(loader, 1, 2, "add")))));
        results.put("upgrade.invalidSchema", call(() -> upgrade(loader, "schema-version: 0\n", 1,
                List.of(stepProxy(loader, 1, 2, "add")))));
        results.put("upgrade.checkedFailure", call(() -> upgrade(loader, "schema-version: 1\n", 2,
                List.of(stepProxy(loader, 1, 2, "checked")))));
        results.put("upgrade.runtimeFailure", call(() -> upgrade(loader, "schema-version: 1\n", 2,
                List.of(stepProxy(loader, 1, 2, "runtime")))));

        // The caller's document must not be mutated.
        results.put("upgrade.sourceUntouched", call(() -> {
            Object source = yaml(loader, "schema-version: 1\na: 1\n");
            String before = save(loader, source);
            upgrade(loader, "schema-version: 1\na: 1\n", 2, List.of(stepProxy(loader, 1, 2, "add")));
            return before.equals(save(loader, source));
        }));

        // Document reader and writer.
        results.put("document.missing", call(() -> {
            Path directory = Files.createTempDirectory("cfgdiff-missing");
            return document(loader, directory.resolve("missing.yml"));
        }));
        results.put("document.invalidYaml", call(() -> parse(loader, "a: [\n")));
        results.put("document.sectionEmpty", call(() -> {
            Path directory = Files.createTempDirectory("cfgdiff-section");
            Path file = directory.resolve("config.yml");
            Files.writeString(file, "a: 1\nnested:\n  b: two\n");
            Object document = document(loader, file);
            return save(loader, invoke(document, "section", String.class, ""));
        }));
        results.put("document.sectionNested", call(() -> {
            Path directory = Files.createTempDirectory("cfgdiff-section2");
            Path file = directory.resolve("config.yml");
            Files.writeString(file, "a: 1\nnested:\n  b: two\n");
            Object document = document(loader, file);
            return save(loader, invoke(document, "section", String.class, "nested"));
        }));
        results.put("document.blankPath", call(() -> {
            Path directory = Files.createTempDirectory("cfgdiff-blank");
            Path file = directory.resolve("config.yml");
            Files.writeString(file, "a: 1\n");
            Object document = document(loader, file);
            return invoke(document, "replaceSection", new Class<?>[]{String.class, loader.load("org.bukkit.configuration.ConfigurationSection")}, "", yaml(loader, "x: 1\n"));
        }));
        results.put("document.equalSection", call(() -> {
            Path directory = Files.createTempDirectory("cfgdiff-equal");
            Path file = directory.resolve("config.yml");
            Files.writeString(file, "a: 1\nnested:\n  b: two\n");
            Object document = document(loader, file);
            String before = Files.readString(file);
            Object replacement = yaml(loader, "b: two\n");
            Object changed = invoke(document, "replaceSection", new Class<?>[]{String.class, loader.load("org.bukkit.configuration.ConfigurationSection")}, "nested", replacement);
            return changed + "|" + before.equals(Files.readString(file));
        }));
        results.put("document.replaceNested", call(() -> {
            Path directory = Files.createTempDirectory("cfgdiff-replace");
            Path file = directory.resolve("config.yml");
            Files.writeString(file, "a: 1\n# keep me\nnested:\n  b: two\nother: 9\n");
            Object document = document(loader, file);
            Object replacement = yaml(loader, "b: changed\nc: 3\n");
            Object changed = invoke(document, "replaceSection", new Class<?>[]{String.class, loader.load("org.bukkit.configuration.ConfigurationSection")}, "nested", replacement);
            String content = Files.readString(file);
            return changed + "|" + content.replace("\r\n", "\n");
        }));
        results.put("document.reload", call(() -> {
            Path directory = Files.createTempDirectory("cfgdiff-reload");
            Path file = directory.resolve("config.yml");
            Files.writeString(file, "a: 1\n");
            Object document = document(loader, file);
            Files.writeString(file, "a: 2\nb: 3\n");
            invoke(document, "reload");
            return save(loader, invoke(document, "section", String.class, ""));
        }));
        results.put("document.writeAtomic", call(() -> {
            Path directory = Files.createTempDirectory("cfgdiff-atomic");
            Path file = directory.resolve("deep").resolve("config.yml");
            Class<?> type = loader.load(DOCUMENT);
            type.getMethod("writeAtomic", Path.class, String.class).invoke(null, file, "x: 1\n");
            String content = Files.readString(file);
            long leftovers;
            try (var stream = Files.list(file.getParent())) {
                leftovers = stream.filter(path -> !path.equals(file)).count();
            }
            return content + "|leftovers=" + leftovers;
        }));
        results.put("document.clonePreservesHeader", call(() -> {
            Object source = yaml(loader, "a: 1\n");
            Class<?> yamlType = loader.load(YAML);
            Object options = yamlType.getMethod("options").invoke(source);
            options.getClass().getMethod("setHeader", List.class).invoke(options, List.of("# header"));
            options.getClass().getMethod("setFooter", List.class).invoke(options, List.of("# footer"));
            Class<?> type = loader.load(DOCUMENT);
            Object clone = type.getMethod("cloneYaml", loader.load("org.bukkit.configuration.ConfigurationSection")).invoke(null, source);
            return save(loader, clone);
        }));
        return results;
    }

    private static Object yaml(Loader loader, String text) throws Exception {
        Class<?> type = loader.load(YAML);
        Object configuration = type.getConstructor().newInstance();
        type.getMethod("loadFromString", String.class).invoke(configuration, text);
        return configuration;
    }

    private static String save(Loader loader, Object configuration) throws Exception {
        return (String) loader.load(YAML).getMethod("saveToString").invoke(configuration);
    }

    private static Object parse(Loader loader, String text) throws Exception {
        return loader.load(DOCUMENT).getMethod("parse", String.class).invoke(null, text);
    }

    private static Object document(Loader loader, Path path) throws Exception {
        return loader.load(DOCUMENT).getConstructor(Path.class).newInstance(path);
    }

    private static Object buildPipeline(Loader loader, int... versions) throws Exception {
        List<Object> steps = new ArrayList<>();
        for (int index = 0; index < versions.length; index += 2) {
            steps.add(stepProxy(loader, versions[index], versions[index + 1], "add"));
        }
        return pipeline(loader, steps);
    }

    private static Object pipeline(Loader loader, List<?> steps) throws Exception {
        Class<?> type = loader.load(PIPELINE);
        return type.getConstructor(Collection.class).newInstance(steps);
    }

    private static String upgrade(Loader loader, String source, int target, List<?> steps) throws Exception {
        Object pipeline = pipeline(loader, steps);
        Object configuration = yaml(loader, source);
        Class<?> yamlType = loader.load(YAML);
        Object upgraded = pipeline.getClass().getMethod("upgrade", yamlType, int.class).invoke(pipeline, configuration, target);
        return save(loader, upgraded);
    }

    private static Object stepProxy(Loader loader, int from, int to, String mode) throws Exception {
        Class<?> type = loader.load("cn.dogserver.core.config.ConfigUpgradeStep");
        InvocationHandler handler = (proxy, method, arguments) -> switch (method.getName()) {
            case "fromVersion" -> from;
            case "toVersion" -> to;
            case "migrate" -> {
                Object configuration = arguments[0];
                loader.load(YAML).getMethod("set", String.class, Object.class).invoke(configuration, "step-" + to, "v" + to);
                if ("checked".equals(mode)) {
                    throw new Exception("checked boom");
                }
                if ("runtime".equals(mode)) {
                    throw new IllegalStateException("runtime boom");
                }
                yield null;
            }
            default -> throw new UnsupportedOperationException(method.getName());
        };
        return Proxy.newProxyInstance(loader.classLoader(), new Class<?>[]{type}, handler);
    }

    private static Object invoke(Object target, String name, Class<?>[] parameterTypes, Object... arguments) throws Exception {
        return target.getClass().getMethod(name, parameterTypes).invoke(target, arguments);
    }

    private static Object invoke(Object target, String name, Class<?> parameterType, Object argument) throws Exception {
        return invoke(target, name, new Class<?>[]{parameterType}, argument);
    }

    private static Object invoke(Object target, String name) throws Exception {
        return invoke(target, name, new Class<?>[0]);
    }

    private static String call(Callable<?> action) {
        try {
            Object result = action.call();
            return "ok:" + result;
        } catch (InvocationTargetException wrapped) {
            Throwable cause = wrapped.getCause();
            return "exc:" + cause.getClass().getName() + ":" + cause.getMessage();
        } catch (Throwable failure) {
            return "exc:" + failure.getClass().getName() + ":" + failure.getMessage();
        }
    }

    private static void compare(String label, List<String> oldLines, List<String> newLines, List<String> transcript) {
        if (oldLines.size() != newLines.size()) {
            throw new AssertionError(label + " size differs: old=" + oldLines.size() + " new=" + newLines.size());
        }
        for (int index = 0; index < oldLines.size(); index++) {
            if (!oldLines.get(index).equals(newLines.get(index))) {
                throw new AssertionError(label + " line " + index + "\nold=" + oldLines.get(index) + "\nnew=" + newLines.get(index));
            }
            transcript.add(label + "[" + index + "]=" + oldLines.get(index));
        }
    }

    private static String sha256(String text) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private record Loader(URLClassLoader classLoader) implements AutoCloseable {

        Loader(List<Path> apiJars, Path payload) {
            this(build(apiJars, payload));
        }

        private static URLClassLoader build(List<Path> apiJars, Path payload) {
            try {
                List<URL> urls = new ArrayList<>();
                for (Path jar : apiJars) {
                    urls.add(jar.toUri().toURL());
                }
                urls.add(payload.toUri().toURL());
                return new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        }

        Class<?> load(String name) throws ClassNotFoundException {
            return Class.forName(name, true, classLoader);
        }

        @Override
        public void close() throws Exception {
            classLoader.close();
        }
    }
}