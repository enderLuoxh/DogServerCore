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
      onlyMatchingMatureNeighboursExpand();
      limitIsRespected();
      failedBreakIsTraversalBarrier();
      nonCropIdsNeverMatch();
      System.out.println("CRAFT_ENGINE_CROP_CHAIN_PASS checks=" + checks);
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