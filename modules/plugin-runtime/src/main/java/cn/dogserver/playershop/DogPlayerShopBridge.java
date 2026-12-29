package cn.dogserver.playershop;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.ModuleRegistry;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import com.bekvon.bukkit.residence.api.ResidenceApi;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import com.ghostchu.quickshop.QuickShop;
import com.ghostchu.quickshop.api.QuickShopAPI;
import com.ghostchu.quickshop.api.event.economy.ShopPurchaseEvent;
import com.ghostchu.quickshop.api.event.economy.ShopSuccessPurchaseEvent;
import com.ghostchu.quickshop.api.event.management.ShopCreateEvent;
import com.ghostchu.quickshop.api.shop.Shop;
import com.ghostchu.quickshop.api.shop.meta.ShopMeta;
import com.ghostchu.quickshop.shade.tne.menu.core.compatibility.MenuPlayer;
import com.ghostchu.quickshop.shade.tne.menu.core.manager.MenuManager;
import com.ghostchu.quickshop.shade.tne.menu.core.viewer.MenuViewer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class DogPlayerShopBridge extends LegacyPluginAdapter implements Listener {
   private static final int BEDROCK_SHOPS_PER_PAGE = 8;
   private final Set<String> allowedWorlds = new HashSet<>();
   private final Set<Material> blockedMaterials = new HashSet<>();
   private final Map<UUID, DogPlayerShopBridge.PendingShopReopen> pendingShopReopens = new ConcurrentHashMap<>();
   private boolean requireOwnResidence;
   private JavaShopSignRenderOptimizer renderOptimizer;

   public DogPlayerShopBridge(DogServerCore var1) {
      super(var1, "DogPlayerShopBridge", "features.player-shops", "data/player-shops");
   }

   @Override
   public void onEnable() {
      this.importLegacyFolderIfEmpty("DogPlayerShopBridge");
      this.saveDefaultConfig();
      this.loadSettings();
      this.getServer().getPluginManager().registerEvents(this, this);
      this.renderOptimizer = new JavaShopSignRenderOptimizer(this);
      this.renderOptimizer.enable();
      this.getLogger().info("[玩家箱子商店适配] 已启用：家园服、Residence、基岩原生表单与特殊物品保护。 ");
   }

   @Override
   public void onDisable() {
      this.pendingShopReopens.clear();
      if (this.renderOptimizer != null) {
         this.renderOptimizer.disable();
         this.renderOptimizer = null;
      }
   }

   private void loadSettings() {
      this.reloadConfig();
      this.allowedWorlds.clear();

      for (String var2 : this.getConfig().getStringList("allowed-worlds")) {
         this.allowedWorlds.add(var2.toLowerCase(Locale.ROOT));
      }

      this.requireOwnResidence = this.getConfig().getBoolean("require-own-residence", true);
      this.blockedMaterials.clear();

      for (String var5 : this.getConfig().getStringList("blocked-materials")) {
         Material var3 = Material.matchMaterial(var5);
         if (var3 != null) {
            this.blockedMaterials.add(var3);
         } else {
            this.getLogger().warning("无法识别的屏蔽物品：" + var5);
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onShopCreate(ShopCreateEvent var1) {
      if (var1.phase().cancellable()) {
         Player var2 = var1.user().getBukkitPlayer().orElse(null);
         if (var2 != null && !var2.hasPermission("dogplayershop.bypass")) {
            Location var3 = var1.location();
            String var4 = this.validateCreation(var2, var3, var1.shop().orElse(null));
            if (var4 != null) {
               var1.setCancelled(true, Component.text(var4));
               var2.sendMessage("§6[玩家商店] §c" + var4);
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onShopTrade(ShopPurchaseEvent var1) {
      Location var2 = (Location)var1.getShop().getLocation();
      if (var2.getWorld() != null && !this.isAllowedWorld(var2.getWorld().getName())) {
         var1.setCancelled(true, Component.text("该地图不允许玩家箱子商店交易。"));
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onShopTradeForReopen(ShopPurchaseEvent var1) {
      Player var2 = var1.getPurchaser() == null ? null : var1.getPurchaser().getBukkitPlayer().orElse(null);
      if (var2 != null && !this.isBedrock(var2)) {
         this.queueShopReopen(var2, var1.getShop());
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onShopTradeSuccess(ShopSuccessPurchaseEvent var1) {
      Player var2 = var1.getPurchaser() == null ? null : var1.getPurchaser().getBukkitPlayer().orElse(null);
      if (var2 != null && !this.isBedrock(var2)) {
         this.queueShopReopen(var2, var1.getShop());
      }
   }

   private void queueShopReopen(Player var1, Shop var2) {
      if (var2 != null) {
         Location var3;
         try {
            var3 = (Location)var2.getLocation();
         } catch (Throwable var6) {
            return;
         }

         if (var3 != null && var3.getWorld() != null && this.isAllowedWorld(var3.getWorld().getName())) {
            UUID var4 = var1.getUniqueId();
            DogPlayerShopBridge.PendingShopReopen var5 = new DogPlayerShopBridge.PendingShopReopen(var2);
            this.pendingShopReopens.put(var4, var5);
            this.scheduleShopReopen(var4, var5, 8L);
         }
      }
   }

   private void scheduleShopReopen(UUID var1, DogPlayerShopBridge.PendingShopReopen var2, long var3) {
      Bukkit.getScheduler().runTaskLater(this, () -> {
         if (this.pendingShopReopens.remove(var1, var2)) {
            Player var3x = Bukkit.getPlayer(var1);
            if (var3x != null && var3x.isOnline() && !this.isBedrock(var3x)) {
               Location var4;
               try {
                  var4 = (Location)var2.shop().getLocation();
               } catch (Throwable var7) {
                  return;
               }

               if (var4 != null && var4.getWorld() != null && var3x.getWorld() == var4.getWorld() && !(var3x.getLocation().distanceSquared(var4) > 64.0)) {
                  try {
                     this.openQuickShopTrade(var3x, var2.shop());
                  } catch (Throwable var6) {
                  }
               }
            }
         }
      }, var3);
   }

   private void openQuickShopTrade(Player var1, Shop var2) {
      MenuViewer var3 = new MenuViewer(var1.getUniqueId());
      var3.addData("SHOP_ID", var2.getShopId());
      MenuManager.instance().addViewer(var3);
      MenuPlayer var4 = QuickShop.getInstance().createMenuPlayer(var1);
      MenuManager.instance().open("qs:trade", 1, var4);
   }

   private String validateCreation(Player var1, Location var2, Shop var3) {
      if (var2.getWorld() != null && this.isAllowedWorld(var2.getWorld().getName())) {
         if (var3 != null && var3.getItem() != null && this.blockedMaterials.contains(var3.getItem().getType())) {
            return "该物品属于服务器特殊物品，不能创建玩家商店。";
         }

         if (this.requireOwnResidence) {
            ClaimedResidence var4 = ResidenceApi.getResidenceManager().getByLoc(var2);
            if (var4 == null) {
               return "请先在这里创建自己的 Residence 领地，再开箱子商店。";
            }

            if (!var4.isOwner(var1)) {
               return "只能在你本人拥有的 Residence 领地内创建箱子商店。";
            }
         }

         return null;
      } else {
         return "玩家箱子商店只能在家园服创建。";
      }
   }

   private boolean isAllowedWorld(String var1) {
      return this.allowedWorlds.contains(var1.toLowerCase(Locale.ROOT));
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (!(var1 instanceof Player var5)) {
         var1.sendMessage("该命令只能由玩家使用。");
         return true;
      } else if (var4.length > 0 && (var4[0].equalsIgnoreCase("signs") || var4[0].equalsIgnoreCase("sign") || var4[0].equals("牌子"))) {
         if (this.renderOptimizer == null) {
            var5.sendMessage("§6[告示牌性能] §c告示牌渲染优化当前不可用。");
            return true;
         }

         boolean var6;
         if (var4.length < 2 || var4[1].equalsIgnoreCase("toggle")) {
            var6 = this.renderOptimizer.toggleRenderingMode(var5);
         } else if (var4[1].equalsIgnoreCase("all") || var4[1].equalsIgnoreCase("full") || var4[1].equals("全部")) {
            var6 = true;
            this.renderOptimizer.setFullRendering(var5, true);
         } else if (!var4[1].equalsIgnoreCase("focus") && !var4[1].equalsIgnoreCase("aim") && !var4[1].equals("准星")) {
            if (!var4[1].equalsIgnoreCase("status")) {
               var5.sendMessage("§6[告示牌性能] §e用法：/playershop signs [focus|all|status]");
               return true;
            }

            var6 = this.renderOptimizer.isFullRendering(var5);
         } else {
            var6 = false;
            this.renderOptimizer.setFullRendering(var5, false);
         }

         var5.sendMessage(var6 ? "§6[告示牌] §a当前为高性能模式，全部告示牌文字正常显示，进服不再提示。" : "§6[告示牌] §a当前为低性能模式（默认），5格内显示告示牌文字，超过6格隐藏。");
         return true;
      } else if (var4.length > 0 && var4[0].equalsIgnoreCase("reload")) {
         if (!var5.hasPermission("dogplayershop.admin")) {
            var5.sendMessage("§c你没有权限重载玩家商店适配配置。");
            return true;
         }

         this.loadSettings();
         if (this.renderOptimizer != null) {
            this.renderOptimizer.reload();
         }

         var5.sendMessage("§a玩家箱子商店适配配置已重载。");
         return true;
      } else {
         if (this.isBedrock(var5) && ModuleRegistry.hasCumulus(getClass().getClassLoader())) {
            new BedrockForms(this).openBedrockMain(var5);
         } else {
            this.openJavaBrowser(var5, 0);
         }

         return true;
      }
   }

   private void openJavaBrowser(Player var1, int var2) {
      var1.closeInventory();
      var1.sendMessage("§6[玩家商店] §7正在读取营业中的箱子商店……");
      ArrayList<Shop> var3 = new ArrayList();

      try {
         for (Shop var5 : QuickShopAPI.getInstance().getShopManager().getAllShops()) {
            Location var6 = (Location)var5.getLocation();
            if (var6 != null
               && var6.getWorld() != null
               && this.isAllowedWorld(var6.getWorld().getName())
               && ShopBrowseGuard.visible(var5)
               && !var5.isFrozen()
               && var5.getItem() != null
               && !var5.getItem().getType().isAir()) {
               var3.add(var5);
            }
         }

         var3.sort(Comparator.comparingLong(ShopMeta::getShopId));
      } catch (Throwable var7) {
         this.getLogger().warning("读取 QuickShop 商店列表失败：" + var7.getMessage());
      }

      this.renderJavaBrowser(var1, var3, var2);
   }

   private void renderJavaBrowser(Player var1, List<Shop> var2, int var3) {
      if (var1.isOnline()) {
         int var4 = Math.max(1, (var2.size() + 44) / 45);
         int var5 = Math.max(0, Math.min(var3, var4 - 1));
         DogPlayerShopBridge.JavaShopHolder var6 = new DogPlayerShopBridge.JavaShopHolder(var2, var5);
         Inventory var7 = Bukkit.createInventory(var6, 54, Component.text("玩家箱子商店  " + (var5 + 1) + "/" + var4, NamedTextColor.GOLD));
         var6.inventory = var7;
         int var8 = var5 * 45;
         int var9 = Math.min(var8 + 45, var2.size());

         for (int var10 = var8; var10 < var9; var10++) {
            Shop var11 = (Shop)var2.get(var10);
            ItemStack var12 = var11.getItem().clone();
            var12.setAmount(1);
            ItemMeta var13 = var12.getItemMeta();
            if (var13 != null) {
               Location var14 = (Location)var11.getLocation();
               String var15 = var11.getOwner() == null ? "未知" : var11.getOwner().getDisplay();
               var13.lore(
                  List.of(
                     Component.text("店主：" + var15, NamedTextColor.GRAY),
                     Component.text("价格：" + formatPrice(var11.getPrice()) + " 狗头币", NamedTextColor.YELLOW),
                     Component.text(var11.isBuying() ? "类型：收购店" : "类型：出售店", var11.isBuying() ? NamedTextColor.AQUA : NamedTextColor.GREEN),
                     Component.text(
                        "库存：" + (var11.isUnlimited() ? "无限" : ShopBrowseGuard.stockText(ShopBrowseGuard.clamp(0, ShopBrowseGuard.stock(var11)))),
                        NamedTextColor.GRAY
                     ),
                     Component.text(
                        "位置：" + var14.getWorld().getName() + "  " + var14.getBlockX() + ", " + var14.getBlockY() + ", " + var14.getBlockZ(),
                        NamedTextColor.DARK_GRAY
                     ),
                     Component.text("点击传送到该商店", NamedTextColor.GOLD)
                  )
               );
               var12.setItemMeta(var13);
            }

            var7.setItem(var10 - var8, var12);
         }

         if (var2.isEmpty()) {
            var7.setItem(22, this.menuItem(Material.BARRIER, "暂无营业中的玩家商店", NamedTextColor.RED, "玩家需要先在本人家园领地内创建箱子商店。"));
         }

         if (var5 > 0) {
            var7.setItem(45, this.menuItem(Material.ARROW, "上一页", NamedTextColor.YELLOW, "点击查看上一页"));
         }

         var7.setItem(49, this.menuItem(Material.COMPASS, "刷新商店", NamedTextColor.AQUA, "重新读取营业中的商店"));
         var7.setItem(50, this.menuItem(Material.BARRIER, "关闭", NamedTextColor.RED, "关闭玩家商店"));
         if (var5 + 1 < var4) {
            var7.setItem(53, this.menuItem(Material.ARROW, "下一页", NamedTextColor.YELLOW, "点击查看下一页"));
         }

         var1.openInventory(var7);
      }
   }

   private ItemStack menuItem(Material var1, String var2, NamedTextColor var3, String var4) {
      ItemStack var5 = new ItemStack(var1);
      ItemMeta var6 = var5.getItemMeta();
      if (var6 != null) {
         var6.displayName(Component.text(var2, var3));
         var6.lore(List.of(Component.text(var4, NamedTextColor.GRAY)));
         var5.setItemMeta(var6);
      }

      return var5;
   }

   private static String formatPrice(double var0) {
      return Math.rint(var0) == var0 ? Long.toString((long)var0) : String.format(Locale.ROOT, "%.2f", var0);
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onJavaShopBrowserClick(InventoryClickEvent var1) {
      if (var1.getInventory().getHolder(false) instanceof DogPlayerShopBridge.JavaShopHolder var2) {
         var1.setCancelled(true);
         if (var1.getWhoClicked() instanceof Player var10 && var1.getClickedInventory() == var1.getView().getTopInventory()) {
            int var11 = var1.getRawSlot();
            if (var11 == 45 && var2.page > 0) {
               this.openJavaBrowser(var10, var2.page - 1);
            } else if (var11 == 49) {
               this.openJavaBrowser(var10, var2.page);
            } else if (var11 == 50) {
               var10.closeInventory();
            } else {
               int var5 = Math.max(1, (var2.shops.size() + 44) / 45);
               if (var11 == 53 && var2.page + 1 < var5) {
                  this.openJavaBrowser(var10, var2.page + 1);
               } else if (var11 >= 0 && var11 < 45) {
                  int var6 = var2.page * 45 + var11;
                  if (var6 < var2.shops.size()) {
                     Shop var7 = var2.shops.get(var6);
                     Location var8 = (Location)var7.getLocation();
                     if (var8 != null && var8.getWorld() != null && ShopBrowseGuard.visible(var7)) {
                        Location var9 = var8.clone().add(0.5, 1.1, 0.5);
                        var10.closeInventory();
                        var10.teleportAsync(var9).thenAccept(var2x -> Bukkit.getScheduler().runTask(this, () -> {
                           if (var2x) {
                              var10.sendMessage("§6[玩家商店] §a已传送到商店，点击箱子或商店牌交易。");
                           } else {
                              var10.sendMessage("§6[玩家商店] §c传送失败，请稍后重试。");
                           }
                        }));
                     } else {
                        var10.sendMessage("§6[玩家商店] §c该商店已经失效，请刷新列表。");
                     }
                  }
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onJavaShopBrowserDrag(InventoryDragEvent var1) {
      if (var1.getInventory().getHolder(false) instanceof DogPlayerShopBridge.JavaShopHolder) {
         var1.setCancelled(true);
      }
   }

   private boolean isBedrock(Player var1) {
      try {
         return Bukkit.getPluginManager().isPluginEnabled("floodgate") && FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (Throwable var3) {
         return false;
      }
   }

   // Keep optional Cumulus response types out of the Bukkit listener's method table.
   private static final class BedrockForms {
      private final DogPlayerShopBridge owner;

      private BedrockForms(DogPlayerShopBridge owner) {
         this.owner = owner;
      }

      private void openBedrockMain(Player var1) {
         Builder var2 = SimpleForm.builder()
            .title("§6§l玩家箱子商店")
            .content("§7玩家可以在自己的家园领地内开店。\n§f创建费：§e20 狗头币 §8| §f交易税：§e3%\n§f普通玩家最多：§e20 个商店")
            .button("§a浏览玩家商店\n§7查看正在营业的商品", Type.PATH, "textures/blocks/chest_front")
            .button("§b搜索附近商品\n§7输入物品英文 ID 或名称", Type.PATH, "textures/items/compass_item")
            .button("§e我的商店记录\n§7查看本人商店交易", Type.PATH, "textures/items/book_normal")
            .button("§6创建商店教程\n§7出售店与收购店", Type.PATH, "textures/items/paper")
            .button("§7返回上一页", Type.PATH, "textures/blocks/barrier");
         var2.validResultHandler(var2x -> Bukkit.getScheduler().runTask(owner, () -> {
            switch (var2x.clickedButtonId()) {
               case 0:
                  this.openBedrockBrowser(var1, 0, "");
                  break;
               case 1:
                  this.openBedrockSearch(var1);
                  break;
               case 2:
                  var1.performCommand("qs history owned");
                  break;
               case 3:
                  this.openBedrockTutorial(var1);
                  break;
               case 4:
                  var1.performCommand("dgeysermenu open economy");
            }
         }));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var2.build());
      }

      private void openBedrockSearch(Player var1) {
         org.geysermc.cumulus.form.CustomForm.Builder var2 = CustomForm.builder()
            .title("§b搜索附近商品")
            .label("§7搜索家园服附近正在营业的箱子商店。中文无法匹配时，请输入物品英文 ID，例如 diamond、stone。")
            .input("§f物品名称或 ID", "例如 diamond", "");
         var2.validResultHandler(var2x -> Bukkit.getScheduler().runTask(owner, () -> {
            String var3 = var2x.asInput(1);
            String var4 = var3 == null ? "" : var3.trim();
            if (!var4.isEmpty() && var4.matches("[\\p{L}\\p{N}_:-]{1,64}")) {
               this.openBedrockBrowser(var1, 0, var4);
            } else {
               var1.sendMessage("§6[玩家商店] §c请输入有效物品名称，不要包含空格或命令符号。");
               this.openBedrockSearch(var1);
            }
         }));
         var2.closedResultHandler(() -> Bukkit.getScheduler().runTask(owner, () -> this.openBedrockMain(var1)));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var2.build());
      }

      private void openBedrockBrowser(Player var1, int var2, String var3) {
         List var4 = this.snapshotBedrockShops(var3);
         int var5 = Math.max(1, (var4.size() + 8 - 1) / 8);
         int var6 = Math.max(0, Math.min(var2, var5 - 1));
         int var7 = var6 * 8;
         int var8 = Math.min(var7 + 8, var4.size());
         List var9 = List.copyOf(var4.subList(var7, var8));
         String var10 = var3 == null ? "" : var3.trim();
         String var11 = var10.isEmpty() ? "§6玩家商店" : "§6搜索：" + var10;
         String var12 = var4.isEmpty()
            ? "§c当前没有可用的箱子商店。请先在家园领地创建并补充库存。"
            : "§7共 " + var4.size() + " 个营业商店，第 " + (var6 + 1) + "/" + var5 + " 页。\n§8点击商店后会传送到箱子旁，再按 QuickShop 提示购买或出售。";
         Builder var13 = SimpleForm.builder().title(var11).content(var12);

         for (Shop var15 : (java.lang.Iterable<Shop>) var9) {
            var13.button(this.bedrockShopButton(var15), Type.PATH, "textures/blocks/chest_front");
         }

         if (var6 > 0) {
            var13.button("§b上一页", Type.PATH, "textures/items/arrow");
         }

         if (var6 + 1 < var5) {
            var13.button("§b下一页", Type.PATH, "textures/items/arrow");
         }

         var13.button("§e重新搜索", Type.PATH, "textures/items/compass_item");
         var13.button("§7返回箱子商店", Type.PATH, "textures/blocks/barrier");
         var13.validResultHandler(var6x -> Bukkit.getScheduler().runTask(owner, () -> {
            int var7x = var6x.clickedButtonId();
            if (var7x >= 0 && var7x < var9.size()) {
               this.teleportBedrockToShop(var1, (Shop)var9.get(var7x));
            } else {
               int var8x = var7x - var9.size();
               if (var6 > 0 && var8x-- == 0) {
                  this.openBedrockBrowser(var1, var6 - 1, var10);
               } else if (var6 + 1 < var5 && var8x-- == 0) {
                  this.openBedrockBrowser(var1, var6 + 1, var10);
               } else {
                  if (var8x == 0) {
                     this.openBedrockSearch(var1);
                  } else {
                     this.openBedrockMain(var1);
                  }
               }
            }
         }));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var13.build());
      }

      private List<Shop> snapshotBedrockShops(String var1) {
         String var2 = var1 == null ? "" : var1.trim().toLowerCase(Locale.ROOT).replace("minecraft:", "").replace('_', ' ');
         ArrayList<Shop> var3 = new ArrayList();

         try {
            for (Shop var5 : QuickShopAPI.getInstance().getShopManager().getAllShops()) {
               Location var6 = (Location)var5.getLocation();
               if (var6 != null
                  && var6.getWorld() != null
                  && owner.isAllowedWorld(var6.getWorld().getName())
                  && ShopBrowseGuard.visible(var5)
                  && !var5.isFrozen()
                  && var5.getItem() != null
                  && !var5.getItem().getType().isAir()
                  && (var2.isEmpty() || this.shopMatches(var5, var2))) {
                  var3.add(var5);
               }
            }

            var3.sort(Comparator.comparingLong(ShopMeta::getShopId));
         } catch (Throwable var7) {
            owner.getLogger().warning("读取 QuickShop 基岩版商店列表失败：" + var7.getMessage());
         }

         return var3;
      }

      private boolean shopMatches(Shop var1, String var2) {
         String var3 = var1.getItem().getType().name().toLowerCase(Locale.ROOT);
         Location var4 = (Location)var1.getLocation();
         String var5 = var4.getWorld() == null ? "" : var4.getWorld().getName().toLowerCase(Locale.ROOT);
         String var6 = var1.getOwner() != null && var1.getOwner().getDisplay() != null ? var1.getOwner().getDisplay().toLowerCase(Locale.ROOT) : "";
         return var3.contains(var2) || var3.replace('_', ' ').contains(var2) || var5.contains(var2) || var6.contains(var2);
      }

      private String bedrockShopButton(Shop var1) {
         String var2 = var1.getItem().getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
         String var3 = var1.getOwner() != null && var1.getOwner().getDisplay() != null ? var1.getOwner().getDisplay() : "未知";
         Location var4 = (Location)var1.getLocation();
         String var5 = var1.isBuying() ? "收购" : "出售";
         String var6 = var1.isUnlimited() ? "无限" : ShopBrowseGuard.stockText(ShopBrowseGuard.clamp(0, ShopBrowseGuard.stock(var1)));
         return "§f"
            + var2
            + " × "
            + Math.max(1, var1.getShopStackingAmount())
            + "\n§7店主："
            + var3
            + " | §e"
            + formatPrice(var1.getPrice())
            + " 狗头币\n§7"
            + var5
            + " | 库存："
            + var6
            + "\n§8"
            + var4.getWorld().getName()
            + " "
            + var4.getBlockX()
            + ","
            + var4.getBlockY()
            + ","
            + var4.getBlockZ();
      }

      private void teleportBedrockToShop(Player var1, Shop var2) {
         Location var3 = (Location)var2.getLocation();
         if (var3 != null && var3.getWorld() != null && ShopBrowseGuard.visible(var2) && owner.isAllowedWorld(var3.getWorld().getName())) {
            Location var4 = var3.clone().add(0.5, 1.1, 0.5);
            var1.sendMessage("§6[玩家商店] §7正在传送到商店……");
            var1.teleportAsync(var4).thenAccept(var2x -> Bukkit.getScheduler().runTask(owner, () -> {
               if (var2x) {
                  var1.sendMessage("§6[玩家商店] §a已到达商店，点击箱子或商店牌即可交易。 ");
               } else {
                  var1.sendMessage("§6[玩家商店] §c传送失败，请重新打开 /pshop。 ");
               }
            }));
         } else {
            var1.sendMessage("§6[玩家商店] §c该商店已经失效，请返回列表刷新。 ");
            this.openBedrockBrowser(var1, 0, "");
         }
      }

      private void openBedrockTutorial(Player var1) {
         Builder var2 = SimpleForm.builder()
            .title("§6§l箱子商店教程")
            .content(
               "§e创建出售店：\n§f1. 在自己的家园领地放箱子。\n2. 手持要卖的数量，点击箱子。\n3. 在聊天输入整批商品价格。\n4. 把库存放入箱子。\n\n§b创建收购店：\n§f先建立普通出售店，再点击商店控制面板，将类型切换为收购；箱内要预留存放空间，余额要足够。\n\n§c注意：§f一个商店只能选择出售或收购；出售前核对数量和总价。"
            )
            .button("§a打开商店浏览", Type.PATH, "textures/blocks/chest_front")
            .button("§7返回", Type.PATH, "textures/blocks/barrier");
         var2.validResultHandler(var2x -> Bukkit.getScheduler().runTask(owner, () -> {
            if (var2x.clickedButtonId() == 0) {
               this.openBedrockBrowser(var1, 0, "");
            } else {
               this.openBedrockMain(var1);
            }
         }));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var2.build());
      }
   }

   private static final class JavaShopHolder implements InventoryHolder {
      private final List<Shop> shops;
      private final int page;
      private Inventory inventory;

      private JavaShopHolder(List<Shop> var1, int var2) {
         this.shops = List.copyOf(var1);
         this.page = var2;
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }

   private record PendingShopReopen(Shop shop) {
   }
}
