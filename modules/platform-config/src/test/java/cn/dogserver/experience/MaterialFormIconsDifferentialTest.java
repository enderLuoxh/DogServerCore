package cn.dogserver.experience;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * Old/new differential for {@code cn.dogserver.experience.MaterialFormIcons}.
 *
 * <p>The original class loads {@code /dogserver-material-icons.properties} from its own JAR. The
 * migrated class must ship the same resource bytes, and every {@code org.bukkit.Material} constant
 * must resolve to the same icon on both sides. Only the official Paper API present in the local
 * runtime is on the classpath; no server is started.</p>
 */
public final class MaterialFormIconsDifferentialTest {
    private static final String ICON_CLASS = "cn.dogserver.experience.MaterialFormIcons";
    private static final String RESOURCE = "/dogserver-material-icons.properties";
    private static final String EXPECTED_RESOURCE_SHA256 =
            "477c653f5cdf72bf0acd9c3079c6ee1a833eecf9605ee797e97490829e21c190";

    private static final List<String> transcript = new ArrayList<>();
    private static int checks;

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("usage: <rc14.jar> <classesDir> <resourcesDir>");
        }
        Path oldJar = Path.of(args[0]);
        Path newClasses = Path.of(args[1]);
        Path newResources = Path.of(args[2]);
        for (Path path : List.of(oldJar, newClasses, newResources)) {
            if (!Files.exists(path)) {
                throw new IllegalStateException("missing input: " + path);
            }
        }

        String paperJars = System.getProperty("config.api.jars", "");
        if (paperJars.isBlank()) {
            throw new IllegalStateException("missing config.api.jars");
        }
        List<URL> paperUrls = new ArrayList<>();
        for (String jar : paperJars.split(java.io.File.pathSeparator)) {
            paperUrls.add(Path.of(jar).toUri().toURL());
        }

        try (Loader oldSide = new Loader(paperUrls, oldJar.toUri().toURL());
                Loader newSide = new Loader(paperUrls, newClasses.toUri().toURL(), newResources.toUri().toURL())) {
            compareShape(oldSide, newSide);
            compareResource(oldSide, newSide);
            compareIcons(oldSide, newSide);
        }

        String digest = sha256(String.join("\n", transcript));
        System.out.println("MATERIAL_ICONS_DIFFERENTIAL_PASS checks=" + checks + " digest=" + digest);
    }

    private static void compareShape(Loader oldSide, Loader newSide) throws Exception {
        Class<?> oldType = oldSide.type(ICON_CLASS);
        Class<?> newType = newSide.type(ICON_CLASS);
        check("class.modifiers", Modifier.toString(oldType.getModifiers()), Modifier.toString(newType.getModifiers()));
        check("class.superclass", String.valueOf(oldType.getSuperclass()), String.valueOf(newType.getSuperclass()));
        check("class.interfaces", Arrays.toString(oldType.getInterfaces()), Arrays.toString(newType.getInterfaces()));

        check("field.icons", field(oldType, "ICONS"), field(newType, "ICONS"));

        Constructor<?>[] oldConstructors = oldType.getDeclaredConstructors();
        Constructor<?>[] newConstructors = newType.getDeclaredConstructors();
        check("constructor.count", oldConstructors.length, newConstructors.length);
        for (int i = 0; i < Math.min(oldConstructors.length, newConstructors.length); i++) {
            check("constructor[" + i + "].signature",
                    Modifier.toString(oldConstructors[i].getModifiers()) + Arrays.toString(oldConstructors[i].getParameterTypes()),
                    Modifier.toString(newConstructors[i].getModifiers()) + Arrays.toString(newConstructors[i].getParameterTypes()));
        }

        Method oldIcon = oldType.getMethod("icon", oldSide.type("org.bukkit.Material"));
        Method newIcon = newType.getMethod("icon", newSide.type("org.bukkit.Material"));
        check("method.icon", signature(oldIcon), signature(newIcon));
        check("method.count", oldType.getDeclaredMethods().length, newType.getDeclaredMethods().length);
    }

    private static void compareResource(Loader oldSide, Loader newSide) throws Exception {
        String oldHash = readResource(oldSide);
        String newHash = readResource(newSide);
        check("resource.old.sha256", EXPECTED_RESOURCE_SHA256, oldHash);
        check("resource.new.sha256", EXPECTED_RESOURCE_SHA256, newHash);
        check("resource.sha256.equal", oldHash, newHash);
    }

    private static void compareIcons(Loader oldSide, Loader newSide) throws Exception {
        Class<?> oldMaterial = oldSide.type("org.bukkit.Material");
        Class<?> newMaterial = newSide.type("org.bukkit.Material");
        Object[] oldValues = (Object[]) oldMaterial.getMethod("values").invoke(null);
        Object[] newValues = (Object[]) newMaterial.getMethod("values").invoke(null);
        check("material.count", oldValues.length, newValues.length);

        Method oldIcon = oldSide.type(ICON_CLASS).getMethod("icon", oldMaterial);
        Method newIcon = newSide.type(ICON_CLASS).getMethod("icon", newMaterial);
        int values = Math.min(oldValues.length, newValues.length);
        for (int i = 0; i < values; i++) {
            String oldName = ((Enum<?>) oldValues[i]).name();
            String newName = ((Enum<?>) newValues[i]).name();
            String oldResult = invoke(oldIcon, oldValues[i]);
            String newResult = invoke(newIcon, newValues[i]);
            check("icon[" + oldName + "]", oldName.equals(newName), true);
            check("icon[" + oldName + "].value", oldResult, newResult);
            if (transcript.size() < 40) {
                transcript.add(oldName + "=" + oldResult);
            }
        }

        check("icon.null.old", invokeFailure(oldIcon, null), "java.lang.NullPointerException");
        check("icon.null.new", invokeFailure(newIcon, null), "java.lang.NullPointerException");
    }

    private static String readResource(Loader loader) throws Exception {
        try (InputStream stream = loader.type(ICON_CLASS).getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("resource missing: " + RESOURCE);
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes()));
        }
    }

    private static String field(Class<?> type, String name) throws Exception {
        var field = type.getDeclaredField(name);
        return Modifier.toString(field.getModifiers()) + " " + field.getType().getName();
    }

    private static String signature(Method method) {
        return Modifier.toString(method.getModifiers()) + " " + method.getReturnType().getName() + "("
                + Arrays.toString(method.getParameterTypes()) + ")";
    }

    private static String invoke(Method method, Object argument) throws Exception {
        try {
            return (String) method.invoke(null, argument);
        } catch (InvocationTargetException exception) {
            throw new IllegalStateException(exception.getCause());
        }
    }

    private static String invokeFailure(Method method, Object argument) throws Exception {
        try {
            Object result = method.invoke(null, argument);
            return "returned:" + result;
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            return cause == null ? "null" : cause.getClass().getName();
        }
    }

    private static void check(String label, Object expected, Object actual) {
        checks++;
        if (!String.valueOf(expected).equals(String.valueOf(actual))) {
            throw new AssertionError(label + " expected=" + expected + " actual=" + actual);
        }
        transcript.add(label + "=" + expected);
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static final class Loader implements AutoCloseable {
        private final URLClassLoader loader;

        private Loader(List<URL> prefix, URL... suffix) {
            URL[] urls = new URL[prefix.size() + suffix.length];
            for (int i = 0; i < prefix.size(); i++) {
                urls[i] = prefix.get(i);
            }
            System.arraycopy(suffix, 0, urls, prefix.size(), suffix.length);
            this.loader = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader());
        }

        private Class<?> type(String name) {
            try {
                return Class.forName(name, true, loader);
            } catch (ClassNotFoundException exception) {
                throw new IllegalStateException("missing class: " + name, exception);
            }
        }

        @Override
        public void close() throws Exception {
            loader.close();
        }
    }

    private MaterialFormIconsDifferentialTest() {
    }
}