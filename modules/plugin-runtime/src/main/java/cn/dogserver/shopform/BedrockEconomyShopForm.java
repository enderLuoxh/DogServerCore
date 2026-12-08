package cn.dogserver.shopform;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.EditableMessages;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import cn.dogserver.experience.CageShop;
import cn.dogserver.experience.MaterialFormIcons;
import com.economyshop.EconomyShopPlugin;
import com.economyshop.config.GuiConfig;
import com.economyshop.engine.PricingService;
import com.economyshop.event.ShopBuyEvent;
import com.economyshop.gui.shop.BuyConfirmationGui;
import com.economyshop.gui.shop.BuyConfirmationHolder;
import com.economyshop.gui.shop.CategoryBrowseGui;
import com.economyshop.gui.shop.CategoryBrowseHolder;
import com.economyshop.model.ShopCategory;
import com.economyshop.model.ShopItem;
import com.economyshop.model.ShopTransaction;
import com.economyshop.model.StockMode;
import com.economyshop.model.TransactionType;
import com.economyshop.util.MoneyUtil;
import com.economyshop.util.PriceHistoryUtil;
import com.economyshop.util.SchedulerUtil;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.response.CustomFormResponse;
import org.geysermc.cumulus.response.SimpleFormResponse;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.floodgate.api.player.FloodgatePlayer;

public final class BedrockEconomyShopForm extends LegacyPluginAdapter implements Listener {
   private EconomyShopPlugin shop;
   private NamespacedKey menuClockKey;
   private final Map<String, String> chineseNames = new HashMap<>();
   private final Map<UUID, BedrockEconomyShopForm.BrowseLocation> javaBrowseLocations = new HashMap<>();
   private final Map<BuyConfirmationHolder, BedrockEconomyShopForm.JavaQuote> javaQuotes = new WeakHashMap<>();
   private final Set<UUID> pendingJavaCheckout = new HashSet<>();
   private final Map<UUID, Object> bedrockConfirmTokens = new HashMap<>();
   static final String SHOP_NAMES_RESOURCE = "/lang/shop-names-zh_cn.json";

   public BedrockEconomyShopForm(DogServerCore var1) {
      super(var1, "BedrockEconomyShopForm", null, "data/shop-form");
   }

   @Override
   public void onEnable() {
      this.shop = EconomyShopPlugin.getInstance();
      this.menuClockKey = new NamespacedKey("miaomenu", "menu_clock");
      this.loadChineseNames();
      this.getServer().getPluginManager().registerEvents(this, this);
      this.getLogger().info(EditableMessages.text("基岩版商店购买/出售原生表单已启用。", "shop.onEnable-fdaaae3b554a"));
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onJavaCategoryOpen(InventoryOpenEvent var1) {
      if (var1.getPlayer() instanceof Player var2) {
         if (var1.getInventory().getHolder() instanceof BuyConfirmationHolder var6) {
            this.bedrockConfirmTokens.remove(var2.getUniqueId());
            var6.setQuantity(0);
            this.renderJava(var2, var6);
         } else if (var1.getInventory().getHolder() instanceof CategoryBrowseHolder var4) {
            this.javaBrowseLocations.put(var2.getUniqueId(), new BedrockEconomyShopForm.BrowseLocation(var4.getCategoryId(), var4.getPage()));
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onJavaShopBuy(ShopBuyEvent var1) {
      Player var2 = var1.getPlayer();
      BedrockEconomyShopForm.BrowseLocation var3 = this.javaBrowseLocations.get(var2.getUniqueId());
      int var4 = var1.getShopItem().getCategoryId();
      int var5 = var3 != null && var3.categoryId() == var4 ? var3.page() : 0;
      Bukkit.getScheduler().runTaskLater(this, () -> {
         if (var2.isOnline()) {
            CategoryBrowseGui.open(var2, this.shop, var4, var5);
         }
      }, 8L);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void checkJavaQuote(ShopBuyEvent var1) {
      if (var1.getPlayer().getOpenInventory().getTopInventory().getHolder() instanceof BuyConfirmationHolder var2) {
         if (var2.getCachedItem() == var1.getShopItem()) {
            BedrockEconomyShopForm.JavaQuote var8 = this.javaQuotes.get(var2);
            if (var8 != null && var1.getQuantity() == var8.quantity() && var1.getTotalPrice().compareTo(var8.price()) == 0) {
               ShopItem var4 = var1.getShopItem();
               var1.setCancelled(true);
               Player var5 = var1.getPlayer();
               UUID var6 = var5.getUniqueId();
               if (this.pendingJavaCheckout.add(var6)) {
                  World var7 = var5.getWorld();
                  this.sync(() -> {
                     try {
                        if (!var5.isOnline() || Bukkit.getPlayer(var6) != var5 || !var5.getWorld().equals(var7)) {
                           return;
                        }

                        if (var5.getOpenInventory().getTopInventory().getHolder() != var2 || !var8.equals(this.javaQuotes.get(var2))) {
                           return;
                        }

                        if (this.completeBuy(var5, var4, var8.quantity(), var8.price())) {
                           var5.closeInventory();
                           this.onJavaShopBuy(var1);
                        } else {
                           this.renderJava(var5, var2);
                        }
                     } finally {
                        this.pendingJavaCheckout.remove(var6);
                     }
                  });
               }
            } else {
               var1.setCancelled(true);
               this.renderJava(var1.getPlayer(), var2);
               var1.getPlayer().sendMessage(EditableMessages.text("§e购买数量或价格已更新，请重新确认。", "shop.checkJavaQuote-e097368f456a"));
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
   public void onJavaPurchaseChoice(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2 && var1.getView().getTopInventory().getHolder() instanceof BuyConfirmationHolder var3) {
         int var12 = var1.getRawSlot();
         if (var12 == 3 || var12 == 4 || var12 == 5 || var12 == 21 || var12 == 22 || var12 == 23 || var12 == 24 || var12 == 25) {
            ShopItem var5 = var3.getCachedItem();
            if (var5 != null) {
               BedrockEconomyShopForm.JavaQuote var6 = this.javaQuotes.get(var3);
               int var7 = var6 == null ? 0 : var6.quantity();
               BedrockEconomyShopForm.BuyRoom var8 = this.buyRoom(var2, var5);

               short var9 = switch (var12) {
                  case 3 -> -640;
                  case 4 -> -64;
                  case 5 -> -1;
                  case 21 -> 1;
                  case 22 -> 64;
                  case 23 -> 640;
                  default -> 0;
               };
               var3.setQuantity(var12 == 24 ? var8.maximum() : (var12 == 25 ? 0 : adjustQuantity(var7, var9, var8.maximum())));
               if (var9 > 0 && (long)var7 + var9 > var8.maximum()) {
                  String var10 = capacityText(var8);
                  var2.sendMessage(EditableMessages.format("shop.onJavaPurchaseChoice-e743e2a2cb8d", "§e{0}，选中数量已限制在可装范围内。", new Object[]{var10}));
               }

               this.renderJava(var2, var3);
            }
         }
      }
   }

   static int adjustQuantity(int var0, int var1, int var2) {
      return (int)Math.max(0L, Math.min(var2, (long)var0 + var1));
   }

   private void renderJava(Player var1, BuyConfirmationHolder var2) {
      Inventory var3 = var2.getInventory();
      ShopItem var4 = var2.getCachedItem();
      if (var3 != null && var4 != null) {
         BedrockEconomyShopForm.BuyRoom var5 = this.buyRoom(var1, var4);
         int var6 = adjustQuantity(var2.getQuantity(), 0, var5.maximum());
         var2.setQuantity(var6);
         if (var6 > 0) {
            BuyConfirmationGui.refresh(var3, var2, this.shop);
         }

         ItemStack var7 = var3.getItem(13);
         if (var7 != null) {
            var7.editMeta(var2x -> var2x.displayName(Component.text(this.name(var4)).decoration(TextDecoration.ITALIC, false)));
            var3.setItem(13, var7);
         }

         BigDecimal var8 = this.buyUnit(var1, var4, Math.max(1, var6));
         BigDecimal var9 = var6 > 0 ? this.buyTotal(var1, var8, var6) : BigDecimal.ZERO;
         this.javaQuotes.put(var2, new BedrockEconomyShopForm.JavaQuote(var6, var9));
         GuiConfig var10 = this.shop.getGuiConfigManager().get("buy-confirmation");
         var3.setItem(
            var10.getSlot("price-display"),
            var10.buildItem(
               "price-display", "%price%", var6 == 0 ? "0" : this.money(var9), "%quantity%", String.valueOf(var6), "%unit_price%", this.money(var8)
            )
         );
         var3.setItem(12, this.javaChoice(capacityText(var5), false));
         var3.setItem(
            15,
            var6 > 0 && var9.signum() > 0
               ? var10.buildItem("confirm", "%price%", this.money(var9), "%quantity%", String.valueOf(var6), "%item%", this.name(var4))
               : this.javaChoice(
                  var5.maximum() == 0
                     ? EditableMessages.text("背包没有可用空间", "shop.renderJava-7345a379b049")
                     : EditableMessages.text("请先选择购买数量", "shop.renderJava-c58dc7e46aa5"),
                  false
               )
         );
         var3.setItem(3, this.javaChoice("-640", false));
         var3.setItem(4, this.javaChoice("-64", false));
         var3.setItem(5, this.javaChoice("-1", false));
         var3.setItem(21, this.javaChoice("+1", true));
         var3.setItem(22, this.javaChoice("+64", true));
         var3.setItem(
            23,
            this.javaChoice(var4.getDisplayItem().getMaxStackSize() == 64 ? EditableMessages.text("+640（10组）", "shop.renderJava-117de24403c0") : "+640", true)
         );
         int var11 = var5.maximum();
         var3.setItem(24, this.javaChoice(EditableMessages.format("shop.renderJava-fe0564a072b8", "装到上限（{0} 个）", new Object[]{var11}), true));
         var3.setItem(25, this.javaChoice(EditableMessages.text("清零", "shop.renderJava-7e651e601f8e"), false));
      }
   }

   private ItemStack javaChoice(String var1, boolean var2) {
      ItemStack var3 = new ItemStack(var2 ? Material.LIME_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE);
      var3.editMeta(var1x -> var1x.displayName(Component.text(var1)));
      return var3;
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      this.javaBrowseLocations.remove(var1.getPlayer().getUniqueId());
      this.bedrockConfirmTokens.remove(var1.getPlayer().getUniqueId());
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (!(var1 instanceof Player var5)) {
         return true;
      } else {
         if (!FloodgateApi.getInstance().isFloodgatePlayer(var5.getUniqueId())) {
            var5.performCommand("shop");
            return true;
         }

         if (var4.length > 0 && var4[0].equalsIgnoreCase("sell")) {
            this.openHeldSell(var5);
         } else {
            this.openMain(var5);
         }

         return true;
      }
   }

   private void openMain(Player var1) {
      this.send(
         var1,
         SimpleForm.builder()
            .title(EditableMessages.text("§6§l大黑狗商店", "shop.openMain-1cf94b62b699"))
            .content(EditableMessages.text("§7使用狗头币购买或出售物品，价格与原商店完全共用。", "shop.openMain-bf5a3e0cb668"))
            .button(EditableMessages.text("§a购买商品\n§7按分类浏览", "shop.openMain-7a130c0e374e"), Type.PATH, "textures/items/emerald")
            .button(EditableMessages.text("§b搜索商品\n§7支持中文名和材料ID", "shop.openMain-47c1f870e6ed"), Type.PATH, "textures/items/compass_item")
            .button(EditableMessages.text("§e出售物品\n§7选择背包中可出售的物品", "shop.openMain-9cb7f1007be1"), Type.PATH, "textures/items/gold_ingot")
            .button(EditableMessages.text("§7返回经济服务", "shop.openMain-9ec76c206752"), Type.PATH, "textures/blocks/barrier")
            .validResultHandler(var2 -> this.sync(() -> {
               if (var2.clickedButtonId() == 0) {
                  this.openCategories(var1);
               } else if (var2.clickedButtonId() == 1) {
                  this.openSearch(var1);
               } else if (var2.clickedButtonId() == 2) {
                  this.openHeldSell(var1);
               } else {
                  var1.performCommand("dgeysermenu open economy");
               }
            }))
            .build()
      );
   }

   private void openSearch(Player var1) {
      this.send(
         var1,
         CustomForm.builder()
            .title(EditableMessages.text("§b§l搜索商品", "shop.openSearch-a391d814b619"))
            .input(
               EditableMessages.text("§f关键词", "shop.openSearch-00bb62facf55"),
               EditableMessages.text("例如：石头、橡木、diamond、redstone", "shop.openSearch-82c44fa5d818"),
               ""
            )
            .validResultHandler(var2 -> this.sync(() -> {
               String var3 = var2.asInput(0) == null ? "" : var2.asInput(0).trim();
               if (var3.isBlank()) {
                  var1.sendMessage(EditableMessages.text("§c请输入搜索关键词。", "shop.lambda_openSearch_1-a41764b4f6fc"));
                  this.openSearch(var1);
               } else {
                  this.openSearchResults(var1, var3, 0);
               }
            }))
            .closedResultHandler(() -> this.sync(() -> this.openMain(var1)))
            .build()
      );
   }

   private void openSearchResults(Player var1, String var2, int var3) {
      String var4 = var2.toLowerCase(Locale.ROOT).replace("minecraft:", "").replace("_", " ");
      List var5 = this.shop
         .getShopItemManager()
         .getAllItems()
         .stream()
         .filter(ShopItem::isEnabled)
         .filter(var2x -> this.allowed(var1, var2x.getPermission()))
         .filter(var2x -> {
            String var3x = var2x.getMaterial().getKey().getKey().toLowerCase(Locale.ROOT);
            String var4x = this.name(var2x).toLowerCase(Locale.ROOT);
            return var4x.contains(var4) || var3x.replace("_", " ").contains(var4);
         })
         .sorted((var1x, var2x) -> this.name(var1x).compareTo(this.name(var2x)))
         .toList();
      byte var6 = 18;
      int var7 = Math.max(1, (var5.size() + var6 - 1) / var6);
      int var8 = Math.max(0, Math.min(var3, var7 - 1));
      int var9 = Math.min(var5.size(), var8 * var6);
      int var10 = Math.min(var5.size(), var9 + var6);
      ArrayList var11 = new ArrayList(var5.subList(var9, var10));
      Builder var10000 = SimpleForm.builder();
      String var15 = var2;
      var10000 = var10000.title(EditableMessages.format("shop.openSearchResults-b6637c3027c8", "§b搜索：{0}", new Object[]{var15}));
      String var10001;
      if (var5.isEmpty()) {
         var10001 = EditableMessages.text("§c没有找到商品，请换一个中文名或材料ID。", "shop.openSearchResults-2fa4c7fb877c");
      } else {
         int var20 = var5.size();
         int var10002 = var8 + 1;
         int var18 = var7;
         int var17 = var10002;
         int var16 = var20;
         var10001 = EditableMessages.format("shop.openSearchResults-a3de7f95e5ec", "§7共 {0} 个结果，第 {1}/{2} 页。", new Object[]{var16, var17, var18});
      }

      Builder var12 = var10000.content(var10001);

      for (ShopItem var14 : (java.lang.Iterable<ShopItem>) var11) {
         var12.button("§f" + this.name(var14), Type.PATH, this.icon(var14.getMaterial()));
      }

      if (var8 > 0) {
         var12.button(EditableMessages.text("§b上一页", "shop.openSearchResults-9a245b6d39de"), Type.PATH, "textures/items/arrow");
      }

      if (var8 + 1 < var7) {
         var12.button(EditableMessages.text("§b下一页", "shop.openSearchResults-7fc56f01727b"), Type.PATH, "textures/items/arrow");
      }

      var12.button(EditableMessages.text("§e重新搜索", "shop.openSearchResults-36b507c90b5c"), Type.PATH, "textures/items/compass_item");
      var12.button(EditableMessages.text("§7返回商店", "shop.openSearchResults-a13d5b00b491"), Type.PATH, "textures/blocks/barrier");
      var12.validResultHandler(var6x -> this.sync(() -> {
         int var7x = var6x.clickedButtonId();
         if (var7x >= 0) {
            if (var7x < var11.size()) {
               ShopItem var10x = (ShopItem)var11.get(var7x);
               ShopCategory var9x = this.shop.getCategoryManager().getCategory(var10x.getCategoryId());
               if (var9x != null) {
                  this.openItem(var1, var9x, var10x, 0);
               } else {
                  this.openSearchResults(var1, var2, var8);
               }
            } else {
               int var8x = var7x - var11.size();
               if (var8 > 0 && var8x-- == 0) {
                  this.openSearchResults(var1, var2, var8 - 1);
               } else if (var8 + 1 < var7 && var8x-- == 0) {
                  this.openSearchResults(var1, var2, var8 + 1);
               } else {
                  if (var8x == 0) {
                     this.openSearch(var1);
                  } else {
                     this.openMain(var1);
                  }
               }
            }
         }
      }));
      this.send(var1, var12.build());
   }

   private void openCategories(Player var1) {
      List var2 = this.shop
         .getCategoryManager()
         .getCategoriesSorted()
         .stream()
         .filter(ShopCategory::isEnabled)
         .filter(var2x -> this.allowed(var1, var2x.getPermission()))
         .toList();
      Builder var3 = SimpleForm.builder()
         .title(EditableMessages.text("§6商品分类", "shop.openCategories-c26f725419d2"))
         .content(EditableMessages.text("§7请选择分类：", "shop.openCategories-800b779aed73"));

      for (ShopCategory var5 : (java.lang.Iterable<ShopCategory>) var2) {
         var3.button("§f" + this.clean(var5.getDisplayName()), Type.PATH, "textures/blocks/chest_front");
      }

      var3.button(EditableMessages.text("§7返回商店", "shop.openCategories-a13d5b00b491"), Type.PATH, "textures/blocks/barrier");
      var3.validResultHandler(var3x -> this.sync(() -> {
         int var4 = var3x.clickedButtonId();
         if (var4 >= 0 && var4 < var2.size()) {
            this.openItems(var1, (ShopCategory)var2.get(var4), 0);
         } else {
            this.openMain(var1);
         }
      }));
      this.send(var1, var3.build());
   }

   private void openItems(Player var1, ShopCategory var2, int var3) {
      CageShop.bedrockItems(this, var1, var2, var3);
   }

   private void openItem(Player var1, ShopCategory var2, ShopItem var3, int var4) {
      this.bedrockConfirmTokens.remove(var1.getUniqueId());
      boolean var5 = this.buyUnit(var1, var3, 1).signum() > 0;
      boolean var6 = this.sellPrice(var1, var3, 1).signum() > 0;
      if (var5 && !var6 && this.buyRoom(var1, var3).maximum() > 0) {
         this.openBuyQuantity(var1, var2, var3, var4, 1);
      } else {
         Builder var10000 = SimpleForm.builder().title("§6" + this.name(var3));
         int var10001 = cn.dogserver.buyback.SalePlan.count(var1, var3);
         String var10 = var5 ? "\n" + capacityText(this.buyRoom(var1, var3)) : "";
         int var9 = var10001;
         Builder var7 = var10000.content(EditableMessages.format("shop.openItem-33aa7a3b1228", "可出售数量：{0}{1}", new Object[]{var9, var10}));
         ArrayList<Runnable> var8 = new ArrayList();
         if (var5) {
            var7.button(EditableMessages.text("购买，选择数量", "shop.openItem-fe885e46fbd8"));
            var8.add(() -> this.openBuyQuantity(var1, var2, var3, var4, 1));
         }

         if (var6) {
            var7.button(EditableMessages.text("出售", "shop.openItem-75c59b86251b"));
            var8.add(
               () -> {
                  org.geysermc.cumulus.form.CustomForm.Builder var10002 = CustomForm.builder();
                  String var5x = this.name(var3);
                  this.send(
                     var1,
                     var10002.title(EditableMessages.format("shop.lambda_openItem_1-48e9238da712", "出售 {0}", new Object[]{var5x}))
                        .input(EditableMessages.text("数量", "shop.lambda_openItem_1-5e29d121dda0"), "1–2304", "1")
                        .validResultHandler(var5xx -> this.sync(() -> {
                           int var6x = this.parseAmount(var5xx.asInput(0));
                           if (var6x < 1) {
                              var1.sendMessage(EditableMessages.text("§c请输入 1–2304 之间的整数。", "shop.lambda_openItem_3-c274ee61bbe4"));
                              this.openItem(var1, var2, var3, var4);
                           } else {
                              this.confirmSell(var1, var2, var3, var4, var6x);
                           }
                        }))
                        .build()
                  );
               }
            );
         }

         var7.button(EditableMessages.text("返回", "shop.openItem-572cf45ba436"));
         var8.add(() -> this.openItems(var1, var2, var4));
         this.send(var1, var7.validResultHandler(var2x -> this.sync(() -> {
            int var2xx = var2x.clickedButtonId();
            if (var2xx >= 0 && var2xx < var8.size()) {
               ((Runnable)var8.get(var2xx)).run();
            }
         })).build());
      }
   }

   private void openHeldSell(Player var1) {
      CageShop.bedrockSell(this, var1);
   }

   private void openBuyQuantity(Player var1, ShopCategory var2, ShopItem var3, int var4, int var5) {
      UUID var6 = var1.getUniqueId();
      this.bedrockConfirmTokens.remove(var6);
      BedrockEconomyShopForm.BuyRoom var7 = this.buyRoom(var1, var3);
      if (var7.maximum() <= 0) {
         String var15 = capacityText(var7);
         var1.sendMessage(EditableMessages.format("shop.openBuyQuantity-8c6aaf4d3a8d", "§e{0}，请先整理背包。", new Object[]{var15}));
         this.openItems(var1, var2, var4);
      } else {
         int var8 = var7.maximum();
         ArrayList var9 = new ArrayList();
         ArrayList var10 = new ArrayList();
         var9.add(0);
         var10.add(EditableMessages.text("手动输入", "shop.openBuyQuantity-c6dd40c3fcc3"));

         for (int var14 : new int[]{1, 64, 640}) {
            if (var14 <= var8) {
               var9.add(var14);
               String var17 = var14 == 640 && var3.getDisplayItem().getMaxStackSize() == 64
                  ? EditableMessages.text("（10组）", "shop.openBuyQuantity-53d704cb891d")
                  : "";
               int var16 = var14;
               var10.add(EditableMessages.format("shop.openBuyQuantity-24e74914b271", "{0} 个{1}", new Object[]{var16, var17}));
            }
         }

         var9.add(var8);
         int var18 = var8;
         var10.add(EditableMessages.format("shop.openBuyQuantity-fe0564a072b8", "装到上限（{0} 个）", new Object[]{var18}));
         org.geysermc.cumulus.form.CustomForm.Builder var10002 = CustomForm.builder();
         String var19 = this.name(var3);
         var10002 = var10002.title(EditableMessages.format("shop.openBuyQuantity-e79b0d41677b", "购买 {0}", new Object[]{var19}));
         String var20 = capacityText(var7);
         this.send(
            var1,
            var10002.label(EditableMessages.format("shop.openBuyQuantity-724335e08786", "{0}\n输入任意数量，或选择快捷数量。提交后先确认总价，不会直接扣费。", new Object[]{var20}))
               .dropdown(EditableMessages.text("快捷数量", "shop.openBuyQuantity-12254b708f91"), var10, 0)
               .input(
                  EditableMessages.text("数量，选择快捷项时以快捷项为准", "shop.openBuyQuantity-8aa82f4c9fe1"), "1–" + var8, String.valueOf(Math.max(1, Math.min(var5, var8)))
               )
               .validResultHandler(var7x -> this.sync(() -> {
                  if (var1.isOnline()) {
                     int var8x = var7x.asDropdown(1);
                     int var9x = this.buyRoom(var1, var3).maximum();
                     int var10x = var8x < 0 || var8x >= var9.size()
                        ? -1
                        : (var8x == 0 ? parsePurchaseAmount(var7x.asInput(2), var9x) : (Integer)var9.get(var8x));
                     if (var10x > 0 && var10x <= var9x) {
                        this.confirmBuy(var1, var2, var3, var4, var10x);
                     } else {
                        String var11 = capacityText(this.buyRoom(var1, var3));
                        var1.sendMessage(EditableMessages.format("shop.lambda_openBuyQuantity_1-4a443ccb3c2e", "§e购买数量无效，{0}。", new Object[]{var11}));
                        this.openBuyQuantity(var1, var2, var3, var4, var5);
                     }
                  }
               }))
               .build()
         );
      }
   }

   static int parsePurchaseAmount(String var0, int var1) {
      if (var0 == null) {
         return -1;
      }

      try {
         int var2 = Integer.parseInt(var0.strip());
         return var2 > 0 && var2 <= var1 ? var2 : -1;
      } catch (NumberFormatException var3) {
         return -1;
      }
   }

   private void confirmBuy(Player var1, ShopCategory var2, ShopItem var3, int var4, int var5) {
      BigDecimal var6 = this.buyPrice(var1, var3, var5);
      UUID var7 = var1.getUniqueId();
      Object var8 = new Object();
      this.bedrockConfirmTokens.put(var7, var8);
      World var9 = var1.getWorld();
      org.geysermc.cumulus.form.ModalForm.Builder var10002 = ModalForm.builder().title(EditableMessages.text("§a确认购买", "shop.confirmBuy-2a589f657458"));
      String var10003 = this.name(var3);
      String var10005 = this.money(var6);
      String var13 = capacityText(this.buyRoom(var1, var3));
      String var12 = var10005;
      int var11 = var5;
      String var10 = var10003;
      this.send(
         var1,
         var10002.content(EditableMessages.format("shop.confirmBuy-db9eab00dae9", "{0} × {1}\n合计：{2} 狗头币\n{3}", new Object[]{var10, var11, var12, var13}))
            .button1(EditableMessages.text("确认购买", "shop.confirmBuy-441e53e61a6e"))
            .button2(EditableMessages.text("修改数量", "shop.confirmBuy-88c1795790cf"))
            .validResultHandler(var10x -> this.sync(() -> {
               if (this.bedrockConfirmTokens.remove(var7, var8) && var1.isOnline() && Bukkit.getPlayer(var7) == var1 && var1.getWorld().equals(var9)) {
                  if (var10x.clickedFirst()) {
                     this.buy(var1, var2, var3, var4, var5, var6);
                  } else {
                     this.openBuyQuantity(var1, var2, var3, var4, var5);
                  }
               }
            }))
            .closedResultHandler(() -> this.sync(() -> this.bedrockConfirmTokens.remove(var7, var8)))
            .build()
      );
   }

   private void confirmSell(Player var1, ShopCategory var2, ShopItem var3, int var4, int var5) {
      if (var5 < 1 || cn.dogserver.buyback.SalePlan.count(var1, var3) < var5) return;
      ItemStack confirmedTemplate = saleTemplate(var3);
      Material confirmedMaterial = var3.getMaterial();
      BigDecimal confirmedPrice = this.sellPrice(var1, var3, var5);
      Runnable submit = () -> {
         if (confirmedMaterial == var3.getMaterial() && java.util.Objects.equals(confirmedTemplate, saleTemplate(var3))
            && confirmedPrice.compareTo(this.sellPrice(var1, var3, var5)) == 0)
            this.sell(var1, var2, var3, var4, var5);
         else var1.sendMessage("§e商品或价格已变化，请重新确认。");
      };
      boolean bedrock = false;
      try { bedrock = FloodgateApi.getInstance().getPlayer(var1.getUniqueId()) != null; }
      catch (RuntimeException | LinkageError unavailable) { }
      if (!bedrock) {
         cn.dogserver.experience.ExperienceMenus.menu(var1, "确认出售", this.name(var3) + " × " + var5 + " / " + this.money(confirmedPrice),
            List.of("确认出售", "取消"), List.of(Material.LIME_CONCRETE, Material.BARRIER),
            List.of(submit, () -> var1.closeInventory()));
         return;
      }
      BigDecimal var6 = this.sellPrice(var1, var3, var5);
      org.geysermc.cumulus.form.ModalForm.Builder var10002 = ModalForm.builder().title(EditableMessages.text("§e确认出售", "shop.confirmSell-667432ccfdff"));
      String var10003 = this.name(var3);
      String var9 = this.money(var6);
      int var8 = var5;
      String var7 = var10003;
      this.send(
         var1,
         var10002.content(EditableMessages.format("shop.confirmSell-f6ef89be19f7", "§f{0} × {1}\n§7可获得：§e{2} 狗头币", new Object[]{var7, var8, var9}))
            .button1(EditableMessages.text("§e确认出售", "shop.confirmSell-667432ccfdff"))
            .button2(EditableMessages.text("§c取消", "shop.confirmSell-1f6905c8f40f"))
            .validResultHandler(var6x -> this.sync(() -> {
               if (var6x.clickedFirst()) {
                  submit.run();
               } else if (var2 == null) {
                  this.openHeldSell(var1);
               } else {
                  this.openItem(var1, var2, var3, var4);
               }
            }))
            .build()
      );
   }

   private void buy(Player var1, ShopCategory var2, ShopItem var3, int var4, int var5, BigDecimal var6) {
      if (this.completeBuy(var1, var3, var5, var6)) {
         this.reopenAfterShopTrade(var1, var2, var4);
      } else if (var1.isOnline()) {
         this.openBuyQuantity(var1, var2, var3, var4, var5);
      }
   }

   private boolean completeBuy(Player var1, ShopItem var2, int var3, BigDecimal var4) {
      if (var1.isOnline() && var3 > 0) {
         if (this.shop.getShopConfig().isBlockCreative() && var1.getGameMode() == GameMode.CREATIVE) {
            var1.sendMessage(EditableMessages.text("§c创造模式下不能购买。", "shop.completeBuy-e5c5f1423796"));
            return false;
         }

         ShopItem var5 = this.shop.getShopItemManager().getItem(var2.getId());
         if (var5 == var2 && var2.isEnabled() && this.allowed(var1, var2.getPermission())) {
            ItemStack var6 = var2.getDisplayItem();
            BigDecimal var7 = this.buyUnit(var1, var2, var3);
            BigDecimal var8 = this.buyTotal(var1, var7, var3);
            if (var8.signum() > 0 && var8.compareTo(var4) == 0) {
               PlayerInventory var9 = var1.getInventory();
               ItemStack[] var10 = Arrays.stream(var9.getStorageContents()).map(var0 -> var0 == null ? null : var0.clone()).toArray(ItemStack[]::new);
               BedrockEconomyShopForm.BuyRoom var11 = roomFor(var10, var6, var9.getMaxStackSize());
               if (var3 > var11.maximum()) {
                  String var18 = capacityText(var11);
                  var1.sendMessage(EditableMessages.format("shop.completeBuy-aac263a406f8", "§c背包空间不足，{0}，未扣费。", new Object[]{var18}));
                  return false;
               }

               ItemStack[] var12 = planDelivery(var10, var6, var3, var9.getMaxStackSize());
               if (var12 == null) {
                  return false;
               }

               boolean var13 = var2.getStockMode() == StockMode.FINITE;
               if (var13 && var2.isDynamicPricing() && this.shop.getShopConfig().isProtectLastItem() && var2.getCurrentStock() <= var3) {
                  var1.sendMessage(EditableMessages.text("§c库存不足，未扣费。", "shop.completeBuy-dd0b8c6f1be4"));
                  return false;
               }

               if (var13 && !this.shop.getStockManager().deductStock(var2.getId(), var3)) {
                  var1.sendMessage(EditableMessages.text("§c库存不足，未扣费。", "shop.completeBuy-dd0b8c6f1be4"));
                  return false;
               }

               if (!this.shop.getEconomyProvider().withdraw(var1, var8.doubleValue())) {
                  if (var13) {
                     this.shop.getStockManager().restoreStock(var2.getId(), var3);
                  }

                  var1.sendMessage(EditableMessages.text("§c余额不足或扣款失败。", "shop.completeBuy-347a83ded83b"));
                  return false;
               } else {
                  boolean var14 = false;

                  try {
                     if (!Arrays.equals(var10, var9.getStorageContents())) {
                        throw new IllegalStateException("Inventory changed during delivery");
                     }

                     var14 = true;
                     var9.setStorageContents(var12);
                  } catch (RuntimeException var24) {
                     if (var14) {
                        var9.setStorageContents(var10);
                     }

                     if (var13) {
                        this.shop.getStockManager().restoreStock(var2.getId(), var3);
                     }

                     if (this.shop.getEconomyProvider().deposit(var1, var8.doubleValue())) {
                        var1.sendMessage(EditableMessages.text("§c发货未完成，购买已取消并退款。", "shop.completeBuy-26177520c16d"));
                     } else {
                        Logger var10000 = this.getLogger();
                        String var10001 = String.valueOf(var1.getUniqueId());
                        String var20 = String.valueOf(var8);
                        String var19 = var10001;
                        var10000.severe(EditableMessages.format("shop.completeBuy-9ef60288d64a", "批量购买退款未成功：{0}，金额 {1}", new Object[]{var19, var20}));
                        var1.sendMessage(EditableMessages.text("§c发货和自动退款失败，请联系管理员核对余额。", "shop.completeBuy-61eac73332f2"));
                     }

                     return false;
                  }

                  this.shop.getPricingService().recordBuy(var2.getMaterial().name(), var3);
                  this.log(var1, var2, var3, var7, var8, TransactionType.BUY);
                  if (this.shop.getShopConfig().isModuleEnabled("price-history")) {
                     String var15 = PriceHistoryUtil.keyFromItem(var6);
                     double var16 = MoneyUtil.toDouble(var7);
                     SchedulerUtil.runAsync(this.shop, () -> this.shop.getStorage().savePriceHistory(var15, var16));
                  }

                  String var25 = this.name(var2);
                  String var23 = this.money(var8);
                  int var22 = var3;
                  String var21 = var25;
                  var1.sendMessage(EditableMessages.format("shop.completeBuy-641287dd25ed", "§a购买成功：{0} × {1}，花费 {2} 狗头币。", new Object[]{var21, var22, var23}));
                  return true;
               }
            } else {
               var1.sendMessage(EditableMessages.text("§e商品价格已更新，请重新确认。", "shop.completeBuy-54b7992087db"));
               return false;
            }
         } else {
            var1.sendMessage(EditableMessages.text("§e商品已变更或下架，请重新打开商店。", "shop.completeBuy-b519fae62e67"));
            return false;
         }
      } else {
         return false;
      }
   }

   private static boolean emptySlot(ItemStack var0) {
      return var0 == null
         || var0.getAmount() <= 0
         || var0.getType() == Material.AIR
         || var0.getType() == Material.CAVE_AIR
         || var0.getType() == Material.VOID_AIR;
   }

   static BedrockEconomyShopForm.BuyRoom roomFor(ItemStack[] var0, ItemStack var1, int var2) {
      int var3 = 0;
      int var4 = 0;
      int var5 = Math.min(var2, var1.getMaxStackSize());

      for (ItemStack var9 : var0) {
         if (emptySlot(var9)) {
            var3++;
            var4 += var5;
         } else if (var9.isSimilar(var1)) {
            var4 += Math.max(0, var5 - var9.getAmount());
         }
      }

      return new BedrockEconomyShopForm.BuyRoom(var3, var4);
   }

   private BedrockEconomyShopForm.BuyRoom buyRoom(Player var1, ShopItem var2) {
      PlayerInventory var3 = var1.getInventory();
      return roomFor(var3.getStorageContents(), var2.getDisplayItem(), var3.getMaxStackSize());
   }

   private static String capacityText(BedrockEconomyShopForm.BuyRoom var0) {
      int var2 = var0.maximum();
      int var1 = var0.emptySlots();
      return EditableMessages.format("shop.capacityText-7e555a854b11", "背包空格 {0} 格，该商品还能装 {1} 个", new Object[]{var1, var2});
   }

   static ItemStack[] planDelivery(ItemStack[] var0, ItemStack var1, int var2, int var3) {
      BedrockEconomyShopForm.Delivery var4 = splitDelivery(var0, var1, var2, var3);
      return var4.overflow() == 0 ? var4.storage() : null;
   }

   static BedrockEconomyShopForm.Delivery splitDelivery(ItemStack[] var0, ItemStack var1, int var2, int var3) {
      ItemStack[] var4 = (ItemStack[])var0.clone();
      int var5 = Math.min(var3, var1.getMaxStackSize());

      for (int var6 = 0; var6 < 2 && var2 > 0; var6++) {
         for (int var7 = 0; var7 < var4.length && var2 > 0; var7++) {
            ItemStack var8 = var4[var7];
            boolean var9 = emptySlot(var8);
            if (var6 == 0 ? !var9 && var8.isSimilar(var1) : var9) {
               int var10 = var9 ? 0 : var8.getAmount();
               int var11 = Math.min(var2, var5 - var10);
               if (var11 > 0) {
                  ItemStack var12 = (var9 ? var1 : var8).clone();
                  var12.setAmount(var10 + var11);
                  var4[var7] = var12;
                  var2 -= var11;
               }
            }
         }
      }

      return new BedrockEconomyShopForm.Delivery(var4, var2);
   }

   private static ItemStack saleTemplate(ShopItem item) {
      return item.getItemData() == null || item.getItemData().isBlank()
         ? null : item.getDisplayItem().clone();
   }
   private void sell(Player var1, ShopCategory var2, ShopItem var3, int var4, int var5) {
      if (!var1.isOnline() || this.shop.getShopItemManager().getItem(var3.getId()) != var3
         || !var3.isEnabled() || !this.allowed(var1, var3.getPermission())
         || this.shop.getShopConfig().isBlacklisted(var3.getMaterial())) return;
      ShopCategory category = this.shop.getCategoryManager().getCategory(var3.getCategoryId());
      if (category == null || !category.isEnabled() || !this.allowed(var1, category.getPermission())) return;
      ItemStack expectedTemplate = saleTemplate(var3);
      Material expectedMaterial = var3.getMaterial();
      if (var5 >= 1 && var5 <= 2304 && cn.dogserver.buyback.SalePlan.count(var1, var3) >= var5) {
         BigDecimal var6 = this.sellPrice(var1, var3, 1);
         BigDecimal var7 = this.sellPrice(var1, var3, var5);
         if (expectedMaterial != var3.getMaterial() || !java.util.Objects.equals(expectedTemplate, saleTemplate(var3))) return;
         cn.dogserver.buyback.SalePlan plan = cn.dogserver.buyback.SalePlan.take(var1, var3, var5);
         if (plan == null) return;
         if (!this.shop.getEconomyProvider().deposit(var1, var7.doubleValue())) {
            plan.restore(var1);
            var1.sendMessage(EditableMessages.text("§c入账失败，物品已退回。", "shop.sell-ddf23625822c"));
            this.reopenAfterShopTradeFailure(var1, var2, var3, var4);
         } else {
            this.shop.getStockManager().addStock(var3.getId(), var5);
            this.shop.getPricingService().recordSell(var3.getMaterial().name(), var5);
            this.log(var1, var3, var5, var6, var7, TransactionType.SELL);
            String var10001 = this.name(var3);
            String var10 = this.money(var7);
            int var9 = var5;
            String var8 = var10001;
            var1.sendMessage(EditableMessages.format("shop.sell-f61978b7ef4b", "§a出售成功：§f{0} × {1}§a，获得 §e{2} 狗头币。", new Object[]{var8, var9, var10}));
            this.reopenAfterShopTrade(var1, var2, var4);
         }
      } else {
         var1.sendMessage(EditableMessages.text("§c可出售物品数量不足。", "shop.sell-b76c608f2286"));
         this.reopenAfterShopTradeFailure(var1, var2, var3, var4);
      }
   }

   private void reopenAfterShopTrade(Player var1, ShopCategory var2, int var3) {
      Bukkit.getScheduler().runTaskLater(this, () -> {
         if (var1.isOnline()) {
            if (var2 == null) {
               this.openHeldSell(var1);
            } else {
               this.openItems(var1, var2, var3);
            }
         }
      }, 8L);
   }

   private void reopenAfterShopTradeFailure(Player var1, ShopCategory var2, ShopItem var3, int var4) {
      Bukkit.getScheduler().runTaskLater(this, () -> {
         if (var1.isOnline()) {
            if (var2 == null) {
               this.openHeldSell(var1);
            } else {
               this.openItem(var1, var2, var3, var4);
            }
         }
      }, 8L);
   }

   private BigDecimal buyUnit(Player var1, ShopItem var2, int var3) {
      PricingService var4 = this.shop.getPricingService();
      double var5 = var2.getStockMode() == StockMode.FINITE && var2.isDynamicPricing()
         ? var4.getFiniteBuyMultiplier(var2.getCurrentStock(), var2.getMaxStock(), var3)
         : var4.getBuyMultiplier(var2.getMaterial().name(), var3);
      return var2.getEffectiveBuyPrice(var1, var5);
   }

   private BigDecimal buyPrice(Player var1, ShopItem var2, int var3) {
      return this.buyTotal(var1, this.buyUnit(var1, var2, var3), var3);
   }

   static BigDecimal applyDiscount(BigDecimal var0, int var1, double var2) {
      BigDecimal var4 = MoneyUtil.round(var0.multiply(BigDecimal.valueOf(var1)));
      return var2 > 0.0 ? MoneyUtil.round(var4.multiply(BigDecimal.valueOf(1.0 - var2 / 100.0))) : var4;
   }

   private BigDecimal buyTotal(Player var1, BigDecimal var2, int var3) {
      double var4 = this.shop.getProFeatures().getLuckPermsDiscount(var1);
      return applyDiscount(var2, var3, var4);
   }

   private BigDecimal sellPrice(Player var1, ShopItem var2, int var3) {
      double var4 = this.shop.getPricingService().getSellMultiplier(var2.getMaterial().name(), var3);
      return var2.getEffectiveSellPrice(var1, var4).multiply(BigDecimal.valueOf(var3)).setScale(2, RoundingMode.HALF_UP);
   }

   private String tradeSummary(Player var1, ShopItem var2) {
      return this.tradeSummary(this.buyPrice(var1, var2, 1), this.sellPrice(var1, var2, 1));
   }

   private String tradeSummary(BigDecimal var1, BigDecimal var2) {
      String var10000 = var1.compareTo(BigDecimal.ZERO) > 0 ? this.money(var1) : EditableMessages.text("禁购", "shop.tradeSummary-349df086d4f6");
      String var4 = var2.compareTo(BigDecimal.ZERO) > 0 ? this.money(var2) : EditableMessages.text("禁售", "shop.tradeSummary-c7e007850a26");
      String var3 = var10000;
      return EditableMessages.format("shop.tradeSummary-5304a1a91b4e", "§a买 {0} §7| §e卖 {1}", new Object[]{var3, var4});
   }

   private String priceText(BigDecimal var1, String var2) {
      String var10000;
      if (var1.compareTo(BigDecimal.ZERO) > 0) {
         String var3 = this.money(var1);
         var10000 = EditableMessages.format("shop.priceText-ca154245f65e", "{0} 狗头币", new Object[]{var3});
      } else {
         var10000 = var2;
      }

      return var10000;
   }

   private void log(Player var1, ShopItem var2, int var3, BigDecimal var4, BigDecimal var5, TransactionType var6) {
      this.shop
         .getTransactionManager()
         .logTransaction(
            ShopTransaction.builder()
               .type(var6)
               .playerUuid(var1.getUniqueId())
               .playerName(var1.getName())
               .material(var2.getMaterial().name())
               .itemName(this.name(var2))
               .quantity(var3)
               .unitPrice(var4)
               .totalPrice(var5)
               .tax(BigDecimal.ZERO)
               .shopId(var2.getId())
               .timestamp(System.currentTimeMillis())
               .build()
         );
   }

   private int capacity(Player var1, Material var2) {
      int var3 = 0;
      int var4 = var2.getMaxStackSize();

      for (ItemStack var8 : var1.getInventory().getStorageContents()) {
         if (var8 != null && !var8.getType().isAir()) {
            if (var8.getType() == var2 && this.isPlain(var8)) {
               var3 += var4 - var8.getAmount();
            }
         } else {
            var3 += var4;
         }
      }

      return var3;
   }

   private int countPlain(Player var1, Material var2) {
      int var3 = 0;

      for (ItemStack var7 : var1.getInventory().getStorageContents()) {
         if (var7 != null && var7.getType() == var2 && this.isPlain(var7) && !this.isMenuClock(var7)) {
            var3 += var7.getAmount();
         }
      }

      return var3;
   }

   private boolean removePlain(Player var1, Material var2, int var3) {
      ItemStack[] actual = var1.getInventory().getStorageContents();
      ItemStack[] var4 = Arrays.stream(actual).map(s -> s == null ? null : s.clone()).toArray(ItemStack[]::new);

      for (int var5 = 0; var5 < var4.length && var3 > 0; var5++) {
         ItemStack var6 = var4[var5];
         if (var6 != null && var6.getType() == var2 && this.isPlain(actual[var5]) && !this.isMenuClock(actual[var5])) {
            int var7 = Math.min(var3, var6.getAmount());
            var6.setAmount(var6.getAmount() - var7);
            var3 -= var7;
            if (var6.getAmount() <= 0) {
               var4[var5] = null;
            }
         }
      }

      if (var3 != 0) return false;
      var1.getInventory().setStorageContents(var4);
      return true;
   }

   private boolean isPlain(ItemStack var1) {
      return cn.dogserver.buyback.ShulkerBuyback.plain(var1);
   }

   private boolean isMenuClock(ItemStack var1) {
      return var1 != null && var1.hasItemMeta() && var1.getItemMeta().getPersistentDataContainer().has(this.menuClockKey, PersistentDataType.BYTE);
   }

   private void give(Player var1, Material var2, int var3) {
      while (var3 > 0) {
         int var4 = Math.min(var3, var2.getMaxStackSize());
         var1.getInventory().addItem(new ItemStack(var2, var4));
         var3 -= var4;
      }
   }

   private int parseAmount(String var1) {
      try {
         int var2 = Integer.parseInt(var1.trim());
         return var2 >= 1 && var2 <= 2304 ? var2 : -1;
      } catch (Exception var3) {
         return -1;
      }
   }

   private boolean allowed(Player var1, String var2) {
      return var2 == null || var2.isBlank() || var1.hasPermission(var2);
   }

   private String name(ShopItem var1) {
      String var3 = var1.getMaterial().getKey().getKey();
      String var4 = this.chineseNames.get((var1.getMaterial().isBlock() ? "block.minecraft." : "item.minecraft.") + var3);
      if (var4 == null) {
         var4 = this.chineseNames.get("item.minecraft." + var3);
      }

      if (var4 == null) {
         var4 = this.chineseNames.get("block.minecraft." + var3);
      }

      if (var4 != null && !var4.isBlank()) {
         return var4;
      }

      ItemStack var5 = var1.getDisplayItem();
      String var2;
      return var5.hasItemMeta() && var5.getItemMeta().hasDisplayName() && (var2 = this.clean(var5.getItemMeta().getDisplayName())) != null && !var2.isBlank()
         ? var2
         : var3.replace('_', ' ');
   }

   private String clean(String var1) {
      if (var1 == null) {
         return EditableMessages.text("未命名", "shop.clean-67bee6acfc3c");
      }

      String var2 = ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', var1));
      return var2.replaceAll("(?i)</?[a-z][a-z0-9_:#-]*(?:\\s+[^>]*)?>", "").trim();
   }

   private String icon(Material var1) {
      return MaterialFormIcons.icon(var1);
   }

   static Map<String, String> readChineseNames(Reader var0) {
      HashMap var1 = new HashMap();
      JsonParser.parseReader(var0).getAsJsonObject().entrySet().forEach(var1x -> {
         if (var1x.getKey().startsWith("item.minecraft.") || var1x.getKey().startsWith("block.minecraft.")) {
            var1.put(var1x.getKey(), var1x.getValue().getAsString());
         }
      });
      return var1;
   }

   private void loadChineseNames() {
      this.chineseNames.clear();

      try (InputStream var1 = BedrockEconomyShopForm.class.getResourceAsStream("/lang/shop-names-zh_cn.json")) {
         if (var1 != null) {
            this.chineseNames.putAll(readChineseNames(new InputStreamReader(var1, StandardCharsets.UTF_8)));
         }
      } catch (Exception var12) {
         Logger var10000 = this.getLogger();
         String var5 = var12.getMessage();
         var10000.warning(EditableMessages.format("shop.loadChineseNames-c59fab13786a", "读取内置中文商品名失败：{0}", new Object[]{var5}));
      }

      Path var13 = this.core().getDataFolder().toPath().getParent().resolve("Geyser-Spigot").resolve("locales").resolve("zh_cn.json");
      if (Files.isRegularFile(var13)) {
         try (BufferedReader var2 = Files.newBufferedReader(var13, StandardCharsets.UTF_8)) {
            this.chineseNames.putAll(readChineseNames(var2));
         } catch (Exception var10) {
            Logger var14 = this.getLogger();
            String var6 = var10.getMessage();
            var14.warning(EditableMessages.format("shop.loadChineseNames-4d5f00b0e4ac", "读取 Geyser 中文商品名失败，将继续使用内置名称：{0}", new Object[]{var6}));
         }
      }
   }

   private String money(BigDecimal var1) {
      return var1 != null && var1.compareTo(BigDecimal.ZERO) > 0
         ? var1.stripTrailingZeros().toPlainString()
         : EditableMessages.text("不可用", "shop.money-460b3574e4bd");
   }

   private void sync(Runnable var1) {
      Bukkit.getScheduler().runTask(this, var1);
   }

   private void send(Player var1, Form var2) {
      FloodgatePlayer var3 = FloodgateApi.getInstance().getPlayer(var1.getUniqueId());
      if (var3 != null) {
         var3.sendForm(var2);
      }
   }

   private void lambda$openHeldSell$2(Player var1) {
      this.sync(() -> this.openMain(var1));
   }

   private void lambda$openHeldSell$0(int var1, Player var2, ShopItem var3, CustomFormResponse var4) {
      this.sync(() -> {
         int var5 = this.parseAmount(var4.asInput(1));
         if (var5 >= 1 && var5 <= var1) {
            this.confirmSell(var2, null, var3, 0, var5);
         } else {
            var2.sendMessage(EditableMessages.text("§c出售数量不正确。", "shop.lambda_lambda_openHeldSell_0_0-32f45cd7a9e8"));
            this.openHeldSell(var2);
         }
      });
   }

   private void lambda$openItems$1(ArrayList var1, Player var2, ShopCategory var3, int var4, int var5, SimpleFormResponse var6) {
      this.sync(() -> {
         int var7 = var6.clickedButtonId();
         if (var7 < var1.size()) {
            this.openItem(var2, var3, (ShopItem)var1.get(var7), var4);
         } else {
            int var8 = var7 - var1.size();
            if (var4 > 0 && var8-- == 0) {
               this.openItems(var2, var3, var4 - 1);
            } else if (var4 + 1 < var5 && var8 == 0) {
               this.openItems(var2, var3, var4 + 1);
            } else {
               this.openCategories(var2);
            }
         }
      });
   }

   private boolean lambda$openItems$0(Player var1, ShopItem var2) {
      return this.allowed(var1, var2.getPermission());
   }

   private record BrowseLocation(int categoryId, int page) {
   }

   record BuyRoom(int emptySlots, int maximum) {
   }

   record Delivery(ItemStack[] storage, int overflow) {
   }

   private record JavaQuote(int quantity, BigDecimal price) {
   }
}
