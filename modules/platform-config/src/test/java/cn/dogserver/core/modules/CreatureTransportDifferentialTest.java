package cn.dogserver.core.modules;

import java.lang.reflect.Constructor;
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
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Old/new differential for the rc14 transport policy helpers.
 *
 * <p>{@code CreatureTransportDataPolicy} and {@code CreatureTransportOwnership} only read Bukkit
 * interfaces (Entity/Tameable/PersistentDataContainer) and one enum. The test supplies dynamic
 * proxies instead of a server, so every branch can be compared without touching a live world.</p>
 */
public final class CreatureTransportDifferentialTest {
    private static final String POLICY = "cn.dogserver.core.modules.CreatureTransportDataPolicy";
    private static final String OWNERSHIP = "cn.dogserver.core.modules.CreatureTransportOwnership";

    private static final List<String> transcript = new ArrayList<>();
    private static int checks;

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("usage: <rc14.jar> <classesDir>");
        }
        Path rc14 = Path.of(args[0]).toAbsolutePath();
        Path compiled = Path.of(args[1]).toAbsolutePath();
        String paperJars = System.getProperty("config.api.jars", "");
        if (paperJars.isBlank()) {
            throw new IllegalStateException("missing config.api.jars");
        }
        List<URL> api = new ArrayList<>();
        for (String jar : paperJars.split(java.io.File.pathSeparator)) {
            api.add(Path.of(jar).toUri().toURL());
        }

        try (Loader oldSide = new Loader(api, rc14); Loader newSide = new Loader(api, compiled)) {
            compareShape(oldSide, newSide, POLICY);
            compareShape(oldSide, newSide, OWNERSHIP);
            compareNamespaces(oldSide, newSide);
            compareManaged(oldSide, newSide);
            compareOwnership(oldSide, newSide);
        }

        String digest = sha256(String.join("\n", transcript));
        System.out.println("CREATURE_TRANSPORT_DIFFERENTIAL_PASS checks=" + checks + " digest=" + digest);
    }

    private static void compareShape(Loader oldSide, Loader newSide, String name) throws Exception {
        Class<?> oldType = oldSide.type(name);
        Class<?> newType = newSide.type(name);
        check(name + "|modifiers", Modifier.toString(oldType.getModifiers()), Modifier.toString(newType.getModifiers()));
        check(name + "|superclass", String.valueOf(oldType.getSuperclass()), String.valueOf(newType.getSuperclass()));

        Constructor<?>[] oldConstructors = oldType.getDeclaredConstructors();
        Constructor<?>[] newConstructors = newType.getDeclaredConstructors();
        check(name + "|ctor.count", oldConstructors.length, newConstructors.length);
        for (int index = 0; index < Math.min(oldConstructors.length, newConstructors.length); index++) {
            check(name + "|ctor[" + index + "]",
                    Modifier.toString(oldConstructors[index].getModifiers()) + Arrays.toString(oldConstructors[index].getParameterTypes()),
                    Modifier.toString(newConstructors[index].getModifiers()) + Arrays.toString(newConstructors[index].getParameterTypes()));
        }

        List<String> oldMethods = methodSignatures(oldType);
        List<String> newMethods = methodSignatures(newType);
        check(name + "|methods", oldMethods, newMethods);
    }

    private static List<String> methodSignatures(Class<?> type) {
        List<String> out = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) {
                continue;
            }
            out.add(method.getName() + Arrays.toString(method.getParameterTypes()) + "->"
                    + method.getReturnType().getName() + ":" + Modifier.toString(method.getModifiers()));
        }
        out.sort(String::compareTo);
        return out;
    }

    private static void compareNamespaces(Loader oldSide, Loader newSide) throws Exception {
        Method oldMethod = method(oldSide, POLICY, "isManagedNamespace", oldSide.type("java.lang.String"));
        Method newMethod = method(newSide, POLICY, "isManagedNamespace", newSide.type("java.lang.String"));
        for (String namespace : List.of("citizens", "mythicmobs", "modelengine", "dogwarzone", "dogarena",
                "Citizens", "citizens ", "", "minecraft", "dogwarzone2")) {
            check("namespace[" + namespace + "]", invoke(oldMethod, namespace), invoke(newMethod, namespace));
        }
    }

    private static void compareManaged(Loader oldSide, Loader newSide) throws Exception {
        Method oldMethod = method(oldSide, POLICY, "isManaged", oldSide.type("org.bukkit.entity.Entity"));
        Method newMethod = method(newSide, POLICY, "isManaged", newSide.type("org.bukkit.entity.Entity"));

        checkManaged(oldSide, newSide, oldMethod, newMethod, "plain", Set.of(), Set.of(), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "metadata.NPC", Set.of("NPC"), Set.of(), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "metadata.CitizensNPC", Set.of("CitizensNPC"), Set.of(), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "metadata.MythicMob", Set.of("MythicMob"), Set.of(), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "metadata.other", Set.of("Other"), Set.of(), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "pdc.citizens", Set.of(), Set.of("citizens"), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "pdc.mythicmobs", Set.of(), Set.of("mythicmobs"), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "pdc.modelengine", Set.of(), Set.of("modelengine"), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "pdc.dogwarzone", Set.of(), Set.of("dogwarzone"), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "pdc.dogarena", Set.of(), Set.of("dogarena"), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "pdc.minecraft", Set.of(), Set.of("minecraft"), "COW");
        checkManaged(oldSide, newSide, oldMethod, newMethod, "pdc.mixed", Set.of(), Set.of("minecraft", "citizens"), "COW");
    }

    private static void checkManaged(Loader oldSide, Loader newSide, Method oldMethod, Method newMethod,
            String label, Set<String> metadata, Set<String> namespaces, String type) throws Exception {
        Object oldEntity = entity(oldSide, false, null, false, type, metadata, namespaces);
        Object newEntity = entity(newSide, false, null, false, type, metadata, namespaces);
        check("managed[" + label + "]", invoke(oldMethod, oldEntity), invoke(newMethod, newEntity));
    }

    private static void compareOwnership(Loader oldSide, Loader newSide) throws Exception {
        Method oldMethod = method(oldSide, OWNERSHIP, "allows",
                oldSide.type("java.util.UUID"), oldSide.type("org.bukkit.entity.Entity"));
        Method newMethod = method(newSide, OWNERSHIP, "allows",
                newSide.type("java.util.UUID"), newSide.type("org.bukkit.entity.Entity"));

        UUID player = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
        UUID other = UUID.fromString("00000000-0000-0000-0000-0000000000bb");

        checkOwnership(oldSide, newSide, oldMethod, newMethod, "untameable", player, false, null, false, "COW");
        checkOwnership(oldSide, newSide, oldMethod, newMethod, "owner.matches", player, true, player, true, "COW");
        checkOwnership(oldSide, newSide, oldMethod, newMethod, "owner.other", player, true, other, true, "COW");
        checkOwnership(oldSide, newSide, oldMethod, newMethod, "owner.null.camel", player, true, null, false, "CAMEL");
        checkOwnership(oldSide, newSide, oldMethod, newMethod, "owner.null.camel.tamed", player, true, null, true, "CAMEL");
        checkOwnership(oldSide, newSide, oldMethod, newMethod, "owner.null.cow.tamed", player, true, null, true, "COW");
        checkOwnership(oldSide, newSide, oldMethod, newMethod, "owner.null.cow.untamed", player, true, null, false, "COW");
        checkOwnership(oldSide, newSide, oldMethod, newMethod, "owner.null.cow.nullPlayer", null, true, null, false, "COW");
    }

    private static void checkOwnership(Loader oldSide, Loader newSide, Method oldMethod, Method newMethod, String label,
            UUID player, boolean tameable, UUID owner, boolean tamed, String type) throws Exception {
        Object oldEntity = entity(oldSide, tameable, owner, tamed, type, Set.of(), Set.of());
        Object newEntity = entity(newSide, tameable, owner, tamed, type, Set.of(), Set.of());
        check("ownership[" + label + "]", invoke(oldMethod, player, oldEntity), invoke(newMethod, player, newEntity));
    }

    private static Method method(Loader side, String type, String name, Class<?>... parameters) throws Exception {
        Method method = side.type(type).getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static String invoke(Method method, Object... arguments) throws Exception {
        try {
            return String.valueOf(method.invoke(null, arguments));
        } catch (InvocationTargetException exception) {
            throw new IllegalStateException(exception.getCause());
        }
    }

    private static Object entity(Loader side, boolean tameable, UUID owner, boolean tamed, String type,
            Set<String> metadata, Set<String> namespaces) throws Exception {
        Class<?> entityType = side.type("org.bukkit.entity.Entity");
        Class<?> tameableType = side.type("org.bukkit.entity.Tameable");
        Class<?> containerType = side.type("org.bukkit.persistence.PersistentDataContainer");
        Class<?> keyType = side.type("org.bukkit.NamespacedKey");
        Class<?> enumType = side.type("org.bukkit.entity.EntityType");
        Constructor<?> keyConstructor = keyType.getConstructor(String.class, String.class);
        Object entityTypeValue = Enum.valueOf(enumType.asSubclass(Enum.class), type);

        Object container = Proxy.newProxyInstance(side.classLoader(), new Class<?>[]{containerType},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getKeys" -> {
                        Set<Object> keys = new LinkedHashSet<>();
                        for (String namespace : namespaces) {
                            keys.add(keyConstructor.newInstance(namespace, "key"));
                        }
                        yield keys;
                    }
                    case "isEmpty" -> namespaces.isEmpty();
                    case "toString" -> "ContainerMock";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == arguments[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        Set<Class<?>> interfaces = tameable
                ? Set.of(entityType, tameableType)
                : Set.of(entityType);
        InvocationHandler handler = (proxy, method, arguments) -> switch (method.getName()) {
            case "hasMetadata" -> metadata.contains((String) arguments[0]);
            case "getPersistentDataContainer" -> container;
            case "getType" -> entityTypeValue;
            case "getUniqueId" -> new UUID(0L, 1L);
            case "getOwnerUniqueId" -> owner;
            case "isTamed" -> tamed;
            case "toString" -> "EntityMock";
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == arguments[0];
            default -> throw new UnsupportedOperationException(method.getName());
        };
        return Proxy.newProxyInstance(side.classLoader(), interfaces.toArray(Class<?>[]::new), handler);
    }

    private static void check(String label, Object expected, Object actual) {
        checks++;
        if (!String.valueOf(expected).equals(String.valueOf(actual))) {
            throw new AssertionError(label + " expected=" + expected + " actual=" + actual);
        }
        transcript.add(label + "=" + expected);
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static final class Loader implements AutoCloseable {
        private final URLClassLoader loader;

        private Loader(List<URL> api, Path payload) {
            try {
                List<URL> urls = new ArrayList<>(api);
                urls.add(payload.toUri().toURL());
                this.loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        }

        private Class<?> type(String name) throws ClassNotFoundException {
            return Class.forName(name, true, loader);
        }

        private ClassLoader classLoader() {
            return loader;
        }

        @Override
        public void close() throws Exception {
            loader.close();
        }
    }

    private CreatureTransportDifferentialTest() {
    }
}