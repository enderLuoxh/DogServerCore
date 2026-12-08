package cn.dogserver.core.compat;

import java.io.File;
import java.util.Set;
import org.bukkit.configuration.file.YamlConfiguration;

public final class WorldPlacementPolicyTest {
   public static void main(String[] args) {
      var config = YamlConfiguration.loadConfiguration(new File(args[0]));
      var worlds = Set.copyOf(config.getStringList("world-placement.bypass-worlds"));
      var expected = Set.of("survival_world", "survival_world_nether", "survival_world_the_end");
      if (!worlds.equals(expected)) throw new AssertionError(worlds);
      int assertions = 1;
      for (String world : worlds) {
         check(worlds, world, "SCAFFOLD", "right_cps", true); assertions++;
         check(worlds, world, "SCAFFOLD", "tower", true); assertions++;
         check(worlds, world, "BLOCK", "block.fastplace", true); assertions++;
         check(worlds, world, "BLOCK", "block.fastbreak", false); assertions++;
         check(worlds, world, "BLOCK", "block.abort", false); assertions++;
         check(worlds, world, "BLOCK", null, false); assertions++;
         check(worlds, world, "MOVE", "flight", false); assertions++;
         check(worlds, world, "MOVE", "speed", false); assertions++;
         check(worlds, world, "BADPACKETS", "invalid", false); assertions++;
         check(worlds, world, "DELAY", "delay.inv", false); assertions++;
         check(worlds, world, "HITBOX", "reach", false); assertions++;
      }
      for (String world : Set.of("home_world", "world", "warzone_world", "survival_world_copy")) {
         check(worlds, world, "SCAFFOLD", "place", false); assertions++;
         check(worlds, world, "BLOCK", "fastplace", false); assertions++;
      }
      check(Set.of(), "survival_world", "SCAFFOLD", "right_cps", false); assertions++;
      System.out.println("WORLD_PLACEMENT_PASS checks=" + assertions);
   }

   private static void check(Set<String> worlds, String world, String check, String component, boolean expected) {
      boolean result = MatrixHomeBuildListener.bypassWorldPlacement(worlds, world, check, component);
      if (result != expected) throw new AssertionError(world + "/" + check + "/" + component);
   }
}