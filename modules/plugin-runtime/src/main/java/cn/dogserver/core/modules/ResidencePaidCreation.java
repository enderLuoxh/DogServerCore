package cn.dogserver.core.modules;

import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.containers.ResidencePlayer;
import com.bekvon.bukkit.residence.protection.CuboidArea;
import com.bekvon.bukkit.residence.selection.SelectionManager;
import java.util.logging.Level;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

public final class ResidencePaidCreation {
   private static final String COMMAND = "res create ";

   private ResidencePaidCreation() {
   }

   public static boolean execute(Player var0, String var1) {
      if (var0 != null && var1 != null && var1.startsWith("res create ")) {
         if (var0.isOp()) {
            return var0.performCommand(var1);
         }

         String var2 = var1.substring("res create ".length()).trim();
         if (!var2.matches("[\\p{L}\\p{N}_-]{1,24}")) {
            var0.sendMessage("§c领地名称无效，创建已取消。");
            return true;
         }

         Residence var3 = Residence.getInstance();
         if (var3 != null && var3.isEnabled()) {
            SelectionManager var4 = var3.getSelectionManager();
            if (var4 != null && var4.hasPlacedBoth(var0)) {
               CuboidArea var5 = var4.getSelectionCuboid(var0);
               ResidencePlayer var6 = var3.getPlayerManager().getResidencePlayer(var0);
               if (var5 != null && var6 != null && var6.getGroup() != null) {
                  if (var3.getResidenceManager().getByName(var2) != null) {
                     var0.sendMessage("§c这个领地名称已经被使用，请换一个名称。");
                     return true;
                  }

                  double var7 = var5.getCost(var6.getGroup());
                  if (Double.isFinite(var7) && !(var7 <= 0.0)) {
                     RegisteredServiceProvider var9 = Bukkit.getServicesManager().getRegistration(Economy.class);
                     Economy var10 = var9 == null ? null : (Economy)var9.getProvider();
                     if (var10 == null) {
                        var0.sendMessage("§c领地经济服务暂不可用，创建已取消，未扣费。");
                        return true;
                     }

                     if (!var10.has(var0, var7)) {
                        var0.sendMessage("§c狗头币不足，主领地需要 " + var7 + " 狗头币。");
                        return true;
                     }

                     if (!ResidenceRefundGuard.ready()) {
                        var0.sendMessage("§c领地回收保护尚未就绪，创建已取消，未扣费。");
                        return true;
                     }

                     EconomyResponse var11 = var10.withdrawPlayer(var0, var7);
                     if (var11 != null && var11.transactionSuccess()) {
                        boolean var12 = false;

                        try (ResidenceRefundGuard.CreationScope var13 = ResidenceRefundGuard.paidCreation(var0, var2, var7)) {
                           var12 = var3.getResidenceManager().addResidence(var0, var2, false, false);
                        } catch (RuntimeException | LinkageError var20) {
                           Bukkit.getLogger().log(Level.SEVERE, "[DogServerCore] 创建领地异常，请检查是否已经创建：player=" + var0.getName(), var20);

                           try {
                              var12 = var3.getResidenceManager().getByName(var2) != null;
                           } catch (RuntimeException | LinkageError var16) {
                              Bukkit.getLogger()
                                 .log(
                                    Level.SEVERE,
                                    "[DogServerCore] 无法确认创建结果，保留扣款等待人工核对：player=" + var0.getName() + ", claim=" + var2 + ", amount=" + var7,
                                    var16
                                 );
                              var0.sendMessage("§c领地创建状态不明，请联系管理员核对。系统已保留交易记录。");
                              return true;
                           }
                        }

                        if (var12) {
                           var0.sendMessage("§a主领地创建成功，已扣除 " + var7 + " 狗头币（按 X×Z 面积计费）。");
                           Bukkit.getLogger().info("[DogServerCore] 主领地付费创建：player=" + var0.getName() + ", claim=" + var2 + ", cost=" + var7);
                           return true;
                        }

                        try {
                           EconomyResponse var22 = var10.depositPlayer(var0, var7);
                           if (var22 != null && var22.transactionSuccess()) {
                              var0.sendMessage("§e领地创建未完成，已退还 " + var7 + " 狗头币。");
                           } else {
                              Bukkit.getLogger().severe("[DogServerCore] 领地创建失败，退款失败，请人工补偿：player=" + var0.getName() + ", amount=" + var7);
                              var0.sendMessage("§c领地创建失败，自动退款异常，请联系管理员核对 " + var7 + " 狗头币。");
                           }
                        } catch (RuntimeException var18) {
                           Bukkit.getLogger().log(Level.SEVERE, "[DogServerCore] 领地创建失败且退款异常，请人工补偿：player=" + var0.getName() + ", amount=" + var7, var18);
                           var0.sendMessage("§c领地创建失败，自动退款异常，请联系管理员。");
                        }

                        return true;
                     } else {
                        var0.sendMessage("§c领地付款失败，创建已取消。");
                        return true;
                     }
                  } else {
                     var0.sendMessage("§c领地价格配置异常，禁止免费创建，请联系管理员。");
                     Bukkit.getLogger().severe("[DogServerCore] 无效的领地购买价格：player=" + var0.getName() + ", cost=" + var7);
                     return true;
                  }
               } else {
                  var0.sendMessage("§c领地选区或权限组无效，禁止免费创建。");
                  return true;
               }
            } else {
               var0.sendMessage("§c请先设置领地 A、B 两个选区点。");
               return true;
            }
         } else {
            var0.sendMessage("§cResidence 尚未就绪，创建已取消。");
            return true;
         }
      } else {
         return var0 != null && var1 != null && var0.performCommand(var1);
      }
   }
}
