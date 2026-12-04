package cn.dogserver.fixes;

import java.util.EnumSet;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Bisected.Half;

public final class CropVein {
   private static final EnumSet<Material> AGEABLE = EnumSet.of(
      Material.WHEAT, Material.CARROTS, Material.POTATOES, Material.BEETROOTS, Material.NETHER_WART, Material.COCOA, Material.PITCHER_CROP
   );
   private static final EnumSet<Material> STEMS = EnumSet.of(
      Material.PUMPKIN_STEM, Material.ATTACHED_PUMPKIN_STEM, Material.MELON_STEM, Material.ATTACHED_MELON_STEM
   );
   private static final EnumSet<Material> COLUMNS = EnumSet.of(Material.SUGAR_CANE, Material.BAMBOO, Material.CACTUS);

   private CropVein() {
   }

   private static boolean crop(Material var0) {
      return AGEABLE.contains(var0) || COLUMNS.contains(var0) || var0 == Material.PUMPKIN || var0 == Material.MELON || var0 == Material.TORCHFLOWER;
   }

   public static boolean starts(boolean var0, Block var1, Material var2) {
      return !STEMS.contains(var2) && (COLUMNS.contains(var2) || (crop(var2) ? ready(var1, var2) : var0));
   }

   public static Block candidate(Block var0, Material var1) {
      if (COLUMNS.contains(var1) && var0.getType() == var1) {
         for (Block var2 = var0.getRelative(BlockFace.UP); var2.getType() == var1; var2 = var0.getRelative(BlockFace.UP)) {
            var0 = var2;
         }

         return var0;
      } else {
         return var0;
      }
   }

   public static boolean matches(Block var0, Material var1) {
      return var0.getType() == var1 && !STEMS.contains(var1) && (!crop(var1) || ready(var0, var1));
   }

   private static boolean ready(Block var0, Material var1) {
      if (COLUMNS.contains(var1)) {
         return var0.getRelative(BlockFace.DOWN).getType() == var1 && var0.getRelative(BlockFace.UP).getType() != var1;
      } else if (var1 == Material.TORCHFLOWER) {
         return var0.getRelative(BlockFace.DOWN).getType() == Material.FARMLAND;
      } else if (var1 != Material.PUMPKIN && var1 != Material.MELON) {
         BlockData var2 = var0.getBlockData();
         return var2 instanceof Ageable var4
            && var4.getAge() == var4.getMaximumAge()
            && (var1 != Material.PITCHER_CROP || var2 instanceof Bisected var3 && var3.getHalf() == Half.BOTTOM);
      } else {
         return true;
      }
   }
}
