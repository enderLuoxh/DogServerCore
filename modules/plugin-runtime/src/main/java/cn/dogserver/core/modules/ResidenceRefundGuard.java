package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.event.ResidenceAreaAddEvent;
import com.bekvon.bukkit.residence.event.ResidenceCreationEvent;
import com.bekvon.bukkit.residence.event.ResidenceSizeChangeEvent;
import com.bekvon.bukkit.residence.permissions.PermissionGroup;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import java.lang.reflect.Field;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

public final class ResidenceRefundGuard extends AbstractModule implements Listener {
   private static ResidenceRefundGuard instance;
   private static final ThreadLocal<ResidenceRefundGuard.Credit> CREDIT = new ThreadLocal<>();
   private Field sellPrice;

   public ResidenceRefundGuard(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "residence-refund-guard";
   }

   @Override
   public void enable() {
      if (Bukkit.getPluginManager().isPluginEnabled("Residence")) {
         try {
            this.sellPrice = ClaimedResidence.class.getDeclaredField("BlockSellPrice");
            this.sellPrice.setAccessible(true);
         } catch (ReflectiveOperationException var2) {
            throw new IllegalStateException("Residence refund API incompatible", var2);
         }

         instance = this;
         this.register(this);
      }
   }

   @Override
   public void disable() {
      if (instance == this) {
         instance = null;
      }

      CREDIT.remove();
   }

   public static boolean ready() {
      return instance != null;
   }

   public static ResidenceRefundGuard.CreationScope paidCreation(Player var0, String var1, double var2) {
      if (!ready()) {
         throw new IllegalStateException("Residence refund protection unavailable");
      }

      ResidenceRefundGuard.Credit var4 = CREDIT.get();
      CREDIT.set(new ResidenceRefundGuard.Credit(var0.getUniqueId(), var1, var2));
      return () -> {
         if (var4 == null) {
            CREDIT.remove();
         } else {
            CREDIT.set(var4);
         }
      };
   }

   private static double money(double var0) {
      return Double.isFinite(var0) && !(var0 <= 0.0) ? Math.floor(var0 * 100.0) / 100.0 : 0.0;
   }

   public static double nativeWorth(long var0, double var2) {
      return (long)(var0 * var2 * 100.0) / 100.0;
   }

   public static double growthRate(long var0, double var2, long var4, double var6, double var8) {
      if (var0 >= 0L && var4 > 0L && var0 <= Long.MAX_VALUE - var4 && Double.isFinite(var2) && !(var2 < 0.0)) {
         long var10 = var0 + var4;
         double var12 = nativeWorth(var0, var2);
         double var14 = Math.min(money(var6), money(var4 * Math.max(0.0, var8)));
         double var16 = var12 + var14;
         if (Double.isFinite(var16) && !(var16 < 0.0)) {
            double var18 = var16 / var10;

            for (int var20 = 0; var20 < 8 && nativeWorth(var10, var18) > var16; var20++) {
               var18 = Math.nextDown(var18);
            }

            if (nativeWorth(var10, var18) > var16) {
               throw new IllegalArgumentException("Unrepresentable refund budget");
            } else {
               return var18;
            }
         } else {
            throw new IllegalArgumentException("Invalid refund budget");
         }
      } else {
         throw new IllegalArgumentException("Invalid refund geometry");
      }
   }

   private void set(ClaimedResidence var1, double var2) {
      try {
         this.sellPrice.setDouble(var1, var2);
      } catch (IllegalAccessException var5) {
         throw new IllegalStateException("Cannot set refund cap", var5);
      }
   }

   private boolean normalPaid(Player var1) {
      return var1 != null
         && !var1.isOp()
         && !Residence.getInstance().getPermissionManager().isResidenceAdmin(var1)
         && Residence.getInstance().getConfigManager().enableEconomy();
   }

   private void update(ClaimedResidence var1, double var2, Cancellable var4, String var5) {
      double var6 = var1.getBlockSellPrice();
      if (Double.compare(var6, var2) != 0) {
         this.set(var1, var2);
         this.tasks().next(() -> {
            if (var4.isCancelled() && Double.compare(var1.getBlockSellPrice(), var2) == 0) {
               this.set(var1, var6);
            }
         });
         this.plugin.getLogger().info("领地回收保护：claim=" + var1.getName() + ", reason=" + var5 + ", old-rate=" + var6 + ", new-rate=" + var2);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void created(ResidenceCreationEvent var1) {
      if (!var1.isCancelled()) {
         ClaimedResidence var2 = var1.getResidence();
         if (var2.getParent() == null && var2.getTotalSize() > 0L) {
            Player var3 = var1.getPlayer();
            ResidenceRefundGuard.Credit var4 = CREDIT.get();
            double var5 = 0.0;
            if (var4 != null && var3 != null && var4.player.equals(var3.getUniqueId()) && var4.name.equalsIgnoreCase(var2.getName())) {
               var5 = var4.paid;
            } else if (this.normalPaid(var3) && Residence.getInstance().getConfigManager().isChargeOnCreation()) {
               var5 = var1.getPhysicalArea().getCost(PermissionGroup.getGroup(var3));
            }

            this.update(var2, growthRate(0L, 0.0, var2.getTotalSize(), var5, var2.getBlockSellPrice()), var1, "create");
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void added(ResidenceAreaAddEvent var1) {
      if (!var1.isCancelled()) {
         ClaimedResidence var2 = var1.getResidence();
         if (var2.getParent() == null && Residence.getInstance().getResidenceManager().getByName(var2.getName()) == var2) {
            long var3 = var1.getPhysicalArea().getSize();
            if (var3 > 0L) {
               Player var5 = var1.getPlayer();
               double var6 = 0.0;
               double var8 = 0.0;
               if (var5 != null) {
                  PermissionGroup var10 = PermissionGroup.getGroup(var5);
                  var8 = var10.getSellPerBlock();
                  if (this.normalPaid(var5) && Residence.getInstance().getConfigManager().isChargeOnAreaAdd()) {
                     var6 = var1.getPhysicalArea().getCost(var10);
                  }
               }

               this.update(var2, growthRate(var2.getTotalSize(), var2.getBlockSellPrice(), var3, var6, var8), var1, "area-add");
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void resized(ResidenceSizeChangeEvent var1) {
      if (!var1.isCancelled()) {
         ClaimedResidence var2 = var1.getResidence();
         long var3 = var1.getNewArea().getSize() - var1.getOldArea().getSize();
         if (var2.getParent() == null && var3 > 0L) {
            Player var5 = var1.getPlayer();
            double var6 = 0.0;
            double var8 = 0.0;
            if (var5 != null) {
               PermissionGroup var10 = PermissionGroup.getGroup(var5);
               var8 = var10.getSellPerBlock();
               if (this.normalPaid(var5) && Residence.getInstance().getConfigManager().isChargeOnExpansion()) {
                  var6 = Math.max(0.0, var1.getNewArea().getCost(var10) - var1.getOldArea().getCost(var10));
               }
            }

            this.update(var2, growthRate(var2.getTotalSize(), var2.getBlockSellPrice(), var3, var6, var8), var1, "expand");
         }
      }
   }

   public interface CreationScope extends AutoCloseable {
      @Override
      void close();
   }

   private record Credit(UUID player, String name, double paid) {
   }
}
