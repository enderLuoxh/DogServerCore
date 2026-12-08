package cn.dogserver.buyback;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.EditableMessages;
import com.economyshop.EconomyShopPlugin;
import com.economyshop.config.GuiConfig;
import com.economyshop.event.ShopSellEvent;
import com.economyshop.gui.shop.SellToShopHolder;
import com.economyshop.model.ShopCategory;
import com.economyshop.model.ShopItem;
import com.economyshop.model.ShopTransaction;
import com.economyshop.model.StockMode;
import com.economyshop.model.TransactionType;
import com.economyshop.util.MoneyUtil;
import com.economyshop.util.PriceHistoryUtil;
import com.economyshop.util.TransactionLock;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.ShulkerBox;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class ShulkerBuyback implements Listener {
   private static ShulkerBuyback instance;
   private final DogServerCore core;
   private final EconomyShopPlugin shop;
   private final NamespacedKey buttonKey;
   private final Map<UUID, ShulkerBuyback.Quote> pending = new HashMap<>();
   private final Set<UUID> busy = new HashSet<>();
   private final Set<UUID> blocked = new HashSet<>();
   private final Object auditLock = new Object();
   private Command command;
   private boolean closed;
   private boolean ready;
   private final Map<UUID, UUID> unresolved = new HashMap<>();

   private ShulkerBuyback(DogServerCore var1, EconomyShopPlugin var2) {
      this.core = var1;
      this.shop = var2;
      this.buttonKey = new NamespacedKey(var1, "shulker_buyback");
   }

   public static void enable(DogServerCore var0) {
      if (instance == null && var0.getConfig().getBoolean("shulker-buyback.enabled", true)) {
         try {
            if (!(Bukkit.getPluginManager().getPlugin("EconomyShop") instanceof EconomyShopPlugin var1 && var1.isEnabled())) {
               return;
            }

            final ShulkerBuyback var5 = new ShulkerBuyback(var0, var1);
            instance = var5;
            Bukkit.getPluginManager().registerEvents(var5, var0);
            var5.command = new Command(
               "shulkersell",
               EditableMessages.text("预览出售背包及潜影盒内普通商品", "buyback.enable-34cb768a2279"),
               "/shulkersell [hand]",
               List.of(EditableMessages.text("箱内回收", "buyback.enable-a74b539731f5"))
            ) {
               @Override
               public boolean execute(CommandSender var1, String var2, String[] var3) {
                  if (var3.length > 0 && var3[0].equals("admin")) {
                     var5.admin(var1, var3);
                     return true;
                  }

                  if (var1 instanceof Player var4 && this.testPermission(var1)) {
                     var5.open(var4, var3.length > 0 && var3[0].equalsIgnoreCase("hand"));
                  }

                  return true;
               }
            };
            var5.command.setPermission("economyshop.sell");
            Bukkit.getCommandMap().register("dogservercore", var5.command);
            var5.recover();
            var0.getLogger().info(EditableMessages.text("[潜影盒回收] 背包和全部潜影盒合并计价，确认后出售普通商品，盒子保留", "buyback.enable-7eacf64e725a"));
         } catch (LinkageError | RuntimeException var4) {
            Logger var10000 = var0.getLogger();
            String var3 = String.valueOf(var4);
            var10000.warning(EditableMessages.format("buyback.enable-3de85a89c0e0", "[潜影盒回收] 无法启用，原商城不受影响：{0}", new Object[]{var3}));
         }
      }
   }

   public static void disable(DogServerCore var0) {
      ShulkerBuyback var1 = instance;
      if (var1 != null && var1.core == var0) {
         instance = null;
         var1.closed = true;
         HandlerList.unregisterAll(var1);
         var1.pending.clear();
         if (var1.command != null) {
            var1.command.unregister(Bukkit.getCommandMap());
         }
      }
   }

   public static boolean openHeld(Player var0) {
      if (instance != null && !instance.closed && isBox(var0.getInventory().getItemInMainHand())) {
         instance.open(var0, true);
         return true;
      } else {
         return false;
      }
   }

   public static boolean openAll(Player var0) {
      if (instance != null && !instance.closed) {
         instance.open(var0, false);
         return true;
      } else {
         return false;
      }
   }

   private void recover() {
      this.core.asyncTasks().supplyIo(EditableMessages.text("回收流水核验", "buyback.recover-2eb01a9ede28"), () -> {
         HashMap var1 = new HashMap();
         Path var2 = this.core.getDataFolder().toPath().resolve("data/shulker-buyback/audit.jsonl");
         if (Files.exists(var2)) {
            String var4;
            try (BufferedReader var3 = Files.newBufferedReader(var2)) {
               while ((var4 = var3.readLine()) != null) {
                  if (!var4.isBlank()) {
                     JsonObject var5 = JsonParser.parseString(var4).getAsJsonObject();
                     UUID var6 = UUID.fromString(var5.get("transaction").getAsString());
                     UUID var7 = UUID.fromString(var5.get("player").getAsString());
                     String var8 = var5.get("status").getAsString();
                     if (Set.of("ABORTED", "PAID", "DEPOSIT_FAILED_ROLLED_BACK", "RESOLVED").contains(var8)) {
                        var1.remove(var6);
                     } else {
                        var1.put(var6, var7);
                     }
                  }
               }
            } catch (Exception var11) {
               throw new IllegalStateException(EditableMessages.text("流水异常，未覆盖原文件", "buyback.lambda_recover_0-bf88af7619dd"), var11);
            }
         }

         return var1;
      }, var1 -> {
         this.unresolved.putAll(var1);
         this.blocked.addAll(var1.values());
         this.ready = true;
         if (!var1.isEmpty()) {
            Logger var10000 = this.core.getLogger();
            int var2 = var1.size();
            var10000.warning(EditableMessages.format("buyback.lambda_recover_1-19384b50946e", "[潜影盒回收] {0} 笔历史流水待人工核对，仅冻结相关玩家", new Object[]{var2}));
         }
      }, var1 -> {
         Logger var10000 = this.core.getLogger();
         String var2 = String.valueOf(var1);
         var10000.severe(EditableMessages.format("buyback.lambda_recover_2-3f676875c728", "[潜影盒回收] 流水读取失败，回收暂停：{0}", new Object[]{var2}));
      });
   }

   private void admin(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("dogservercore.admin")) {
         var1.sendMessage(EditableMessages.text("没有回收核对权限", "buyback.admin-fe2e8bf2209e"));
      } else if (var2.length == 2 && var2[1].equals("pending")) {
         this.unresolved.forEach((var1x, var2x) -> {
            String var10001 = String.valueOf(var1x);
            String var4x = String.valueOf(var2x);
            String var3x = var10001;
            var1.sendMessage(EditableMessages.format("buyback.lambda_admin_0-e777ebf55599", "{0} 玩家 {1}", new Object[]{var3x, var4x}));
         });
      } else {
         if (var2.length == 4 && var2[1].equals("resolve") && var2[3].equals("confirm")) {
            try {
               UUID var3 = UUID.fromString(var2[2]);
               UUID var4 = this.unresolved.get(var3);
               if (var4 == null) {
                  throw new IllegalArgumentException(EditableMessages.text("没有该流水", "buyback.admin-4d8d78ee9ccf"));
               }

               JsonObject var5 = new JsonObject();
               var5.addProperty("transaction", var3.toString());
               var5.addProperty("player", var4.toString());
               var5.addProperty("status", "RESOLVED");
               var5.addProperty("time", System.currentTimeMillis());
               this.core.asyncTasks().supplyIo(EditableMessages.text("回收人工核对", "buyback.admin-823a4aa29291"), () -> {
                  this.write(var5 + "\n", true);
                  return true;
               }, var4x -> {
                  this.unresolved.remove(var3);
                  if (!this.unresolved.containsValue(var4)) {
                     this.blocked.remove(var4);
                  }

                  var1.sendMessage(EditableMessages.text("已记录人工处理完成，没有再次支付或修改背包", "buyback.lambda_admin_2-fdb06bceeacb"));
               }, var1x -> var1.sendMessage(EditableMessages.text("记录失败，继续冻结", "buyback.lambda_admin_3-7e0c548825f4")));
            } catch (IllegalArgumentException var6) {
               var1.sendMessage(var6.getMessage());
            }
         } else {
            var1.sendMessage(
               EditableMessages.text("/shulkersell admin pending，人工核对并补偿完毕后 /shulkersell admin resolve 流水ID confirm", "buyback.admin-03f14b28816c")
            );
         }
      }
   }

   static boolean isBox(ItemStack var0) {
      return var0 != null && (var0.getType() == Material.SHULKER_BOX || var0.getType().name().endsWith("_SHULKER_BOX"));
   }

   /** Shared eligibility for material-priced system sales; never infer vanilla from material alone. */
   public static boolean plain(ItemStack var0) {
      return var0 != null
         && !var0.getType().isAir()
         && var0.getAmount() > 0
         && var0.getAmount() <= var0.getMaxStackSize()
         && !isBox(var0)
         && (!var0.hasItemMeta()
            || (var0.isSimilar(new ItemStack(var0.getType())) && plainMeta(var0.getItemMeta())))
         && CraftEngineItemIdentity.identify(var0) == CraftEngineItemIdentity.Kind.VANILLA;
   }

   static boolean plainMeta(ItemMeta var0) {
      if (var0 == null) {
         return false;
      }
      if (!var0.getPersistentDataContainer().isEmpty()) {
         return false;
      }
      if (var0.hasDisplayName() || var0.hasItemName() || var0.hasLore()) {
         return false;
      }
      if (var0.hasEnchants() || var0.hasAttributeModifiers() || var0.isUnbreakable()) {
         return false;
      }
      return !var0.hasCustomModelData();
   }

   private boolean bedrock(Player var1) {
      try {
         return Bukkit.getPluginManager().isPluginEnabled("floodgate") && FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (LinkageError | RuntimeException var3) {
         return false;
      }
   }

   private boolean authenticated(Player var1) {
      if (!this.bedrock(var1) && Bukkit.getPluginManager().isPluginEnabled("AuthMe")) {
         try {
            Class var2 = Class.forName("fr.xephi.authme.api.v3.AuthMeApi");
            return Boolean.TRUE.equals(var2.getMethod("isAuthenticated", Player.class).invoke(var2.getMethod("getInstance").invoke(null), var1));
         } catch (Exception var3) {
            return false;
         }
      } else {
         return true;
      }
   }

   private boolean allowed(Player var1) {
      return this.ready
         && !this.closed
         && this.core.isEnabled()
         && this.shop.isEnabled()
         && var1.isOnline()
         && this.authenticated(var1)
         && var1.hasPermission("economyshop.sell")
         && this.shop.getShopConfig().isModuleEnabled("admin-shop")
         && (!this.shop.getShopConfig().isBlockCreative() || var1.getGameMode() != GameMode.CREATIVE)
         && !this.blocked.contains(var1.getUniqueId());
   }

   private static boolean permit(Player var0, String var1) {
      return var1 == null || var1.isBlank() || var0.hasPermission(var1);
   }

   private Set<Material> exclusions(Player var1) {
      HashSet var2 = new HashSet();
      String var3 = this.shop.getStorage().getPlayerData(var1.getUniqueId(), "sell_exclusions");
      if (var3 != null) {
         for (String var7 : var3.split(",")) {
            try {
               var2.add(Material.valueOf(var7.trim()));
            } catch (IllegalArgumentException var9) {
            }
         }
      }

      return var2;
   }

   private ShopItem product(Player var1, Material var2) {
      if (this.shop.getShopConfig().isBlacklisted(var2)) {
         return null;
      }

      ShopItem var3 = this.shop.getShopItemManager().getItemByMaterial(var2);
      if (var3 != null && var3.isEnabled() && var3.getMaterial() == var2 && permit(var1, var3.getPermission())) {
         ShopCategory var4 = this.shop.getCategoryManager().getCategory(var3.getCategoryId());
         if (var4 == null || !var4.isEnabled() || !permit(var1, var4.getPermission())) {
            return null;
         } else {
            return var3.getItemData() != null && !var3.getItemData().isBlank() && !plain(var3.getDisplayItem()) ? null : var3;
         }
      } else {
         return null;
      }
   }

   private static boolean safeBox(ItemStack var0) {
      if (isBox(var0) && var0.getAmount() == 1 && CraftEngineItemIdentity.identify(var0) == CraftEngineItemIdentity.Kind.VANILLA) {
         BlockStateMeta var1 = (BlockStateMeta)var0.getItemMeta();
         ShulkerBox var2 = (ShulkerBox)var1.getBlockState();
         return var1.getPersistentDataContainer().isEmpty()
            && !var1.hasEnchants()
            && !var1.isUnbreakable()
            && var2.getPersistentDataContainer().isEmpty()
            && !var2.isLocked()
            && var2.getLootTable() == null;
      } else {
         return false;
      }
   }

   ShulkerBuyback.Quote quote(Player var1, boolean var2) {
      int var3 = var1.getInventory().getHeldItemSlot();
      Set var4 = this.exclusions(var1);
      ArrayList var5 = new ArrayList();
      LinkedHashMap var6 = new LinkedHashMap();
      ItemStack[] var7 = var1.getInventory().getStorageContents();
      int var8 = 0;

      for (int var9 = 0; var9 < Math.min(36, var7.length); var9++) {
         if (!var2 || var9 == var3) {
            ItemStack var10 = var7[var9];
            if (safeBox(var10)) {
               var6.put(var9, var10.clone());
               ShulkerBox var11 = (ShulkerBox)((BlockStateMeta)var10.getItemMeta()).getBlockState();
               var8++;

               for (int var12 = 0; var12 < 27; var12++) {
                  ItemStack var13 = var11.getInventory().getItem(var12);
                  if (plain(var13) && !var4.contains(var13.getType())) {
                     var5.add(new ShulkerBuyback.Leaf(var9, var12, var13.clone()));
                  }
               }
            } else if (!var2 && plain(var10) && !var4.contains(var10.getType())) {
               var6.put(var9, var10.clone());
               var5.add(new ShulkerBuyback.Leaf(var9, -1, var10.clone()));
            }
         }
      }

      TreeMap<Material, Integer> var26 = new TreeMap();

      for (ShulkerBuyback.Leaf var29 : (java.lang.Iterable<ShulkerBuyback.Leaf>) var5) {
         var26.merge(var29.stack.getType(), var29.stack.getAmount(), Math::addExact);
      }

      double var28 = this.shop.getShopConfig().isModuleEnabled("sales-tax") ? this.shop.getShopConfig().getSalesTax() / 100.0 : 0.0;
      if (Double.isFinite(var28) && !(var28 < 0.0) && !(var28 > 1.0)) {
         ArrayList var30 = new ArrayList();
         HashMap<Material, Integer> var31 = new HashMap();
         BigDecimal var14 = BigDecimal.ZERO;
         int var15 = 0;

         for (Entry var17 : var26.entrySet()) {
            ShopItem var18 = this.product(var1, (Material)var17.getKey());
            if (var18 != null) {
               int var19 = (Integer)var17.getValue();
               if (var18.getStockMode() == StockMode.FINITE) {
                  var19 = Math.min(var19, Math.max(0, var18.getMaxStock() - var18.getCurrentStock()));
               }

               if (var19 > 0) {
                  double var20 = var18.getStockMode() == StockMode.FINITE && var18.isDynamicPricing()
                     ? this.shop.getPricingService().getFiniteSellMultiplier(var18.getCurrentStock(), var18.getMaxStock(), var19)
                     : this.shop.getPricingService().getSellMultiplier(((Material)var17.getKey()).name(), var19);
                  if (Double.isFinite(var20) && !(var20 <= 0.0)) {
                     BigDecimal var22 = var18.getEffectiveSellPrice(var1, var20);
                     if (var22 != null && var22.signum() > 0) {
                        BigDecimal var23 = MoneyUtil.round(var22.multiply(BigDecimal.valueOf(var19)));
                        BigDecimal var24 = MoneyUtil.tax(var23, BigDecimal.valueOf(var28));
                        BigDecimal var25 = MoneyUtil.sellerReceives(var23, var24);
                        if (var25.signum() > 0) {
                           var30.add(new ShulkerBuyback.Line(var18.getId(), (Material)var17.getKey(), var19, var22, var23, var24, var25));
                           var31.put((Material)var17.getKey(), var19);
                           var14 = var14.add(var25);
                           var15 = Math.addExact(var15, var19);
                        }
                     }
                  }
               }
            }
         }

         if (Double.isFinite(var14.doubleValue()) && var14.compareTo(new BigDecimal("1000000000000")) <= 0) {
            LinkedHashMap var32 = new LinkedHashMap();
            LinkedHashMap<Integer, LinkedHashMap<Integer, ItemStack>> var33 = new LinkedHashMap();

            for (ShulkerBuyback.Leaf var37 : (java.lang.Iterable<ShulkerBuyback.Leaf>) var5) {
               int var40 = Math.min(var37.stack.getAmount(), var31.getOrDefault(var37.stack.getType(), 0));
               if (var40 != 0) {
                  var31.put(var37.stack.getType(), (Integer)var31.get(var37.stack.getType()) - var40);
                  ItemStack var21 = var37.stack.clone();
                  var21.setAmount(var21.getAmount() - var40);
                  ItemStack var44 = var21.getAmount() == 0 ? null : var21;
                  if (var37.inner < 0) {
                     var32.put(var37.outer, var44);
                  } else {
                     var33.computeIfAbsent(var37.outer, var0 -> new LinkedHashMap<>()).put(var37.inner, var44);
                  }
               }
            }

            for (Entry var38 : var33.entrySet()) {
               ItemStack var41 = ((ItemStack)var6.get(var38.getKey())).clone();
               BlockStateMeta var43 = (BlockStateMeta)var41.getItemMeta();
               ShulkerBox var45 = (ShulkerBox)var43.getBlockState();

               for (Entry var47 : (java.lang.Iterable<Entry>) ((Map)var38.getValue()).entrySet()) {
                  var45.getInventory().setItem((Integer)var47.getKey(), (ItemStack)var47.getValue());
               }

               var43.setBlockState(var45);
               var41.setItemMeta(var43);
               var32.put((Integer)var38.getKey(), var41);
            }

            ArrayList var36 = new ArrayList();

            for (Entry var42 : (java.lang.Iterable<Entry>) var32.entrySet()) {
               var36.add(new ShulkerBuyback.Slot((Integer)var42.getKey(), (ItemStack)var6.get(var42.getKey()), (ItemStack)var42.getValue()));
            }

            return new ShulkerBuyback.Quote(
               UUID.randomUUID(), System.currentTimeMillis(), var2, var3, List.copyOf(var36), List.copyOf(var30), var14, var15, var8
            );
         } else {
            throw new IllegalStateException(EditableMessages.text("回收金额超限", "buyback.quote-b7cc32ea4616"));
         }
      } else {
         throw new IllegalStateException(EditableMessages.text("无效税率", "buyback.quote-7ee441b58f51"));
      }
   }

   static boolean same(ShulkerBuyback.Quote var0, ShulkerBuyback.Quote var1) {
      return var0.hand == var1.hand
         && (!var0.hand || var0.held == var1.held)
         && var0.count == var1.count
         && var0.net.compareTo(var1.net) == 0
         && var0.slots.equals(var1.slots)
         && var0.lines.equals(var1.lines);
   }

   private boolean unchanged(Player var1, ShulkerBuyback.Quote var2) {
      return (!var2.hand || var1.getInventory().getHeldItemSlot() == var2.held)
         && var2.slots.stream().allMatch(var1x -> Objects.equals(var1x.before, var1.getInventory().getItem(var1x.index)));
   }

   private boolean currentIdentityEligible(Player var1, ShulkerBuyback.Quote var2) {
      ItemStack[] var3 = var1.getInventory().getStorageContents();
      for (ShulkerBuyback.Slot var5 : var2.slots) {
         if (var5.index < 0 || var5.index >= var3.length) {
            return false;
         }

         ItemStack var6 = var3[var5.index];
         if (var6 == null) {
            return false;
         }

         if (isBox(var5.before)) {
            if (!safeBox(var6)) {
               return false;
            }

            ItemMeta var7 = var5.before.getItemMeta();
            ItemMeta var8 = var5.after.getItemMeta();
            ItemMeta var9 = var6.getItemMeta();
            if (!(var7 instanceof BlockStateMeta) || !(var8 instanceof BlockStateMeta) || !(var9 instanceof BlockStateMeta)) {
               return false;
            }

            ShulkerBox var10 = (ShulkerBox)((BlockStateMeta)var7).getBlockState();
            ShulkerBox var11 = (ShulkerBox)((BlockStateMeta)var8).getBlockState();
            ShulkerBox var12 = (ShulkerBox)((BlockStateMeta)var9).getBlockState();

            for (int var13 = 0; var13 < 27; var13++) {
               ItemStack var14 = var10.getInventory().getItem(var13);
               ItemStack var15 = var11.getInventory().getItem(var13);
               if (!Objects.equals(var14, var15)) {
                  ItemStack var16 = var12.getInventory().getItem(var13);
                  if (var16 == null || !plain(var16)) {
                     return false;
                  }
               }
            }
         } else if (!plain(var6)) {
            return false;
         }
      }

      return true;
   }

   private boolean validQuote(Player var1, ShulkerBuyback.Quote var2) {
      if (!this.unchanged(var1, var2)) {
         return false;
      }
      if (!this.currentIdentityEligible(var1, var2)) {
         return false;
      }

      Set var3 = this.exclusions(var1);
      double var4 = this.shop.getShopConfig().isModuleEnabled("sales-tax") ? this.shop.getShopConfig().getSalesTax() / 100.0 : 0.0;
      if (Double.isFinite(var4) && !(var4 < 0.0) && !(var4 > 1.0)) {
         for (ShulkerBuyback.Line var7 : var2.lines) {
            ShopItem var8 = this.product(var1, var7.material);
            if (var8 != null && var8.getId() == var7.id && !var3.contains(var7.material)) {
               if (var8.getStockMode() == StockMode.FINITE && var8.getMaxStock() - var8.getCurrentStock() < var7.quantity) {
                  return false;
               }

               double var9 = var8.getStockMode() == StockMode.FINITE && var8.isDynamicPricing()
                  ? this.shop.getPricingService().getFiniteSellMultiplier(var8.getCurrentStock(), var8.getMaxStock(), var7.quantity)
                  : this.shop.getPricingService().getSellMultiplier(var7.material.name(), var7.quantity);
               if (Double.isFinite(var9) && !(var9 <= 0.0)) {
                  BigDecimal var11 = var8.getEffectiveSellPrice(var1, var9);
                  if (var11 != null && var11.compareTo(var7.unit) == 0) {
                     BigDecimal var12 = MoneyUtil.round(var11.multiply(BigDecimal.valueOf(var7.quantity)));
                     BigDecimal var13 = MoneyUtil.tax(var12, BigDecimal.valueOf(var4));
                     if (var12.compareTo(var7.gross) == 0 && var13.compareTo(var7.tax) == 0 && MoneyUtil.sellerReceives(var12, var13).compareTo(var7.net) == 0) {
                        continue;
                     }

                     return false;
                  }

                  return false;
               }

               return false;
            }

            return false;
         }

         return true;
      } else {
         return false;
      }
   }

   private void open(Player var1, boolean var2) {
      if (!this.allowed(var1)) {
         var1.sendMessage(EditableMessages.text("§e当前无法回收，或有结算待管理员核对", "buyback.open-35b44da0038b"));
      } else if (this.busy.contains(var1.getUniqueId())) {
         var1.sendMessage(EditableMessages.text("§e上一笔交易仍在处理", "buyback.open-f63389edf5d5"));
      } else {
         try {
            ShulkerBuyback.Quote var3 = this.quote(var1, var2);
            if (var3.count == 0) {
               var1.sendMessage(EditableMessages.text("§e没有可回收的普通商品，已排除特殊物品和受保护的盒子", "buyback.open-d7a285db147e"));
               return;
            }

            this.pending.put(var1.getUniqueId(), var3);
            if (this.bedrock(var1)) {
               this.bedrockPreview(var1, var3, 0);
            } else {
               this.preview(var1, var3, 0);
            }
         } catch (RuntimeException var5) {
            var1.sendMessage(EditableMessages.text("§c无法生成预览，物品和余额未改变", "buyback.open-2c273555c5c3"));
            Logger var10000 = this.core.getLogger();
            String var4 = String.valueOf(var5);
            var10000.warning(EditableMessages.format("buyback.open-d0c433aee121", "[潜影盒回收] 预览失败：{0}", new Object[]{var4}));
         }
      }
   }

   private void bedrockPreview(Player var1, ShulkerBuyback.Quote var2, int var3) {
      if (this.allowed(var1) && this.pending.get(var1.getUniqueId()) == var2) {
         int var4 = Math.max(1, (var2.lines.size() + 19) / 20);
         StringBuilder var5 = new StringBuilder(EditableMessages.text("保留所有潜影盒、特殊物品及排除项\n", "buyback.bedrockPreview-26e10cfde9a6"));

         for (int var6 = var3 * 20; var6 < Math.min(var2.lines.size(), (var3 + 1) * 20); var6++) {
            ShulkerBuyback.Line var7 = var2.lines.get(var6);
            ShopItem var8 = this.shop.getShopItemManager().getItem(var7.id);
            var5.append(PriceHistoryUtil.getDisplayName(var8.getDisplayItem()))
               .append(" × ")
               .append(var7.quantity)
               .append("，")
               .append(MoneyUtil.format(var7.net))
               .append('\n');
         }

         var5.append(EditableMessages.text("总计 ", "buyback.bedrockPreview-df1c26055f9f"))
            .append(var2.count)
            .append(EditableMessages.text(" 个，税后到账 ", "buyback.bedrockPreview-eff1a17390b5"))
            .append(MoneyUtil.format(var2.net))
            .append(EditableMessages.text("\n第 ", "buyback.bedrockPreview-16f83ded0d24"))
            .append(var3 + 1)
            .append('/')
            .append(var4)
            .append(EditableMessages.text(" 页，报价60秒有效", "buyback.bedrockPreview-f976f2c291d0"));
         ArrayList<Runnable> var9 = new ArrayList();
         Builder var10 = SimpleForm.builder().title(EditableMessages.text("确认出售，潜影盒保留", "buyback.bedrockPreview-0eb447a883c9")).content(var5.toString());
         var10.button(EditableMessages.text("确认出售", "buyback.bedrockPreview-adfea8c31d64"), Type.PATH, "textures/items/emerald");
         var9.add(() -> this.confirm(var1, var2.token));
         if (var3 > 0) {
            var10.button(EditableMessages.text("上一页", "buyback.bedrockPreview-c9b9ae7a6144"), Type.PATH, "textures/items/arrow");
            var9.add(() -> this.bedrockPreview(var1, var2, var3 - 1));
         }

         if (var3 + 1 < var4) {
            var10.button(EditableMessages.text("下一页", "buyback.bedrockPreview-8a8542f69648"), Type.PATH, "textures/items/arrow");
            var9.add(() -> this.bedrockPreview(var1, var2, var3 + 1));
         }

         var10.button(EditableMessages.text("取消", "buyback.bedrockPreview-2cd0f3be8738"), Type.PATH, "textures/blocks/barrier");
         var9.add(() -> this.pending.remove(var1.getUniqueId(), var2));
         var10.validResultHandler(var4x -> Bukkit.getScheduler().runTask(this.core, () -> {
            int var5x = var4x.clickedButtonId();
            if (this.allowed(var1) && this.pending.get(var1.getUniqueId()) == var2 && var5x >= 0 && var5x < var9.size()) {
               ((Runnable)var9.get(var5x)).run();
            }
         }));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var10);
      }
   }

   private static ItemStack icon(Material var0, String var1, List<String> var2) {
      ItemStack var3 = new ItemStack(var0);
      var3.editMeta(var2x -> {
         var2x.setDisplayName(var1);
         var2x.setLore(var2);
      });
      return var3;
   }

   private String summary(ShulkerBuyback.Quote var1) {
      StringBuilder var2 = new StringBuilder(
         var1.hand
            ? EditableMessages.text("只出售手持盒内普通商品\n", "buyback.summary-3fd8342b8770")
            : EditableMessages.text("出售背包及全部潜影盒内普通商品\n", "buyback.summary-e95440f489d7")
      );
      var2.append(EditableMessages.text("保留所有盒子、排除项和特殊物品\n\n", "buyback.summary-970fbe281a96"));
      int var3 = 0;

      for (ShulkerBuyback.Line var5 : var1.lines) {
         if (var3++ >= 25) {
            var2.append(EditableMessages.text("另有 ", "buyback.summary-dff74742a6f0"))
               .append(var1.lines.size() - 25)
               .append(EditableMessages.text(" 类，Java界面可分页查看\n", "buyback.summary-93059462c35a"));
            break;
         }

         ShopItem var6 = this.shop.getShopItemManager().getItem(var5.id);
         var2.append(PriceHistoryUtil.getDisplayName(var6.getDisplayItem()))
            .append(" × ")
            .append(var5.quantity)
            .append("，")
            .append(MoneyUtil.format(var5.net))
            .append('\n');
      }

      return var2.append(EditableMessages.text("\n合计 ", "buyback.summary-28e31f616815"))
         .append(var1.count)
         .append(EditableMessages.text(" 个，税后到账 ", "buyback.summary-eff1a17390b5"))
         .append(MoneyUtil.format(var1.net))
         .append(EditableMessages.text("\n报价60秒有效，物品或价格改变需重新确认", "buyback.summary-e57d5d5a54cd"))
         .toString();
   }

   private void preview(Player var1, ShulkerBuyback.Quote var2, int var3) {
      ShulkerBuyback.Preview var4 = new ShulkerBuyback.Preview(var1, var2);
      var4.inventory = Bukkit.createInventory(var4, 54, EditableMessages.text("确认出售，潜影盒保留", "buyback.preview-0eb447a883c9"));

      for (int var5 = 0; var5 < 45 && var3 * 45 + var5 < var2.lines.size(); var5++) {
         ShulkerBuyback.Line var6 = var2.lines.get(var3 * 45 + var5);
         ShopItem var7 = this.shop.getShopItemManager().getItem(var6.id);
         Inventory var10000 = var4.inventory;
         Material var10002 = var6.material;
         String var10003 = PriceHistoryUtil.getDisplayName(var7.getDisplayItem());
         int var8 = var6.quantity;
         String var10004 = EditableMessages.format("buyback.preview-d408ad836ceb", "§7出售 {0} 个", new Object[]{var8});
         String var9 = MoneyUtil.format(var6.net);
         var10000.setItem(
            var5, icon(var10002, var10003, List.of(var10004, EditableMessages.format("buyback.preview-c9f3af9a26fe", "§7税后到账 {0}", new Object[]{var9})))
         );
      }

      if (var3 > 0) {
         var4.inventory.setItem(45, icon(Material.ARROW, EditableMessages.text("上一页", "buyback.preview-c9b9ae7a6144"), List.of()));
         var4.actions.put(45, () -> this.preview(var1, var2, var3 - 1));
      }

      if ((var3 + 1) * 45 < var2.lines.size()) {
         var4.inventory.setItem(53, icon(Material.ARROW, EditableMessages.text("下一页", "buyback.preview-8a8542f69648"), List.of()));
         var4.actions.put(53, () -> this.preview(var1, var2, var3 + 1));
      }

      var4.inventory
         .setItem(
            48,
            icon(
               Material.BARRIER,
               EditableMessages.text("§c取消", "buyback.preview-1f6905c8f40f"),
               List.of(EditableMessages.text("不扣除物品和余额", "buyback.preview-a6d34bb78d4a"))
            )
         );
      var4.actions.put(48, () -> {
         this.pending.remove(var1.getUniqueId(), var2);
         var1.closeInventory();
      });
      Inventory var13 = var4.inventory;
      Material var14 = Material.EMERALD;
      String var10 = MoneyUtil.format(var2.net);
      String var15 = EditableMessages.format("buyback.preview-16c7e7d6dafc", "§a确认出售，到账 {0}", new Object[]{var10});
      int var12 = var2.boxes;
      int var11 = var2.count;
      var13.setItem(
         49,
         icon(
            var14,
            var15,
            List.of(
               EditableMessages.format("buyback.preview-2ea8a9f44452", "§7共 {0} 个物品，扫描 {1} 个潜影盒", new Object[]{var11, var12}),
               EditableMessages.text("§7盒子和未出售物品保留", "buyback.preview-374a6dca177d")
            )
         )
      );
      var4.actions.put(49, () -> this.confirm(var1, var2.token));
      var1.openInventory(var4.inventory);
   }

   void confirm(Player var1, UUID var2) {
      ShulkerBuyback.Quote var3 = this.pending.get(var1.getUniqueId());
      if (var3 != null && var3.token.equals(var2) && !this.busy.contains(var1.getUniqueId())) {
         this.pending.remove(var1.getUniqueId());
         if (this.allowed(var1) && System.currentTimeMillis() - var3.created <= 60000L && this.validQuote(var1, var3)) {
            this.busy.add(var1.getUniqueId());

            String var4;
            try {
               var4 = this.journal(var1, var3, "PREPARED", true);
            } catch (RuntimeException var6) {
               this.busy.remove(var1.getUniqueId());
               var1.sendMessage(EditableMessages.text("§c无法备份本次交易，未扣除物品", "buyback.confirm-da5ed58df529"));
               return;
            }

            this.core.asyncTasks().supplyIo(EditableMessages.text("潜影盒回收备份", "buyback.confirm-bc97c0945791"), () -> {
               this.write(var4, true);
               return true;
            }, var3x -> this.commit(var1, var3), var2x -> {
               this.busy.remove(var1.getUniqueId());
               var1.sendMessage(EditableMessages.text("§c交易备份失败，物品和余额未改变", "buyback.lambda_confirm_2-1cf80e506225"));
            });
         } else {
            var1.sendMessage(EditableMessages.text("§e物品、价格或回收条件改变，请重新确认", "buyback.confirm-f49f37614e51"));
         }
      }
   }

   private void commit(Player var1, ShulkerBuyback.Quote var2) {
      ArrayList var3 = new ArrayList();
      ArrayList var4 = new ArrayList();
      ArrayList var5 = new ArrayList();
      boolean var6 = false;
      boolean var7 = false;
      boolean var8 = false;
      String var9 = "ABORTED";

      try {
         if (!this.allowed(var1) || !this.unchanged(var1, var2) || System.currentTimeMillis() - var2.created > 60000L) {
            return;
         }

         for (int var13 : var2.lines.stream().mapToInt(ShulkerBuyback.Line::id).distinct().sorted().toArray()) {
            ReentrantLock var14 = TransactionLock.getShopSellLock(var13);
            if (!var14.tryLock()) {
               var1.sendMessage(EditableMessages.text("§e商城繁忙，未扣除物品，请重试", "buyback.commit-6dc4ab1b054f"));
               return;
            }

            var3.add(var14);
            var4.add(var13);
         }

         if (!this.validQuote(var1, var2)) {
            var1.sendMessage(EditableMessages.text("§e行情或库存改变，请重新确认", "buyback.commit-ba712bdbeb70"));
            return;
         }

         for (ShulkerBuyback.Line var68 : var2.lines) {
            ShopSellEvent var75 = new ShopSellEvent(var1, this.shop.getShopItemManager().getItem(var68.id), var68.quantity, var68.gross);
            Bukkit.getPluginManager().callEvent(var75);
            if (var75.isCancelled()) {
               var1.sendMessage(EditableMessages.text("§e服务器规则取消了本次出售", "buyback.commit-4181782d4ede"));
               return;
            }
         }

         var1.closeInventory();
         if (!this.allowed(var1) || !this.validQuote(var1, var2)) {
            return;
         }

         for (ShulkerBuyback.Line var69 : var2.lines) {
            ShopItem var76 = this.shop.getShopItemManager().getItem(var69.id);
            if (var76.getStockMode() == StockMode.FINITE) {
               this.shop.getStockManager().addStock(var69.id, var69.quantity);
               var5.add(var69);
            }
         }

         for (ShulkerBuyback.Slot var70 : var2.slots) {
            var1.getInventory().setItem(var70.index, var70.after == null ? null : var70.after.clone());
         }

         var6 = true;
         var7 = true;
         if (this.shop.getEconomyProvider().deposit(var1, var2.net.doubleValue())) {
            var8 = true;
            var9 = "PAID";

            for (ShulkerBuyback.Line var72 : var2.lines) {
               this.shop.getPricingService().recordSell(var72.material.name(), var72.quantity);
               this.shop
                  .getTransactionManager()
                  .logTransaction(
                     ShopTransaction.builder()
                        .type(TransactionType.SELL)
                        .playerUuid(var1.getUniqueId())
                        .playerName(var1.getName())
                        .material(var72.material.name())
                        .itemName(var72.material.name())
                        .quantity(var72.quantity)
                        .unitPrice(var72.unit)
                        .totalPrice(var72.net)
                        .tax(var72.tax)
                        .timestamp(System.currentTimeMillis())
                        .build()
                  );
            }

            for (ShulkerBuyback.Line var73 : var2.lines) {
               this.core
                  .asyncTasks()
                  .runIo(
                     EditableMessages.text("回收价格历史", "buyback.commit-7ad0318820ce"),
                     () -> this.shop.getStorage().savePriceHistory(PriceHistoryUtil.keyFromMaterial(var73.material), var73.unit.doubleValue())
                  );
            }

            int var80 = var2.count;
            String var36 = MoneyUtil.format(var2.net);
            int var35 = var80;
            var1.sendMessage(EditableMessages.format("buyback.commit-5868c9c548f8", "§a已出售 {0} 个物品，到账 {1} 狗头币，潜影盒和未售物品已保留", new Object[]{var35, var36}));
            return;
         }

         var7 = false;
         if (var2.slots.stream().allMatch(var1x -> Objects.equals(var1x.after, var1.getInventory().getItem(var1x.index)))) {
            for (ShulkerBuyback.Slot var71 : var2.slots) {
               var1.getInventory().setItem(var71.index, var71.before.clone());
            }

            var6 = false;
            var9 = "DEPOSIT_FAILED_ROLLED_BACK";
            var1.sendMessage(EditableMessages.text("§e到账失败，物品已原样恢复", "buyback.commit-90ad374248ea"));
         } else {
            var9 = "RESTORE_CONFLICT";
            this.blocked.add(var1.getUniqueId());
            String var32 = String.valueOf(var2.token);
            var1.sendMessage(EditableMessages.format("buyback.commit-3ce553ce5479", "§c到账失败且背包被其他操作改变，请管理员按流水核对 {0}", new Object[]{var32}));
         }
      } catch (RuntimeException var59) {
         var9 = var8 ? "PAID_BOOKKEEPING_ERROR" : (var7 ? "PAYMENT_UNCERTAIN" : "ABORTED");
         if (!var7 && !var8) {
            if (var6) {
               if (var2.slots.stream().allMatch(var1x -> Objects.equals(var1x.after, var1.getInventory().getItem(var1x.index)))) {
                  for (ShulkerBuyback.Slot var12 : var2.slots) {
                     var1.getInventory().setItem(var12.index, var12.before.clone());
                  }
               } else {
                  var9 = "RESTORE_CONFLICT";
                  this.blocked.add(var1.getUniqueId());
               }
            }
         } else {
            this.blocked.add(var1.getUniqueId());
            Logger var79 = this.core.getLogger();
            String var10002 = String.valueOf(var2.token);
            String var41 = String.valueOf(var59);
            String var40 = var10002;
            String var39 = var9;
            var79.severe(EditableMessages.format("buyback.commit-98aea1ae92f9", "[潜影盒回收] {0} {1} {2}", new Object[]{var39, var40, var41}));
         }

         String var42 = String.valueOf(var2.token);
         var1.sendMessage(EditableMessages.format("buyback.commit-455a6d5793d3", "§c结算异常，请管理员核对流水 {0}", new Object[]{var42}));
         return;
      } finally {
         if (!var8 && !var7) {
            for (ShulkerBuyback.Line var20 : (java.lang.Iterable<ShulkerBuyback.Line>) var5) {
               try {
                  this.shop.getStockManager().deductStock(var20.id, var20.quantity);
               } catch (RuntimeException var58) {
                  this.blocked.add(var1.getUniqueId());
                  var9 = "RESTORE_CONFLICT";
                  Logger var10000 = this.core.getLogger();
                  String var10001 = String.valueOf(var2.token);
                  String var46 = String.valueOf(var58);
                  String var45 = var10001;
                  var10000.severe(EditableMessages.format("buyback.commit-69bda02622b4", "[潜影盒回收] 库存恢复待人工核对 {0} {1}", new Object[]{var45, var46}));
               }
            }
         }

         for (int var77 = var3.size() - 1; var77 >= 0; var77--) {
            ((ReentrantLock)var3.get(var77)).unlock();
            TransactionLock.cleanupShopSell((Integer)var4.get(var77));
         }

         if (this.blocked.contains(var1.getUniqueId())) {
            this.unresolved.put(var2.token, var1.getUniqueId());
         }

         this.busy.remove(var1.getUniqueId());
         String var78 = this.journal(var1, var2, var9, false);
         this.core.asyncTasks().runIo(EditableMessages.text("潜影盒出售流水", "buyback.commit-e4259a95bb14"), () -> this.write(var78, true));
      }
   }

   private String journal(Player var1, ShulkerBuyback.Quote var2, String var3, boolean var4) {
      JsonObject var5 = new JsonObject();
      var5.addProperty("format", 2);
      var5.addProperty("transaction", var2.token.toString());
      var5.addProperty("player", var1.getUniqueId().toString());
      var5.addProperty("status", var3);
      var5.addProperty("time", System.currentTimeMillis());
      var5.addProperty("net", var2.net);
      var5.addProperty("count", var2.count);
      if (var4) {
         JsonArray var6 = new JsonArray();
         int var7 = 0;

         for (ShulkerBuyback.Slot var9 : var2.slots) {
            JsonObject var10 = new JsonObject();
            var10.addProperty("slot", var9.index);
            byte[] var11 = var9.before.serializeAsBytes();
            byte[] var12 = var9.after == null ? new byte[0] : var9.after.serializeAsBytes();
            var7 += var11.length + var12.length;
            if (var7 > 2097152) {
               throw new IllegalStateException(EditableMessages.text("交易快照超限", "buyback.journal-e461fb3de55c"));
            }

            var10.addProperty("before", Base64.getEncoder().encodeToString(var11));
            var10.addProperty("after", Base64.getEncoder().encodeToString(var12));
            var6.add(var10);
         }

         var5.add("slots", var6);
      }

      return var5 + "\n";
   }

   private void write(String var1, boolean var2) {
      try {
         synchronized (this.auditLock) {
            Path var4 = this.core.getDataFolder().toPath().resolve("data/shulker-buyback/audit.jsonl");
            Files.createDirectories(var4.getParent());

            try (FileChannel var5 = FileChannel.open(var4, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
               ByteBuffer var6 = StandardCharsets.UTF_8.encode(var1);

               while (var6.hasRemaining()) {
                  var5.write(var6);
               }

               if (var2) {
                  var5.force(true);
               }
            }
         }
      } catch (Exception var12) {
         throw new IllegalStateException(var12);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void openShop(InventoryOpenEvent var1) {
      if (var1.getInventory().getHolder() instanceof SellToShopHolder && var1.getInventory().getSize() == 54) {
         GuiConfig var2 = this.shop.getGuiConfigManager().get("sell-to-shop");
         if (Arrays.stream(var2.getListingSlots()).anyMatch(var0 -> var0 == 49) || var2.getSlot("back") == 49 || var2.getSlot("sell-all") == 49) {
            return;
         }

         ItemStack var3 = var1.getInventory().getItem(49);
         if (var3 != null && !var3.getType().isAir() && !var3.getType().name().endsWith("STAINED_GLASS_PANE")) {
            return;
         }

         ItemStack var4 = icon(
            Material.SHULKER_BOX,
            EditableMessages.text("§e一键出售，包含潜影盒", "buyback.openShop-b4161ba5b81e"),
            List.of(
               EditableMessages.text("§7出售背包和全部潜影盒内普通商品", "buyback.openShop-dfd970716fbb"),
               EditableMessages.text("§7盒子、排除项和特殊物品保留", "buyback.openShop-24ead8c9d948"),
               EditableMessages.text("§7先预览，再确认", "buyback.openShop-b93b976beac1")
            )
         );
         var4.editMeta(var1x -> var1x.getPersistentDataContainer().set(this.buttonKey, PersistentDataType.BYTE, (byte)1));
         var1.getInventory().setItem(49, var4);
      }
   }

   @EventHandler(priority = EventPriority.LOWEST)
   public void click(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2) {
         Inventory var6 = var1.getView().getTopInventory();
         if (var6.getHolder() instanceof ShulkerBuyback.Preview var4) {
            var1.setCancelled(true);
            if (var4.owner.equals(var2.getUniqueId())) {
               Runnable var7 = var4.actions.get(var1.getRawSlot());
               if (var7 != null) {
                  Bukkit.getScheduler().runTask(this.core, () -> {
                     if (var2.isOnline() && !this.closed) {
                        var7.run();
                     }
                  });
               }
            }
         } else if (var6.getHolder() instanceof SellToShopHolder && var1.getRawSlot() == 49 && !var1.isCancelled()) {
            ItemStack var8 = var6.getItem(49);
            if (var8 != null && var8.getItemMeta().getPersistentDataContainer().has(this.buttonKey, PersistentDataType.BYTE)) {
               var1.setCancelled(true);
               Bukkit.getScheduler().runTask(this.core, () -> this.open(var2, false));
            }
         }
      }
   }

   @EventHandler
   public void drag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof ShulkerBuyback.Preview) {
         var1.setCancelled(true);
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      this.pending.remove(var1.getPlayer().getUniqueId());
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void command(PlayerCommandPreprocessEvent var1) {
      String var2 = var1.getMessage().trim().toLowerCase(Locale.ROOT);
      if (Set.of("/sell", "/sell hand", "/shop sell", "/shop sell hand").contains(var2) && isBox(var1.getPlayer().getInventory().getItemInMainHand())) {
         var1.setCancelled(true);
         if (this.shop.getShopConfig().isModuleEnabled("sell-commands") || var2.equals("/shop sell")) {
            this.open(var1.getPlayer(), true);
         }
      }
   }

   record Leaf(int outer, int inner, ItemStack stack) {
   }

   record Line(int id, Material material, int quantity, BigDecimal unit, BigDecimal gross, BigDecimal tax, BigDecimal net) {
   }

   private static final class Preview implements InventoryHolder {
      final UUID owner;
      final UUID token;
      final Map<Integer, Runnable> actions = new HashMap<>();
      Inventory inventory;

      Preview(Player var1, ShulkerBuyback.Quote var2) {
         this.owner = var1.getUniqueId();
         this.token = var2.token;
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }

   record Quote(
      UUID token, long created, boolean hand, int held, List<ShulkerBuyback.Slot> slots, List<ShulkerBuyback.Line> lines, BigDecimal net, int count, int boxes
   ) {
   }

   record Slot(int index, ItemStack before, ItemStack after) {
   }
}
