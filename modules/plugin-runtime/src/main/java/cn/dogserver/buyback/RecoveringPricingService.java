package cn.dogserver.buyback;

import com.economyshop.engine.PricingService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

public final class RecoveringPricingService implements PricingService {
   private static final double LN_2 = Math.log(2.0);
   private final PriceCurve curve;
   private final long halfLifeMillis;
   private final LongSupplier nowMillis;
   private final Map<String, RecoveringPricingService.MaterialPressure> pressure = new HashMap<>();
   private Set<String> excludedMaterials = Set.of();
   private Set<String> excludedBuyMaterials = Set.of();

   public RecoveringPricingService(PriceCurve var1, long var2, Map<String, Double> var4, LongSupplier var5) {
      if (var2 < 1L) {
         throw new IllegalArgumentException("half-life must be positive");
      }

      this.curve = var1;
      this.halfLifeMillis = var2;
      this.nowMillis = var5;
      long var6 = var5.getAsLong();
      var4.forEach((var3, var4x) -> {
         if (var4x != null && Double.isFinite(var4x) && var4x > 0.0) {
            this.pressure.put(normalize(var3), new RecoveringPricingService.MaterialPressure(var4x, var6));
         }
      });
   }

   static double decay(double var0, long var2, long var4) {
      return var2 <= 0L ? var0 : var0 * Math.exp(-LN_2 * ((double)var2 / var4));
   }

   private static String normalize(String var0) {
      return var0 == null ? "" : var0.toUpperCase(Locale.ROOT);
   }

   private double amount(String var1, long var2) {
      String var4 = normalize(var1);
      RecoveringPricingService.MaterialPressure var5 = this.pressure.get(var4);
      if (var5 == null) {
         return 0.0;
      } else {
         var5.amount = decay(var5.amount, Math.max(0L, var2 - var5.updatedAt), this.halfLifeMillis);
         var5.updatedAt = var2;
         if (var5.amount < 1.0E-6) {
            this.pressure.remove(var4);
            return 0.0;
         } else {
            return var5.amount;
         }
      }
   }

   public synchronized double recentVolume(String var1) {
      return this.amount(var1, this.nowMillis.getAsLong());
   }

   public synchronized void setExcludedMaterials(Set<String> var1) {
      this.excludedMaterials = Set.copyOf(var1);
   }

   public synchronized void setExcludedBuyMaterials(Set<String> var1) {
      this.excludedBuyMaterials = Set.copyOf(var1);
   }

   public synchronized RecoveringPricingService.Snapshot snapshot() {
      long var1 = this.nowMillis.getAsLong();
      HashMap var3 = new HashMap();

      for (String var5 : new ArrayList<>(this.pressure.keySet())) {
         double var6 = this.amount(var5, var1);
         if (var6 > 0.0) {
            var3.put(var5, var6);
         }
      }

      return new RecoveringPricingService.Snapshot(var1, Map.copyOf(var3));
   }

   @Override
   public double getMultiplier(String var1) {
      return 1.0;
   }

   @Override
   public synchronized double getSellMultiplier(String var1) {
      return this.excludedMaterials.contains(normalize(var1)) ? 1.0 : this.curve.current(this.amount(var1, this.nowMillis.getAsLong()));
   }

   @Override
   public synchronized double getBuyMultiplier(String var1, int var2) {
      return !this.excludedMaterials.contains(normalize(var1)) && !this.excludedBuyMaterials.contains(normalize(var1))
         ? this.curve.buyCurrent(this.amount(var1, this.nowMillis.getAsLong()))
         : 1.0;
   }

   @Override
   public synchronized double getSellMultiplier(String var1, int var2) {
      return this.excludedMaterials.contains(normalize(var1)) ? 1.0 : this.curve.average(this.amount(var1, this.nowMillis.getAsLong()), var2);
   }

   @Override
   public double getFiniteBuyMultiplier(int var1, int var2, int var3) {
      return 1.0;
   }

   @Override
   public double getFiniteSellMultiplier(int var1, int var2, int var3) {
      return 1.0;
   }

   @Override
   public void recordBuy(String var1, int var2) {
   }

   @Override
   public synchronized void recordSell(String var1, int var2) {
      if (var2 > 0 && var1 != null && !var1.isBlank()) {
         long var3 = this.nowMillis.getAsLong();
         double var5 = this.amount(var1, var3) + var2;
         this.pressure.put(normalize(var1), new RecoveringPricingService.MaterialPressure(var5, var3));
      }
   }

   @Override
   public int getCurrentStock(String var1) {
      return 0;
   }

   @Override
   public void loadCache() {
   }

   @Override
   public void startUpdateTask() {
   }

   @Override
   public void stopUpdateTask() {
   }

   @Override
   public void saveAll() {
   }

   private static final class MaterialPressure {
      double amount;
      long updatedAt;

      MaterialPressure(double var1, long var3) {
         this.amount = var1;
         this.updatedAt = var3;
      }
   }

   public record Snapshot(long timestamp, Map<String, Double> pressure) {
   }
}
