package cn.dogserver.fixes;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;

/**
 * Read-only bridge to CraftEngine's public block API for PapersDelight crops.
 *
 * <p>DogCore does not compile against CraftEngine or PapersDelight. The bridge only uses the
 * server-visible block id and the crop's {@code age} property, and fails closed when CraftEngine is
 * absent or the block is not one of the explicit locally verified crop block identities.
 */
public final class CraftEngineCrops {
   private static final int[][] DIRECTIONS = new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
   private static final String CORN = "corn_delight:corn_crop";
   private static final Set<String> CROP_IDS = Set.of(
      "farmersdelight:cabbages",
      "farmersdelight:onions",
      "farmersdelight:tomatoes",
      "farmersdelight:rice",
      "farmersdelight:advanced_wheat",
      "farmersdelight:advanced_carrots",
      "farmersdelight:advanced_potatoes",
      "farmersdelight:advanced_beetroots",
      "farmersdelight:advanced_torchflower_crop",
      "farmersdelight:advanced_pitcher_crop",
      "farmersdelight:wild_onions",
      "farmersdelight:wild_cabbages",
      "farmersdelight:wild_tomatoes",
      "farmersdelight:wild_carrots",
      "farmersdelight:wild_potatoes",
      "farmersdelight:wild_beetroots",
      "farmersdelight:wild_rice",
      "farmersdelight:sandy_shrub",
      CORN,
      "dumplings_delight:chinese_cabbages",
      "dumplings_delight:eggplant",
      "dumplings_delight:fennel",
      "dumplings_delight:garlic",
      "dumplings_delight:garlic_chive",
      "dumplings_delight:greenonion",
      "rusticdelight:bell_peppers_crop",
      "rusticdelight:coffee_crop",
      "rusticdelight:cotton_crop",
      "rusticdelight:dark_bell_peppers_crop",
      "rusticdelight:pale_bell_peppers_crop",
      "veggiesdelight:bellpepper_crop",
      "veggiesdelight:broccoli_crop",
      "veggiesdelight:cauliflower_crop",
      "veggiesdelight:garlic_crop",
      "veggiesdelight:sweet_potato_crop",
      "veggiesdelight:turnip_crop",
      "veggiesdelight:zucchini_crop"
   );

   private CraftEngineCrops() {
   }

   static ClassLoader loader() {
      Plugin plugin = Bukkit.getPluginManager().getPlugin("CraftEngine");
      return plugin == null ? null : plugin.getClass().getClassLoader();
   }

   static Class<?> type(String name) throws ClassNotFoundException {
      ClassLoader loader = loader();
      if (loader == null) {
         throw new ClassNotFoundException(name);
      }
      return Class.forName(name, true, loader);
   }

   public static Class<?> eventClass() {
      try {
         return type("net.momirealms.craftengine.bukkit.api.event.CustomBlockBreakEvent");
      } catch (ClassNotFoundException | LinkageError expected) {
         return null;
      }
   }

   static boolean questCrop(String id) {
      return isCropId(id) && !id.startsWith("farmersdelight:wild_") && !"farmersdelight:sandy_shrub".equals(id);
   }

   public static Block questHarvestAnchor(Block block, Object snapshot) {
      return questCrop(idOfState(snapshot)) ? harvestBlock(block, snapshot) : null;
   }

   static boolean isCropId(String id) {
      return id != null && CROP_IDS.contains(id);
   }

   public static Object state(Block block) {
      if (block == null) {
         return null;
      }
      try {
         Class<?> api = type("net.momirealms.craftengine.bukkit.api.CraftEngineBlocks");
         Object custom = api.getMethod("isCustomBlock", Block.class).invoke(null, block);
         if (!Boolean.TRUE.equals(custom)) {
            return null;
         }
         return api.getMethod("getCustomBlockState", Block.class).invoke(null, block);
      } catch (ClassNotFoundException | LinkageError expected) {
         return null;
      } catch (ReflectiveOperationException | RuntimeException expected) {
         return null;
      }
   }

   static String idOfState(Object state) {
      if (state == null) {
         return null;
      }
      try {
         Class<?> stateType = type("net.momirealms.craftengine.core.block.ImmutableBlockState");
         Class<?> holderType = type("net.momirealms.craftengine.core.registry.Holder");
         Class<?> definitionType = type("net.momirealms.craftengine.core.block.BlockDefinition");
         Class<?> keyType = type("net.momirealms.craftengine.core.util.Key");
         Object holder = stateType.getMethod("owner").invoke(state);
         Object definition = holderType.getMethod("value").invoke(holder);
         Object key = definitionType.getMethod("id").invoke(definition);
         String namespace = (String)keyType.getMethod("namespace").invoke(key);
         String value = (String)keyType.getMethod("value").invoke(key);
         return namespace + ":" + value;
      } catch (ClassNotFoundException | LinkageError expected) {
         return null;
      } catch (ReflectiveOperationException | RuntimeException expected) {
         return null;
      }
   }

   static String id(Block block) {
      return idOfState(state(block));
   }

   static Object property(Object state, String name) {
      try {
         Class<?> stateType = type("net.momirealms.craftengine.core.block.ImmutableBlockState");
         Class<?> propertyType = type("net.momirealms.craftengine.core.block.property.Property");
         Object property = stateType.getMethod("getProperty", String.class).invoke(state, name);
         return property == null ? null : stateType.getMethod("get", propertyType).invoke(state, property);
      } catch (ClassNotFoundException | LinkageError expected) {
         return null;
      } catch (ReflectiveOperationException | RuntimeException expected) {
         return null;
      }
   }

   private static String half(Object state) {
      Object value = property(state, "half");
      return value instanceof Enum<?> e ? e.name().toLowerCase(Locale.ROOT) : String.valueOf(value);
   }

   static boolean doubled(String id) {
      return "farmersdelight:rice".equals(id) || "farmersdelight:wild_rice".equals(id)
         || "farmersdelight:advanced_pitcher_crop".equals(id) || CORN.equals(id);
   }

   static boolean matureOfState(Object state) {
      String id = idOfState(state);
      if (!isCropId(id)) return false;
      if (doubled(id) && !Set.of("lower", "upper").contains(half(state))) return false;
      // Manifest-defined wild seed/crop plants have no growth state: one harvest per plant.
      if (id.startsWith("farmersdelight:wild_") || "farmersdelight:sandy_shrub".equals(id)) return true;
      Object age = property(state, "age");
      int maximum = maxAge(id, "farmersdelight:tomatoes".equals(id) ? property(state, "ropelogged") : null);
      return maximum >= 0 && age instanceof Integer value && value == maximum;
   }

   static int maxAge(String id, Object ropelogged) {
      if (!isCropId(id)) return -1;
      return switch (id) {
         case "farmersdelight:rice", "farmersdelight:advanced_beetroots", "rusticdelight:cotton_crop" -> 3;
         case "farmersdelight:advanced_pitcher_crop" -> 4;
         case "farmersdelight:advanced_torchflower_crop" -> 2;
         case "rusticdelight:coffee_crop", "veggiesdelight:broccoli_crop", "veggiesdelight:garlic_crop",
              "veggiesdelight:sweet_potato_crop", "veggiesdelight:turnip_crop" -> 5;
         case "farmersdelight:tomatoes" -> ropelogged instanceof Boolean rope ? (rope ? 3 : 7) : -1;
         default -> 7;
      };
   }

   static Block harvestBlock(Block block, Object snapshot) {
      String id = idOfState(snapshot);
      if (!matureOfState(snapshot)) return null;
      if (!doubled(id)) return block;
      boolean upper = "upper".equals(half(snapshot));
      Block lowerBlock = upper ? block.getRelative(0, -1, 0) : block;
      Block upperBlock = upper ? block : block.getRelative(0, 1, 0);
      Object lowerState = upper ? state(lowerBlock) : snapshot;
      Object upperState = upper ? snapshot : state(upperBlock);
      if (!id.equals(idOfState(lowerState)) || !id.equals(idOfState(upperState))
         || !"lower".equals(half(lowerState)) || !"upper".equals(half(upperState))
         || !matureOfState(lowerState) || !matureOfState(upperState)) return null;
      return harvestUpper(id) ? upperBlock : lowerBlock;
   }

   static boolean harvestUpper(String id) {
      // Corn's configured produce loot only matches a mature upper half; rice panicles
      // likewise use the upper half. An advanced pitcher crop uses the lower half.
      return doubled(id) && !"farmersdelight:advanced_pitcher_crop".equals(id);
   }

   static boolean mature(Block block) {
      return harvestBlock(block, state(block)) != null;
   }

   /**
    * Breadth-first traversal used by the runtime chain. The predicate is evaluated before a block
    * is added, so immutable/immature neighbours are never expanded.
    */
   static List<Block> connected(Block start, Predicate<Block> match, int limit) {
      List<Block> found = new ArrayList<>();
      if (start == null || match == null || limit <= 0) {
         return found;
      }
      ArrayDeque<Block> queue = new ArrayDeque<>();
      Set<String> seen = new HashSet<>();
      seen.add(start.getX() + ":" + start.getY() + ":" + start.getZ());
      for (int[] direction : DIRECTIONS) {
         queue.add(start.getRelative(direction[0], direction[1], direction[2]));
      }
      while (!queue.isEmpty() && found.size() < limit) {
         Block candidate = queue.poll();
         if (!seen.add(candidate.getX() + ":" + candidate.getY() + ":" + candidate.getZ())) {
            continue;
         }
         if (!match.test(candidate)) {
            continue;
         }
         found.add(candidate);
         for (int[] direction : DIRECTIONS) {
            queue.add(candidate.getRelative(direction[0], direction[1], direction[2]));
         }
      }
      return found;
   }

   static int breakConnected(Block root, String rootId, Predicate<Block> breaker, int limit) {
      if (!isCropId(rootId) || root == null || limit <= 0) return 0;
      return breakConnected(root, candidate -> {
         Object snapshot = state(candidate);
         return rootId.equals(idOfState(snapshot)) ? harvestBlock(candidate, snapshot) : null;
      }, breaker, limit);
   }

   static int breakConnected(Block root, Function<Block, Block> harvestAnchor, Predicate<Block> breakBlock, int limit) {
      ArrayDeque<Block> queue = new ArrayDeque<>();
      Set<String> seen = new HashSet<>();
      seen.add(root.getX() + ":" + root.getY() + ":" + root.getZ());
      for (int[] d : DIRECTIONS) queue.add(root.getRelative(d[0], d[1], d[2]));
      int count = 0;
      while (!queue.isEmpty() && count < limit) {
         Block candidate = queue.poll();
         Block anchor = harvestAnchor.apply(candidate);
         if (anchor == null || !seen.add(anchor.getX() + ":" + anchor.getY() + ":" + anchor.getZ())) continue;
         // Player.breakBlock owns protection, actual events, drops and plugin replanting.
         // Final cancellation/failure is a traversal barrier; both halves share one anchor.
         if (!breakBlock.test(anchor)) continue;
         count++;
         for (int[] d : DIRECTIONS) queue.add(anchor.getRelative(d[0], d[1], d[2]));
      }
      return count;
   }
}
