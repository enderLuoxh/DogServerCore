package cn.dogserver.playershop;

import com.ghostchu.quickshop.api.shop.Shop;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

public final class ShopBrowseGuard {
   private ShopBrowseGuard() {
   }

   public static boolean loaded(Shop<?, ?> var0) {
      if (var0.getLocation() instanceof Location var2 && var2.getWorld() != null) {
         World var3 = var2.getWorld();
         int var4 = var2.getBlockX() >> 4;
         int var5 = var2.getBlockZ() >> 4;

         for (int var6 = -1; var6 <= 1; var6++) {
            for (int var7 = -1; var7 <= 1; var7++) {
               if (!var3.isChunkLoaded(var4 + var6, var5 + var7)) {
                  return false;
               }
            }
         }

         return true;
      } else {
         return false;
      }
   }

   public static boolean visible(Shop<?, ?> var0) {
      return var0 != null && var0.getLocation() instanceof Location var1 && var1.getWorld() != null
         ? !Bukkit.isPrimaryThread() || !loaded(var0) || var0.isValid()
         : false;
   }

   public static int stock(Shop<?, ?> var0) {
      return Bukkit.isPrimaryThread() && loaded(var0) && var0.isLoaded() ? var0.getRemainingStock() : -1;
   }

   public static int clamp(int var0, int var1) {
      return var1 < 0 ? -1 : Math.max(var0, var1);
   }

   public static String stockText(int var0) {
      return var0 < 0 ? "待到店确认" : Integer.toString(var0);
   }
}
