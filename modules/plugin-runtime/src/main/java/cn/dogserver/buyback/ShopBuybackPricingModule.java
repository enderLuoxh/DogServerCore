package cn.dogserver.buyback;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import com.economyshop.EconomyShopPlugin;
import com.economyshop.ProFeatures;
import com.economyshop.engine.NoOpPricingService;
import com.economyshop.engine.RecipePriceGuard;
import com.economyshop.model.ShopItem;
import com.economyshop.model.ShopTransaction;
import com.economyshop.model.StockMode;
import com.economyshop.model.TransactionType;
import java.io.IOException;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;

public final class ShopBuybackPricingModule extends AbstractModule {
   private static final String CONFIG = "shop-buyback-pricing.";
   private static final int HISTORY_PAGE_SIZE = 500;
   private static final long MINUTE_TICKS = 1200L;
   private final Map<Integer, ShopBuybackPricingModule.ManagedItem> managed = new HashMap<>();
   private final Object stateWriteLock = new Object();
   private EconomyShopPlugin shop;
   private Field featuresField;
   private ProFeatures originalFeatures;
   private ProFeatures pricingFeatures;
   private RecoveringPricingService pricing;
   private PriceCurve curve;
   private long halfLifeMillis;
   private long trackingStart;
   private int historyHalfLives;
   private int maxHistoryPages;
   private long epoch;
   private boolean ready;
   private boolean bootstrapSubmitted;
   private boolean recipeGuardWarned;
   private int discountedBuyItems;
   private BukkitTask itemSyncTask;
   private BukkitTask stateSaveTask;

   public ShopBuybackPricingModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "shop-buyback-pricing";
   }

   @Override
   public void enable() throws Exception {
      if (this.plugin.getServer().getPluginManager().getPlugin("DogBuybackPricing") != null) {
         throw new IllegalStateException("请先停服移除旧 DogBuybackPricing.jar，避免两套定价同时运行");
      }

      this.curve = new PriceCurve(
         this.plugin.getConfig().getLong("shop-buyback-pricing.items-per-step", 1024L),
         Math.min(0.01, this.plugin.getConfig().getDouble("shop-buyback-pricing.discount-per-step", 0.01)),
         Math.max(0.9, this.plugin.getConfig().getDouble("shop-buyback-pricing.minimum-multiplier", 0.9)),
         Math.min(0.005, this.plugin.getConfig().getDouble("shop-buyback-pricing.buy-discount-per-step", 0.005)),
         Math.max(0.95, this.plugin.getConfig().getDouble("shop-buyback-pricing.buy-minimum-multiplier", 0.95))
      );
      long var1 = this.plugin.getConfig().getLong("shop-buyback-pricing.recovery-half-life-hours", 24L);
      if (var1 >= 1L && var1 <= 8760L) {
         this.halfLifeMillis = Duration.ofHours(var1).toMillis();
         this.historyHalfLives = this.plugin.getConfig().getInt("shop-buyback-pricing.history-half-lives", 7);
         this.maxHistoryPages = this.plugin.getConfig().getInt("shop-buyback-pricing.max-history-pages", 500);
         if (this.historyHalfLives >= 1 && this.historyHalfLives <= 30 && this.maxHistoryPages >= 1 && this.maxHistoryPages <= 5000) {
            this.shop = EconomyShopPlugin.getInstance();
            if (this.shop != null && this.shop.isEnabled() && "1.1.6".equals(this.shop.getDescription().getVersion())) {
               if (!this.shop.getShopConfig().isModuleEnabled("transaction-log")) {
                  throw new IllegalStateException("EconomyShop transaction-log 未启用，无法可靠恢复回收量");
               }

               this.featuresField = EconomyShopPlugin.class.getDeclaredField("proFeatures");
               this.featuresField.setAccessible(true);
               this.originalFeatures = (ProFeatures)this.featuresField.get(this.shop);
               if (this.originalFeatures != null && !this.originalFeatures.isPro() && this.originalFeatures.getPricingService() instanceof NoOpPricingService) {
                  this.epoch++;
                  this.bootstrapSubmitted = false;
               } else {
                  throw new IllegalStateException("商店已存在其他动态定价服务，不覆盖");
               }
            } else {
               throw new IllegalStateException("需要已启动的 EconomyShop 1.1.6");
            }
         } else {
            throw new IllegalArgumentException("回收历史扫描范围超出允许值");
         }
      } else {
         throw new IllegalArgumentException("recovery-half-life-hours 必须在 1 到 8760 之间");
      }
   }

   public void begin() {
      this.startBootstrap(this.epoch);
   }

   private void startBootstrap(long var1) {
      if (!this.bootstrapSubmitted && this.epoch == var1 && this.isEnabled()) {
         this.bootstrapSubmitted = true;
         this.plugin.asyncTasks().supplyIo("回收价历史恢复", this::bootstrap, var3 -> {
            if (this.epoch == var1 && this.isEnabled()) {
               try {
                  this.install(var3);
               } catch (Exception var5) {
                  this.plugin.getLogger().severe("动态回收价安装失败，维持原价: " + var5.getMessage());
                  this.disable();
               }
            }
         }, var3 -> {
            if (this.epoch == var1 && this.isEnabled()) {
               this.plugin.getLogger().severe("动态回收价历史恢复失败，维持原价: " + var3.getMessage());
               this.disable();
            }
         });
      }
   }

   private ShopBuybackPricingModule.Bootstrap bootstrap() {
      long var1 = System.currentTimeMillis();
      Path var3 = this.statePath();
      Path var4 = this.plugin.getDataFolder().toPath().getParent().resolve("DogBuybackPricing").resolve("state.yml");
      Path var5 = Files.isRegularFile(var3) ? var3 : var4;
      if (!Files.isRegularFile(var5)) {
         return new ShopBuybackPricingModule.Bootstrap(var1, var1, Map.of());
      } else {
         YamlConfiguration var6 = YamlConfiguration.loadConfiguration(var5.toFile());
         long var7 = var6.getLong("tracking-start", -1L);
         if (var7 > 0L && var7 <= var1) {
            Map<String, Double> var9 = this.readRecentTransactions(var1, var7);
            this.readSavedPressure(var6, var1).forEach((var1x, var2) -> var9.merge(var1x, var2, Math::max));
            return new ShopBuybackPricingModule.Bootstrap(var1, var7, var9);
         } else {
            throw new IllegalStateException("回收状态 tracking-start 无效: " + var5);
         }
      }
   }

   private Map<String, Double> readRecentTransactions(long var1, long var3) {
      long var5 = Math.max(var3, Math.max(0L, var1 - this.halfLifeMillis * this.historyHalfLives));
      HashMap<String, Double> var7 = new HashMap();

      for (int var8 = 0; var8 < this.maxHistoryPages; var8++) {
         List var9 = this.shop.getStorage().getRecentTransactions(var8, 500);
         if (var9.isEmpty()) {
            return var7;
         }

         boolean var10 = false;

         for (ShopTransaction var12 : (java.lang.Iterable<ShopTransaction>) var9) {
            if (var12.getTimestamp() < var5) {
               var10 = true;
            } else if (var12.getTimestamp() <= var1 && var12.getType() == TransactionType.SELL && var12.getMaterial() != null && var12.getQuantity() > 0) {
               String var13 = var12.getMaterial().toUpperCase(Locale.ROOT);
               double var14 = RecoveringPricingService.decay(var12.getQuantity(), var1 - var12.getTimestamp(), this.halfLifeMillis);
               var7.merge(var13, var14, Double::sum);
            }
         }

         if (var10 || var9.size() < 500) {
            return var7;
         }
      }

      throw new IllegalStateException("近期成交记录超过配置的扫描页数上限");
   }

   private Map<String, Double> readSavedPressure(YamlConfiguration var1, long var2) {
      long var4 = var1.getLong("saved-at", 0L);
      if (var4 > 0L && var4 <= var2) {
         ConfigurationSection var6 = var1.getConfigurationSection("pressure");
         if (var6 == null) {
            return Map.of();
         }

         HashMap<String, Double> var7 = new HashMap();

         for (String var9 : var6.getKeys(false)) {
            double var10 = var6.getDouble(var9, 0.0);
            if (Double.isFinite(var10) && var10 > 0.0) {
               var7.put(var9.toUpperCase(Locale.ROOT), RecoveringPricingService.decay(var10, var2 - var4, this.halfLifeMillis));
            }
         }

         return var7;
      } else {
         return Map.of();
      }
   }

   private void install(ShopBuybackPricingModule.Bootstrap var1) throws Exception {
      if (this.shop.isEnabled() && this.featuresField.get(this.shop) == this.originalFeatures) {
         long var2 = Math.max(0L, System.currentTimeMillis() - var1.sampledAt());
         HashMap<String, Double> var4 = new HashMap<>(var1.pressure());
         var4.replaceAll((var3, var4x) -> RecoveringPricingService.decay(var4x, var2, this.halfLifeMillis));
         this.trackingStart = var1.trackingStart();
         this.pricing = new RecoveringPricingService(this.curve, this.halfLifeMillis, var4, System::currentTimeMillis);
         this.pricingFeatures = PricingHook.wrap(this.originalFeatures, this.pricing);
         this.synchronizeItems();
         this.featuresField.set(this.shop, this.pricingFeatures);
         this.ready = true;
         this.saveSnapshotAsync();
         this.itemSyncTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::synchronizeItemsSafely, 1200L, 1200L);
         this.stateSaveTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::saveSnapshotAsync, 2400L, 2400L);
         this.plugin
            .getLogger()
            .info(
               "动态定价已接管 "
                  + this.managed.size()
                  + " 种无限库存商品，其中 "
                  + this.discountedBuyItems
                  + " 种可享购买价联动折扣；回收价最低为原价的 "
                  + Math.round(this.curve.minimumMultiplier() * 100.0)
                  + "%"
            );
      } else {
         throw new IllegalStateException("商店定价接口已变化");
      }
   }

   private boolean eligible(ShopItem var1) {
      return var1.isEnabled()
         && var1.getStockMode() == StockMode.INFINITE
         && var1.getMaterial() != null
         && !var1.getMaterial().isAir()
         && !var1.hasSellPriceExpr()
         && var1.getEffectiveSellPrice(1.0).compareTo(BigDecimal.ZERO) > 0;
   }

   private void synchronizeItemsSafely() {
      try {
         if (!this.shop.isEnabled() || this.featuresField.get(this.shop) != this.pricingFeatures) {
            throw new IllegalStateException("商店定价接口已变化");
         }

         this.synchronizeItems();
      } catch (Exception var2) {
         this.plugin.getLogger().severe("回收价商品同步失败，恢复原价: " + var2.getMessage());
         this.disable();
      }
   }

   private void synchronizeItems() {
      HashSet var1 = new HashSet();
      HashSet var2 = new HashSet();
      HashSet var3 = new HashSet();
      HashMap<String, BigDecimal> var4 = new HashMap();
      Collection var5 = this.shop.getShopItemManager().getAllItems();

      try {
         var3.addAll(BuyDiscountGuard.recipeIngredients());
         this.recipeGuardWarned = false;
      } catch (RuntimeException var13) {
         for (ShopItem var8 : (java.lang.Iterable<ShopItem>) var5) {
            if (var8.getMaterial() != null) {
               var3.add(var8.getMaterial().name());
            }
         }

         if (!this.recipeGuardWarned) {
            this.plugin.getLogger().warning("配方检查失败，购买价折扣已安全关闭: " + var13.getMessage());
            this.recipeGuardWarned = true;
         }
      }

      for (ShopItem var16 : (java.lang.Iterable<ShopItem>) var5) {
         if (var16.isEnabled() && var16.getMaterial() != null) {
            String var18 = var16.getMaterial().name();
            if (var16.getStockMode() == StockMode.FINITE) {
               var2.add(var18);
            }

            if (!this.eligible(var16) && var16.isDynamicPricing()) {
               var3.add(var18);
            }

            if (var16.hasSellPriceExpr()) {
               var3.add(var18);
            } else {
               BigDecimal var9 = var16.getEffectiveSellPrice(1.0);
               if (var9 != null && var9.signum() > 0) {
                  var4.merge(var18, var9, BigDecimal::max);
               }
            }
         }
      }

      this.pricing.setExcludedMaterials(var2);

      for (ShopItem var17 : (java.lang.Iterable<ShopItem>) var5) {
         var1.add(var17.getId());
         ShopBuybackPricingModule.ManagedItem var19 = this.managed.get(var17.getId());
         if (var19 != null && var19.item != var17) {
            var19.restore();
            this.managed.remove(var17.getId());
            var19 = null;
         }

         if (!this.eligible(var17)) {
            if (var19 != null) {
               var19.restore();
               this.managed.remove(var17.getId());
            }
         } else {
            String var21 = var17.getMaterial().name();
            BigDecimal var10 = var17.getEffectiveBuyPrice(1.0);
            BigDecimal var11 = (BigDecimal)var4.get(var21);
            if (var17.hasBuyPriceExpr()
               || var10 == null
               || var10.signum() <= 0
               || var11 == null
               || var10.multiply(BigDecimal.valueOf(0.95)).compareTo(var11.multiply(BigDecimal.valueOf(1.1))) <= 0) {
               var3.add(var21);
            }

            if (var19 == null) {
               var19 = new ShopBuybackPricingModule.ManagedItem(var17);
               this.managed.put(var17.getId(), var19);
               BigDecimal var12 = var17.getEffectiveSellPrice(1.0);
               initializeDynamicBases(var17, var12);
            } else {
               if (!same(var19.observedBuyPrice, var17.getBuyPrice())) {
                  var19.observedBuyPrice = var17.getBuyPrice();
                  if (var19.originalDynamic) {
                     var19.originalBuyBase = var17.getBuyPrice();
                  }

                  if (var17.getBuyPrice() != null && var17.getBuyPrice().compareTo(BigDecimal.ZERO) > 0 && !var17.hasBuyPriceExpr()) {
                     var17.setDynamicBuyBase(var17.getBuyPrice());
                  } else {
                     var17.setDynamicBuyBase(null);
                  }
               }

               if (!same(var19.observedSellPrice, var17.getSellPrice())) {
                  var19.observedSellPrice = var17.getSellPrice();
                  if (var19.originalDynamic) {
                     var19.originalSellBase = var17.getSellPrice();
                  }

                  var17.setDynamicSellBase(var17.getSellPrice());
               }
            }
         }
      }

      ArrayList var15 = new ArrayList();
      this.managed.forEach((var2x, var3x) -> {
         if (!var1.contains(var2x)) {
            var3x.restore();
            var15.add(var2x);
         }
      });
      var15.forEach(this.managed::remove);
      this.pricing.setExcludedBuyMaterials(var3);
      this.discountedBuyItems = (int)this.managed
         .values()
         .stream()
         .filter(
            var2x -> var2x.item.getDynamicBuyBase() != null
               && !var3.contains(var2x.item.getMaterial().name())
               && !var2.contains(var2x.item.getMaterial().name())
         )
         .count();
      RecipePriceGuard.rebuild(this.shop);
   }

   static void initializeDynamicBases(ShopItem var0, BigDecimal var1) {
      BigDecimal var2 = var0.getEffectiveBuyPrice(1.0);
      if (var2 == null || var2.signum() <= 0) {
         var2 = var0.getBuyPrice();
      }

      var0.setDynamicPricing(true);
      if (var2 != null && var2.signum() > 0 && !var0.hasBuyPriceExpr()) {
         var0.setDynamicBuyBase(var2);
      }

      var0.setDynamicSellBase(var1);
   }

   private static boolean same(BigDecimal var0, BigDecimal var1) {
      return var0 == var1 || var0 != null && var1 != null && var0.compareTo(var1) == 0;
   }

   private Path statePath() {
      return this.plugin.getDataFolder().toPath().resolve("data").resolve("shop-buyback-pricing.yml");
   }

   private void saveSnapshotAsync() {
      if (this.ready && this.pricing != null) {
         RecoveringPricingService.Snapshot var1 = this.pricing.snapshot();
         long var2 = this.trackingStart;
         this.plugin.asyncTasks().runIo("回收价状态保存", () -> {
            try {
               this.saveState(var2, var1);
            } catch (IOException var5) {
               this.plugin.getLogger().severe("无法保存动态回收价状态: " + var5.getMessage());
            }
         });
      }
   }

   private void saveState(long var1, RecoveringPricingService.Snapshot var3) throws IOException {
      synchronized (this.stateWriteLock) {
         this.writeStateLocked(var1, var3);
      }
   }

   private void writeStateLocked(long var1, RecoveringPricingService.Snapshot var3) throws IOException {
      Path var4 = this.statePath();
      if (Files.isRegularFile(var4)) {
         long var5 = YamlConfiguration.loadConfiguration(var4.toFile()).getLong("saved-at", 0L);
         if (var5 > var3.timestamp()) {
            return;
         }
      }

      YamlConfiguration var9 = new YamlConfiguration();
      var9.set("tracking-start", var1);
      var9.set("saved-at", var3.timestamp());
      var3.pressure().forEach((var1x, var2) -> var9.set("pressure." + var1x, var2));
      Files.createDirectories(var4.getParent());
      Path var6 = var4.resolveSibling(var4.getFileName() + ".tmp");
      Files.writeString(var6, var9.saveToString(), StandardCharsets.UTF_8);

      try {
         Files.move(var6, var4, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } catch (AtomicMoveNotSupportedException var8) {
         Files.move(var6, var4, StandardCopyOption.REPLACE_EXISTING);
      }
   }

   @Override
   public void disable() {
      this.epoch++;
      this.ready = false;
      this.bootstrapSubmitted = false;
      if (this.itemSyncTask != null) {
         this.itemSyncTask.cancel();
      }

      if (this.stateSaveTask != null) {
         this.stateSaveTask.cancel();
      }

      this.itemSyncTask = null;
      this.stateSaveTask = null;
      if (this.shop != null && this.featuresField != null && this.originalFeatures != null) {
         try {
            if (this.featuresField.get(this.shop) == this.pricingFeatures) {
               this.featuresField.set(this.shop, this.originalFeatures);
            }
         } catch (IllegalAccessException var5) {
            this.plugin.getLogger().severe("无法恢复商店原始定价接口: " + var5.getMessage());
         }
      }

      ArrayList var1 = new ArrayList();
      this.managed.values().forEach(var1x -> {
         var1x.restore();
         var1.add(var1x.item);
      });
      this.managed.clear();
      if (!var1.isEmpty() && this.shop != null && this.shop.isEnabled()) {
         try {
            this.shop.getStorage().bulkUpdateShopItems(var1);
         } catch (RuntimeException var4) {
            this.plugin.getLogger().severe("无法恢复商店商品原始标志: " + var4.getMessage());
         }
      }

      if (this.pricing != null && this.trackingStart > 0L) {
         try {
            this.saveState(this.trackingStart, this.pricing.snapshot());
         } catch (IOException var3) {
            this.plugin.getLogger().severe("无法保存最终回收价状态: " + var3.getMessage());
         }
      }

      this.pricing = null;
      this.pricingFeatures = null;
      this.originalFeatures = null;
      this.featuresField = null;
      this.shop = null;
   }

   private record Bootstrap(long sampledAt, long trackingStart, Map<String, Double> pressure) {
   }

   private static final class ManagedItem {
      final ShopItem item;
      final boolean originalDynamic;
      BigDecimal originalBuyBase;
      BigDecimal originalSellBase;
      BigDecimal observedBuyPrice;
      BigDecimal observedSellPrice;

      ManagedItem(ShopItem var1) {
         this.item = var1;
         this.originalDynamic = var1.isDynamicPricing();
         this.originalBuyBase = var1.getDynamicBuyBase();
         this.originalSellBase = var1.getDynamicSellBase();
         this.observedBuyPrice = var1.getBuyPrice();
         this.observedSellPrice = var1.getSellPrice();
      }

      void restore() {
         this.item.setDynamicPricing(this.originalDynamic);
         this.item.setDynamicBuyBase(this.originalBuyBase);
         this.item.setDynamicSellBase(this.originalSellBase);
      }
   }
}
