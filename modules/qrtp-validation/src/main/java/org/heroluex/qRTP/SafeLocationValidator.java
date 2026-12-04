package org.heroluex.qRTP;

import java.util.Set;
import org.heroluex.qRTP.rules.LandingRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;

/** Bukkit sampling adapter. All safety decisions live in the JDK-only engine. */
final class SafeLocationValidator {
   private final RtpSettings settings;
   private final LandingRules<Block, Material, Biome> rules;

   SafeLocationValidator(RtpSettings settings) {
      this.settings = settings;
      this.rules = new LandingRules<>(new PaperPolicy(settings), new PaperBlocks(), new PaperMaterials());
   }
   boolean isSafeLocation(Location location) { return this.validate(location, true).safe(); }
   ValidationResult validate(Location location, boolean safe) { return this.validate(location, safe, null); }
   ValidationResult validate(Location location, boolean safe, Biome biome) { return this.validate(location, safe, biome, true); }
   ValidationResult validateBase(Location location, boolean safe, Biome biome) { return this.validate(location, safe, biome, false); }

   private ValidationResult validate(Location location, boolean safe, Biome biome, boolean neighborhood) {
      if (location == null) return ValidationResult.unsafe("location is null");
      if (location.getWorld() == null) return ValidationResult.unsafe("world is null");
      World world = location.getWorld();
      int x = location.getBlockX(), y = location.getBlockY(), z = location.getBlockZ();
      LandingRules.Verdict result = rules.validate(new PaperWorld(world), x, y, z, safe, biome, neighborhood);
      return new ValidationResult(result.safe(), result.reason());
   }
   private record PaperWorld(World world) implements LandingRules.WorldView<Block> {
      public int minHeight() { return world.getMinHeight(); }
      public int maxHeight() { return world.getMaxHeight(); }
      public Block blockAt(int x, int y, int z) { return world.getBlockAt(x,y,z); }
   }
   private static final class PaperBlocks implements LandingRules.Blocks<Block, Material, Biome> {
      public Material type(Block block) { return block.getType(); }
      public Biome biome(Block block) { return block.getBiome(); }
      public boolean liquid(Block block) { return block.isLiquid(); }
      public boolean passable(Block block) { return block.isPassable(); }
      public boolean waterlogged(Block block) {
         BlockData data = block.getBlockData();
         return data instanceof Waterlogged waterlogged && waterlogged.isWaterlogged();
      }
   }
   private static final class PaperMaterials implements LandingRules.Materials<Material> {
      public String name(Material type) { return type.name(); }
      public boolean air(Material type) { return type.isAir(); }
      public boolean solid(Material type) { return type.isSolid(); }
      public boolean water(Material type) {
         return type == Material.WATER || type == Material.BUBBLE_COLUMN || type == Material.KELP
             || type == Material.KELP_PLANT || type == Material.SEAGRASS || type == Material.TALL_SEAGRASS;
      }
      public boolean lava(Material type) { return type == Material.LAVA; }
   }
   /** Live reads preserve the existing mutable settings contract used during reload/tests. */
   private record PaperPolicy(RtpSettings settings) implements LandingRules.Policy<Material, Biome> {
      public int minY() { return settings.minY; }
      public int maxY() { return settings.maxY; }
      public boolean avoidWater() { return settings.avoidWater; }
      public boolean avoidOceanBiomes() { return settings.avoidOceanBiomes; }
      public boolean avoidLeaves() { return settings.avoidLeaves; }
      public boolean avoidFencesAndWalls() { return settings.avoidFencesAndWalls; }
      public Set<Material> dangerousBlocks() { return settings.dangerousBlocks; }
      public Set<Biome> biomeBlacklist() { return settings.biomeBlacklist; }
      public boolean neighborhoodCheckEnabled() { return settings.neighborhoodCheckEnabled; }
      public int neighborhoodRadius() { return settings.neighborhoodRadius; }
      public int neighborhoodMaxDrop() { return settings.neighborhoodMaxDrop; }
      public int neighborhoodMinOpenNeighbors() { return settings.neighborhoodMinOpenNeighbors; }
      public boolean neighborhoodAvoidNearLiquid() { return settings.neighborhoodAvoidNearLiquid; }
   }
}
