package cn.dogserver.core.performance;

import java.util.List;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Hopper;
import org.bukkit.persistence.PersistentDataType;

public final class HopperPositions {
   public static void save(Chunk var0, List<Hopper> var1, NamespacedKey var2) {
      int[] var3 = var0.getPersistentDataContainer().get(var2, PersistentDataType.INTEGER_ARRAY);
      int var4 = var1.size() * 3;
      if (var4 == 0) {
         if (var3 != null) {
            var0.getPersistentDataContainer().remove(var2);
         }
      } else {
         boolean var5 = var3 != null && var3.length == var4;
         if (var5) {
            for (int var6 = 0; var6 < var1.size(); var6++) {
               Hopper var7 = (Hopper)var1.get(var6);
               if (var3[var6 * 3] != var7.getX() || var3[var6 * 3 + 1] != var7.getY() || var3[var6 * 3 + 2] != var7.getZ()) {
                  var5 = false;
                  break;
               }
            }
         }

         if (!var5) {
            int[] var9 = new int[var4];

            for (int var10 = 0; var10 < var1.size(); var10++) {
               Hopper var8 = (Hopper)var1.get(var10);
               var9[var10 * 3] = var8.getX();
               var9[var10 * 3 + 1] = var8.getY();
               var9[var10 * 3 + 2] = var8.getZ();
            }

            var0.getPersistentDataContainer().set(var2, PersistentDataType.INTEGER_ARRAY, var9);
         }
      }
   }
}
