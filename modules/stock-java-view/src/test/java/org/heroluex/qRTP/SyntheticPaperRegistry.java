package org.heroluex.qRTP;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.block.BlockType;

/**
 * Test-only Paper registry shim.
 *
 * <p>Paper 26.3 resolves {@code Material.isAir()/isSolid()} through
 * {@code RegistryAccess}, which a normal server bootstraps. This test process has
 * no server, so this provider answers the tiny block-type subset used by the
 * landing fixtures. It is registered only in the test runtime; it does not enter
 * the production jar and it is applied identically to the old and new side.
 */
public final class SyntheticPaperRegistry implements RegistryAccess {
    private static final Set<String> AIR = Set.of("air", "cave_air", "void_air");
    private static final Set<String> NON_SOLID = Set.of(
            "air", "cave_air", "void_air", "water", "lava", "tall_grass", "short_grass", "fern", "large_fern");

    @Override
    @SuppressWarnings("removal")
    public <T extends Keyed> Registry<T> getRegistry(Class<T> type) {
        return registry(type);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends Keyed> Registry<T> getRegistry(RegistryKey<T> key) {
        if (key == RegistryKey.BLOCK) return (Registry<T>) registry(BlockType.class);
        if (key == RegistryKey.BIOME) return (Registry<T>) registry(org.bukkit.block.Biome.class);
        return (Registry<T>) registry(Keyed.class);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Keyed> Registry<T> registry(Class<T> type) {
        return (Registry<T>) Proxy.newProxyInstance(SyntheticPaperRegistry.class.getClassLoader(),
                new Class<?>[]{Registry.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "get", "getOrThrow" -> value(type, args[0]);
                    case "getKey" -> keyOf(args[0]);
                    case "hasTag" -> false;
                    case "getTag" -> null;
                    case "getTagValues", "getTags" -> List.of();
                    case "size" -> 0;
                    case "stream", "keyStream" -> Stream.empty();
                    case "iterator" -> Collections.emptyIterator();
                    case "toString" -> "SyntheticRegistry[" + type.getSimpleName() + "]";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Object value(Class<?> type, Object keyObject) {
        String path = path(keyObject);
        if (type == BlockType.class || type == Keyed.class) {
            return Proxy.newProxyInstance(SyntheticPaperRegistry.class.getClassLoader(),
                    new Class<?>[]{BlockType.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "isAir" -> AIR.contains(path);
                        case "isSolid", "hasCollision" -> !NON_SOLID.contains(path);
                        case "getKey" -> NamespacedKey.minecraft(path);
                        case "translationKey", "getTranslationKey" -> "block.minecraft." + path;
                        case "toString" -> path;
                        case "hashCode" -> path.hashCode();
                        case "equals" -> proxy == args[0];
                        default -> defaultValue(method.getReturnType());
                    });
        }
        return Proxy.newProxyInstance(SyntheticPaperRegistry.class.getClassLoader(),
                new Class<?>[]{type}, (proxy, method, args) -> switch (method.getName()) {
                    case "toString" -> path;
                    case "hashCode" -> path.hashCode();
                    case "equals" -> proxy == args[0];
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static String path(Object key) {
        if (key instanceof NamespacedKey namespaced) return namespaced.getKey();
        return String.valueOf(key).toLowerCase(Locale.ROOT);
    }

    private static NamespacedKey keyOf(Object value) {
        if (value instanceof Keyed keyed) return keyed.getKey();
        return NamespacedKey.minecraft(String.valueOf(value).toLowerCase(Locale.ROOT));
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return (char) 0;
        return null;
    }
}