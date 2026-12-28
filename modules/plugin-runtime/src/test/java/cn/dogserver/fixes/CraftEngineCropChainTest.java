package cn.dogserver.fixes;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.block.Block;

/**
 * Offline checks for the PapersDelight branch. The CraftEngine API itself is intentionally not on
 * the test classpath: identity gating is tested as data, and the traversal is tested through the
 * same public Block shape the runtime uses.
 */
public final class CraftEngineCropChainTest {
   private static int checks;

   private CraftEngineCropChainTest() {
   }

   public static void main(String[] args) {
      cropIdsAreExplicit();
      questHarvestRequiresCompletedMatureCrop();
      addedCropsUseConfiguredMatureAges();
      actualBreakTraversalUsesOneAnchorPerPlant();
      onlyMatchingMatureNeighboursExpand();
      limitIsRespected();
      failedBreakIsTraversalBarrier();
      nonCropIdsNeverMatch();
      System.out.println("CRAFT_ENGINE_CROP_CHAIN_PASS checks=" + checks);
   }

   private static void questHarvestRequiresCompletedMatureCrop() {
      check("cabbage is a farmed quest crop", CraftEngineCrops.questCrop("farmersdelight:cabbages"), true);
      check("corn is a farmed quest crop", CraftEngineCrops.questCrop("corn_delight:corn_crop"), true);
      check("rice is a farmed quest crop", CraftEngineCrops.questCrop("farmersdelight:rice"), true);
      check("no quest credit for wild cabbage", CraftEngineCrops.questCrop("farmersdelight:wild_cabbages"), false);
      check("no quest credit for decoration", CraftEngineCrops.questCrop("farmersdelight:sandy_shrub"), false);
      check("no quest credit for a crate", CraftEngineCrops.questCrop("veggiesdelight:bellpepper_crate"), false);
      try {
         var run = Class.forName("cn.dogserver.core.modules.DailyQuestsModule").getDeclaredMethod(
             "confirmedCraftHarvest", boolean.class, String.class, String.class);
         run.setAccessible(true);
         check("committed break counts", run.invoke(null, false, "mature", "air"), true);
         check("committed replant counts", run.invoke(null, false, "mature", "seedling"), true);
         check("land protection prevents quest credit", run.invoke(null, true, "mature", "air"), false);
         check("unchanged crop does not count", run.invoke(null, false, "mature", "mature"), false);
      } catch (ReflectiveOperationException error) {
         throw new AssertionError(error);
      }
   }

   private static void cropIdsAreExplicit() {
      check("onion crop", CraftEngineCrops.isCropId("farmersdelight:onions"), true);
      check("cabbage crop", CraftEngineCrops.isCropId("farmersdelight:cabbages"), true);
      check("rice crop", CraftEngineCrops.isCropId("farmersdelight:rice"), true);
      check("crop item is not a block", CraftEngineCrops.isCropId("farmersdelight:tomato"), false);
      check("foreign namespace", CraftEngineCrops.isCropId("other:onion_crop"), false);
      check("vanilla crop", CraftEngineCrops.isCropId("minecraft:wheat"), false);
      check("null id", CraftEngineCrops.isCropId(null), false);
      check("blank namespace", CraftEngineCrops.isCropId(":onion_crop"), false);
   }

   private static void addedCropsUseConfiguredMatureAges() {
      Map<String, Integer> crops = Map.ofEntries(
          Map.entry("corn_delight:corn_crop", 7),
          Map.entry("dumplings_delight:chinese_cabbages", 7), Map.entry("dumplings_delight:eggplant", 7),
          Map.entry("dumplings_delight:fennel", 7), Map.entry("dumplings_delight:garlic", 7),
          Map.entry("dumplings_delight:garlic_chive", 7), Map.entry("dumplings_delight:greenonion", 7),
          Map.entry("rusticdelight:bell_peppers_crop", 7), Map.entry("rusticdelight:coffee_crop", 5),
          Map.entry("rusticdelight:cotton_crop", 3), Map.entry("rusticdelight:dark_bell_peppers_crop", 7),
          Map.entry("rusticdelight:pale_bell_peppers_crop", 7), Map.entry("veggiesdelight:bellpepper_crop", 7),
          Map.entry("veggiesdelight:broccoli_crop", 5), Map.entry("veggiesdelight:cauliflower_crop", 7),
          Map.entry("veggiesdelight:garlic_crop", 5), Map.entry("veggiesdelight:sweet_potato_crop", 5),
          Map.entry("veggiesdelight:turnip_crop", 5), Map.entry("veggiesdelight:zucchini_crop", 7)
      );
      crops.forEach((id, age) -> {
         check(id + " allowed", CraftEngineCrops.isCropId(id), true);
         check(id + " maturity", CraftEngineCrops.maxAge(id, null), age);
         check(id + " halves", CraftEngineCrops.doubled(id), id.equals("corn_delight:corn_crop"));
      });
      check("corn harvests produce at the upper half", CraftEngineCrops.harvestUpper("corn_delight:corn_crop"), true);
      check("rice still harvests the upper half", CraftEngineCrops.harvestUpper("farmersdelight:rice"), true);
      check("pitcher stays on the lower half", CraftEngineCrops.harvestUpper("farmersdelight:advanced_pitcher_crop"), false);
      check("tomatoes on a rope", CraftEngineCrops.maxAge("farmersdelight:tomatoes", true), 3);
      check("ground tomatoes", CraftEngineCrops.maxAge("farmersdelight:tomatoes", false), 7);
      check("missing rope state", CraftEngineCrops.maxAge("farmersdelight:tomatoes", null), -1);
      check("vegetable decor excluded", CraftEngineCrops.maxAge("veggiesdelight:bellpepper_crate", null), -1);
      check("unknown crop excluded", CraftEngineCrops.maxAge("corn_delight:unknown_crop", null), -1);
   }

   private static void actualBreakTraversalUsesOneAnchorPerPlant() {
      Model model = new Model();
      String corn = "corn_delight:corn_crop";
      model.put(0, 64, 0, corn);
      Block root = model.put(0, 65, 0, corn);
      for (int x = 1; x <= 5; x++) {
         model.put(x, 64, 0, corn);
         model.put(x, 65, 0, corn);
      }
      java.util.function.Function<Block,Block> harvestAnchor = b -> {
         if (!corn.equals(model.id(b)) || b.getX() == 4) return null; // x=4 models an immature plant.
         return b.getY() == 65 ? b : b.getRelative(0, 1, 0);
      };
      java.util.ArrayList<Integer> attempts = new java.util.ArrayList<>();
      int result = CraftEngineCrops.breakConnected(root, harvestAnchor, b -> {
         check("only upper half is passed to the actual breaker", b.getY(), 65);
         attempts.add(b.getX());
         return b.getX() != 2; // protection cancels this plant.
      }, 64);
      check("only the first plant is harvested", result, 1);
      check("canonical root, each half and protected barrier handled once", attempts, List.of(1, 2));
      attempts.clear();
      int limitResult = CraftEngineCrops.breakConnected(root, harvestAnchor, b -> { attempts.add(b.getX()); return true; }, 2);
      check("success limit", limitResult, 2);
      check("dedup within limit", attempts, List.of(1, 2));
      attempts.clear();
      int immatureResult = CraftEngineCrops.breakConnected(root, harvestAnchor, b -> { attempts.add(b.getX()); return true; }, 64);
      check("immature plant breaks the chain", immatureResult, 3);
      check("does not enter immature or beyond", attempts, List.of(1, 2, 3));
   }

   private static void onlyMatchingMatureNeighboursExpand() {
      Model model = new Model();
      Block root = model.put(0, 64, 0, "farmersdelight:onions");
      Block east = model.put(1, 64, 0, "farmersdelight:onions");
      Block east2 = model.put(2, 64, 0, "farmersdelight:onions");
      model.put(0, 64, 1, "farmersdelight:tomatoes");
      model.put(0, 65, 0, "farmersdelight:stove");

      List<Block> found = CraftEngineCrops.connected(
         root,
         block -> "farmersdelight:onions".equals(model.id(block)),
         8
      );
      check("east visited", found.stream().anyMatch(block -> block.getX() == 1 && block.getY() == 64 && block.getZ() == 0), true);
      check("second east visited", found.stream().anyMatch(block -> block.getX() == 2 && block.getY() == 64 && block.getZ() == 0), true);
      check("different crop not visited", found.size(), 2);
   }

   private static void failedBreakIsTraversalBarrier() {
      Model model = new Model();
      Block root = model.put(0, 64, 0, "farmersdelight:onions");
      model.put(1, 64, 0, "farmersdelight:onions");
      model.put(2, 64, 0, "farmersdelight:onions");
      java.util.Set<String> attempted = new java.util.HashSet<>();
      List<Block> broken = CraftEngineCrops.connected(root, block -> {
         if (!"farmersdelight:onions".equals(model.id(block))) return false;
         attempted.add(block.getX() + ":" + block.getY() + ":" + block.getZ());
         return block.getX() != 1;
      }, 8);
      check("failed neighbour not broken", broken.size(), 0);
      check("no traversal through failed break", attempted.contains("2:64:0"), false);
      check("failed neighbour attempted once", attempted.size(), 1);
   }

   private static void limitIsRespected() {
      Model model = new Model();
      Block root = model.put(0, 64, 0, "farmersdelight:cabbages");
      model.put(1, 64, 0, "farmersdelight:cabbages");
      model.put(-1, 64, 0, "farmersdelight:cabbages");
      List<Block> found = CraftEngineCrops.connected(
         root,
         block -> "farmersdelight:cabbages".equals(model.id(block)),
         1
      );
      check("limit one", found.size(), 1);
      check("zero limit", CraftEngineCrops.connected(root, block -> true, 0).size(), 0);
   }

   private static void nonCropIdsNeverMatch() {
      Model model = new Model();
      Block root = model.put(0, 64, 0, "farmersdelight:stove");
      model.put(1, 64, 0, "farmersdelight:stove");
      List<Block> found = CraftEngineCrops.connected(
         root,
         block -> "farmersdelight:stove".equals(model.id(block)),
         4
      );
      check("non-crop is not a crop id", CraftEngineCrops.isCropId("farmersdelight:stove"), false);
      check("traversal itself has no crop knowledge", found.size(), 1);
   }

   private static void check(String name, Object actual, Object expected) {
      checks++;
      if (!expected.equals(actual)) {
         throw new AssertionError(name + ": expected " + expected + " but got " + actual);
      }
   }

   private static final class Model {
      private final Map<String, Block> blocks = new HashMap<>();
      private final Map<String, String> ids = new HashMap<>();

      Block put(int x, int y, int z, String id) {
         Block block = block(x, y, z);
         this.blocks.put(key(x, y, z), block);
         this.ids.put(key(x, y, z), id);
         return block;
      }

      String id(Block block) {
         return this.ids.get(key(block.getX(), block.getY(), block.getZ()));
      }

      private Block block(int x, int y, int z) {
         InvocationHandler handler = (proxy, method, args) -> {
            switch (method.getName()) {
               case "getType":
                  return Material.NOTE_BLOCK;
               case "getRelative":
                  if (args.length == 1 && args[0] instanceof org.bukkit.block.BlockFace face) {
                     return this.at(x + face.getModX(), y + face.getModY(), z + face.getModZ());
                  }
                  if (args.length == 3) {
                     return this.at(x + (Integer)args[0], y + (Integer)args[1], z + (Integer)args[2]);
                  }
                  return null;
               case "getX":
                  return x;
               case "getY":
                  return y;
               case "getZ":
                  return z;
               case "toString":
                  return x + "," + y + "," + z;
               default:
                  return defaultValue(method.getReturnType());
            }
         };
         return (Block)Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[] {Block.class}, handler);
      }

      private Block at(int x, int y, int z) {
         return this.blocks.computeIfAbsent(key(x, y, z), ignored -> block(x, y, z));
      }

      private static String key(int x, int y, int z) {
         return x + ":" + y + ":" + z;
      }
   }

   private static Object defaultValue(Class<?> type) {
      if (!type.isPrimitive()) {
         return null;
      }
      if (type == boolean.class) {
         return false;
      }
      if (type == char.class) {
         return '\0';
      }
      if (type == byte.class) {
         return (byte)0;
      }
      if (type == short.class) {
         return (short)0;
      }
      if (type == int.class) {
         return 0;
      }
      if (type == long.class) {
         return 0L;
      }
      if (type == float.class) {
         return 0.0F;
      }
      return 0.0;
   }
}