package org.heroluex.qRTP;

import java.util.List;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.block.Biome;

final class RtpSettings {
   int radius;
   int minRadius;
   int cooldownSeconds;
   int countdownSeconds;
   boolean safeTeleportEnabled;
   int maxAttempts;
   long timeoutMillis;
   int maxConcurrentSearches;
   int queueSize;
   int attemptsPerTick;
   boolean respectWorldBorder;
   boolean loadedChunksOnly;
   boolean generatedChunksOnly;
   boolean generateChunks;
   String searchCenterMode;
   double searchCenterX;
   double searchCenterZ;
   int minY;
   int maxY;
   boolean requireSolidGround;
   boolean avoidWater;
   boolean avoidOceanBiomes;
   Set<Biome> biomeBlacklist;
   boolean avoidLeaves;
   boolean avoidFencesAndWalls;
   Set<Material> dangerousBlocks;
   boolean neighborhoodCheckEnabled;
   int neighborhoodRadius;
   int neighborhoodMaxDrop;
   boolean neighborhoodAvoidNearLiquid;
   int neighborhoodMinOpenNeighbors;
   boolean countdownCancelOnMove;
   boolean countdownCancelOnDamage;
   double countdownMovementThreshold;
   String teleportSoundName;
   String countdownSoundName;
   String worldFilterMode;
   List<String> worldFilterWorlds;
   boolean debugValidationRejections;
}
