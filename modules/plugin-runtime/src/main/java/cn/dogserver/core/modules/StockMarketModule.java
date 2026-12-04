package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.EditableMessages;
import cn.dogserver.stock.BedrockStockHomeForm;
import cn.dogserver.stock.Chart;
import cn.dogserver.stock.ChartMaps;
import cn.dogserver.stock.Market;
import cn.dogserver.stock.StockHomeView;
import cn.dogserver.stock.JavaStockHomeInventory;
import com.google.gson.Gson;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.function.BiConsumer;
import java.util.logging.Logger;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class StockMarketModule extends AbstractModule implements Listener {
   private static final Gson JSON = new Gson();
   private Market.State state;
   private Economy economy;
   private Path file;
   private boolean saving;
   private boolean paused;
   private boolean closed;
   private ChartMaps charts;
   private long cap;
   private long riskCap;
   private long barMillis;
   private int feeBps;
   private final Map<UUID, UUID> forms = new HashMap<>();
   private final Map<UUID, Integer> ranges = new HashMap<>();

   public StockMarketModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "stock-market";
   }

   @Override
   public void enable() {
      if (this.saving) {
         throw new IllegalStateException(EditableMessages.text("股市仍在完成上一笔存档写入，请稍后重载此模块", "stock-market.enable-aee8e09644e7"));
      }

      this.closed = false;
      this.paused = false;
      RegisteredServiceProvider var1 = Bukkit.getServicesManager().getRegistration(Economy.class);
      if (var1 == null) {
         throw new IllegalStateException(EditableMessages.text("股市需要现有经济服务", "stock-market.enable-ee36a3b41c9e"));
      }

      this.economy = (Economy)var1.getProvider();
      this.file = this.plugin.getDataFolder().toPath().resolve("data/stock-market/state.json");
      this.cap = Math.max(10000L, Math.min(100000000L, this.plugin.getConfig().getLong("stock-market.capital-limit-cents", 50000000L)));
      this.riskCap = Math.max(1000L, Math.min(this.cap, this.plugin.getConfig().getLong("stock-market.risk-limit-cents", 10000000L)));
      this.feeBps = Math.max(25, Math.min(500, this.plugin.getConfig().getInt("stock-market.fee-bps", 50)));
      this.barMillis = Math.max(60000L, this.plugin.getConfig().getLong("stock-market.bar-seconds", 600L) * 1000L);

      try {
         this.state = Files.exists(this.file)
            ? JSON.fromJson(Files.readString(this.file), Market.State.class)
            : Market.create(System.currentTimeMillis(), new SecureRandom().nextLong());
         Market.validate(this.state);
      } catch (Exception var4) {
         throw new IllegalStateException(EditableMessages.text("股市存档读取失败，未覆盖原文件", "stock-market.enable-75e0e9665b8a"), var4);
      }

      this.charts = new ChartMaps(this.plugin, () -> this.state, this.barMillis);
      this.register(this.charts);
      this.register(this);
      this.tasks().repeating(() -> {
         if (!this.closed && !this.paused && !this.saving && System.currentTimeMillis() - this.state.lastBar >= this.barMillis) {
            Market.State var1x = this.copy();
            Market.step(var1x, System.currentTimeMillis());
            this.save(var1x, () -> {});
         }
      }, 20L, 200L);
      if (!this.state.pending.isEmpty()) {
         Logger var10000 = this.plugin.getLogger();
         int var3 = this.state.pending.size();
         var10000.warning(EditableMessages.format("stock-market.enable-9aeb5f60b9c9", "[股市] {0} 笔资金转账待管理员核对，只冻结相关账户，不会自动重复付款", new Object[]{var3}));
      }
   }

   @Override
   public void disable() {
      this.closed = true;
      if (this.charts != null) {
         this.charts.close();
      }

      this.forms.clear();
      this.ranges.clear();

      for (Player var2 : Bukkit.getOnlinePlayers()) {
         if (var2.getOpenInventory().getTopInventory().getHolder() instanceof StockMarketModule.Page) {
            var2.closeInventory();
         }
      }
   }

   private Market.State copy() {
      return Market.copy(this.state);
   }

   private static void write(Path var0, String var1) {
      try {
         Files.createDirectories(var0.getParent());
         Path var2 = var0.resolveSibling("state.json.tmp");
         byte[] var3 = var1.getBytes(StandardCharsets.UTF_8);

         try (FileChannel var4 = FileChannel.open(var2, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            ByteBuffer var5 = ByteBuffer.wrap(var3);

            while (var5.hasRemaining()) {
               var4.write(var5);
            }

            var4.force(true);
         }

         Files.move(var2, var0, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } catch (Exception var9) {
         throw new IllegalStateException(EditableMessages.text("股市保存失败", "stock-market.write-846f8ae95988"), var9);
      }
   }

   private void save(Market.State var1, Runnable var2) {
      Market.validate(var1);
      this.saving = true;
      this.plugin.asyncTasks().supplyIo(EditableMessages.text("股市持久化", "stock-market.save-73ad32e64824"), () -> {
         write(this.file, JSON.toJson(var1));
         return true;
      }, var3 -> {
         this.state = var1;
         this.saving = false;
         if (!this.closed) {
            var2.run();
         }
      }, var1x -> {
         this.saving = false;
         this.paused = true;
         Logger var10000 = this.plugin.getLogger();
         String var2x = String.valueOf(var1x);
         var10000.severe(EditableMessages.format("stock-market.lambda_save_2-1988b937ee6e", "[股市] 写盘失败，交易已暂停，未自动重试资金操作：{0}", new Object[]{var2x}));
      });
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
      return !this.closed && var1.isOnline() && var1.hasPermission("dogstock.use") && this.authenticated(var1);
   }

   private boolean tradeReady(Player var1) {
      if (!this.allowed(var1)) {
         return false;
      }

      if (!this.paused && !this.saving) {
         return true;
      }

      var1.sendMessage(EditableMessages.text("§e股市正在保存或暂时维护，请稍后重试", "stock-market.tradeReady-1b3f8a4ea934"));
      return false;
   }

   private static long cents(String var0) {
      try {
         long var1 = new BigDecimal(var0).setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact();
         if (var1 >= 100L && var1 <= 100000000L) {
            return var1;
         } else {
            throw new ArithmeticException();
         }
      } catch (Exception var3) {
         throw new IllegalArgumentException(EditableMessages.text("请输入1至100万之间的金额，最多两位小数", "stock-market.cents-d286014c8863"));
      }
   }

   private static String money(long var0) {
      return BigDecimal.valueOf(var0, 2).toPlainString();
   }

   public boolean execute(CommandSender var1, String[] var2) {
      try {
         if (var2.length > 0 && var2[0].equalsIgnoreCase("admin")) {
            this.admin(var1, Arrays.copyOfRange(var2, 1, var2.length));
            return true;
         }

         if (!(var1 instanceof Player var3)) {
            var1.sendMessage(EditableMessages.text("/stock admin status，玩家在游戏内使用 /stock", "stock-market.execute-7966a331eb89"));
            return true;
         }

         if (!this.allowed(var3)) {
            var3.sendMessage(EditableMessages.text("§c请先登录，并确认拥有股市权限", "stock-market.execute-d9d8afc48a7a"));
            return true;
         }

         if (var2.length == 0) {
            this.home(var3);
            return true;
         }

         switch (var2[0].toLowerCase(Locale.ROOT)) {
            case "deposit":
               this.transfer(var3, "DEPOSIT", cents(var2[1]));
               break;
            case "withdraw":
               this.transfer(var3, "WITHDRAW", cents(var2[1]));
               break;
            case "withdrawall":
               this.withdrawAll(var3);
               break;
            case "chart":
               this.charts.show(var3, var2.length > 1 ? var2[1] : "farm", this.range(var3));
               break;
            case "buy":
            case "sell":
               this.preview(var3, var2[1], var2[0].equalsIgnoreCase("buy"), Integer.parseInt(var2[2]));
               break;
            default:
               var3.sendMessage(EditableMessages.text("§e/stock，或 /stock deposit 金额、/stock withdraw 金额", "stock-market.execute-06054c0d1f33"));
         }
      } catch (IllegalArgumentException | IndexOutOfBoundsException var6) {
         var1.sendMessage(
            "§e" + (var6.getMessage() == null ? EditableMessages.text("参数不正确，请使用 /stock", "stock-market.execute-d5582525e5ec") : var6.getMessage())
         );
      }

      return true;
   }

   private void admin(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("dogstock.admin")) {
         var1.sendMessage(EditableMessages.text("没有股市管理权限", "stock-market.admin-209e46177886"));
      } else if (var2.length == 0 || var2[0].equals("status")) {
         String var10001 = money(this.state.bankCash);
         String var10002 = money(this.state.feesBurned);
         int var10003 = this.state.pending.size();
         boolean var8 = this.paused;
         int var7 = var10003;
         String var6 = var10002;
         String var5 = var10001;
         var1.sendMessage(
            EditableMessages.format("stock-market.admin-1692d59844d7", "股市资金池 {0}，销毁手续费 {1}，待核对 {2} 笔，暂停={3}", new Object[]{var5, var6, var7, var8})
         );
         this.state.pending.values().forEach(var1x -> var1.sendMessage(var1x.id + " " + var1x.type + " " + var1x.player + " " + money(var1x.cents)));
      } else if (var2[0].equals("fund") && var1 instanceof Player var9) {
         this.transfer(var9, "FUND", cents(var2[1]));
      } else if (!var2[0].equals("resolve") || var2.length != 4 || !var2[3].equals("confirm")) {
         var1.sendMessage(
            EditableMessages.text("/stock admin fund 金额，管理员本人出资；/stock admin resolve 流水ID applied|cancel confirm", "stock-market.admin-f28e3f8ec5ac")
         );
      } else if (!this.saving && !this.paused) {
         Market.Movement var3 = this.state.pending.get(var2[1]);
         if (var3 == null) {
            throw new IllegalArgumentException(EditableMessages.text("没有该笔待核对转账", "stock-market.admin-76dffaef00c5"));
         }

         Market.State var4 = this.copy();
         if (var2[2].equals("applied")) {
            Market.externalApplied(var4, var3, Long.MAX_VALUE);
         } else {
            if (!var2[2].equals("cancel")) {
               throw new IllegalArgumentException(EditableMessages.text("核对结果只能是 applied 或 cancel", "stock-market.admin-ef85641ead1c"));
            }

            var4.pending.remove(var3.id);
         }

         this.save(var4, () -> var1.sendMessage(EditableMessages.text("已保存核对结果，没有再次调用付款接口", "stock-market.lambda_admin_1-f1e973529853")));
      } else {
         throw new IllegalArgumentException(EditableMessages.text("保存中或写盘异常，请先处理文件问题", "stock-market.admin-d74872fa3992"));
      }
   }

   private void transfer(Player var1, String var2, long var3) {
      if (this.tradeReady(var1)) {
         String var5 = var1.getUniqueId().toString();
         if (Market.frozen(this.state, var5)) {
            throw new IllegalArgumentException(EditableMessages.text("该账户有转账待核对，请联系管理员", "stock-market.transfer-c8cf27550c66"));
         }

         if (!var2.equals("FUND") || var1.hasPermission("dogstock.admin")) {
            Market.Movement var6 = new Market.Movement();
            var6.id = UUID.randomUUID().toString();
            var6.player = var5;
            var6.type = var2;
            var6.cents = var3;
            var6.created = System.currentTimeMillis();
            Market.State var7 = this.copy();
            Market.externalApplied(var7, var6, this.cap);
            Market.State var8 = this.copy();
            var8.pending.put(var6.id, var6);
            var8.version++;
            this.save(
               var8,
               () -> {
                  if (var1.isOnline() && this.authenticated(var1)) {
                     EconomyResponse var12;
                     try {
                        var12 = var2.equals("WITHDRAW") ? this.economy.depositPlayer(var1, var3 / 100.0) : this.economy.withdrawPlayer(var1, var3 / 100.0);
                        if (var12 == null) {
                           throw new IllegalStateException(EditableMessages.text("经济接口未返回结果", "stock-market.lambda_transfer_0-9925f43b0dd2"));
                        }
                     } catch (RuntimeException var11) {
                        String var8x = var6.id;
                        var1.sendMessage(
                           EditableMessages.format("stock-market.lambda_transfer_0-8da8939292bc", "§c资金操作结果不确定，已冻结股市账户，请管理员核对流水 {0}", new Object[]{var8x})
                        );
                        Logger var10000 = this.plugin.getLogger();
                        String var10001 = var6.id;
                        String var10 = String.valueOf(var11);
                        String var9 = var10001;
                        var10000.severe(
                           EditableMessages.format("stock-market.lambda_transfer_0-56a9dc87b4ea", "[股市] 经济接口异常，待核对 {0} {1}", new Object[]{var9, var10})
                        );
                        return;
                     }

                     Market.State var7x = this.copy();
                     if (!var12.transactionSuccess()) {
                        var7x.pending.remove(var6.id);
                        this.save(var7x, () -> var1.sendMessage(EditableMessages.text("§e转账未成功，股市余额未改变", "stock-market.lambda_transfer_2-31d1f01bff23")));
                     } else {
                        Market.externalApplied(var7x, var6, this.cap);
                        this.save(
                           var7x,
                           () -> {
                              String var10001x = var2.equals("WITHDRAW")
                                 ? EditableMessages.text("已转出 ", "stock-market.lambda_transfer_3-2b32091ba93e")
                                 : (
                                    var2.equals("FUND")
                                       ? EditableMessages.text("已向市场出资 ", "stock-market.lambda_transfer_3-2592800b2e28")
                                       : EditableMessages.text("已转入 ", "stock-market.lambda_transfer_3-34dc80410330")
                                 );
                              String var6xx = money(var3);
                              String var5x = var10001x;
                              var1.sendMessage(
                                 EditableMessages.format("stock-market.lambda_transfer_3-c6b89a21ecef", "§a{0}{1} 狗头币", new Object[]{var5x, var6xx})
                              );
                              this.home(var1);
                           }
                        );
                     }
                  } else {
                     Market.State var6x = this.copy();
                     var6x.pending.remove(var6.id);
                     this.save(var6x, () -> {});
                  }
               }
            );
         }
      }
   }

   private String accountText(Player var1) {
      Market.Account var2 = this.state.accounts.get(var1.getUniqueId().toString());
      if (var2 == null) {
         var2 = new Market.Account();
      }

      long var3 = 0L;

      for (Entry var6 : var2.holdings.entrySet()) {
         var3 += ((Market.Position)var6.getValue()).shares * Market.company(this.state, (String)var6.getKey()).price;
      }

      long var16 = var3 - Market.exposure(var2);
      String var10000 = money(var2.cash);
      String var10001 = money(var3);
      String var10002 = Chart.color(var16);
      String var10003 = var16 > 0L ? "+" : "";
      String var10004 = money(var16);
      String var10005 = money(this.cap);
      String var10006 = money(this.riskCap);
      double var14 = this.feeBps / 100.0;
      String var13 = var10006;
      String var12 = var10005;
      String var11 = var10004;
      String var10 = var10003;
      String var9 = var10002;
      String var8 = var10001;
      String var7 = var10000;
      return EditableMessages.format(
         "stock-market.accountText-66ea81b38cb2",
         "§f可用资金 §6{0} §f狗头币\n§f持仓市值 §6{1} §f浮动盈亏 {2}{3}{4}\n§7持仓成本上限 {5}，风险股 {6}\n§7买卖手续费各{7}%，另有价差",
         new Object[]{var7, var8, var9, var10, var11, var12, var13, var14}
      );
   }

   private String detail(Player var1, Market.Company var2) {
      Market.Account var3 = this.state.accounts.get(var1.getUniqueId().toString());
      Market.Position var4 = var3 == null ? null : var3.holdings.get(var2.id);
      long var5 = var4 == null ? 0L : var4.shares;
      long var7 = var4 == null ? 0L : var4.cost;
      long var9 = var5 * var2.price;
      long var11 = var9 - var7;
      String var10000 = Chart.color(var2.price - var2.dayOpen);
      String var10001 = money(var2.price);
      String var10002 = Chart.color(var2.price - var2.dayOpen);
      String var10003 = Chart.percent(var2.price, var2.dayOpen);
      String var10005 = money(var9);
      String var10006 = money(var7);
      String var10007 = Chart.color(var11);
      String var10008 = var11 > 0L ? "+" : "";
      String var10009 = money(var11);
      String var10010 = var2.description;
      String var10011 = String.format(Locale.ROOT, "%.2f", var2.demand);
      String var10012 = String.format(Locale.ROOT, "%.2f", var2.earnings);
      String var10013 = var2.news;
      long var10014 = this.barMillis / 60000L;
      String var30 = money(this.state.bankCash);
      long var28 = var10014;
      String var27 = var10013;
      String var26 = var10012;
      String var25 = var10011;
      String var24 = var10010;
      String var23 = var10009;
      String var22 = var10008;
      String var21 = var10007;
      String var20 = var10006;
      String var19 = var10005;
      long var17 = var5;
      String var16 = var10003;
      String var15 = var10002;
      String var14 = var10001;
      String var13 = var10000;
      return EditableMessages.format(
         "stock-market.detail-943d8e8db256",
         "§f现价 {0}{1} §f今日 {2}{3}\n§f持有 {4} 股，市值 {5}\n§f成本 {6}，浮动盈亏 {7}{8}{9}\n§7{10}\n§7订单 {11}，盈利 {12}\n§7{13}\n§7行情周期 {14} 分钟\n§7流动资金 {15}",
         new Object[]{var13, var14, var15, var16, var17, var19, var20, var21, var22, var23, var24, var25, var26, var27, var28, var30}
      );
   }

   private Material icon(Market.Company var1) {
      return switch (var1.risk) {
         case 0 -> Material.WHEAT;
         case 1 -> Material.MINECART;
         case 2 -> Material.IRON_INGOT;
         default -> Material.REDSTONE;
      };
   }

   private ItemStack item(Material var1, String var2, String var3) {
      ItemStack var4 = new ItemStack(var1);
      var4.editMeta(var2x -> {
         var2x.displayName(LegacyComponentSerializer.legacySection().deserialize(var2).decoration(TextDecoration.ITALIC, false));
         var2x.setItemName(ChatColor.stripColor(var2));
         var2x.setLore(var3.isBlank() ? List.of() : Arrays.asList(var3.split("\n")));
      });
      return var4;
   }

   private StockMarketModule.Page page(Player var1, int var2, String var3) {
      StockMarketModule.Page var4 = new StockMarketModule.Page(var1);
      var4.inventory = Bukkit.createInventory(var4, var2, var3);
      return var4;
   }

   private void button(StockMarketModule.Page var1, int var2, Material var3, String var4, String var5, Runnable var6) {
      var1.inventory.setItem(var2, this.item(var3, var4, var5));
      var1.clicks.put(var2, var6);
   }

   private void form(Player var1, BiConsumer<UUID, UUID> var2) {
      UUID var3 = UUID.randomUUID();
      this.forms.put(var1.getUniqueId(), var3);
      var2.accept(var1.getUniqueId(), var3);
   }

   private void back(Player var1, UUID var2, Runnable var3) {
      this.tasks().next(() -> {
         if (this.allowed(var1) && var2.equals(this.forms.get(var1.getUniqueId()))) {
            this.forms.remove(var1.getUniqueId());

            try {
               var3.run();
            } catch (IllegalArgumentException var5) {
               var1.sendMessage("§e" + var5.getMessage());
            }
         }
      });
   }

   private int range(Player var1) {
      return this.ranges.getOrDefault(var1.getUniqueId(), 96);
   }

   private int held(Player var1, String var2) {
      Market.Account var3 = this.state.accounts.get(var1.getUniqueId().toString());
      Market.Position var4 = var3 == null ? null : var3.holdings.get(var2);
      return var4 == null ? 0 : var4.shares;
   }

   private Map<String, Integer> holdings(Player var1) {
      Market.Account var2 = this.state.accounts.get(var1.getUniqueId().toString());
      Map<String, Integer> var3 = new HashMap<>();
      if (var2 != null) {
         for (Entry<String, Market.Position> var5 : var2.holdings.entrySet()) {
            var3.put(var5.getKey(), var5.getValue().shares);
         }
      }

      return var3;
   }

   private String rangeLabel(Player var1) {
      int var2 = this.range(var1);
      return EditableMessages.format("stock-market.rangeLabel-67fde0079478", "最近{0}个行情点", new Object[]{var2});
   }

   private void cycleRange(Player var1) {
      int var2 = this.range(var1);
      this.ranges.put(var1.getUniqueId(), var2 == 96 ? 6 : (var2 == 6 ? 36 : 96));
   }

   private void home(Player var1) {
      if (this.allowed(var1)) {
         this.charts.clear(var1);
         if (this.bedrock(var1)) {
            this.form(
               var1,
               (var2x, var3x) -> BedrockStockHomeForm.send(
                  var1,
                  var3x,
                  this.accountText(var1),
                  StockHomeView.rows(this.state, this.holdings(var1)),
                  action -> this.back(var1, var3x, action),
                  id -> this.companyPage(var1, id),
                  () -> this.amountForm(var1, true),
                  () -> this.amountForm(var1, false),
                  () -> this.withdrawAll(var1)
               )
            );
         } else {
            StockMarketModule.Page var2 = this.page(var1, 27, EditableMessages.text("股市", "stock-market.home-b6f19996399c"));
            List<StockHomeView.Row> var7 = StockHomeView.rows(this.state, this.holdings(var1));
            JavaStockHomeInventory.render(var2.inventory, var2.clicks, var7,
               id -> Market.company(this.state, id), this::icon, company -> this.detail(var1, company),
               () -> this.accountText(var1), EditableMessages::text, this::item,
               id -> this.companyPage(var1, id), amount -> this.transfer(var1, "DEPOSIT", amount),
               amount -> this.transfer(var1, "WITHDRAW", amount), () -> this.withdrawAll(var1));
            var1.openInventory(var2.inventory);
         }
      }
   }

   private void companyPage(Player var1, String var2) {
      if (this.allowed(var1)) {
         Market.Company var3 = Market.company(this.state, var2);
         String var4 = this.rangeLabel(var1);
         if (this.bedrock(var1)) {
            this.form(
               var1,
               (var5x, var6x) -> {
                  Builder var7x = SimpleForm.builder().title(var3.name).content(this.detail(var1, var3));
                  var7x.button(EditableMessages.text("查看地图走势", "stock-market.lambda_companyPage_0-bed27dfd6e69"), Type.PATH, "textures/items/map_filled");

                  for (boolean var11x : new boolean[]{true, false}) {
                     for (int var15 : new int[]{1, 10, 100}) {
                        String var10001 = var11x
                           ? EditableMessages.text("§c买入", "stock-market.lambda_companyPage_0-091d60819354")
                           : EditableMessages.text("§a卖出", "stock-market.lambda_companyPage_0-d3240593c7c0");
                        int var17 = var15;
                        String var16 = var10001;
                        var7x.button(
                           EditableMessages.format("stock-market.lambda_companyPage_0-681a5114398a", "{0}{1}股", new Object[]{var16, var17}),
                           Type.PATH,
                           var11x ? "textures/items/emerald" : "textures/items/gold_ingot"
                        );
                     }
                  }

                  String var18 = var4;
                  var7x.button(
                        EditableMessages.format("stock-market.lambda_companyPage_0-e1007ee32433", "地图范围，{0}", new Object[]{var18}),
                        Type.PATH,
                        "textures/items/clock_item"
                     )
                     .button(EditableMessages.text("返回股市", "stock-market.lambda_companyPage_0-f0137147444c"), Type.PATH, "textures/items/arrow");
                  var7x.validResultHandler(var4xx -> this.back(var1, var6x, () -> {
                     int var4xxx = var4xx.clickedButtonId();
                     if (var4xxx == 0) {
                        this.charts.show(var1, var2, this.range(var1));
                     } else if (var4xxx >= 1 && var4xxx <= 6) {
                        this.preview(var1, var2, var4xxx <= 3, new int[]{1, 10, 100}[(var4xxx - 1) % 3]);
                     } else if (var4xxx == 7) {
                        this.cycleRange(var1);
                        this.companyPage(var1, var2);
                     } else if (var4xxx == 8) {
                        this.home(var1);
                     }
                  }));
                  FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var7x);
               }
            );
         } else {
            StockMarketModule.Page var5 = this.page(var1, 27, var3.name);
            var5.inventory.setItem(4, this.item(this.icon(var3), Chart.color(var3.price - var3.dayOpen) + var3.name, this.detail(var1, var3)));

            for (int var6 = 0; var6 < 3; var6++) {
               int var7 = new int[]{1, 10, 100}[var6];
               int var10002 = 10 + var6;
               int var8 = var7;
               this.button(
                  var5,
                  var10002,
                  Material.RED_CONCRETE,
                  EditableMessages.format("stock-market.companyPage-f28208806c12", "§c买入{0}股", new Object[]{var8}),
                  "",
                  () -> this.preview(var1, var2, true, var7)
               );
               var10002 = 19 + var6;
               int var9 = var7;
               this.button(
                  var5,
                  var10002,
                  Material.LIME_CONCRETE,
                  EditableMessages.format("stock-market.companyPage-b4f840891c9c", "§a卖出{0}股", new Object[]{var9}),
                  "",
                  () -> this.preview(var1, var2, false, var7)
               );
            }

            this.button(
               var5,
               14,
               Material.FILLED_MAP,
               EditableMessages.text("§e查看地图走势", "stock-market.companyPage-4e73c7409777"),
               "§7" + var4,
               () -> this.charts.show(var1, var2, this.range(var1))
            );
            String var10 = var4;
            this.button(
               var5,
               15,
               Material.CLOCK,
               EditableMessages.format("stock-market.companyPage-e1007ee32433", "地图范围，{0}", new Object[]{var10}),
               EditableMessages.text("§7点击切换", "stock-market.companyPage-175cac87b718"),
               () -> {
                  this.cycleRange(var1);
                  this.companyPage(var1, var2);
               }
            );
            this.button(
               var5, 16, Material.SUNFLOWER, EditableMessages.text("刷新报价", "stock-market.companyPage-4d7c423e3f20"), "", () -> this.companyPage(var1, var2)
            );
            this.button(var5, 26, Material.ARROW, EditableMessages.text("返回股市", "stock-market.companyPage-f0137147444c"), "", () -> this.home(var1));
            var1.openInventory(var5.inventory);
         }
      }
   }

   private void withdrawAll(Player var1) {
      if (this.allowed(var1)) {
         Market.Account var2 = this.state.accounts.get(var1.getUniqueId().toString());
         if (var2 != null && var2.cash > 0L) {
            this.transfer(var1, "WITHDRAW", var2.cash);
         } else {
            var1.sendMessage(EditableMessages.text("§e股市钱包没有可转出的余额", "stock-market.withdrawAll-5e3d7f0686bf"));
         }
      }
   }

   private void amountForm(Player var1, boolean var2) {
      this.form(
         var1,
         (var3, var4) -> FloodgateApi.getInstance()
            .sendForm(
               var3,
               CustomForm.builder()
                  .title(
                     var2
                        ? EditableMessages.text("转入股市钱包", "stock-market.lambda_amountForm_0-72a6e1f7cbe7")
                        : EditableMessages.text("转出股市钱包", "stock-market.lambda_amountForm_0-3ed3aceaede7")
                  )
                  .input(
                     EditableMessages.text("狗头币金额", "stock-market.lambda_amountForm_0-7cbe4ba42a5e"),
                     EditableMessages.text("例如100或1000", "stock-market.lambda_amountForm_0-e0860ab689e9")
                  )
                  .validResultHandler(var4x -> this.back(var1, var4, () -> {
                     try {
                        this.transfer(var1, var2 ? "DEPOSIT" : "WITHDRAW", cents(var4x.asInput(0)));
                     } catch (IllegalArgumentException var5) {
                        var1.sendMessage("§e" + var5.getMessage());
                     }
                  }))
            )
      );
   }

   private void preview(Player var1, String var2, boolean var3, int var4) {
      if (this.tradeReady(var1)) {
         Market.Quote var5 = Market.quote(this.state, var2, var3, var4, this.feeBps);
         String var6 = Market.company(this.state, var2).name;
         Market.State var7 = this.copy();
         Market.trade(var7, var1.getUniqueId().toString(), var5, this.cap, this.riskCap);
         long var8 = System.currentTimeMillis();
         Runnable var10 = () -> {
            if (this.tradeReady(var1)) {
               try {
                  if (System.currentTimeMillis() - var8 > 20000L) {
                     throw new IllegalArgumentException(EditableMessages.text("报价已过期，请重新确认", "stock-market.lambda_preview_0-73d7de727dc8"));
                  }

                  Market.State var8x = this.copy();
                  Market.trade(var8x, var1.getUniqueId().toString(), var5, this.cap, this.riskCap);
                  this.save(
                     var8x,
                     () -> {
                        String var10001 = var3
                           ? EditableMessages.text("买入", "stock-market.lambda_preview_1-a1557ec3b077")
                           : EditableMessages.text("卖出", "stock-market.lambda_preview_1-fb28ba14091d");
                        String var10004x = var3
                           ? EditableMessages.text("扣除", "stock-market.lambda_preview_1-4db040ea6d5f")
                           : EditableMessages.text("到账", "stock-market.lambda_preview_1-f6895534788c");
                        String var10x = money(var5.total());
                        String var9x = var10004x;
                        int var8xx = var4;
                        String var7xx = var6;
                        String var6xx = var10001;
                        var1.sendMessage(
                           EditableMessages.format(
                              "stock-market.lambda_preview_1-6a9a9fefc151", "§a已{0}{1} {2}股，{3}{4} 狗头币", new Object[]{var6xx, var7xx, var8xx, var9x, var10x}
                           )
                        );
                        this.home(var1);
                     }
                  );
               } catch (IllegalArgumentException var9) {
                  var1.sendMessage("§e" + var9.getMessage());
               }
            }
         };
         String var10000 = var3
            ? EditableMessages.text("买入", "stock-market.preview-a1557ec3b077")
            : EditableMessages.text("卖出", "stock-market.preview-fb28ba14091d");
         String var10003 = money(var5.gross());
         String var10004 = money(var5.fee());
         String var10005 = var3
            ? EditableMessages.text("扣除 ", "stock-market.preview-56ef1ed44251")
            : EditableMessages.text("到账 ", "stock-market.preview-3546a2f635e1");
         String var10006 = money(var5.total());
         String var20 = this.detail(var1, Market.company(this.state, var2));
         String var19 = var10006;
         String var18 = var10005;
         String var17 = var10004;
         String var16 = var10003;
         int var15 = var4;
         String var14 = var6;
         String var13 = var10000;
         String var11 = EditableMessages.format(
            "stock-market.preview-03c4c9976b75",
            "{0}{1} {2}股\n成交金额 {3}\n手续费 {4}\n实际{5}{6} 狗头币\n报价20秒有效，行情变化后需重新确认\n\n{7}",
            new Object[]{var13, var14, var15, var16, var17, var18, var19, var20}
         );
         if (this.bedrock(var1)) {
            this.form(
               var1,
               (var5x, var6x) -> FloodgateApi.getInstance()
                  .sendForm(
                     var5x,
                     SimpleForm.builder()
                        .title(EditableMessages.text("确认股票交易", "stock-market.lambda_preview_2-9397c8521569"))
                        .content(var11)
                        .button(EditableMessages.text("确认交易", "stock-market.lambda_preview_2-68e5f4b4b143"), Type.PATH, "textures/items/emerald")
                        .button(EditableMessages.text("取消", "stock-market.lambda_preview_2-2cd0f3be8738"), Type.PATH, "textures/blocks/barrier")
                        .validResultHandler(var5xx -> this.back(var1, var6x, () -> {
                           if (var5xx.clickedButtonId() == 0) {
                              var10.run();
                           } else {
                              this.companyPage(var1, var2);
                           }
                        }))
                  )
            );
         } else {
            StockMarketModule.Page var12 = this.page(var1, 27, EditableMessages.text("确认股票交易", "stock-market.preview-9397c8521569"));
            var12.inventory.setItem(4, this.item(Material.PAPER, EditableMessages.text("§e交易明细", "stock-market.preview-b0067373f874"), var11));
            this.button(var12, 11, Material.LIME_CONCRETE, EditableMessages.text("§a确认交易", "stock-market.preview-cc20ba9f8714"), var11, var10);
            this.button(var12, 15, Material.BARRIER, EditableMessages.text("取消", "stock-market.preview-2cd0f3be8738"), "", () -> this.companyPage(var1, var2));
            var1.openInventory(var12.inventory);
         }
      }
   }

   @EventHandler
   public void click(InventoryClickEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof StockMarketModule.Page var2) {
         var1.setCancelled(true);
         if (var1.getWhoClicked() instanceof Player var5 && var2.owner.equals(var5.getUniqueId())) {
            Runnable var6 = var2.clicks.get(var1.getRawSlot());
            if (var6 != null) {
               this.tasks().next(() -> {
                  if (this.allowed(var5)) {
                     try {
                        var6.run();
                     } catch (IllegalArgumentException var4) {
                        var5.sendMessage("§e" + var4.getMessage());
                     }
                  }
               });
            }
         }
      }
   }

   @EventHandler
   public void drag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof StockMarketModule.Page) {
         var1.setCancelled(true);
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      this.forms.remove(var1.getPlayer().getUniqueId());
      this.ranges.remove(var1.getPlayer().getUniqueId());
   }

   private static final class Page implements InventoryHolder {
      final UUID owner;
      final Map<Integer, Runnable> clicks = new HashMap<>();
      Inventory inventory;

      Page(Player var1) {
         this.owner = var1.getUniqueId();
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }
}
