package cn.dogserver.experience;

import cn.dogserver.buyback.ShulkerBuyback;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.EditableMessages;
import com.economyshop.EconomyShopPlugin;
import com.economyshop.gui.shop.CategoryBrowseHolder;
import com.economyshop.model.ShopCategory;
import com.economyshop.model.ShopItem;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

public final class CageShop implements Listener {
   private static final Set<Inventory> screens = Collections.newSetFromMap(new WeakHashMap<>());
   private static final Map<UUID, Integer> sellPages = new HashMap<>();

   private static String price() {
      DogServerCore var0 = (DogServerCore)Bukkit.getPluginManager().getPlugin("DogServerCore");
      return BigDecimal.valueOf(Math.max(0.0, var0.configFiles().module("gameplay").getDouble("creature-transport.price", 200.0)))
         .stripTrailingZeros()
         .toPlainString();
   }

   private static boolean category(ShopCategory var0) {
      return var0 != null
         && (
            var0.getName().equalsIgnoreCase("misc")
               || ChatColor.stripColor(var0.getDisplayName().replace('&', '§')).contains(EditableMessages.text("杂项", "shop.category-887d938275c7"))
         );
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void open(InventoryOpenEvent var1) {
      if (var1.getInventory().getHolder(false) instanceof CategoryBrowseHolder var2) {
         EconomyShopPlugin var7 = (EconomyShopPlugin)Bukkit.getPluginManager().getPlugin("EconomyShop");
         if (var7 == null || !category(var7.getCategoryManager().getCategory(var2.getCategoryId())) || var2.getItemIndex(44) >= 0) {
            return;
         }

         ItemStack var4 = new ItemStack(Material.IRON_BARS);
         ItemMeta var5 = var4.getItemMeta();
         var5.setDisplayName(EditableMessages.text("§6生物运输笼", "shop.open-d59b42f32d7b"));
         String var6 = price();
         var5.setLore(
            List.of(
               EditableMessages.format("shop.open-c4432d544249", "§e空笼价格：{0} 狗头币", new Object[]{var6}),
               EditableMessages.text("§7点击购买一个空笼", "shop.open-befb988487fe")
            )
         );
         var4.setItemMeta(var5);
         var1.getInventory().setItem(44, var4);
         screens.add(var1.getInventory());
      }
   }

   @EventHandler(priority = EventPriority.LOWEST)
   public void click(InventoryClickEvent var1) {
      if (var1.getRawSlot() == 44 && screens.contains(var1.getView().getTopInventory())) {
         var1.setCancelled(true);
         if (var1.getWhoClicked() instanceof Player var2 && ExperienceMenus.authenticated(var2)) {
            Inventory var5 = var1.getView().getTopInventory();
            Plugin var4 = Bukkit.getPluginManager().getPlugin("DogServerCore");
            Bukkit.getScheduler().runTask(var4, () -> {
               if (var2.isOnline() && var2.getOpenInventory().getTopInventory() == var5 && ExperienceMenus.authenticated(var2)) {
                  var2.closeInventory();
                  var2.performCommand("creaturecage buy 1");
               }
            });
         }
      }
   }

   public static void bedrockItems(Object var0, Player var1, ShopCategory var2, int var3) {
      EconomyShopPlugin var4 = (EconomyShopPlugin)ExperienceMenus.field(var0, "shop");
      List var5 = var4.getShopItemManager()
         .getItemsByCategory(var2.getId())
         .stream()
         .filter(ShopItem::isEnabled)
         .filter(var2x -> (Boolean)ExperienceMenus.call(var0, "allowed", new Class[]{Player.class, String.class}, var1, var2x.getPermission()))
         .toList();
      int var6 = Math.max(1, (var5.size() + 17) / 18);
      int var7 = Math.max(0, Math.min(var3, var6 - 1));
      ArrayList var8 = new ArrayList();
      ArrayList var9 = new ArrayList();
      ArrayList<Runnable> var10 = new ArrayList();

      for (ShopItem var12 : (java.lang.Iterable<ShopItem>) var5.subList(var7 * 18, Math.min(var5.size(), var7 * 18 + 18))) {
         var8.add((String)ExperienceMenus.call(var0, "name", new Class[]{ShopItem.class}, var12));
         var9.add(var12.getMaterial());
         var10.add(
            () -> ExperienceMenus.call(var0, "openItem", new Class[]{Player.class, ShopCategory.class, ShopItem.class, int.class}, var1, var2, var12, var7)
         );
      }

      if (category(var2)) {
         String var13 = price();
         var8.add(EditableMessages.format("shop.bedrockItems-f2717e0436ae", "生物运输笼\n空笼价格：{0} 狗头币", new Object[]{var13}));
         var9.add(Material.IRON_BARS);
         var10.add(() -> {
            var1.performCommand("creaturecage buy 1");
            bedrockItems(var0, var1, var2, var7);
         });
      }

      if (var7 > 0) {
         var8.add(EditableMessages.text("上一页", "shop.bedrockItems-c9b9ae7a6144"));
         var9.add(Material.PAPER);
         var10.add(() -> bedrockItems(var0, var1, var2, var7 - 1));
      }

      if (var7 + 1 < var6) {
         var8.add(EditableMessages.text("下一页", "shop.bedrockItems-8a8542f69648"));
         var9.add(Material.PAPER);
         var10.add(() -> bedrockItems(var0, var1, var2, var7 + 1));
      }

      var8.add(EditableMessages.text("返回分类", "shop.bedrockItems-44f94ef284cf"));
      var9.add(Material.BARRIER);
      var10.add(() -> ExperienceMenus.call(var0, "openCategories", new Class[]{Player.class}, var1));
      String var10001 = (String)ExperienceMenus.call(var0, "clean", new Class[]{String.class}, var2.getDisplayName());
      int var10002 = var7 + 1;
      int var15 = var6;
      int var14 = var10002;
      ExperienceMenus.menu(
         var1, var10001, EditableMessages.format("shop.bedrockItems-2b66597495f3", "第 {0}/{1} 页，点击商品查看价格", new Object[]{var14, var15}), var8, var9, var10
      );
   }

   public static void bedrockSell(Object var0, Player var1) {
      bedrockSell(var0, var1, sellPages.getOrDefault(var1.getUniqueId(), 0));
   }

   private static void bedrockSell(Object var0, Player var1, int var2) {
      EconomyShopPlugin var3 = (EconomyShopPlugin)ExperienceMenus.field(var0, "shop");
      LinkedHashMap<Material, Integer> var4 = new LinkedHashMap();

      for (ItemStack var8 : var1.getInventory().getStorageContents()) {
         if (var8 != null && !var8.getType().isAir() && var8.getType() != Material.CLOCK && var8.isSimilar(new ItemStack(var8.getType()))) {
            var4.merge(var8.getType(), var8.getAmount(), Integer::sum);
         }
      }

      ArrayList var18 = new ArrayList();

      for (Material var21 : (java.lang.Iterable<Material>) var4.keySet()) {
         ShopItem var23 = var3.getShopItemManager().getItemByMaterial(var21);
         if (var23 != null
            && var23.isEnabled()
            && (Boolean)ExperienceMenus.call(var0, "allowed", new Class[]{Player.class, String.class}, var1, var23.getPermission())
            && ((BigDecimal)ExperienceMenus.call(var0, "sellPrice", new Class[]{Player.class, ShopItem.class, int.class}, var1, var23, 1)).signum() > 0) {
            var18.add(var23);
         }
      }

      int var20 = Math.max(1, (var18.size() + 17) / 18);
      int var22 = Math.max(0, Math.min(var2, var20 - 1));
      sellPages.put(var1.getUniqueId(), var22);
      ArrayList var24 = new ArrayList();
      ArrayList var9 = new ArrayList();
      ArrayList<Runnable> var10 = new ArrayList();

      for (ShopItem var12 : (java.lang.Iterable<ShopItem>) var18.subList(var22 * 18, Math.min(var18.size(), var22 * 18 + 18))) {
         int var13 = (Integer)var4.get(var12.getMaterial());
         String var10001 = String.valueOf(ExperienceMenus.call(var0, "name", new Class[]{ShopItem.class}, var12));
         int var15 = var13;
         String var14 = var10001;
         var24.add(EditableMessages.format("shop.bedrockSell-073de3cf8e10", "{0} × {1}\n点击确认出售", new Object[]{var14, var15}));
         var9.add(var12.getMaterial());
         var10.add(
            () -> ExperienceMenus.call(
               var0, "confirmSell", new Class[]{Player.class, ShopCategory.class, ShopItem.class, int.class, int.class}, var1, null, var12, var22, var13
            )
         );
      }

      var24.add(EditableMessages.text("一键出售，包含背包和所有潜影盒", "shop.bedrockSell-cfc23cc9dda2"));
      var9.add(Material.SHULKER_BOX);
      var10.add(() -> {
         if (!ShulkerBuyback.openAll(var1)) {
            var1.sendMessage(EditableMessages.text("§e请先手持需要回收内容物的潜影盒。", "shop.lambda_bedrockSell_1-fe52ef42ce6b"));
            bedrockSell(var0, var1, var22);
         }
      });
      if (var22 > 0) {
         var24.add(EditableMessages.text("上一页", "shop.bedrockSell-c9b9ae7a6144"));
         var9.add(Material.PAPER);
         var10.add(() -> bedrockSell(var0, var1, var22 - 1));
      }

      if (var22 + 1 < var20) {
         var24.add(EditableMessages.text("下一页", "shop.bedrockSell-8a8542f69648"));
         var9.add(Material.PAPER);
         var10.add(() -> bedrockSell(var0, var1, var22 + 1));
      }

      var24.add(EditableMessages.text("返回商店", "shop.bedrockSell-e598d3980853"));
      var9.add(Material.BARRIER);
      var10.add(() -> ExperienceMenus.call(var0, "openMain", new Class[]{Player.class}, var1));
      int var25 = var22 + 1;
      int var17 = var20;
      int var16 = var25;
      ExperienceMenus.menu(
         var1,
         EditableMessages.format("shop.bedrockSell-71e1c2152381", "出售物品 {0}/{1}", new Object[]{var16, var17}),
         EditableMessages.text("从背包选择需要出售的普通物品。特殊物品和钟表不参与回收。", "shop.bedrockSell-44224f9279c9"),
         var24,
         var9,
         var10
      );
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      sellPages.remove(var1.getPlayer().getUniqueId());
   }
}
