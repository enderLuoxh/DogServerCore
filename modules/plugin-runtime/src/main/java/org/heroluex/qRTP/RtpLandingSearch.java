package org.heroluex.qRTP;

import java.lang.reflect.Field;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

public final class RtpLandingSearch {
   private static final Field SETTINGS = field("settings");
   private static final Field VALIDATOR = field("safeLocationValidator");

   private static Field field(String var0) {
      try {
         Field var1 = QRTP.class.getDeclaredField(var0);
         var1.setAccessible(true);
         return var1;
      } catch (Exception var2) {
         throw new ExceptionInInitializerError(var2);
      }
   }

   public static Location resolve(QRTP var0, RtpRequest var1, World var2, RtpCandidate var3) {
      try {
         return search((RtpSettings)SETTINGS.get(var0), (SafeLocationValidator)VALIDATOR.get(var0), var1, var2, var3);
      } catch (IllegalAccessException var5) {
         throw new IllegalStateException(var5);
      }
   }

   static Location search(RtpSettings var0, SafeLocationValidator var1, RtpRequest var2, World var3, RtpCandidate var4) {
      int var5 = var4.blockX() >> 4;
      int var6 = var4.blockZ() >> 4;
      if (!var3.isChunkLoaded(var5, var6)) {
         return null;
      }

      boolean var7 = var2.safeTeleport && !var2.bypassSafeTeleport;
      int var8 = Math.max(1, var7 && var0.neighborhoodCheckEnabled ? var0.neighborhoodRadius : 0);
      if (var8 > 7) {
         return originalOnly(var0, var1, var2, var3, var4);
      }

      int var9 = (var5 << 4) + var8;
      int var10 = (var5 << 4) + 15 - var8;
      int var11 = (var6 << 4) + var8;
      int var12 = (var6 << 4) + 15 - var8;

      for (int var13 = 0; var13 < 17; var13++) {
         int var14 = var13 == 0 ? var4.blockX() : var9 + (var13 - 1) % 4 * (var10 - var9) / 3;
         int var15 = var13 == 0 ? var4.blockZ() : var11 + (var13 - 1) / 4 * (var12 - var11) / 3;
         if ((var13 <= 0 || withinRadius(var0, var2, var3, var14, var15)) && (var13 <= 0 || withinLoadedNeighborhood(var3, var14, var15, var8))) {
            int var16 = (var13 == 0 ? var3.getHighestBlockYAt(var14, var15) : var3.getHighestBlockYAt(var14, var15, HeightMap.MOTION_BLOCKING_NO_LEAVES)) + 1;
            Location var17 = new Location(var3, var14 + 0.5, var16, var15 + 0.5);
            if ((!var0.respectWorldBorder || var3.getWorldBorder().isInside(var17))
               && var1.validateBase(var17, var7, var2.targetBiome).safe()
               && (
                  var2.targetBiome == null
                     || var3.getBiome(var14, Math.max(var3.getMinHeight(), Math.min(var3.getMaxHeight() - 1, var16 - 1)), var15) == var2.targetBiome
               )) {
               if (var13 == 0 && !withinLoadedNeighborhood(var3, var14, var15, var8)) {
                  return var17;
               }

               if (var1.validate(var17, var7, var2.targetBiome).safe()) {
                  return var17;
               }
            }
         }
      }

      return null;
   }

   private static Location originalOnly(RtpSettings var0, SafeLocationValidator var1, RtpRequest var2, World var3, RtpCandidate var4) {
      Location var5 = new Location(var3, var4.blockX() + 0.5, var3.getHighestBlockYAt(var4.blockX(), var4.blockZ()) + 1, var4.blockZ() + 0.5);
      return var1.validateBase(var5, var2.safeTeleport && !var2.bypassSafeTeleport, var2.targetBiome).safe() ? var5 : null;
   }

   private static boolean withinRadius(RtpSettings var0, RtpRequest var1, World var2, int var3, int var4) {
      double var5 = 0.0;
      double var7 = 0.0;
      switch (var0.searchCenterMode) {
         case "CUSTOM":
            var5 = var0.searchCenterX;
            var7 = var0.searchCenterZ;
         case "ZERO":
            break;
         case "PLAYER":
            Player var11 = Bukkit.getPlayer(var1.playerId);
            if (var11 == null) {
               return false;
            }

            var5 = var11.getLocation().getX();
            var7 = var11.getLocation().getZ();
            break;
         default:
            var5 = var2.getSpawnLocation().getX();
            var7 = var2.getSpawnLocation().getZ();
      }

      double var12 = (var3 + 0.5 - var5) * (var3 + 0.5 - var5) + (var4 + 0.5 - var7) * (var4 + 0.5 - var7);
      return var12 >= (double)var0.minRadius * var0.minRadius && var12 <= (double)var0.radius * var0.radius;
   }

   private static boolean withinLoadedNeighborhood(World var0, int var1, int var2, int var3) {
      for (int var4 = var1 - var3 >> 4; var4 <= var1 + var3 >> 4; var4++) {
         for (int var5 = var2 - var3 >> 4; var5 <= var2 + var3 >> 4; var5++) {
            if (!var0.isChunkLoaded(var4, var5)) {
               return false;
            }
         }
      }

      return true;
   }
}
