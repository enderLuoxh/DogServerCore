package org.heroluex.qRTP.rules;

import java.util.Set;

/** Shared read-only safety decisions; no Bukkit, Core, storage or scheduler API.
 * Sampling ports are deliberately lazy so predicate short-circuit/read order is
 * preserved. The engine never copies a world or block snapshot up front.
 */
public final class LandingRules<T, M, B> {
   public interface WorldView<T> {
      int minHeight();
      int maxHeight();
      T blockAt(int x, int y, int z);
   }
   public interface Blocks<T, M, B> {
      M type(T block);
      B biome(T block);
      boolean liquid(T block);
      boolean passable(T block);
      boolean waterlogged(T block);
   }
   public interface Materials<M> {
      String name(M type);
      boolean air(M type);
      boolean solid(M type);
      boolean water(M type);
      boolean lava(M type);
   }
   public interface Policy<M, B> {
      int minY(); int maxY();
      boolean avoidWater(); boolean avoidOceanBiomes();
      boolean avoidLeaves(); boolean avoidFencesAndWalls();
      Set<M> dangerousBlocks(); Set<B> biomeBlacklist();
      boolean neighborhoodCheckEnabled(); int neighborhoodRadius();
      int neighborhoodMaxDrop(); int neighborhoodMinOpenNeighbors();
      boolean neighborhoodAvoidNearLiquid();
   }
   public record Verdict(boolean safe, String reason) {
      public static Verdict valid() { return new Verdict(true, "safe"); }
      public static Verdict unsafe(String reason) { return new Verdict(false, reason); }
   }
   private final Policy<M, B> settings;
   private final Blocks<T, M, B> blocks;
   private final Materials<M> materials;

   public LandingRules(Policy<M, B> settings, Blocks<T, M, B> blocks, Materials<M> materials) {
      this.settings = settings;
      this.blocks = blocks;
      this.materials = materials;
   }

   public Verdict validate(WorldView<T> var6, int var7, int var8, int var9,
                           boolean var2, B var3, boolean var4) {
      int var10 = Math.max(var6.minHeight(), this.settings.minY());
      int var11 = Math.min(var6.maxHeight(), this.settings.maxY());
      if (var8 <= var10) {
         return Verdict.unsafe("feet Y " + var8 + " is at or below minimum safe Y " + var10);
      }

      if (var8 + 1 >= var11) {
         return Verdict.unsafe("head Y " + (var8 + 1) + " is above maximum safe Y " + var11);
      }

      T var12 = var6.blockAt(var7, var8 - 1, var9);
      T var13 = var6.blockAt(var7, var8, var9);
      T var14 = var6.blockAt(var7, var8 + 1, var9);
      Verdict var15 = this.validateGround(var12);
      if (!var15.safe()) {
         return var15;
      }

      Verdict var16 = this.validateSpace(var13, "feet");
      if (!var16.safe()) {
         return var16;
      }

      Verdict var17 = this.validateSpace(var14, "head");
      if (!var17.safe()) {
         return var17;
      }

      if (var2 && var3 == null && this.isDisallowedBiome(blocks.biome(var12))) {
         return Verdict.unsafe("biome is disallowed: " + this.biomeName(blocks.biome(var12)));
      }

      if (var4 && this.settings.avoidWater() && this.hasWaterNear(var6, var7, var8, var9, 1)) {
         return Verdict.unsafe("water is adjacent to the landing position");
      }

      Verdict var5;
      return var4 && var2 && this.settings.neighborhoodCheckEnabled() && !(var5 = this.validateNeighborhood(var6, var7, var8, var9)).safe()
         ? var5
         : Verdict.valid();
   }

   private Verdict validateNeighborhood(WorldView<T> var1, int var2, int var3, int var4) {
      int var5 = 0;

      for (int var6 = -this.settings.neighborhoodRadius(); var6 <= this.settings.neighborhoodRadius(); var6++) {
         for (int var7 = -this.settings.neighborhoodRadius(); var7 <= this.settings.neighborhoodRadius(); var7++) {
            if (var6 != 0 || var7 != 0) {
               int var8 = var2 + var6;
               int var9 = var4 + var7;
               if (this.settings.neighborhoodAvoidNearLiquid() && this.hasLiquidNear(var1, var8, var3, var9, 0)) {
                  return Verdict.unsafe("liquid is adjacent in neighborhood at " + var8 + "," + var3 + "," + var9);
               }

               if (this.settings.neighborhoodMaxDrop() >= 0 && !this.hasSafeSupportWithinDrop(var1, var8, var3, var9, this.settings.neighborhoodMaxDrop())) {
                  return Verdict.unsafe("nearby drop is too high near " + var8 + "," + var3 + "," + var9);
               }

               T var10 = var1.blockAt(var8, var3 - 1, var9);
               T var11 = var1.blockAt(var8, var3, var9);
               T var12 = var1.blockAt(var8, var3 + 1, var9);
               if (this.validateGround(var10).safe() && this.validateSpace(var11, "neighbor feet").safe() && this.validateSpace(var12, "neighbor head").safe()) {
                  var5++;
               }
            }
         }
      }

      return var5 < this.settings.neighborhoodMinOpenNeighbors() ? Verdict.unsafe("not enough open safe neighbors: " + var5) : Verdict.valid();
   }

   private boolean hasSafeSupportWithinDrop(WorldView<T> var1, int var2, int var3, int var4, int var5) {
      for (int var6 = 0; var6 <= var5; var6++) {
         int var7 = var3 - var6;
         T var8 = var1.blockAt(var2, var7 - 1, var4);
         T var9 = var1.blockAt(var2, var7, var4);
         T var10 = var1.blockAt(var2, var7 + 1, var4);
         if (this.validateGround(var8).safe() && this.validateSpace(var9, "neighbor feet").safe() && this.validateSpace(var10, "neighbor head").safe()) {
            return true;
         }
      }

      return false;
   }

   private Verdict validateGround(T var1) {
      M var2 = blocks.type(var1);
      if (materials.air(var2)) {
         return Verdict.unsafe("ground is air-like: " + materials.name(var2));
      } else if (this.isWaterLike(var1)) {
         return Verdict.unsafe("ground is water-like: " + materials.name(var2));
      } else if (blocks.liquid(var1)) {
         return Verdict.unsafe("ground is liquid: " + materials.name(var2));
      } else if (!materials.solid(var2)) {
         return Verdict.unsafe("ground is not solid: " + materials.name(var2));
      } else if (this.settings.dangerousBlocks().contains(var2)) {
         return Verdict.unsafe("ground is dangerous: " + materials.name(var2));
      } else if (this.settings.avoidLeaves() && this.isLeaves(var2)) {
         return Verdict.unsafe("ground is leaves: " + materials.name(var2));
      } else {
         return this.settings.avoidFencesAndWalls() && this.isFenceOrWall(var2)
            ? Verdict.unsafe("ground is fence/wall: " + materials.name(var2))
            : Verdict.valid();
      }
   }

   private Verdict validateSpace(T var1, String var2) {
      M var3 = blocks.type(var1);
      if (this.isWaterLike(var1)) {
         return Verdict.unsafe(var2 + " block is water-like: " + materials.name(var3));
      } else if (materials.lava(var3) || blocks.liquid(var1)) {
         return Verdict.unsafe(var2 + " block is liquid: " + materials.name(var3));
      } else if (this.settings.dangerousBlocks().contains(var3)) {
         return Verdict.unsafe(var2 + " block is dangerous: " + materials.name(var3));
      } else {
         return !blocks.passable(var1) ? Verdict.unsafe(var2 + " block is not passable: " + materials.name(var3)) : Verdict.valid();
      }
   }

   private boolean hasWaterNear(WorldView<T> var1, int var2, int var3, int var4, int var5) {
      for (int var6 = -var5; var6 <= var5; var6++) {
         for (int var7 = -var5; var7 <= var5; var7++) {
            for (int var8 = -2; var8 <= 1; var8++) {
               if (this.isWaterLike(var1.blockAt(var2 + var6, var3 + var8, var4 + var7))) {
                  return true;
               }
            }
         }
      }

      return false;
   }

   private boolean hasLiquidNear(WorldView<T> var1, int var2, int var3, int var4, int var5) {
      for (int var6 = -var5; var6 <= var5; var6++) {
         for (int var7 = -var5; var7 <= var5; var7++) {
            for (int var8 = -1; var8 <= 1; var8++) {
               T var9 = var1.blockAt(var2 + var6, var3 + var8, var4 + var7);
               if (blocks.liquid(var9) || this.isWaterLike(var9)) {
                  return true;
               }
            }
         }
      }

      return false;
   }

   private boolean isWaterLike(T var1) {
      M type = blocks.type(var1);
      return materials.water(type) || blocks.waterlogged(var1);
   }

   private boolean isDisallowedBiome(B var1) {
      return this.settings.biomeBlacklist().contains(var1) || this.settings.avoidOceanBiomes() && this.biomeName(var1).contains("OCEAN");
   }

   private String biomeName(B var1) {
      return var1.toString().toUpperCase();
   }

   private boolean isLeaves(M var1) {
      return materials.name(var1).endsWith("_LEAVES");
   }

   private boolean isFenceOrWall(M var1) {
      String var2 = materials.name(var1);
      return var2.endsWith("_FENCE") || var2.endsWith("_FENCE_GATE") || var2.endsWith("_WALL");
   }
}
