package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.containers.ResidencePlayer;
import com.bekvon.bukkit.residence.event.ResidenceSelectionVisualizationEvent;
import com.bekvon.bukkit.residence.permissions.PermissionGroup;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import com.bekvon.bukkit.residence.protection.CuboidArea;
import com.bekvon.bukkit.residence.selection.SelectionManager;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

public final class ResidencePricingModule extends AbstractModule implements Listener {
   private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();
   private final Set<UUID> pendingActionBars = ConcurrentHashMap.newKeySet();
   private boolean live;

   public ResidencePricingModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "residence-pricing";
   }

   @Override
   public void enable() {
      if (Bukkit.getPluginManager().isPluginEnabled("Residence")) {
         this.live = true;
         this.register(this);
      }
   }

   @Override
   public void disable() {
      this.live = false;
      this.pendingActionBars.clear();
      this.unregister(this);
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onSelectionTool(PlayerInteractEvent var1) {
      Action var2 = var1.getAction();
      if (var2 == Action.LEFT_CLICK_BLOCK || var2 == Action.RIGHT_CLICK_BLOCK) {
         if (var1.getHand() == EquipmentSlot.HAND) {
            ItemStack var3 = var1.getItem();
            if (var3 != null && SelectionManager.getTool() != null && SelectionManager.getTool().equals(var3.getType())) {
               this.scheduleActionBar(var1.getPlayer());
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onSelectionVisualization(ResidenceSelectionVisualizationEvent var1) {
      if (!var1.isShortShow()) {
         this.scheduleActionBar(var1.getPlayer());
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onResidenceUtilityCommand(PlayerCommandPreprocessEvent var1) {
      String[] var2 = var1.getMessage().trim().split("\\s+");
      if (var2.length >= 2 && isResidenceLabel(var2[0])) {
         String var3 = var2[1].toLowerCase(Locale.ROOT);
         Player var4 = var1.getPlayer();
         if (var3.equals("price")) {
            var1.setCancelled(true);
            this.sendSelectionQuote(var4);
         } else if (var3.equals("worth")) {
            var1.setCancelled(true);
            this.sendResidenceWorth(var4, var2.length >= 3 ? var2[2] : null);
         }
      }
   }

   private static boolean isResidenceLabel(String var0) {
      String var1 = var0.startsWith("/") ? var0.substring(1) : var0;
      int var2 = var1.indexOf(58);
      if (var2 >= 0) {
         var1 = var1.substring(var2 + 1);
      }

      return var1.equalsIgnoreCase("res") || var1.equalsIgnoreCase("residence");
   }

   private void sendSelectionQuote(Player var1) {
      Residence var2 = Residence.getInstance();
      if (var2 != null && var2.isEnabled()) {
         String var3 = this.quote(var1, var2);
         if (var3 == null) {
            var1.sendMessage("§e请先选择 A、B 两点。");
         } else {
            var1.sendMessage(var3);
            CuboidArea var4 = var2.getSelectionManager().getSelectionCuboid(var1);
            Location var5 = var4.getLowLocation();
            Location var6 = var4.getHighLocation();
            var1.sendMessage("§7选区边界 X/Z：(" + var5.getBlockX() + ", " + var5.getBlockZ() + ") 至 (" + var6.getBlockX() + ", " + var6.getBlockZ() + ")；包含两端方块。");
         }
      } else {
         var1.sendMessage("§cResidence 当前不可用。");
      }
   }

   private void sendResidenceWorth(Player var1, String var2) {
      Residence var3 = Residence.getInstance();
      if (var3 != null && var3.isEnabled()) {
         ClaimedResidence var4 = var2 != null && !var2.isBlank()
            ? var3.getResidenceManager().getByName(var2)
            : var3.getResidenceManager().getByLoc(var1.getLocation());
         if (var4 != null) {
            var1.sendMessage("§e按现价重建估值：§6" + number(var4.getWorthByOwner()) + " §e狗头币；删除回收：§6" + number(var4.getWorth()) + " §e狗头币");
         } else {
            var1.sendMessage(var2 != null && !var2.isBlank() ? "§c没有找到领地：" + var2 : "§c你当前不在领地内。用法：/res worth <领地名>");
         }
      } else {
         var1.sendMessage("§cResidence 当前不可用。");
      }
   }

   private void scheduleActionBar(Player var1) {
      UUID var2 = var1.getUniqueId();
      if (this.live && this.pendingActionBars.add(var2)) {
         this.tasks().next(() -> {
            this.pendingActionBars.remove(var2);
            if (this.live && var1.isOnline()) {
               Residence var3 = Residence.getInstance();
               if (var3 != null && var3.isEnabled() && var3.getConfigManager().useActionBarOnSelection()) {
                  String var4 = this.quote(var1, var3);
                  if (var4 != null) {
                     var1.sendActionBar(LEGACY.deserialize(var4));
                  }
               }
            }
         });
      }
   }

   private String quote(Player var1, Residence var2) {
      SelectionManager var3 = var2.getSelectionManager();
      if (var3 != null && var3.hasPlacedBoth(var1)) {
         CuboidArea var4 = var3.getSelectionCuboid(var1);
         if (var4 == null) {
            return null;
         } else {
            ResidencePlayer var5 = var2.getPlayerManager().getResidencePlayer(var1);
            if (var5 != null && var5.getGroup() != null) {
               PermissionGroup var6 = var5.getGroup();
               long var7 = (long)var4.getXSize() * var4.getZSize();
               String var9 = SelectionManager.isNoCostForYBlocks()
                  ? "地面面积 " + var4.getXSize() + "×" + var4.getZSize() + " = " + var7 + " 格"
                  : "体积 " + var4.getSize() + " 格（当前按高度收费）";
               return "§e" + var9 + "，单价 " + number(var6.getCostPerBlock()) + "，费用 " + number(var4.getCost(var6)) + " 狗头币";
            } else {
               return null;
            }
         }
      } else {
         return null;
      }
   }

   private static String number(double var0) {
      return !Double.isFinite(var0) ? "0" : BigDecimal.valueOf(var0).stripTrailingZeros().toPlainString();
   }
}
