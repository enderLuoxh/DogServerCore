package cn.dogserver.shopform;

import com.economyshop.EconomyShopPlugin;
import com.economyshop.model.ShopItem;
import com.economyshop.model.StockMode;
import com.economyshop.util.MoneyUtil;
import java.math.BigDecimal;
import org.bukkit.entity.Player;

public final class EconomyShopPricing {
   private EconomyShopPricing() {
   }

   public static BigDecimal verifiedBuyTotal(EconomyShopPlugin var0, Player var1, ShopItem var2, int var3) {
      if (var0 != null && var1 != null && var2 != null && var3 >= 1 && var3 <= 2304) {
         double var4;
         if (var2.getStockMode() == StockMode.FINITE && var2.isDynamicPricing()) {
            var4 = var0.getPricingService().getFiniteBuyMultiplier(var2.getCurrentStock(), var2.getMaxStock(), var3);
         } else {
            var4 = var0.getPricingService().getBuyMultiplier(var2.getMaterial().name(), var3);
         }

         BigDecimal var6 = var2.getEffectiveBuyPrice(var1, var4);
         if (var6 != null && var6.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal var7 = MoneyUtil.round(var6.multiply(BigDecimal.valueOf(var3)));
            double var8 = var0.getProFeatures().getLuckPermsDiscount(var1);
            if (var8 > 0.0) {
               var7 = MoneyUtil.round(var7.multiply(BigDecimal.valueOf(1.0 - var8 / 100.0)));
            }

            return var7.compareTo(BigDecimal.ZERO) > 0 ? var7 : BigDecimal.ZERO;
         } else {
            return BigDecimal.ZERO;
         }
      } else {
         return BigDecimal.ZERO;
      }
   }
}
