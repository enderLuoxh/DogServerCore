package org.heroluex.qRTP;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Biome;
import org.bukkit.configuration.file.FileConfiguration;

final class RtpSettingsLoader {
   private static final Set<Material> DEFAULT_DANGEROUS_BLOCKS = EnumSet.of(
      Material.LAVA,
      Material.FIRE,
      Material.SOUL_FIRE,
      Material.CAMPFIRE,
      Material.SOUL_CAMPFIRE,
      Material.CACTUS,
      Material.MAGMA_BLOCK,
      Material.POWDER_SNOW,
      Material.SWEET_BERRY_BUSH,
      Material.POINTED_DRIPSTONE,
      Material.COBWEB
   );

   private RtpSettingsLoader() {
   }

   static RtpSettings load(QRTP var0) {
      FileConfiguration var1 = var0.getConfig();
      RtpSettings var2 = new RtpSettings();
      var2.radius = readPositiveInt(var0, "search.max-radius", var1.getInt("search.max-radius", var1.getInt("radius", 1000)), 1000);
      var2.minRadius = readNonNegativeInt(var0, "search.min-radius", var1.getInt("search.min-radius", 0), 0);
      if (var2.minRadius > var2.radius) {
         var0.getLogger().warning("search.min-radius is larger than search.max-radius/radius. Falling back to min-radius 0.");
         var2.minRadius = 0;
      }

      var2.cooldownSeconds = readNonNegativeInt(var0, "cooldown-seconds", var1.getInt("cooldown-seconds", 30), 30);
      var2.countdownSeconds = readNonNegativeInt(var0, "countdown-seconds", var1.getInt("countdown-seconds", 5), 5);
      var2.safeTeleportEnabled = var1.isSet("safety.enabled") ? var1.getBoolean("safety.enabled") : var1.getBoolean("safe-teleport", true);
      var2.maxAttempts = readPositiveInt(var0, "search.max-attempts", var1.getInt("search.max-attempts", 30), 30);
      var2.timeoutMillis = readPositiveLong(var0, "search.timeout-ms", var1.getLong("search.timeout-ms", 5000L), 5000L);
      var2.maxConcurrentSearches = readPositiveInt(var0, "search.max-concurrent-searches", var1.getInt("search.max-concurrent-searches", 2), 2);
      var2.queueSize = readNonNegativeInt(var0, "search.queue-size", var1.getInt("search.queue-size", 16), 16);
      var2.attemptsPerTick = readPositiveInt(var0, "search.attempts-per-tick", var1.getInt("search.attempts-per-tick", 4), 4);
      var2.respectWorldBorder = var1.getBoolean("search.respect-world-border", true);
      var2.loadedChunksOnly = var1.getBoolean("search.loaded-chunks-only", false);
      var2.generateChunks = var1.getBoolean("search.generate-chunks", true);
      var2.generatedChunksOnly = var1.getBoolean("search.generated-chunks-only", !var2.generateChunks);
      if (var2.generatedChunksOnly && var2.generateChunks) {
         var0.getLogger().warning("search.generated-chunks-only is enabled, so search.generate-chunks will be treated as false.");
         var2.generateChunks = false;
      }

      if (var2.loadedChunksOnly && var2.generatedChunksOnly) {
         var0.getLogger()
            .warning(
               "Both search.loaded-chunks-only and search.generated-chunks-only are enabled. Loaded-chunks-only is stricter and may bias RTP toward active areas."
            );
      }

      var2.searchCenterMode = readSearchCenterMode(var0, var1.getString("search.center.mode", "WORLD_SPAWN"));
      var2.searchCenterX = readFiniteDouble(var0, "search.center.x", var1.getDouble("search.center.x", 0.0), 0.0);
      var2.searchCenterZ = readFiniteDouble(var0, "search.center.z", var1.getDouble("search.center.z", 0.0), 0.0);
      var2.minY = var1.getInt("safety.min-y", Integer.MIN_VALUE);
      var2.maxY = var1.getInt("safety.max-y", Integer.MAX_VALUE);
      if (var2.minY >= var2.maxY) {
         var0.getLogger().warning("safety.min-y must be lower than safety.max-y. Falling back to server world height limits.");
         var2.minY = Integer.MIN_VALUE;
         var2.maxY = Integer.MAX_VALUE;
      }

      var2.requireSolidGround = var1.getBoolean("safety.require-solid-ground", true);
      var2.avoidWater = var1.getBoolean("safety.avoid-water", true);
      var2.avoidOceanBiomes = var1.getBoolean("safety.avoid-ocean-biomes", true);
      var2.biomeBlacklist = parseBiomeBlacklist(var0, var1.getStringList("safety.biome-blacklist"));
      var2.avoidLeaves = var1.getBoolean("safety.avoid-leaves", true);
      var2.avoidFencesAndWalls = var1.getBoolean("safety.avoid-fences-and-walls", true);
      var2.dangerousBlocks = parseDangerousBlocks(var0, var1.getStringList("safety.dangerous-blocks"));
      var2.neighborhoodCheckEnabled = var1.getBoolean("safety.neighborhood-check.enabled", true);
      var2.neighborhoodRadius = readClampedInt(var0, "safety.neighborhood-check.radius", var1.getInt("safety.neighborhood-check.radius", 1), 0, 2, 1);
      var2.neighborhoodMaxDrop = var1.getInt("safety.neighborhood-check.max-drop", 4);
      if (var2.neighborhoodMaxDrop < -1) {
         var0.getLogger().warning("safety.neighborhood-check.max-drop cannot be lower than -1. Falling back to 4.");
         var2.neighborhoodMaxDrop = 4;
      }

      var2.neighborhoodAvoidNearLiquid = var1.getBoolean("safety.neighborhood-check.avoid-near-liquid", true);
      var2.neighborhoodMinOpenNeighbors = readClampedInt(
         var0, "safety.neighborhood-check.min-open-neighbors", var1.getInt("safety.neighborhood-check.min-open-neighbors", 1), 0, 8, 1
      );
      if (var2.neighborhoodRadius == 0 && var2.neighborhoodMinOpenNeighbors > 0) {
         var0.getLogger().warning("safety.neighborhood-check.min-open-neighbors requires a radius greater than 0. Falling back to 0 open neighbors.");
         var2.neighborhoodMinOpenNeighbors = 0;
      }

      var2.countdownCancelOnMove = var1.getBoolean("countdown.cancel-on-move", true);
      var2.countdownCancelOnDamage = var1.getBoolean("countdown.cancel-on-damage", true);
      var2.countdownMovementThreshold = var1.getDouble("countdown.movement-threshold", 0.0);
      if (var2.countdownMovementThreshold < 0.0) {
         var0.getLogger().warning("countdown.movement-threshold cannot be negative. Falling back to 0.0.");
         var2.countdownMovementThreshold = 0.0;
      }

      var2.teleportSoundName = var1.getString("sounds.teleport", var1.getString("sound", "ENTITY_PLAYER_LEVELUP"));
      var2.countdownSoundName = var1.getString("sounds.countdown", var1.getString("countdown-sound", "BLOCK_NOTE_BLOCK_PLING"));
      var2.worldFilterMode = readWorldFilterMode(var0, var1.getString("world-filter.mode"));
      var2.worldFilterWorlds = List.copyOf(var1.getStringList("world-filter.worlds"));
      var2.debugValidationRejections = var1.getBoolean("debug.log-validation-rejections", var1.getBoolean("debug.enabled", false));
      validateSound(var0, "sounds.teleport", var2.teleportSoundName);
      validateSound(var0, "sounds.countdown", var2.countdownSoundName);
      validateWorldList(var0, "world-filter.worlds", var2.worldFilterWorlds);
      return var2;
   }

   private static int readPositiveInt(QRTP var0, String var1, int var2, int var3) {
      if (var2 <= 0) {
         var0.getLogger().warning(var1 + " must be greater than 0. Falling back to " + var3 + ".");
         return var3;
      } else {
         return var2;
      }
   }

   private static int readNonNegativeInt(QRTP var0, String var1, int var2, int var3) {
      if (var2 < 0) {
         var0.getLogger().warning(var1 + " cannot be negative. Falling back to " + var3 + ".");
         return var3;
      } else {
         return var2;
      }
   }

   private static int readClampedInt(QRTP var0, String var1, int var2, int var3, int var4, int var5) {
      if (var2 >= var3 && var2 <= var4) {
         return var2;
      }

      var0.getLogger().warning(var1 + " must be between " + var3 + " and " + var4 + ". Falling back to " + var5 + ".");
      return var5;
   }

   private static long readPositiveLong(QRTP var0, String var1, long var2, long var4) {
      if (var2 <= 0L) {
         var0.getLogger().warning(var1 + " must be greater than 0. Falling back to " + var4 + ".");
         return var4;
      } else {
         return var2;
      }
   }

   private static double readFiniteDouble(QRTP var0, String var1, double var2, double var4) {
      if (!Double.isFinite(var2)) {
         var0.getLogger().warning(var1 + " must be a finite number. Falling back to " + var4 + ".");
         return var4;
      } else {
         return var2;
      }
   }

   private static String readSearchCenterMode(QRTP var0, String var1) {
      String var2 = var1 == null ? "WORLD_SPAWN" : var1.toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
      if (!var2.equals("WORLD_SPAWN") && !var2.equals("ZERO") && !var2.equals("PLAYER") && !var2.equals("CUSTOM")) {
         var0.getLogger().warning("search.center.mode must be WORLD_SPAWN, ZERO, PLAYER, or CUSTOM. Falling back to WORLD_SPAWN.");
         return "WORLD_SPAWN";
      } else {
         return var2;
      }
   }

   private static Set<Material> parseDangerousBlocks(QRTP var0, List<String> var1) {
      EnumSet var2 = EnumSet.copyOf(DEFAULT_DANGEROUS_BLOCKS);

      for (String var4 : var1) {
         if (var4 != null && !var4.isBlank()) {
            String var5 = var4.toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');

            try {
               var2.add(Material.valueOf(var5));
            } catch (IllegalArgumentException var7) {
               var0.getLogger().warning("Invalid material in safety.dangerous-blocks: " + var4);
            }
         }
      }

      return var2;
   }

   private static Set<Biome> parseBiomeBlacklist(QRTP var0, List<String> var1) {
      HashSet var2 = new HashSet();

      for (String var4 : var1) {
         if (var4 != null && !var4.isBlank()) {
            String var5 = var4.toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');

            try {
               var2.add(Biome.valueOf(var5));
            } catch (IllegalArgumentException var7) {
               var0.getLogger().warning("Invalid biome in safety.biome-blacklist: " + var4);
            }
         }
      }

      return var2;
   }

   private static void validateSound(QRTP var0, String var1, String var2) {
      if (var2 != null && !var2.isBlank()) {
         try {
            Sound.valueOf(var2);
         } catch (IllegalArgumentException var4) {
            var0.getLogger().warning("Invalid sound configured at " + var1 + ": " + var2);
         }
      }
   }

   private static String readWorldFilterMode(QRTP var0, String var1) {
      String var2 = var1 == null ? "WHITELIST" : var1.toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
      if (!var2.equals("WHITELIST") && !var2.equals("BLACKLIST")) {
         var0.getLogger().warning("world-filter.mode must be WHITELIST or BLACKLIST. Falling back to fail-closed WHITELIST.");
         return "WHITELIST";
      } else {
         return var2;
      }
   }

   private static void validateWorldList(QRTP var0, String var1, List<String> var2) {
      for (String var4 : var2) {
         if (var0.getServer().getWorld(var4) == null) {
            var0.getLogger().warning("World listed in " + var1 + " is not loaded: " + var4);
         }
      }
   }
}
