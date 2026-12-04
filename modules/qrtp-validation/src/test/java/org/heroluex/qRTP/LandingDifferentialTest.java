package org.heroluex.qRTP;

import java.lang.reflect.Field;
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
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;

/**
 * Synthetic rc14-vs-source differential for the RTP landing slice.
 *
 * <p>No server is started and no real chunk, player or world data is read. The
 * old validator comes from the read-only rc14 fixture; the new adapter is the
 * compiled module. Both see identical dynamic-proxy samples whose access order
 * is recorded, so a changed traversal or short-circuit fails the comparison.
 */
public final class LandingDifferentialTest {
    public static void main(String[] args) throws Exception {
        Path rc14 = Path.of(args.length > 0 ? args[0] : "baseline/rc14.jar").toAbsolutePath();
        if (!Files.isRegularFile(rc14)) throw new AssertionError("missing rc14 fixture: " + rc14);
        try (Old old = new Old(rc14)) {
            Run run = new Run(old);
            run.shape();
            run.scenarios();
            System.out.println("LANDING_DIFFERENTIAL_PASS checks=" + run.count
                    + " digest=" + sha256(run.transcript.toString().getBytes(StandardCharsets.UTF_8))
                    + " rc14_sha256=" + sha256(Files.readAllBytes(rc14)));
        }
    }

    private static final class Run {
        final Old old;
        int count;
        final StringBuilder transcript = new StringBuilder();

        Run(Old old) { this.old = old; }

        void check(String label, Object expected, Object actual) {
            count++;
            if (!java.util.Objects.equals(expected, actual)) {
                throw new AssertionError(label + "\n  old=" + expected + "\n  new=" + actual);
            }
        }

        void shape() throws Exception {
            Class<?> oldType = old.validator;
            Class<?> newType = SafeLocationValidator.class;
            check("validator.modifiers", Modifier.toString(oldType.getModifiers()), Modifier.toString(newType.getModifiers()));
            check("validator.contract", contract(oldType), contract(newType));
            check("validator.constructor", ctor(oldType), ctor(newType));

            check("settings.fields", fields(old.settingsType), fields(RtpSettings.class));
            check("settings.ctor", ctor(old.settingsType), ctor(RtpSettings.class));

            Class<?> oldResult = old.load("org.heroluex.qRTP.ValidationResult");
            check("result.components", components(oldResult), components(ValidationResult.class));
            check("result.methods", contract(oldResult), contract(ValidationResult.class));
        }

        void scenarios() throws Exception {
            for (Scenario s : allScenarios()) {
                World world = s.world.build();
                Set<Biome> blacklist = new LinkedHashSet<>();
                for (String name : s.config.blacklist) blacklist.add(s.world.biome(name));

                Object oldSettings = old.settings(s.config, blacklist);
                Object oldValidator = old.validator(oldSettings);
                RtpSettings newSettings = newSettings(s.config, blacklist);
                SafeLocationValidator newValidator = new SafeLocationValidator(newSettings);

                Biome biome = s.biome == null ? null : s.world.biome(s.biome);
                Location location = s.kind == Kind.NULL_LOCATION ? null
                        : new Location(s.kind == Kind.NULL_WORLD ? null : world, s.x + 0.5, s.y + 0.5, s.z + 0.5);

                s.world.log.clear();
                Object oldResult = old.invoke(oldValidator, location, s.safe, biome, s.neighborhood);
                var safeMethod = oldResult.getClass().getDeclaredMethod("safe");
                var reasonMethod = oldResult.getClass().getDeclaredMethod("reason");
                safeMethod.setAccessible(true);
                reasonMethod.setAccessible(true);
                boolean oldSafe = (Boolean) safeMethod.invoke(oldResult);
                String oldReason = (String) reasonMethod.invoke(oldResult);
                List<String> oldLog = List.copyOf(s.world.log);

                s.world.log.clear();
                ValidationResult newResult = s.neighborhood
                        ? newValidator.validate(location, s.safe, biome)
                        : newValidator.validateBase(location, s.safe, biome);
                List<String> newLog = List.copyOf(s.world.log);

                check(s.name + ".safe", oldSafe, newResult.safe());
                check(s.name + ".reason", oldReason, newResult.reason());
                check(s.name + ".reads", oldLog, newLog);
                transcript.append(s.name).append('=').append(oldSafe).append('|').append(oldReason)
                        .append('|').append(oldLog).append('\n');
            }
        }

        RtpSettings newSettings(Config c, Set<Biome> blacklist) {
            RtpSettings s = new RtpSettings();
            s.minY = c.minY;
            s.maxY = c.maxY;
            s.avoidWater = c.avoidWater;
            s.avoidOceanBiomes = c.avoidOcean;
            s.avoidLeaves = c.avoidLeaves;
            s.avoidFencesAndWalls = c.avoidFences;
            s.dangerousBlocks = c.dangerous;
            s.biomeBlacklist = blacklist;
            s.neighborhoodCheckEnabled = c.neighborhood;
            s.neighborhoodRadius = c.radius;
            s.neighborhoodMaxDrop = c.maxDrop;
            s.neighborhoodMinOpenNeighbors = c.minOpen;
            s.neighborhoodAvoidNearLiquid = c.avoidLiquid;
            return s;
        }
    }

    private static final class Old implements AutoCloseable {
        final URLClassLoader loader;
        final Class<?> validator;
        final Class<?> settingsType;

        Old(Path jar) throws Exception {
            loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, LandingDifferentialTest.class.getClassLoader());
            validator = loader.loadClass("org.heroluex.qRTP.SafeLocationValidator");
            settingsType = loader.loadClass("org.heroluex.qRTP.RtpSettings");
        }

        Class<?> load(String name) throws Exception { return loader.loadClass(name); }

        Object settings(Config c, Set<Biome> blacklist) throws Exception {
            Object s = settingsType.getDeclaredConstructor().newInstance();
            set(s, "minY", c.minY);
            set(s, "maxY", c.maxY);
            set(s, "avoidWater", c.avoidWater);
            set(s, "avoidOceanBiomes", c.avoidOcean);
            set(s, "avoidLeaves", c.avoidLeaves);
            set(s, "avoidFencesAndWalls", c.avoidFences);
            set(s, "dangerousBlocks", c.dangerous);
            set(s, "biomeBlacklist", blacklist);
            set(s, "neighborhoodCheckEnabled", c.neighborhood);
            set(s, "neighborhoodRadius", c.radius);
            set(s, "neighborhoodMaxDrop", c.maxDrop);
            set(s, "neighborhoodMinOpenNeighbors", c.minOpen);
            set(s, "neighborhoodAvoidNearLiquid", c.avoidLiquid);
            return s;
        }

        void set(Object target, String name, Object value) throws Exception {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            f.set(target, value);
        }

        Object validator(Object settings) throws Exception {
            return validator.getDeclaredConstructor(settingsType).newInstance(settings);
        }

        Object invoke(Object instance, Location location, boolean safe, Biome biome, boolean neighborhood) throws Exception {
            var m = validator.getDeclaredMethod("validate", Location.class, boolean.class, Biome.class, boolean.class);
            m.setAccessible(true);
            return m.invoke(instance, location, safe, biome, neighborhood);
        }

        @Override public void close() throws Exception { loader.close(); }
    }

    private record Config(int minY, int maxY, boolean avoidWater, boolean avoidOcean, boolean avoidLeaves,
                          boolean avoidFences, Set<Material> dangerous, Set<String> blacklist,
                          boolean neighborhood, int radius, int maxDrop, int minOpen, boolean avoidLiquid) {}

    private enum Kind { NORMAL, NULL_LOCATION, NULL_WORLD }

    private record Scenario(String name, Config config, WorldModel world, int x, int y, int z,
                            boolean safe, String biome, boolean neighborhood, Kind kind) {
        Scenario(String name, Config config, WorldModel world, int x, int y, int z,
                 boolean safe, String biome, boolean neighborhood) {
            this(name, config, world, x, y, z, safe, biome, neighborhood, Kind.NORMAL);
        }
    }

    private static Config cfg() {
        return new Config(-64, 320, true, false, true, true, Set.of(Material.LAVA, Material.MAGMA_BLOCK),
                Set.of(), true, 1, 2, 2, true);
    }

    private static Config cfg(boolean avoidWater, boolean avoidOcean, boolean neighborhood,
                              int maxDrop, int minOpen, boolean avoidLiquid, Set<String> blacklist) {
        return new Config(-64, 320, avoidWater, avoidOcean, true, true,
                Set.of(Material.LAVA, Material.MAGMA_BLOCK), blacklist, neighborhood, 1, maxDrop, minOpen, avoidLiquid);
    }

    private static List<Scenario> allScenarios() {
        List<Scenario> out = new ArrayList<>();
        WorldModel flat = new WorldModel((x, y, z) -> y < 64 ? Spec.stone() : Spec.air(), -64, 320);
        WorldModel low = new WorldModel((x, y, z) -> y < 64 ? Spec.stone() : Spec.air(), 0, 256);

        out.add(new Scenario("null.location", cfg(), flat, 0, 64, 0, true, null, true, Kind.NULL_LOCATION));
        out.add(new Scenario("null.world", cfg(), flat, 0, 64, 0, true, null, true, Kind.NULL_WORLD));
        out.add(new Scenario("feet.at.min", cfg(), flat, 0, -64, 0, true, null, true));
        out.add(new Scenario("feet.below.min", cfg(), flat, 0, -65, 0, true, null, true));
        out.add(new Scenario("head.at.max", cfg(), flat, 0, 319, 0, true, null, true));
        out.add(new Scenario("world.min.override", cfg(), low, 0, 0, 0, true, null, true));
        out.add(new Scenario("world.max.override", cfg(), low, 0, 255, 0, true, null, true));
        out.add(new Scenario("flat.safe", cfg(), flat, 0, 64, 0, true, null, true));
        out.add(new Scenario("flat.safe.base", cfg(), flat, 0, 64, 0, true, null, false));
        out.add(new Scenario("flat.safe.not.neighborhood", cfg(false, false, false, 2, 0, false, Set.of()),
                flat, 0, 64, 0, true, null, true));

        out.add(new Scenario("ground.air", cfg(), world((x, y, z) -> y == 63 ? Spec.air() : y < 63 ? Spec.stone() : Spec.air()),
                0, 64, 0, true, null, true));
        out.add(new Scenario("ground.water", cfg(), world((x, y, z) -> y == 63 ? Spec.stone().withType(Material.WATER)
                : y < 63 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("ground.waterlogged", cfg(), world((x, y, z) -> y == 63 ? Spec.stone().waterlogged(true)
                : y < 63 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("ground.lava", cfg(), world((x, y, z) -> y == 63 ? Spec.stone().withType(Material.LAVA).liquid(true)
                : y < 63 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("ground.non.solid", cfg(), world((x, y, z) -> y == 63 ? Spec.stone().withType(Material.TALL_GRASS).passable(true)
                : y < 63 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("ground.dangerous", cfg(), world((x, y, z) -> y == 63 ? Spec.stone().withType(Material.MAGMA_BLOCK)
                : y < 63 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("ground.leaves", cfg(), world((x, y, z) -> y == 63 ? Spec.stone().withType(Material.OAK_LEAVES)
                : y < 63 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("ground.fence", cfg(), world((x, y, z) -> y == 63 ? Spec.stone().withType(Material.OAK_FENCE)
                : y < 63 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("ground.fence.gate", cfg(), world((x, y, z) -> y == 63 ? Spec.stone().withType(Material.OAK_FENCE_GATE).passable(true)
                : y < 63 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("ground.wall", cfg(), world((x, y, z) -> y == 63 ? Spec.stone().withType(Material.COBBLESTONE_WALL)
                : y < 63 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));

        out.add(new Scenario("feet.water", cfg(), world((x, y, z) -> y == 63 ? Spec.stone()
                : y == 64 ? Spec.stone().withType(Material.WATER) : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("feet.lava", cfg(), world((x, y, z) -> y == 63 ? Spec.stone()
                : y == 64 ? Spec.stone().withType(Material.LAVA).liquid(true) : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("feet.flagged.liquid", cfg(), world((x, y, z) -> y == 63 ? Spec.stone()
                : y == 64 ? Spec.stone().passable(true).liquid(true) : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("feet.dangerous", cfg(), world((x, y, z) -> y == 63 ? Spec.stone()
                : y == 64 ? Spec.stone().withType(Material.MAGMA_BLOCK).passable(true) : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("feet.blocked", cfg(), world((x, y, z) -> y == 63 ? Spec.stone()
                : y == 64 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("head.blocked", cfg(), world((x, y, z) -> y == 63 ? Spec.stone()
                : y == 65 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));

        out.add(new Scenario("biome.ocean", cfg(false, true, true, 2, 2, true, Set.of()),
                world((x, y, z) -> y == 63 ? Spec.stone().biome("minecraft:ocean") : y < 63 ? Spec.stone() : Spec.air()),
                0, 64, 0, true, null, true));
        out.add(new Scenario("biome.ocean.provided", cfg(false, true, true, 2, 2, true, Set.of()),
                world((x, y, z) -> y == 63 ? Spec.stone().biome("minecraft:ocean") : y < 63 ? Spec.stone() : Spec.air()),
                0, 64, 0, true, "minecraft:plains", true));
        out.add(new Scenario("biome.blacklist", cfg(false, false, true, 2, 2, true, Set.of("minecraft:desert")),
                world((x, y, z) -> y == 63 ? Spec.stone().biome("minecraft:desert") : y < 63 ? Spec.stone() : Spec.air()),
                0, 64, 0, true, null, true));
        out.add(new Scenario("biome.unsafe.skips", cfg(false, true, true, 2, 2, true, Set.of()),
                world((x, y, z) -> y == 63 ? Spec.stone().biome("minecraft:ocean") : y < 63 ? Spec.stone() : Spec.air()),
                0, 64, 0, false, null, true));

        out.add(new Scenario("water.adjacent", cfg(), world((x, y, z) -> y == 63 ? Spec.stone()
                : (x == 2 && y == 64 && z == 0) ? Spec.stone().withType(Material.WATER) : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("water.adjacent.ignored", cfg(false, false, true, 2, 2, true, Set.of()),
                world((x, y, z) -> y == 63 ? Spec.stone()
                        : (x == 2 && y == 64 && z == 0) ? Spec.stone().withType(Material.WATER) : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("water.adjacent.base", cfg(), world((x, y, z) -> y == 63 ? Spec.stone()
                : (x == 2 && y == 64 && z == 0) ? Spec.stone().withType(Material.WATER) : Spec.air()), 0, 64, 0, true, null, false));

        out.add(new Scenario("neighborhood.hole", cfg(), world((x, y, z) -> (x == 1 && z == 0 && y <= 63) ? Spec.air()
                : y < 64 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("neighborhood.liquid", cfg(), world((x, y, z) -> y == 63 ? Spec.stone()
                : (x == 1 && z == 0 && y == 64) ? Spec.stone().withType(Material.WATER) : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("neighborhood.liquid.ignored", cfg(false, false, true, 2, 2, false, Set.of()),
                world((x, y, z) -> y == 63 ? Spec.stone()
                        : (x == 1 && z == 0 && y == 64) ? Spec.stone().withType(Material.WATER) : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("neighborhood.min.open", cfg(false, false, true, 2, 30, true, Set.of()), flat, 0, 64, 0, true, null, true));
        out.add(new Scenario("neighborhood.max.drop.zero", cfg(false, false, true, 0, 0, true, Set.of()),
                world((x, y, z) -> (x == 1 && z == 0 && y <= 63) ? Spec.air() : y < 64 ? Spec.stone() : Spec.air()), 0, 64, 0, true, null, true));
        out.add(new Scenario("neighborhood.disabled", cfg(false, false, false, 0, 30, true, Set.of()), flat, 0, 64, 0, true, null, true));
        out.add(new Scenario("neighborhood.not.safe", cfg(false, false, true, 0, 30, true, Set.of()), flat, 0, 64, 0, false, null, true));

        return out;
    }

    private static WorldModel world(Source source) { return new WorldModel(source, -64, 320); }

    private record Spec(Material type, String biome, boolean liquid, boolean passable, boolean waterlogged) {
        static Spec stone() { return new Spec(Material.STONE, "minecraft:plains", false, false, false); }
        static Spec air() { return new Spec(Material.AIR, "minecraft:plains", false, true, false); }
        Spec withType(Material m) { return new Spec(m, biome, liquid, passable, waterlogged); }
        Spec liquid(boolean v) { return new Spec(type, biome, v, passable, waterlogged); }
        Spec passable(boolean v) { return new Spec(type, biome, liquid, v, waterlogged); }
        Spec waterlogged(boolean v) { return new Spec(type, biome, liquid, passable, v); }
        Spec biome(String v) { return new Spec(type, v, liquid, passable, waterlogged); }
    }

    private interface Source { Spec at(int x, int y, int z); }

    private static final class WorldModel {
        final Source source;
        final int min;
        final int max;
        final List<String> log = new ArrayList<>();
        final Map<String, Biome> biomes = new HashMap<>();

        WorldModel(Source source, int min, int max) { this.source = source; this.min = min; this.max = max; }

        World build() {
            return (World) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{World.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getMinHeight" -> { log.add("minHeight"); yield min; }
                        case "getMaxHeight" -> { log.add("maxHeight"); yield max; }
                        case "getBlockAt" -> {
                            int x = (Integer) args[0], y = (Integer) args[1], z = (Integer) args[2];
                            log.add("blockAt(" + x + "," + y + "," + z + ")");
                            yield block(this, x, y, z);
                        }
                        case "toString" -> "SyntheticWorld";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new UnsupportedOperationException(method.toString());
                    });
        }

        Biome biome(String name) {
            return biomes.computeIfAbsent(name, n -> (Biome) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{Biome.class}, (p, m, a) -> switch (m.getName()) {
                        case "toString" -> n;
                        case "hashCode" -> System.identityHashCode(p);
                        case "equals" -> p == a[0];
                        default -> throw new UnsupportedOperationException(m.toString());
                    }));
        }

        private Object block(WorldModel world, int x, int y, int z) {
            Spec spec = source.at(x, y, z);
            return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Block.class},
                    (p, m, a) -> switch (m.getName()) {
                        case "getType" -> { world.log.add("type(" + x + "," + y + "," + z + ")"); yield spec.type; }
                        case "getBiome" -> { world.log.add("biome(" + x + "," + y + "," + z + ")"); yield world.biome(spec.biome); }
                        case "isLiquid" -> { world.log.add("liquid(" + x + "," + y + "," + z + ")"); yield spec.liquid; }
                        case "isPassable" -> { world.log.add("passable(" + x + "," + y + "," + z + ")"); yield spec.passable; }
                        case "getBlockData" -> {
                            world.log.add("data(" + x + "," + y + "," + z + ")");
                            yield blockData(spec, x, y, z);
                        }
                        case "toString" -> "SyntheticBlock";
                        case "hashCode" -> System.identityHashCode(p);
                        case "equals" -> p == a[0];
                        default -> throw new UnsupportedOperationException(m.toString());
                    });
        }

        private Object blockData(Spec spec, int x, int y, int z) {
            if (spec.waterlogged) {
                return Proxy.newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[]{BlockData.class, Waterlogged.class}, (p, m, a) -> switch (m.getName()) {
                            case "isWaterlogged" -> { log.add("waterlogged(" + x + "," + y + "," + z + ")"); yield true; }
                            case "toString" -> "SyntheticWaterlogged";
                            default -> throw new UnsupportedOperationException(m.toString());
                        });
            }
            return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{BlockData.class},
                    (p, m, a) -> switch (m.getName()) {
                        case "toString" -> "SyntheticBlockData";
                        default -> throw new UnsupportedOperationException(m.toString());
                    });
        }
    }

    private static Set<String> contract(Class<?> type) {
        Set<String> out = new LinkedHashSet<>();
        for (var m : type.getDeclaredMethods()) {
            if (m.isSynthetic() || Modifier.isPrivate(m.getModifiers())) continue;
            out.add(Modifier.toString(m.getModifiers() & ~Modifier.PUBLIC) + " " + m.getName()
                    + "(" + Arrays.toString(m.getParameterTypes()) + ")->" + m.getReturnType().getSimpleName());
        }
        return out;
    }

    private static Set<String> fields(Class<?> type) {
        Set<String> out = new LinkedHashSet<>();
        for (Field f : type.getDeclaredFields()) {
            if (f.isSynthetic()) continue;
            out.add(f.getName() + ":" + f.getType().getSimpleName() + ":" + Modifier.toString(f.getModifiers()));
        }
        return out;
    }

    private static String ctor(Class<?> type) {
        return Arrays.toString(type.getDeclaredConstructors()[0].getParameterTypes());
    }

    private static String components(Class<?> type) {
        return Arrays.toString(Arrays.stream(type.getRecordComponents())
                .map(c -> c.getName() + ":" + c.getType().getSimpleName()).toArray());
    }

    private static String sha256(byte[] bytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}