package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.io.BatchedYamlIO;
import cn.dogserver.experience.BountyLifecycle;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.scheduler.BukkitTask;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class BountyMarketModule extends AbstractModule implements Listener {
   static int itemLimit(String type) {
      return "POOL_ITEM".equals(type) ? POOL_ITEM_LIMIT : SINGLE_ITEM_LIMIT;
   }

   private static final int SINGLE_ITEM_LIMIT = 2304;
   private static final int POOL_ITEM_LIMIT = 1000000;
   private final Map<UUID, Inventory> menus = new HashMap<>();
   private final Map<UUID, List<String>> displayed = new HashMap<>();
   private final Map<UUID, String> menuMode = new HashMap<>();
   private final Map<UUID, String> detailId = new HashMap<>();
   private final Map<UUID, Integer> pages = new HashMap<>();
   private final Map<UUID, Boolean> myListings = new HashMap<>();
   private final Map<UUID, BountyMarketModule.Draft> drafts = new HashMap<>();
   private final Map<UUID, String> anvilStep = new HashMap<>();
   private final Map<UUID, String> poolDeliveryId = new HashMap<>();
   private final Map<UUID, Inventory> anvilMenus = new HashMap<>();
   private final Set<UUID> anvilTransitions = new HashSet<>();
   private final Set<UUID> pendingInputs = new HashSet<>();
   private static final int[] LISTING_SLOTS = new int[]{10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};
   private YamlConfiguration data;
   private Path file;
   private Economy economy;
   private boolean readOnly;
   // Main thread only. Keep a pool locked from before Vault until PAID reaches disk.
   private final Set<String> settling = new HashSet<>();
   private final Set<String> awaiting = new HashSet<>();
   private boolean needsFlush;
   private Map<String, String> chineseNames = Map.of();

   private void finishSettlementWrites() {
      if (!needsFlush) return;
      try {
         BatchedYamlIO.saveNow(plugin, file.toFile(), data);
         needsFlush = false;
      } catch (IOException error) {
         throw new IllegalStateException("多人收购记录尚未写入，暂停重载", error);
      }
   }

   public BountyMarketModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "bounty-market";
   }

   @Override
   public void enable() {
      finishSettlementWrites();
      RegisteredServiceProvider var1 = Bukkit.getServicesManager().getRegistration(Economy.class);
      if (var1 == null) {
         throw new IllegalStateException("玩家悬赏需要 Vault 经济服务");
      }

      this.economy = (Economy)var1.getProvider();
      this.file = this.plugin.getDataFolder().toPath().resolve("data/bounties/state.yml");
      this.data = new YamlConfiguration();
      if (Files.exists(this.file)) {
         try {
            this.data.load(this.file.toFile());
         } catch (Exception var5) {
            throw new IllegalStateException("悬赏数据损坏；原文件已保留", var5);
         }
      }

      this.loadChineseNames();
      this.register(this);
      ConfigurationSection var2 = this.data.getConfigurationSection("listings");
      if (var2 != null) {
         for (String var4 : var2.getKeys(false)) {
            if (this.poolType(var4)) {
               if (this.status(var4).equals("POOL_SETTLING")) {
                  this.queueRecovery(() -> this.processPoolSettlement(var4));
               } else if (this.status(var4).equals("OPEN") && this.data.getInt(this.root(var4) + ".submitted") >= this.data.getInt(this.root(var4) + ".amount")
                  )
                {
                  this.queueRecovery(() -> this.closePool(var4));
               }
            }
         }
      }

      BountyLifecycle.start(this, super.plugin);
   }

   private void queueRecovery(Runnable action) {
      // Keep the Bukkit zero-delay startup handoff tied to this enable's scope.
      var scope = this.tasks();
      BukkitTask[] pending = new BukkitTask[1];
      pending[0] = scope.track(Bukkit.getScheduler().runTask(this.plugin, () -> {
         scope.cancel(pending[0]);
         action.run();
      }));
   }

   private void loadChineseNames() {
      Path var1 = this.plugin.getDataFolder().toPath().getParent().resolve("Geyser-Spigot/locales/zh_cn.json");
      if (!Files.isRegularFile(var1)) {
         this.plugin.getLogger().warning("悬赏未找到 Geyser 中文语言文件，物品名暂用原版 ID。");
      } else {
         try (BufferedReader var2 = Files.newBufferedReader(var1, StandardCharsets.UTF_8)) {
            JsonObject var3 = JsonParser.parseReader(var2).getAsJsonObject();
            HashMap var4 = new HashMap();

            for (String var6 : var3.keySet()) {
               if (var6.startsWith("item.minecraft.") || var6.startsWith("block.minecraft.")) {
                  var4.put(var6, var3.get(var6).getAsString());
               }
            }

            this.chineseNames = Collections.unmodifiableMap(var4);
         } catch (Exception var9) {
            this.plugin.getLogger().warning("悬赏中文物品名载入失败，暂用原版 ID：" + var9.getMessage());
         }
      }
   }

   private String itemName(Material var1) {
      return var1 == null ? "未知物品" : this.chineseNames.getOrDefault(var1.translationKey(), var1.name());
   }

   private Material materialFromInput(String var1) {
      if (var1 != null && !var1.isBlank()) {
         Material var2 = Material.matchMaterial(var1.strip());
         if (var2 != null) {
            return var2;
         }

         for (Material var6 : Material.values()) {
            if (var6.isItem() && this.itemName(var6).equals(var1.strip())) {
               return var6;
            }
         }

         return null;
      } else {
         return null;
      }
   }

   private String description(String var1) {
      String var2 = this.root(var1);
      if (!this.itemType(var1)) {
         return BountyLifecycle.description(this.data.getString(var2 + ".description", ""), this, var1);
      }

      Material var3 = Material.matchMaterial(this.data.getString(var2 + ".material", ""));
      return BountyLifecycle.description((this.poolType(var1) ? "多人收购 " : "收集 ") + this.data.getInt(var2 + ".amount") + " 个 " + this.itemName(var3), this, var1);
   }

   @Override
   public void disable() {
      BountyLifecycle.stop();
      settling.clear();
      awaiting.clear();

      for (Inventory var2 : this.anvilMenus.values()) {
         var2.clear();
      }

      this.menus.clear();
      this.displayed.clear();
      this.menuMode.clear();
      this.detailId.clear();
      this.pages.clear();
      this.myListings.clear();
      this.drafts.clear();
      this.anvilStep.clear();
      this.poolDeliveryId.clear();
      this.anvilMenus.clear();
      this.anvilTransitions.clear();
      this.pendingInputs.clear();
      finishSettlementWrites();
   }

   private String root(String var1) {
      return "listings." + var1;
   }

   private String status(String var1) {
      return this.data.getString(this.root(var1) + ".status", "");
   }

   private boolean poolType(String var1) {
      return this.data.getString(this.root(var1) + ".type", "").equals("POOL_ITEM");
   }

   private boolean itemType(String var1) {
      return this.poolType(var1) || this.data.getString(this.root(var1) + ".type", "").equals("ITEM");
   }

   private String statusName(String var1) {
      return switch (var1) {
         case "OPEN" -> "待接取";
         case "TAKEN" -> "进行中";
         case "REVIEW", "ITEM_SUBMITTED" -> "待验收";
         case "COMPLETE" -> "已完成";
         case "CANCELLED" -> "已取消";
         case "POOL_SETTLING" -> "结算中";
         default -> "待核对";
      };
   }

   private String displayStatus(String var1) {
      return this.poolType(var1) && this.status(var1).equals("OPEN") ? "收购中" : this.statusName(this.status(var1));
   }

   private boolean owner(String var1, Player var2) {
      return var2.getUniqueId().toString().equals(this.data.getString(this.root(var1) + ".owner"));
   }

   private boolean worker(String var1, Player var2) {
      return var2.getUniqueId().toString().equals(this.data.getString(this.root(var1) + ".worker"));
   }

   private boolean admin(CommandSender var1) {
      return var1.hasPermission("dogbounty.admin");
   }

   private boolean bedrock(Player var1) {
      try {
         return Bukkit.getPluginManager().isPluginEnabled("floodgate") && FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (Throwable var3) {
         return false;
      }
   }

   private List<String> visible() {
      ConfigurationSection var1 = this.data.getConfigurationSection("listings");
      if (var1 == null) {
         return List.of();
      }

      ArrayList<String> var2 = new ArrayList();

      for (String var4 : var1.getKeys(false)) {
         String var5 = this.status(var4);
         if (var5.equals("OPEN") || var5.equals("TAKEN") || var5.equals("REVIEW") || var5.equals("ITEM_SUBMITTED") || var5.equals("POOL_SETTLING")) {
            var2.add(var4);
         }
      }

      var2.sort(String::compareTo);
      return var2;
   }

   private List<String> browse(Player var1, boolean var2) {
      ArrayList<String> var3 = new ArrayList<>(this.visible());
      if (var2) {
         ConfigurationSection var4 = this.data.getConfigurationSection("listings");
         if (var4 != null) {
            for (String var6 : var4.getKeys(false)) {
               if (!var3.contains(var6)
                  && this.status(var6).equals("COMPLETE")
                  && (
                     this.owner(var6, var1) && this.data.getString(this.root(var6) + ".mail-status", "").equals("PENDING")
                        || this.poolType(var6) && this.data.contains(this.root(var6) + ".contributors." + var1.getUniqueId())
                  )) {
                  var3.add(var6);
               }
            }
         }

         var3.removeIf(
            var2x -> !this.owner(var2x, var1)
               && !this.worker(var2x, var1)
               && (!this.poolType(var2x) || !this.data.contains(this.root(var2x) + ".contributors." + var1.getUniqueId()))
         );
      }

      var3.sort(String::compareTo);
      return var3;
   }

   private double money(String var1) {
      BigDecimal var2 = new BigDecimal(var1).setScale(2, RoundingMode.HALF_UP);
      if (var2.compareTo(BigDecimal.ONE) >= 0 && var2.compareTo(new BigDecimal("1000000")) <= 0) {
         return var2.doubleValue();
      } else {
         throw new IllegalArgumentException("金额须为 1 到 1000000 狗头币");
      }
   }

   private boolean writable(CommandSender var1) {
      if (!this.readOnly) {
         return true;
      }

      var1.sendMessage("§c悬赏数据只读；请联系管理员核对交易。");
      return false;
   }

   public boolean execute(CommandSender var1, String[] var2) {
      if (var2.length > 0 && var2[0].equalsIgnoreCase("admin")) {
         return this.adminCommand(var1, var2);
      } else if (!(var1 instanceof Player var3)) {
         var1.sendMessage("请在游戏内使用 /dogbounty。");
         return true;
      } else {
         if (var2.length == 0 || var2[0].equalsIgnoreCase("list")) {
            this.list(var3);
            return true;
         }

         if (var2.length == 1 && var2[0].equalsIgnoreCase("create")) {
            if (this.bedrock(var3)) {
               this.createForm(var3);
            } else {
               this.openPublish(var3);
            }

            return true;
         } else {
            try {
               switch (var2[0].toLowerCase()) {
                  case "create":
                     if (var2.length >= 5 && var2[1].equalsIgnoreCase("item")) {
                        this.create(var3, "ITEM", var2[2], Integer.parseInt(var2[3]), this.money(var2[4]), "收集 " + var2[3] + " 个 " + var2[2]);
                     } else if (var2.length >= 5 && var2[1].equalsIgnoreCase("pool")) {
                        this.create(var3, "POOL_ITEM", var2[2], Integer.parseInt(var2[3]), this.money(var2[4]), "多人收购 " + var2[3] + " 个 " + var2[2]);
                     } else if (var2.length >= 4 && var2[1].equalsIgnoreCase("build")) {
                        this.create(var3, "BUILD", "", 0, this.money(var2[2]), String.join(" ", Arrays.copyOfRange(var2, 3, var2.length)));
                     } else {
                        this.help(var3);
                     }
                     break;
                  case "view":
                     if (var2.length > 1) {
                        if (this.bedrock(var3)) {
                           this.detailForm(var3, var2[1]);
                        } else {
                           this.openDetail(var3, var2[1]);
                        }
                     } else {
                        this.list(var3);
                     }
                     break;
                  case "take":
                     if (var2.length > 1) {
                        this.take(var3, var2[1]);
                     } else {
                        this.help(var3);
                     }
                     break;
                  case "deliver":
                     if (var2.length > 1) {
                        if (this.poolType(var2[1])) {
                           if (var2.length > 2) {
                              this.deliverPool(var3, var2[1], Integer.parseInt(var2[2]));
                           } else {
                              this.openPoolDelivery(var3, var2[1]);
                           }
                        } else {
                           this.deliver(var3, var2[1]);
                        }
                     } else {
                        this.help(var3);
                     }
                     break;
                  case "submit":
                     if (var2.length > 1) {
                        this.submit(var3, var2[1]);
                     } else {
                        this.help(var3);
                     }
                     break;
                  case "approve":
                     if (var2.length > 1) {
                        this.approve(var3, var2[1]);
                     } else {
                        this.help(var3);
                     }
                     break;
                  case "claim":
                     if (var2.length > 1) {
                        this.claimItem(var3, var2[1]);
                     } else {
                        this.help(var3);
                     }
                     break;
                  case "cancel":
                     if (var2.length > 1) {
                        this.requestCancel(var3, var2[1]);
                     } else {
                        this.help(var3);
                     }
                     break;
                  case "agreecancel":
                     if (var2.length > 1) {
                        this.agreeCancel(var3, var2[1]);
                     } else {
                        this.help(var3);
                     }
                     break;
                  default:
                     this.help(var3);
               }
            } catch (IllegalArgumentException var6) {
               var3.sendMessage("§c参数无效：" + var6.getMessage());
            }

            return true;
         }
      }
   }

   private void help(CommandSender var1) {
      var1.sendMessage("§e/dogbounty create item <物品英文ID> <数量> <报酬>");
      var1.sendMessage("§e/dogbounty create pool <物品英文ID> <总数量> <总报酬>（多人收购）");
      var1.sendMessage("§e/dogbounty deliver <编号> [本次交付数量]");
      var1.sendMessage("§e/dogbounty create build <报酬> <施工说明>");
      var1.sendMessage("§e/dogbounty list|view|take|deliver|submit|approve|claim|cancel|agreecancel <编号>");
   }

   private void list(Player var1) {
      this.list(var1, 0, false);
   }

   private void openParent(Player var1) {
      Bukkit.dispatchCommand(var1, "dgeysermenu open economy");
   }

   private void list(Player var1, int var2, boolean var3) {
      if (this.bedrock(var1)) {
         this.listForm(var1, var2, var3);
      } else {
         List var4 = this.browse(var1, var3);
         int var5 = Math.max(0, Math.min(var2, Math.max(0, (var4.size() - 1) / LISTING_SLOTS.length)));
         List var6 = var4.stream().skip((long)var5 * LISTING_SLOTS.length).limit(LISTING_SLOTS.length).toList();
         Inventory var7 = Bukkit.createInventory(null, 54, "§6§l玩家悬赏市场");

         for (int var8 = 0; var8 < var6.size(); var8++) {
            String var9 = (String)var6.get(var8);
            Material var10 = this.itemType(var9) ? Material.matchMaterial(this.data.getString(this.root(var9) + ".material", "")) : Material.BRICKS;
            if (var10 == null) {
               var10 = Material.PAPER;
            }

            var7.setItem(
               LISTING_SLOTS[var8],
               this.icon(
                  var10,
                  "§e#" + var9 + " §f" + this.description(var9),
                  "§6" + this.data.getDouble(this.root(var9) + ".reward") + " 狗头币",
                  "§7"
                     + this.displayStatus(var9)
                     + (this.poolType(var9) ? " " + this.data.getInt(this.root(var9) + ".submitted") + "/" + this.data.getInt(this.root(var9) + ".amount") : ""),
                  "§e点击查看详情"
               )
            );
         }

         var7.setItem(45, this.icon(Material.ARROW, "§e上一页", "§7第 " + (var5 + 1) + " 页"));
         var7.setItem(47, this.icon(Material.PAPER, "§a发布悬赏", "§7点击进入发布向导"));
         var7.setItem(49, this.icon(Material.BARRIER, "§7返回上一页"));
         var7.setItem(51, this.icon(Material.BOOK, var3 ? "§b全部悬赏" : "§b我的悬赏", "§7点击切换"));
         var7.setItem(53, this.icon(Material.ARROW, "§e下一页", "§7第 " + (var5 + 1) + " 页"));
         this.displayed.put(var1.getUniqueId(), var6);
         this.pages.put(var1.getUniqueId(), var5);
         this.myListings.put(var1.getUniqueId(), var3);
         this.menuMode.put(var1.getUniqueId(), "LIST");
         this.menus.put(var1.getUniqueId(), var7);
         var1.openInventory(var7);
      }
   }

   private ItemStack icon(Material var1, String var2, String... var3) {
      ItemStack var4 = new ItemStack(var1);
      ItemMeta var5 = var4.getItemMeta();
      var5.setDisplayName(var2);
      var5.setLore(List.of(var3));
      var4.setItemMeta(var5);
      return var4;
   }

   @EventHandler
   public void click(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2) {
         UUID var10 = var2.getUniqueId();
         if (this.anvilStep.containsKey(var10) && var1.getView().getTopInventory().getType() == InventoryType.ANVIL) {
            var1.setCancelled(true);
            if (var1.getRawSlot() == 2) {
               ItemStack var11 = var1.getCurrentItem();
               if (var11 != null && var11.getType() == Material.PAPER) {
                  if (var1.getView() instanceof AnvilView var13) {
                     String var19 = var13.getRenameText();
                     if (var19 == null || var19.isBlank()) {
                        var2.sendMessage("§c输入内容为空，请重新填写。");
                        return;
                     }

                     var1.getView().getTopInventory().clear();
                     this.acceptAnvil(var2, var19);
                  } else {
                     var2.sendMessage("§c铁砧界面异常，未提交输入；请联系管理员。");
                  }
               } else {
                  var2.sendMessage("§c右侧尚未生成可提交的纸；请修改输入内容后重试。");
               }
            }
         } else if (var1.getView().getTopInventory() == this.menus.get(var10)) {
            var1.setCancelled(true);
            String var4 = this.menuMode.getOrDefault(var10, "");
            if (var4.equals("PICK") && var1.getClickedInventory() == var2.getInventory()) {
               ItemStack var12 = var1.getCurrentItem();
               if (var12 != null && var12.getType().isItem() && !var12.getType().isAir()) {
                  BountyMarketModule.Draft var17 = this.drafts.get(var10);
                  if (var17 != null) {
                     this.drafts.put(var10, var17.withMaterial(var12.getType()));
                     this.scheduleInput(var2, "AMOUNT", var17.type().equals("POOL_ITEM") ? "1728" : "64");
                  }
               }
            } else if (var1.getClickedInventory() == var1.getView().getTopInventory()) {
               int var5 = var1.getRawSlot();
               if (var4.equals("LIST")) {
                  int var6 = this.pages.getOrDefault(var10, 0);
                  boolean var7 = this.myListings.getOrDefault(var10, false);
                  if (var5 == 49) {
                     this.openParent(var2);
                     return;
                  }

                  if (var5 == 45) {
                     this.list(var2, var6 - 1, var7);
                     return;
                  }

                  if (var5 == 53) {
                     this.list(var2, var6 + 1, var7);
                     return;
                  }

                  if (var5 == 47) {
                     this.openPublish(var2);
                     return;
                  }

                  if (var5 == 51) {
                     this.list(var2, 0, !var7);
                     return;
                  }

                  List var8 = this.displayed.getOrDefault(var10, List.of());

                  for (int var9 = 0; var9 < var8.size(); var9++) {
                     if (LISTING_SLOTS[var9] == var5) {
                        this.openDetail(var2, (String)var8.get(var9));
                        return;
                     }
                  }
               } else if (var4.equals("DETAIL")) {
                  String var14 = this.detailId.get(var10);
                  if (var14 == null) {
                     return;
                  }

                  if (var5 == 22) {
                     this.list(var2, this.pages.getOrDefault(var10, 0), this.myListings.getOrDefault(var10, false));
                     return;
                  }

                  switch (var5) {
                     case 10:
                        this.take(var2, var14);
                        break;
                     case 11:
                        if (this.poolType(var14)) {
                           this.openPoolDelivery(var2, var14);
                           return;
                        }

                        if (this.itemType(var14)) {
                           this.deliver(var2, var14);
                        } else {
                           this.submit(var2, var14);
                        }
                        break;
                     case 12:
                        this.approve(var2, var14);
                        break;
                     case 13:
                     default:
                        return;
                     case 14:
                        this.claimItem(var2, var14);
                        break;
                     case 15:
                        if (this.owner(var14, var2)) {
                           if (this.poolType(var14)) {
                              this.openPoolCloseConfirm(var2, var14);
                              return;
                           }

                           this.requestCancel(var2, var14);
                        } else {
                           this.agreeCancel(var2, var14);
                        }
                  }

                  this.openDetail(var2, var14);
               } else if (var4.equals("PUBLISH")) {
                  if (var5 == 11) {
                     this.drafts.put(var10, new BountyMarketModule.Draft("ITEM", null, 64, 100.0, ""));
                     this.openPicker(var2);
                  } else if (var5 == 13) {
                     this.drafts.put(var10, new BountyMarketModule.Draft("POOL_ITEM", null, 1728, 1000.0, ""));
                     this.openPicker(var2);
                  } else if (var5 == 15) {
                     this.drafts.put(var10, new BountyMarketModule.Draft("BUILD", null, 0, 100.0, ""));
                     this.scheduleInput(var2, "DESCRIPTION", "请输入施工说明");
                  } else if (var5 == 22) {
                     this.list(var2, this.pages.getOrDefault(var10, 0), this.myListings.getOrDefault(var10, false));
                  }
               } else if (var4.equals("POOL_CLOSE_CONFIRM")) {
                  String var15 = this.detailId.get(var10);
                  if (var15 == null) {
                     return;
                  }

                  if (var5 == 11) {
                     this.requestCancel(var2, var15);
                  }

                  if (var5 == 11 || var5 == 15) {
                     this.openDetail(var2, var15);
                  }
               } else if (var4.equals("PICK")) {
                  if (var5 == 22) {
                     this.openPublish(var2);
                  }
               } else if (var4.equals("CONFIRM")) {
                  if (var5 == 11) {
                     BountyMarketModule.Draft var16 = this.drafts.get(var10);
                     if (var16 == null) {
                        return;
                     }

                     if (!var16.type().equals("BUILD")) {
                        this.create(
                           var2,
                           var16.type(),
                           var16.material().name(),
                           var16.amount(),
                           var16.reward(),
                           "收集 " + var16.amount() + " 个 " + var16.material().name()
                        );
                     } else {
                        this.create(var2, "BUILD", "", 0, var16.reward(), var16.description());
                     }

                     this.drafts.remove(var10);
                     this.list(var2, 0, true);
                  } else if (var5 == 15) {
                     this.drafts.remove(var10);
                     this.openPublish(var2);
                  }
               }
            }
         }
      }
   }

   @EventHandler
   public void drag(InventoryDragEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2
         && (
            var1.getView().getTopInventory() == this.menus.get(var2.getUniqueId())
               || this.anvilStep.containsKey(var2.getUniqueId()) && var1.getView().getTopInventory().getType() == InventoryType.ANVIL
         )) {
         var1.setCancelled(true);
      }
   }

   @EventHandler
   public void close(InventoryCloseEvent var1) {
      if (var1.getPlayer() instanceof Player var2
         && !this.anvilTransitions.contains(var2.getUniqueId())
         && this.anvilStep.containsKey(var2.getUniqueId())
         && var1.getView().getTopInventory().getType() == InventoryType.ANVIL) {
         this.anvilMenus.remove(var2.getUniqueId());
         var1.getInventory().clear();
         if (this.anvilStep.remove(var2.getUniqueId()) != null) {
            this.drafts.remove(var2.getUniqueId());
            this.poolDeliveryId.remove(var2.getUniqueId());
         }
      }
   }

   @EventHandler
   public void prepareAnvil(PrepareAnvilEvent var1) {
      if (var1.getView().getPlayer() instanceof Player var2
         && this.anvilStep.containsKey(var2.getUniqueId())
         && var1.getView().getTopInventory().getType() == InventoryType.ANVIL) {
         ItemStack var6 = var1.getInventory().getItem(0);
         if (var6 != null && var6.getType() == Material.PAPER) {
            ItemStack var4 = var6.clone();
            ItemMeta var5 = var4.getItemMeta();
            var5.setDisplayName(var1.getView().getRenameText() == null ? "" : var1.getView().getRenameText());
            var4.setItemMeta(var5);
            var1.setResult(var4);
            var1.getView().setRepairCost(0);
         }
      }
   }

   private void openDetail(Player var1, String var2) {
      if (!this.data.contains(this.root(var2))) {
         this.list(var1);
      } else {
         String var3 = this.root(var2);
         String var4 = this.status(var2);
         Material var5 = this.itemType(var2) ? Material.matchMaterial(this.data.getString(var3 + ".material", "")) : Material.BRICKS;
         if (var5 == null) {
            var5 = Material.PAPER;
         }

         Inventory var6 = Bukkit.createInventory(null, 27, "§6§l悬赏 #" + var2);
         var6.setItem(
            4,
            this.icon(
               var5,
               "§e" + this.description(var2),
               "§7发布者：" + this.data.getString(var3 + ".owner-name", ""),
               "§6报酬：" + this.data.getDouble(var3 + ".reward") + " 狗头币",
               "§7状态："
                  + this.displayStatus(var2)
                  + (this.poolType(var2) ? " · 已收 " + this.data.getInt(var3 + ".submitted") + "/" + this.data.getInt(var3 + ".amount") : ""),
               this.poolType(var2)
                  ? "§7你已交 "
                     + this.data.getInt(var3 + ".contributors." + var1.getUniqueId() + ".amount")
                     + " 个"
                     + (
                        var4.equals("COMPLETE")
                           ? " · 分得 "
                              + String.format(Locale.ROOT, "%.2f", this.data.getLong(var3 + ".contributors." + var1.getUniqueId() + ".payout-cents") / 100.0)
                              + " 狗头币"
                           : ""
                     )
                  : ""
            )
         );
         if (var4.equals("OPEN") && !this.owner(var2, var1) && !this.poolType(var2)) {
            var6.setItem(10, this.icon(Material.LIME_DYE, "§a接取悬赏"));
         }

         if (var4.equals("OPEN") && !this.owner(var2, var1) && this.poolType(var2)) {
            var6.setItem(11, this.icon(Material.CHEST, "§a交付本次数量", "§7已收 " + this.data.getInt(var3 + ".submitted") + "/" + this.data.getInt(var3 + ".amount")));
         }

         if (var4.equals("TAKEN") && this.worker(var2, var1)) {
            var6.setItem(11, this.icon(Material.CHEST, this.itemType(var2) ? "§a交付背包中的普通物品" : "§a提交施工成果"));
         }

         if ((var4.equals("REVIEW") || var4.equals("ITEM_SUBMITTED")) && this.owner(var2, var1)) {
            var6.setItem(12, this.icon(Material.EMERALD, "§a验收并支付"));
         }

         if (var4.equals("COMPLETE") && this.owner(var2, var1) && this.data.getString(var3 + ".mail-status", "").equals("PENDING")) {
            var6.setItem(14, this.icon(Material.HOPPER, "§a领取托管物品"));
         }

         if ((var4.equals("OPEN") || var4.equals("TAKEN")) && this.owner(var2, var1)) {
            var6.setItem(15, this.icon(Material.RED_DYE, this.poolType(var2) ? "§e结束收购并结算" : (var4.equals("OPEN") ? "§c取消并退款" : "§e申请取消（需接单者同意）")));
         } else if (var4.equals("TAKEN") && this.worker(var2, var1) && this.data.getBoolean(var3 + ".cancel-requested")) {
            var6.setItem(15, this.icon(Material.RED_DYE, "§e同意取消并退款"));
         }

         var6.setItem(22, this.icon(Material.BARRIER, "§7返回列表"));
         this.detailId.put(var1.getUniqueId(), var2);
         this.menuMode.put(var1.getUniqueId(), "DETAIL");
         this.menus.put(var1.getUniqueId(), var6);
         var1.openInventory(var6);
      }
   }

   private void openPublish(Player var1) {
      Inventory var2 = Bukkit.createInventory(null, 27, "§6§l发布悬赏");
      var2.setItem(11, this.icon(Material.CHEST, "§a物品需求", "§7从背包选物品，再填写数量和报酬"));
      var2.setItem(13, this.icon(Material.HOPPER, "§a多人长期收购", "§7多人按交付量分报酬，最多 100 万件"));
      var2.setItem(15, this.icon(Material.BRICKS, "§a建造委托", "§7填写施工说明和报酬"));
      var2.setItem(22, this.icon(Material.BARRIER, "§7返回列表"));
      this.menuMode.put(var1.getUniqueId(), "PUBLISH");
      this.menus.put(var1.getUniqueId(), var2);
      var1.openInventory(var2);
   }

   private void openPoolCloseConfirm(Player var1, String var2) {
      if (this.owner(var2, var1) && this.poolType(var2) && this.status(var2).equals("OPEN")) {
         Inventory var3 = Bukkit.createInventory(null, 27, "§6§l结束多人收购 #" + var2);
         var3.setItem(
            13,
            this.icon(
               Material.PAPER,
               "§e确认提前结束？",
               "§7已收 " + this.data.getInt(this.root(var2) + ".submitted") + "/" + this.data.getInt(this.root(var2) + ".amount"),
               "§7已交部分按比例结算，剩余狗头币退还。"
            )
         );
         var3.setItem(11, this.icon(Material.EMERALD, "§a结束并结算"));
         var3.setItem(15, this.icon(Material.BARRIER, "§7继续收购"));
         this.detailId.put(var1.getUniqueId(), var2);
         this.menuMode.put(var1.getUniqueId(), "POOL_CLOSE_CONFIRM");
         this.menus.put(var1.getUniqueId(), var3);
         var1.openInventory(var3);
      }
   }

   private void openPicker(Player var1) {
      Inventory var2 = Bukkit.createInventory(null, 27, "§6§l选择需求物品");
      var2.setItem(13, this.icon(Material.PAPER, "§e点击下方背包里的目标物品", "§7只记录物品种类，不会扣除物品"));
      var2.setItem(22, this.icon(Material.BARRIER, "§7返回上一页"));
      this.menuMode.put(var1.getUniqueId(), "PICK");
      this.menus.put(var1.getUniqueId(), var2);
      var1.openInventory(var2);
   }

   private void scheduleInput(Player var1, String var2, String var3) {
      UUID var4 = var1.getUniqueId();
      if (this.pendingInputs.add(var4)) {
         Bukkit.getScheduler().runTask(this.plugin, () -> {
            this.pendingInputs.remove(var4);
            if (var1.isOnline() && this.drafts.containsKey(var4)) {
               this.openInput(var1, var2, var3);
            }
         });
      }
   }

   private void openInput(Player var1, String var2, String var3) {
      UUID var4 = var1.getUniqueId();
      boolean var5 = var1.getOpenInventory().getTopInventory().getType() == InventoryType.ANVIL && this.anvilMenus.containsKey(var4);
      if (var5) {
         this.anvilTransitions.add(var4);
      }
      String var6 = switch (var2) {
         case "AMOUNT" -> "第 1/2 步 · 输入物品数量";
         case "REWARD" -> "第 2/2 步 · 输入报酬金额";
         case "POOL_DELIVER" -> "输入本次交付数量";
         default -> "第 1/2 步 · 输入施工说明";
      };
      AnvilView var9 = MenuType.ANVIL.create(var1, Component.text(var6));
      this.anvilStep.put(var4, var2);
      this.anvilMenus.put(var4, var9.getTopInventory());
      var1.openInventory(var9);
      var9.getTopInventory().setItem(0, this.icon(Material.PAPER, var3, "§7重命名后点击右侧成品确认"));
      var9.setRepairCost(0);
      if (var5) {
         Bukkit.getScheduler().runTask(this.plugin, () -> this.anvilTransitions.remove(var4));
      }
   }

   private void acceptAnvil(Player var1, String var2) {
      UUID var3 = var1.getUniqueId();
      String var4 = this.anvilStep.remove(var3);
      if ("POOL_DELIVER".equals(var4)) {
         String var13 = this.poolDeliveryId.remove(var3);
         if (var13 != null) {
            try {
               this.deliverPool(var1, var13, Integer.parseInt(var2.strip()));
            } catch (IllegalArgumentException var11) {
               var1.sendMessage("§c请输入有效的正整数数量。");
            }

            Bukkit.getScheduler().runTask(this.plugin, () -> {
               if (var1.isOnline()) {
                  this.openDetail(var1, var13);
               }
            });
         }
      } else {
         BountyMarketModule.Draft var5 = this.drafts.get(var3);
         if (var4 != null && var5 != null) {
            String var6 = var2 == null ? "" : var2.strip().replaceAll("[\\p{Cntrl}§]", "");

            try {
               switch (var4) {
                  case "AMOUNT":
                     int var9 = Integer.parseInt(var6);
                     int var10 = itemLimit(var5.type());
                     if (var9 >= 1 && var9 <= var10) {
                        this.drafts.put(var3, var5.withAmount(var9));
                        break;
                     }

                     throw new IllegalArgumentException("数量须为 1 到 " + var10);
                  case "REWARD":
                     this.drafts.put(var3, var5.withReward(this.money(var6)));
                     break;
                  case "DESCRIPTION":
                     if (!var6.equals("请输入施工说明") && var6.length() >= 4 && var6.length() <= 80) {
                        this.drafts.put(var3, var5.withDescription(var6));
                        break;
                     }

                     throw new IllegalArgumentException("说明须为 4 到 80 字，不能使用默认提示");
                  default:
                     return;
               }
            } catch (IllegalArgumentException var12) {
               var1.sendMessage("§c" + var12.getMessage());
               Bukkit.getScheduler().runTask(this.plugin, () -> this.openInput(var1, var4, var6.isBlank() ? "请重新输入" : var6));
               return;
            }

            Bukkit.getScheduler().runTask(this.plugin, () -> {
               if (var1.isOnline()) {
                  if (var4.equals("REWARD")) {
                     var1.sendMessage("§a输入完成，请在确认页核对内容和预扣报酬。");
                     this.openConfirm(var1);
                  } else {
                     var1.sendMessage("§a第一步已保存。接下来输入预付报酬金额。");
                     this.openInput(var1, "REWARD", "100");
                  }
               }
            });
         }
      }
   }

   private void openConfirm(Player var1) {
      BountyMarketModule.Draft var2 = this.drafts.get(var1.getUniqueId());
      if (var2 != null) {
         Inventory var3 = Bukkit.createInventory(null, 27, "§6§l确认发布");
         var3.setItem(
            13,
            this.icon(
               !var2.type().equals("BUILD") ? var2.material() : Material.BRICKS,
               "§e" + (!var2.type().equals("BUILD") ? this.itemName(var2.material()) + " × " + var2.amount() : var2.description()),
               "§6报酬：" + var2.reward() + " 狗头币",
               "§7确认后立即预扣报酬",
               var2.type().equals("POOL_ITEM") ? "§7按贡献比例结算，精确到 0.01" : ""
            )
         );
         var3.setItem(11, this.icon(Material.LIME_DYE, "§a确认发布"));
         var3.setItem(15, this.icon(Material.RED_DYE, "§c放弃发布"));
         this.menuMode.put(var1.getUniqueId(), "CONFIRM");
         this.menus.put(var1.getUniqueId(), var3);
         var1.openInventory(var3);
      }
   }

   private void view(Player var1, String var2) {
      if (!this.data.contains(this.root(var2))) {
         var1.sendMessage("§c悬赏不存在。");
      } else {
         String var3 = this.root(var2);
         var1.sendMessage("§6悬赏 #" + var2 + " §7[" + this.displayStatus(var2) + "] §f" + this.description(var2));
         var1.sendMessage("§f发布者：§e" + this.data.getString(var3 + ".owner-name") + " §f报酬：§6" + this.data.getDouble(var3 + ".reward"));
         if (this.itemType(var2)) {
            var1.sendMessage(
               "§f物品：§e" + this.itemName(Material.matchMaterial(this.data.getString(var3 + ".material"))) + " x" + this.data.getInt(var3 + ".amount")
            );
         }

         if (this.poolType(var2)) {
            var1.sendMessage("§f已收：§e" + this.data.getInt(var3 + ".submitted") + "/" + this.data.getInt(var3 + ".amount") + " §7可多人分次交付；收满或发布者结束后按数量结算。");
         }

         var1.sendMessage("§7接取 take；交物 deliver；提交施工 submit；发布者验收 approve；领取物品 claim。");
      }
   }

   private void create(Player var1, String var2, String var3, int var4, double var5, String var7) {
      if (BountyLifecycle.creation(var1, var2, var3)) {
         if (this.writable(var1)) {
            var7 = var7 == null ? "" : var7.strip().replaceAll("[\\p{Cntrl}§]", "");
            if (var1.getGameMode() == GameMode.SURVIVAL && var7.length() >= 4 && var7.length() <= 80) {
               Material var8 = null;
               if (var2.equals("ITEM") || var2.equals("POOL_ITEM")) {
                  var8 = Material.matchMaterial(var3);
                  int var9 = itemLimit(var2);
                  if (var8 == null || !var8.isItem() || var8.isAir() || var4 < 1 || var4 > var9) {
                     var1.sendMessage("§c物品或数量无效（1 到 " + var9 + "）。");
                     return;
                  }
               }

               long var15 = this.visible().stream().filter(var2x -> this.owner(var2x, var1)).count();
               if (var15 >= 5L || this.visible().size() >= 200) {
                  var1.sendMessage("§c进行中的悬赏数量已达上限。");
               } else if (var2.equals("POOL_ITEM")
                  && (
                     this.visible().stream().filter(this::poolType).count() >= 20L
                        || this.visible().stream().filter(var2x -> this.poolType(var2x) && this.owner(var2x, var1)).count() >= 2L
                  )) {
                  var1.sendMessage("§c多人收购数量已达上限（全服 20 条、每位发布者 2 条）。");
               } else if (!this.economy.has(var1, var5)) {
                  var1.sendMessage("§c狗头币不足。");
               } else {
                  String var11;
                  do {
                     var11 = UUID.randomUUID().toString().substring(0, 8);
                  } while (this.data.contains(this.root(var11)));

                  String var12 = this.root(var11);
                  this.data.set(var12 + ".status", "CREATING");
                  this.data.set(var12 + ".owner", var1.getUniqueId().toString());
                  this.data.set(var12 + ".owner-name", var1.getName());
                  this.data.set(var12 + ".type", var2);
                  this.data.set(var12 + ".material", var8 == null ? null : var8.name());
                  this.data.set(var12 + ".amount", var4);
                  this.data.set(var12 + ".description", var7);
                  this.data.set(var12 + ".reward", var5);
                  if (var2.equals("POOL_ITEM")) {
                     this.data.set(var12 + ".submitted", 0);
                  }

                  this.data.set(var12 + ".created-at", System.currentTimeMillis());
                  if (!this.saveOrPause()) {
                     var1.sendMessage("§c保存失败，未扣款。");
                  } else {
                     EconomyResponse var13 = this.economy.withdrawPlayer(var1, var5);
                     if (!var13.transactionSuccess()) {
                        this.data.set(var12 + ".status", "FAILED_CREATE");
                        this.saveOrPause();
                        var1.sendMessage("§c预扣失败，悬赏未发布。");
                     } else {
                        this.data.set(var12 + ".status", "OPEN");
                        if (!this.saveOrPause()) {
                           var1.sendMessage("§c扣款后状态保存失败；已暂停交易，请管理员核对 #" + var11);
                        } else {
                           var1.sendMessage("§a悬赏 #" + var11 + " 已发布，报酬已预扣。");
                        }
                     }
                  }
               }
            } else {
               var1.sendMessage("§c只能在生存模式发布 4 到 80 字的悬赏说明。");
            }
         }
      }
   }

   private void take(Player var1, String var2) {
      if (BountyLifecycle.action(this, var1, var2)) {
         if (this.writable(var1)) {
            if (this.status(var2).equals("OPEN") && !this.owner(var2, var1)) {
               String var3 = this.root(var2);
               this.data.set(var3 + ".status", "TAKEN");
               this.data.set(var3 + ".worker", var1.getUniqueId().toString());
               this.data.set(var3 + ".worker-name", var1.getName());
               if (this.saveOrPause()) {
                  var1.sendMessage("§a已接取 #" + var2 + "，完成后提交验收。");
               }
            } else {
               var1.sendMessage("§c这条悬赏不能接取。");
            }
         }
      }
   }

   private void openPoolDelivery(Player var1, String var2) {
      if (this.poolType(var2) && this.status(var2).equals("OPEN") && !this.owner(var2, var1)) {
         if (this.bedrock(var1)) {
            CustomForm var3 = CustomForm.builder()
               .title("交付多人收购 #" + var2)
               .input("本次交付数量（剩余 " + (this.data.getInt(this.root(var2) + ".amount") - this.data.getInt(this.root(var2) + ".submitted")) + "）", "正整数", "64")
               .validResultHandler(var3x -> Bukkit.getScheduler().runTask(this.plugin, () -> {
                  if (var1.isOnline()) {
                     try {
                        this.deliverPool(var1, var2, Integer.parseInt(var3x.asInput(0).strip()));
                     } catch (IllegalArgumentException var5) {
                        var1.sendMessage("§c请输入有效的正整数数量。");
                     }

                     this.detailForm(var1, var2);
                  }
               }))
               .build();
            FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var3);
         } else {
            this.poolDeliveryId.put(var1.getUniqueId(), var2);
            this.openInput(var1, "POOL_DELIVER", "64");
         }
      } else {
         var1.sendMessage("§c这条多人收购当前不可交付。");
      }
   }

   private void deliverPool(Player var1, String var2, int var3) {
      if (BountyLifecycle.action(this, var1, var2)) {
         if (this.writable(var1)) {
            String var4 = this.root(var2);
            if (this.poolType(var2) && this.status(var2).equals("OPEN") && !this.owner(var2, var1) && var1.getGameMode() == GameMode.SURVIVAL) {
               int var5 = this.data.getInt(var4 + ".amount") - this.data.getInt(var4 + ".submitted");
               Material var6 = Material.matchMaterial(this.data.getString(var4 + ".material", ""));
               if (var6 != null && var3 > 0 && var3 <= var5) {
                  String var7 = var1.getUniqueId().toString();
                  if (!this.data.contains(var4 + ".contributors." + var7)) {
                     ConfigurationSection var8 = this.data.getConfigurationSection(var4 + ".contributors");
                     if (var8 != null && var8.getKeys(false).size() >= 256) {
                        var1.sendMessage("§c此收购已达到参与人数上限。");
                        return;
                     }
                  }

                  int var15 = 0;

                  for (int var9 = 0; var9 < 36; var9++) {
                     ItemStack var10 = var1.getInventory().getItem(var9);
                     if (var10 != null && var10.getType() == var6 && !var10.hasItemMeta()) {
                        var15 += var10.getAmount();
                     }
                  }

                  if (var15 < var3) {
                     var1.sendMessage("§c背包里没有足量的普通任务物品。");
                  } else {
                     this.data.set(var4 + ".status", "POOL_TRANSFERRING");
                     this.data.set(var4 + ".pending-contributor", var7);
                     this.data.set(var4 + ".pending-amount", var3);
                     if (this.saveOrPause()) {
                        ItemStack[] var16 = var1.getInventory().getContents();
                        int var17 = var3;

                        for (int var11 = 0; var11 < 36 && var17 > 0; var11++) {
                           ItemStack var12 = var1.getInventory().getItem(var11);
                           if (var12 != null && var12.getType() == var6 && !var12.hasItemMeta()) {
                              int var13 = Math.min(var17, var12.getAmount());
                              ItemStack var14 = var12.clone();
                              var14.setAmount(var12.getAmount() - var13);
                              var1.getInventory().setItem(var11, var14.getAmount() == 0 ? null : var14);
                              var17 -= var13;
                           }
                        }

                        this.data.set(var4 + ".contributors." + var7 + ".amount", this.data.getInt(var4 + ".contributors." + var7 + ".amount") + var3);
                        this.data.set(var4 + ".submitted", this.data.getInt(var4 + ".submitted") + var3);
                        this.data.set(var4 + ".status", "OPEN");
                        this.data.set(var4 + ".pending-contributor", null);
                        this.data.set(var4 + ".pending-amount", null);
                        if (!this.saveOrPause()) {
                           var1.getInventory().setContents(var16);
                           var1.sendMessage("§c保存失败，物品已退回；请管理员核对收购状态。");
                        } else {
                           var1.sendMessage(
                              "§a已交付 "
                                 + var3
                                 + " 个；累计 "
                                 + this.data.getInt(var4 + ".submitted")
                                 + "/"
                                 + this.data.getInt(var4 + ".amount")
                                 + "。收购结束后系统按贡献比例结算（精确到 0.01 狗头币）。"
                           );
                           if (this.data.getInt(var4 + ".submitted") >= this.data.getInt(var4 + ".amount")) {
                              this.closePool(var2);
                           }
                        }
                     }
                  }
               } else {
                  var1.sendMessage("§c本次数量须为 1 到 " + var5 + "。");
               }
            } else {
               var1.sendMessage("§c这条多人收购当前不可交付，且仅限生存模式。");
            }
         }
      }
   }

   private void deliver(Player var1, String var2) {
      if (BountyLifecycle.action(this, var1, var2)) {
         if (this.writable(var1)) {
            String var3 = this.root(var2);
            if (this.status(var2).equals("TAKEN") && this.worker(var2, var1) && this.data.getString(var3 + ".type").equals("ITEM")) {
               Material var4 = Material.matchMaterial(this.data.getString(var3 + ".material"));
               int var5 = this.data.getInt(var3 + ".amount");
               if (var4 != null
                  && var1.getInventory().all(var4).values().stream().filter(var0 -> !var0.hasItemMeta()).mapToInt(ItemStack::getAmount).sum() >= var5) {
                  this.data.set(var3 + ".status", "ITEM_TRANSFERRING");
                  this.data.set(var3 + ".item-transfer-at", System.currentTimeMillis());
                  if (!this.saveOrPause()) {
                     this.data.set(var3 + ".status", "TAKEN");
                     var1.sendMessage("§c交物前保存失败，未扣除物品。");
                  } else {
                     ItemStack[] var6 = var1.getInventory().getContents();
                     int var7 = var5;

                     for (int var8 = 0; var8 < var1.getInventory().getSize() && var7 > 0; var8++) {
                        ItemStack var9 = var1.getInventory().getItem(var8);
                        if (var9 != null && var9.getType() == var4 && !var9.hasItemMeta()) {
                           int var10 = Math.min(var7, var9.getAmount());
                           ItemStack var11 = var9.clone();
                           var11.setAmount(var9.getAmount() - var10);
                           var1.getInventory().setItem(var8, var11.getAmount() == 0 ? null : var11);
                           var7 -= var10;
                        }
                     }

                     this.data.set(var3 + ".status", "ITEM_SUBMITTED");
                     this.data.set(var3 + ".submitted-at", System.currentTimeMillis());
                     if (!this.saveOrPause()) {
                        var1.getInventory().setContents(var6);
                        var1.sendMessage("§c交物结果保存失败，物品已退回；管理员须核对 ITEM_TRANSFERRING 状态。");
                     } else {
                        var1.sendMessage("§a物品已托管，等待发布者验收。");
                        Player var12 = Bukkit.getPlayer(UUID.fromString(this.data.getString(var3 + ".owner")));
                        if (var12 != null) {
                           var12.sendMessage("§e悬赏 #" + var2 + " 已交物；请 /dogbounty approve " + var2 + " 验收。");
                        }
                     }
                  }
               } else {
                  var1.sendMessage("§c背包里没有足量的普通任务物品。");
               }
            } else {
               var1.sendMessage("§c此悬赏不处于可交物状态。");
            }
         }
      }
   }

   private void submit(Player var1, String var2) {
      if (BountyLifecycle.action(this, var1, var2)) {
         if (this.writable(var1)) {
            String var3 = this.root(var2);
            if (this.status(var2).equals("TAKEN") && this.worker(var2, var1) && this.data.getString(var3 + ".type").equals("BUILD")) {
               this.data.set(var3 + ".status", "REVIEW");
               this.data.set(var3 + ".submitted-at", System.currentTimeMillis());
               if (this.saveOrPause()) {
                  var1.sendMessage("§a已提交施工成果，等待发布者验收。");
               }
            } else {
               var1.sendMessage("§c此悬赏不处于可提交状态。");
            }
         }
      }
   }

   private void approve(Player var1, String var2) {
      if (BountyLifecycle.action(this, var1, var2)) {
         if (this.writable(var1)) {
            if (this.owner(var2, var1) && (this.status(var2).equals("REVIEW") || this.status(var2).equals("ITEM_SUBMITTED"))) {
               if (this.payout(var2)) {
                  var1.sendMessage("§a验收完成；报酬已发给接单者。");
               } else {
                  var1.sendMessage("§c付款状态待核对，已停止自动重试；请联系管理员。");
               }
            } else {
               var1.sendMessage("§c只有发布者能验收待审核的悬赏。");
            }
         }
      }
   }

   private boolean payout(String var1) {
      String var2 = this.root(var1);
      String var3 = this.status(var1);
      this.data.set(var2 + ".prepay-status", var3);
      this.data.set(var2 + ".status", "PAYING");
      if (!this.saveOrPause()) {
         this.data.set(var2 + ".status", var3);
         this.data.set(var2 + ".prepay-status", null);
         return false;
      }

      OfflinePlayer var4 = Bukkit.getOfflinePlayer(UUID.fromString(this.data.getString(var2 + ".worker")));
      EconomyResponse var5 = this.economy.depositPlayer(var4, this.data.getDouble(var2 + ".reward"));
      if (!var5.transactionSuccess()) {
         this.data.set(var2 + ".status", var3);
         this.saveOrPause();
         return false;
      }

      this.data.set(var2 + ".status", "COMPLETE");
      this.data.set(var2 + ".prepay-status", null);
      if (var3.equals("ITEM_SUBMITTED")) {
         this.data.set(var2 + ".mail-status", "PENDING");
      }

      return this.saveOrPause();
   }

   private long cents(String var1) {
      return BigDecimal.valueOf(this.data.getDouble(var1 + ".reward")).movePointRight(2).longValueExact();
   }

   private void closePool(String var1) {
      if (!this.readOnly && this.poolType(var1) && this.status(var1).equals("OPEN")) {
         String var2 = this.root(var1);
         int var3 = this.data.getInt(var2 + ".submitted");
         int var4 = this.data.getInt(var2 + ".amount");
         if (var3 >= 0 && var3 <= var4 && var4 > 0) {
            ConfigurationSection var5 = this.data.getConfigurationSection(var2 + ".contributors");
            List var6 = var5 == null ? List.of() : new ArrayList<>(var5.getKeys(false));
            HashMap var7 = new HashMap();
            long var8 = 0L;

            for (String var11 : (java.lang.Iterable<String>) var6) {
               int var12 = this.data.getInt(var2 + ".contributors." + var11 + ".amount");
               var7.put(var11, var12);
               var8 += var12;
            }

            if (var8 != var3) {
               this.plugin.getLogger().severe("多人收购贡献数量不一致，已停止结算：#" + var1);
               this.readOnly = true;
            } else {
               BountyPayouts.Settlement var16;
               try {
                  var16 = BountyPayouts.allocate(this.cents(var2), var4, var7);
               } catch (IllegalArgumentException var15) {
                  this.plugin.getLogger().severe("多人收购结算数据异常，已停止结算：#" + var1 + " " + var15.getMessage());
                  this.readOnly = true;
                  return;
               }

               for (String var18 : (java.lang.Iterable<String>) var6) {
                  long var13 = var16.shares().get(var18);
                  this.data.set(var2 + ".contributors." + var18 + ".payout-cents", var13);
                  this.data.set(var2 + ".contributors." + var18 + ".payout-status", var13 == 0L ? "PAID" : "DUE");
               }

               this.data.set(var2 + ".refund-cents", var16.refundCents());
               this.data.set(var2 + ".status", "POOL_SETTLING");
               if (this.saveOrPause()) {
                  this.processPoolSettlement(var1);
               }
            }
         } else {
            this.plugin.getLogger().severe("多人收购数量异常，已停止结算：#" + var1);
            this.readOnly = true;
         }
      }
   }

   private void processPoolSettlement(String id) {
      if (!settling.add(id)) return;
      try {
         settleNext(id);
      } finally {
         if (!awaiting.contains(id)) settling.remove(id);
      }
   }

   private void confirmPayment(String id, UUID recipient, long cents, java.util.concurrent.CompletableFuture<Void> saved) {
      if (!awaiting.contains(id)) return;
      if (!saved.isDone()) {
         tasks().next(() -> confirmPayment(id, recipient, cents, saved));
         return;
      }
      awaiting.remove(id);
      settling.remove(id);
      if (saved.isCompletedExceptionally()) {
         readOnly = true;
         plugin.getLogger().severe("多人收购付款后保存失败，已暂停交易，请核对 #" + id);
         return;
      }
      if (awaiting.isEmpty() && !readOnly) needsFlush = false;
      Player player = Bukkit.getPlayer(recipient);
      if (player != null) player.sendMessage("§a多人收购 #" + id + " 已结算，获得 " + String.format(Locale.ROOT, "%.2f", cents / 100.0) + " 狗头币。");
      processPoolSettlement(id);
   }

   private void settleNext(String var1) {
      if (!this.readOnly && this.poolType(var1) && this.status(var1).equals("POOL_SETTLING")) {
         String var2 = this.root(var1);
         ConfigurationSection var3 = this.data.getConfigurationSection(var2 + ".contributors");
         if (var3 != null) {
            for (String var6 : var3.getKeys(false)) {
               String var7 = var2 + ".contributors." + var6;
               String var8 = this.data.getString(var7 + ".payout-status", "");
               if (!var8.equals("PAID")) {
                  if (!var8.equals("DUE")) {
                     return;
                  }

                  this.data.set(var7 + ".payout-status", "PAYING");
                  if (!this.saveOrPause()) {
                     return;
                  }

                  EconomyResponse var9 = this.economy
                     .depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(var6)), this.data.getLong(var7 + ".payout-cents") / 100.0);
                  if (!var9.transactionSuccess()) {
                     this.plugin.getLogger().warning("多人收购付款失败，待管理员继续结算：#" + var1 + "/" + var6 + " " + var9.errorMessage);
                     this.data.set(var7 + ".payout-status", "DUE");
                     this.saveOrPause();
                     return;
                  }

                  this.data.set(var7 + ".payout-status", "PAID");
                  needsFlush = true;
                  var saved = BatchedYamlIO.save(plugin, file.toFile(), data);
                  awaiting.add(var1);
                  confirmPayment(var1, UUID.fromString(var6), data.getLong(var7 + ".payout-cents"), saved);
                  return;
               }
            }
         }

         long var11 = this.data.getLong(var2 + ".refund-cents");
         if (var11 > 0L) {
            this.data.set(var2 + ".status", "POOL_REFUNDING");
            if (!this.saveOrPause()) {
               return;
            }

            EconomyResponse var12 = this.economy.depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(this.data.getString(var2 + ".owner"))), var11 / 100.0);
            if (!var12.transactionSuccess()) {
               this.plugin.getLogger().warning("多人收购退款失败，待管理员继续结算：#" + var1 + " " + var12.errorMessage);
               this.data.set(var2 + ".status", "POOL_SETTLING");
               this.saveOrPause();
               return;
            }
         }

         this.completePool(var1);
      }
   }

   private void completePool(String var1) {
      String var2 = this.root(var1);
      this.data.set(var2 + ".status", this.data.getInt(var2 + ".submitted") > 0 ? "COMPLETE" : "CANCELLED");
      if (this.data.getInt(var2 + ".submitted") > 0) {
         this.data.set(var2 + ".mail-status", "PENDING");
      }

      if (this.saveOrPause()) {
         Player var3 = Bukkit.getPlayer(UUID.fromString(this.data.getString(var2 + ".owner")));
         if (var3 != null) {
            var3.sendMessage("§a多人收购 #" + var1 + " 已结算；请分批领取托管物品。");
         }
      }
   }

   private void claimItem(Player var1, String var2) {
      if (this.writable(var1)) {
         String var3 = this.root(var2);
         if (this.owner(var2, var1) && this.status(var2).equals("COMPLETE") && this.data.getString(var3 + ".mail-status", "").equals("PENDING")) {
            Material var4 = Material.matchMaterial(this.data.getString(var3 + ".material"));
            if (this.poolType(var2)) {
               this.claimPoolItems(var1, var2, var4);
            } else {
               int var5 = this.data.getInt(var3 + ".amount");
               if (var4 != null && this.canFit(var1, var4, var5)) {
                  this.data.set(var3 + ".mail-status", "DELIVERING");
                  if (!this.saveOrPause()) {
                     this.data.set(var3 + ".mail-status", "PENDING");
                  } else {
                     int var6 = var5;

                     while (var6 > 0) {
                        int var7 = Math.min(var4.getMaxStackSize(), var6);
                        var1.getInventory().addItem(new ItemStack(var4, var7));
                        var6 -= var7;
                     }

                     this.data.set(var3 + ".mail-status", "DELIVERED");
                     if (this.saveOrPause()) {
                        var1.sendMessage("§a托管物品已发放。");
                     }
                  }
               } else {
                  var1.sendMessage("§c背包空间不足；请先清理。");
               }
            }
         } else {
            var1.sendMessage("§c没有可领取的托管物品。");
         }
      }
   }

   private void claimPoolItems(Player var1, String var2, Material var3) {
      String var4 = this.root(var2);
      int var5 = this.data.getInt(var4 + ".submitted") - this.data.getInt(var4 + ".claimed-amount");
      int var6 = var3 == null ? 0 : Math.min(var5, this.inventoryCapacity(var1, var3));
      if (var6 <= 0) {
         var1.sendMessage("§c背包没有空位或已领完；请先清理背包。");
      } else {
         this.data.set(var4 + ".mail-status", "DELIVERING");
         this.data.set(var4 + ".pending-claim", var6);
         if (this.saveOrPause()) {
            int var7 = var6;

            while (var7 > 0) {
               int var8 = Math.min(var3.getMaxStackSize(), var7);
               var1.getInventory().addItem(new ItemStack(var3, var8));
               var7 -= var8;
            }

            int var9 = this.data.getInt(var4 + ".claimed-amount") + var6;
            this.data.set(var4 + ".claimed-amount", var9);
            this.data.set(var4 + ".pending-claim", null);
            this.data.set(var4 + ".mail-status", var9 >= this.data.getInt(var4 + ".submitted") ? "DELIVERED" : "PENDING");
            if (this.saveOrPause()) {
               var1.sendMessage("§a已领取 " + var6 + " 个，剩余 " + (this.data.getInt(var4 + ".submitted") - var9) + " 个。");
            }
         }
      }
   }

   private int inventoryCapacity(Player var1, Material var2) {
      int var3 = 0;

      for (int var4 = 0; var4 < 36; var4++) {
         ItemStack var5 = var1.getInventory().getItem(var4);
         if (var5 != null && !var5.getType().isAir()) {
            if (var5.getType() == var2 && !var5.hasItemMeta()) {
               var3 += var2.getMaxStackSize() - var5.getAmount();
            }
         } else {
            var3 += var2.getMaxStackSize();
         }
      }

      return var3;
   }

   private boolean canFit(Player var1, Material var2, int var3) {
      return this.inventoryCapacity(var1, var2) >= var3;
   }

   private void requestCancel(Player var1, String var2) {
      if (this.writable(var1)) {
         if (!this.owner(var2, var1)) {
            var1.sendMessage("§c只有发布者能申请取消。");
         } else if (this.poolType(var2) && this.status(var2).equals("OPEN")) {
            this.closePool(var2);
         } else if (this.status(var2).equals("OPEN")) {
            this.refund(var2);
         } else if (!this.status(var2).equals("TAKEN")) {
            var1.sendMessage("§c当前状态不可取消；可请管理员处理争议。");
         } else {
            this.data.set(this.root(var2) + ".cancel-requested", true);
            if (this.saveOrPause()) {
               var1.sendMessage("§e已申请取消；接单者同意后退还预扣报酬。");
            }
         }
      }
   }

   private void agreeCancel(Player var1, String var2) {
      if (this.writable(var1)) {
         if (this.worker(var2, var1) && this.status(var2).equals("TAKEN") && this.data.getBoolean(this.root(var2) + ".cancel-requested")) {
            this.refund(var2);
         } else {
            var1.sendMessage("§c没有待同意的取消申请。");
         }
      }
   }

   private void refund(String var1) {
      String var2 = this.root(var1);
      String var3 = this.status(var1);
      this.data.set(var2 + ".prerefund-status", var3);
      this.data.set(var2 + ".status", "REFUNDING");
      if (!this.saveOrPause()) {
         this.data.set(var2 + ".status", var3);
         this.data.set(var2 + ".prerefund-status", null);
      } else {
         EconomyResponse var4 = this.economy
            .depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(this.data.getString(var2 + ".owner"))), this.data.getDouble(var2 + ".reward"));
         if (!var4.transactionSuccess()) {
            this.data.set(var2 + ".status", var3);
            this.saveOrPause();
         } else {
            this.data.set(var2 + ".status", "CANCELLED");
            this.data.set(var2 + ".prerefund-status", null);
            if (this.saveOrPause()) {
               Player var5 = Bukkit.getPlayer(UUID.fromString(this.data.getString(var2 + ".owner")));
               if (var5 != null) {
                  var5.sendMessage("§a悬赏 #" + var1 + " 已取消，预扣报酬已退还。");
               }
            }
         }
      }
   }

   private boolean adminCommand(CommandSender var1, String[] var2) {
      if (!this.admin(var1)) {
         var1.sendMessage("§c没有权限。");
         return true;
      }

      if (var2.length >= 3 && settling.contains(var2[2])) {
         var1.sendMessage("§e该收购正在结算，等待写入完成。");
         return true;
      }
      if (var2.length == 3 && var2[1].equalsIgnoreCase("resumepool")) {
         if (this.poolType(var2[2]) && this.status(var2[2]).equals("POOL_SETTLING")) {
            this.processPoolSettlement(var2[2]);
            var1.sendMessage("§e已尝试继续结算；请查看状态和经济流水。");
         } else {
            var1.sendMessage("§c这条多人收购当前无法继续结算。");
         }

         return true;
      } else if (var2.length == 5 && var2[1].equalsIgnoreCase("resolvepoolpayout")) {
         String var14 = this.root(var2[2]) + ".contributors." + var2[3] + ".payout-status";
         String var20 = var2[4].toUpperCase();
         if (this.poolType(var2[2])
            && this.status(var2[2]).equals("POOL_SETTLING")
            && this.data.getString(var14, "").equals("PAYING")
            && (var20.equals("PAID") || var20.equals("DUE"))) {
            this.data.set(var14, var20);
            if (this.saveOrPause()) {
               var1.sendMessage("§e已记录人工对账结果；再次结算前请确认经济流水。");
            }

            return true;
         } else {
            var1.sendMessage("§c只能将待核对的付款标记为 PAID 或 DUE。");
            return true;
         }
      } else if (var2.length == 4 && var2[1].equalsIgnoreCase("resolvepoolrefund")) {
         String var13 = var2[2];
         String var19 = var2[3].toUpperCase();
         if (this.poolType(var13) && this.status(var13).equals("POOL_REFUNDING") && (var19.equals("PAID") || var19.equals("DUE"))) {
            if (var19.equals("PAID")) {
               this.completePool(var13);
            } else {
               this.data.set(this.root(var13) + ".status", "POOL_SETTLING");
               this.saveOrPause();
            }

            return true;
         } else {
            var1.sendMessage("§c只能核对多人收购的退款结果为 PAID 或 DUE。");
            return true;
         }
      } else if (var2.length == 4 && var2[1].equalsIgnoreCase("resolvepoolclaim")) {
         String var12 = var2[2];
         String var18 = var2[3].toUpperCase();
         String var22 = this.root(var12);
         if (this.poolType(var12)
            && this.data.getString(var22 + ".mail-status", "").equals("DELIVERING")
            && (var18.equals("APPLIED") || var18.equals("ROLLED_BACK"))) {
            int var24 = this.data.getInt(var22 + ".claimed-amount") + (var18.equals("APPLIED") ? this.data.getInt(var22 + ".pending-claim") : 0);
            if (this.data.getInt(var22 + ".pending-claim") > 0 && var24 <= this.data.getInt(var22 + ".submitted")) {
               this.data.set(var22 + ".claimed-amount", var24);
               this.data.set(var22 + ".pending-claim", null);
               this.data.set(var22 + ".mail-status", var24 >= this.data.getInt(var22 + ".submitted") ? "DELIVERED" : "PENDING");
               if (this.saveOrPause()) {
                  var1.sendMessage("§e托管物品领取状态已人工核对。");
               }

               return true;
            } else {
               var1.sendMessage("§c待核对数量异常，未修改状态。");
               return true;
            }
         } else {
            var1.sendMessage("§c只能核对领取中的托管物品。");
            return true;
         }
      } else if (var2.length == 4 && var2[1].equalsIgnoreCase("resolvepooltransfer")) {
         String var11 = var2[2];
         String var17 = var2[3].toUpperCase();
         String var21 = this.root(var11);
         if (this.poolType(var11) && this.status(var11).equals("POOL_TRANSFERRING") && (var17.equals("APPLIED") || var17.equals("ROLLED_BACK"))) {
            if (var17.equals("APPLIED")) {
               String var23 = this.data.getString(var21 + ".pending-contributor", "");
               int var25 = this.data.getInt(var21 + ".pending-amount");
               if (var23.isBlank() || var25 <= 0) {
                  var1.sendMessage("§c待核对记录不完整。");
                  return true;
               }

               this.data.set(var21 + ".contributors." + var23 + ".amount", this.data.getInt(var21 + ".contributors." + var23 + ".amount") + var25);
               this.data.set(var21 + ".submitted", this.data.getInt(var21 + ".submitted") + var25);
            }

            this.data.set(var21 + ".pending-contributor", null);
            this.data.set(var21 + ".pending-amount", null);
            this.data.set(var21 + ".status", "OPEN");
            if (this.saveOrPause()) {
               var1.sendMessage("§e交物结果已人工核对；请保留背包与物品流水凭证。");
               if (this.data.getInt(var21 + ".submitted") >= this.data.getInt(var21 + ".amount")) {
                  this.closePool(var11);
               }
            }

            return true;
         } else {
            var1.sendMessage("§c只能核对交付中的多人收购。");
            return true;
         }
      } else if (var2.length == 4 && var2[1].equalsIgnoreCase("resolve")) {
         String var10 = var2[2];
         String var16 = var2[3].toUpperCase();
         if (!this.data.contains(this.root(var10))) {
            var1.sendMessage("§c编号无效。");
            return true;
         }

         String var5 = this.status(var10);
         if (!var5.equals("PAYING") && !var5.equals("REFUNDING") && !var5.equals("CREATING")) {
            var1.sendMessage("§c仅支持对账中的交易。");
            return true;
         }

         String var6 = var5.equals("PAYING")
            ? this.data.getString(this.root(var10) + ".prepay-status", "")
            : (var5.equals("REFUNDING") ? this.data.getString(this.root(var10) + ".prerefund-status", "") : "");
         boolean var7 = var5.equals("CREATING")
            ? var16.equals("OPEN") || var16.equals("CANCELLED")
            : (var5.equals("PAYING") ? var16.equals("COMPLETE") || var16.equals(var6) : var16.equals("CANCELLED") || var16.equals(var6));
         if (!var7) {
            var1.sendMessage("§c这个处理结果与交易前状态不符。");
            return true;
         }

         this.data.set(this.root(var10) + ".status", var16);
         this.data.set(this.root(var10) + ".prepay-status", null);
         this.data.set(this.root(var10) + ".prerefund-status", null);
         if (var5.equals("PAYING") && var16.equals("COMPLETE") && this.data.getString(this.root(var10) + ".type").equals("ITEM")) {
            this.data.set(this.root(var10) + ".mail-status", "PENDING");
         }

         if (this.saveOrPause()) {
            var1.sendMessage("§e已记录人工对账结果；请保留经济流水凭证。");
         }

         return true;
      } else if (var2.length == 4 && var2[1].equalsIgnoreCase("resolveitem")) {
         String var9 = var2[2];
         String var15 = var2[3].toUpperCase();
         if (this.poolType(var9)) {
            var1.sendMessage("§c多人收购请使用 resolvepoolclaim。");
            return true;
         }

         if (this.data.getString(this.root(var9) + ".mail-status", "").equals("DELIVERING") && (var15.equals("PENDING") || var15.equals("DELIVERED"))) {
            this.data.set(this.root(var9) + ".mail-status", var15);
            if (this.saveOrPause()) {
               var1.sendMessage("§e托管物品结果已记录；请保留背包和日志核对凭证。");
            }

            return true;
         } else {
            var1.sendMessage("§c只能核对 DELIVERING 状态为 PENDING 或 DELIVERED。");
            return true;
         }
      } else if (var2.length == 4 && var2[1].equalsIgnoreCase("resolveitemtransfer")) {
         String var8 = var2[2];
         String var4 = var2[3].toUpperCase();
         if (this.status(var8).equals("ITEM_TRANSFERRING") && (var4.equals("TAKEN") || var4.equals("ITEM_SUBMITTED"))) {
            this.data.set(this.root(var8) + ".status", var4);
            if (this.saveOrPause()) {
               var1.sendMessage("§e交物结果已记录；请保留接单者背包和物品日志凭证。");
            }

            return true;
         } else {
            var1.sendMessage("§c只能核对 ITEM_TRANSFERRING 为 TAKEN 或 ITEM_SUBMITTED。");
            return true;
         }
      } else if (var2.length == 3 && var2[1].equalsIgnoreCase("cancel")) {
         String var3 = var2[2];
         if (this.poolType(var3) && this.status(var3).equals("OPEN")) {
            this.closePool(var3);
            return true;
         }

         if (!this.status(var3).equals("OPEN") && !this.status(var3).equals("TAKEN")) {
            var1.sendMessage("§c当前状态不可直接退款；请先核对交易和托管物品。");
         } else {
            this.refund(var3);
         }

         return true;
      } else {
         var1.sendMessage("§e/dogbounty admin resolve <编号> <状态>；resolveitem <编号> PENDING|DELIVERED；resolveitemtransfer <编号> TAKEN|ITEM_SUBMITTED；cancel <编号>");
         var1.sendMessage(
            "§e多人收购：resumepool <编号>；resolvepoolpayout <编号> <UUID> PAID|DUE；resolvepoolrefund <编号> PAID|DUE；resolvepoolclaim/resolvepooltransfer <编号> APPLIED|ROLLED_BACK"
         );
         return true;
      }
   }

   private boolean saveOrPause() {
      if (this.readOnly) {
         return false;
      }

      try {
         BatchedYamlIO.saveNow(this.plugin, this.file.toFile(), this.data);
         return true;
      } catch (IOException var2) {
         this.readOnly = true;
         this.plugin.getLogger().severe("悬赏状态写入失败；已停止交易等待人工核对：" + var2);
         return false;
      }
   }

   private void listForm(Player var1) {
      this.listForm(var1, 0, false);
   }

   private void listForm(Player var1, int var2, boolean var3) {
      List var4 = this.browse(var1, var3);
      int var5 = Math.max(0, Math.min(var2, Math.max(0, (var4.size() - 1) / 20)));
      this.pages.put(var1.getUniqueId(), var5);
      this.myListings.put(var1.getUniqueId(), var3);
      List var6 = var4.stream().skip(var5 * 20L).limit(20L).toList();
      Builder var7 = SimpleForm.builder()
         .title("§6玩家悬赏")
         .content("报酬发布时全额预扣；施工由发布者验收。\n第 " + (var5 + 1) + " 页，共 " + var4.size() + " 条")
         .button("§a发布物品需求", Type.PATH, "textures/items/paper")
         .button("§a发布多人长期收购", Type.PATH, "textures/items/emerald")
         .button("§a发布建造委托", Type.PATH, "textures/items/diamond_pickaxe")
         .button(var3 ? "§b查看全部悬赏" : "§b查看我的悬赏", Type.PATH, "textures/items/book_normal")
         .button("§7上一页", Type.PATH, "textures/items/arrow")
         .button("§7下一页", Type.PATH, "textures/items/arrow");

      for (String var9 : (java.lang.Iterable<String>) var6) {
         var7.button(
            "#" + var9 + " " + this.description(var9) + "\n§6" + this.data.getDouble(this.root(var9) + ".reward") + " 狗头币 §7" + this.displayStatus(var9),
            Type.PATH,
            this.poolType(var9)
               ? "textures/items/emerald"
               : (this.data.getString(this.root(var9) + ".type", "").equals("BUILD") ? "textures/items/diamond_pickaxe" : "textures/items/paper")
         );
      }

      var7.button("§7返回上一页", Type.PATH, "textures/blocks/barrier");
      var7.validResultHandler(var5x -> Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (var1.isOnline()) {
            int var6x = var5x.clickedButtonId();
            if (var6x >= 0) {
               if (var6x < 3) {
                  this.createForm(var1, var6x == 0 ? "ITEM" : (var6x == 1 ? "POOL_ITEM" : "BUILD"));
               } else if (var6x == 3) {
                  this.listForm(var1, 0, !var3);
               } else if (var6x == 4) {
                  this.listForm(var1, var5 - 1, var3);
               } else if (var6x == 5) {
                  this.listForm(var1, var5 + 1, var3);
               } else if (var6x - 6 < var6.size()) {
                  this.detailForm(var1, (String)var6.get(var6x - 6));
               } else if (var6x == var6.size() + 6) {
                  this.openParent(var1);
               }
            }
         }
      }));
      FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var7.build());
   }

   private void detailForm(Player var1, String var2) {
      if (!this.data.contains(this.root(var2))) {
         this.listForm(var1);
      } else {
         String var3 = this.root(var2);
         Builder var4 = SimpleForm.builder()
            .title("悬赏 #" + var2)
            .content(
               this.description(var2)
                  + "\n报酬："
                  + this.data.getDouble(var3 + ".reward")
                  + " 狗头币\n状态："
                  + this.displayStatus(var2)
                  + "\n发布者："
                  + this.data.getString(var3 + ".owner-name")
                  + (
                     this.poolType(var2)
                        ? "\n已收："
                           + this.data.getInt(var3 + ".submitted")
                           + "/"
                           + this.data.getInt(var3 + ".amount")
                           + "\n你已交："
                           + this.data.getInt(var3 + ".contributors." + var1.getUniqueId() + ".amount")
                           + " 个"
                           + (
                              this.status(var2).equals("COMPLETE")
                                 ? "\n你分得："
                                    + String.format(
                                       Locale.ROOT, "%.2f", this.data.getLong(var3 + ".contributors." + var1.getUniqueId() + ".payout-cents") / 100.0
                                    )
                                    + " 狗头币"
                                 : ""
                           )
                        : ""
                  )
            );
         ArrayList var5 = new ArrayList();
         if (this.status(var2).equals("OPEN") && !this.owner(var2, var1) && !this.poolType(var2)) {
            var4.button("§a接取悬赏", Type.PATH, "textures/items/book_writable");
            var5.add("TAKE");
         }

         if (this.status(var2).equals("OPEN") && !this.owner(var2, var1) && this.poolType(var2)) {
            var4.button("§a交付本次数量", Type.PATH, "textures/blocks/chest_front");
            var5.add("POOL_DELIVER");
         }

         if (this.status(var2).equals("TAKEN") && this.worker(var2, var1)) {
            var4.button(this.itemType(var2) ? "§a交付普通物品" : "§a提交施工成果", Type.PATH, "textures/blocks/chest_front");
            var5.add("SUBMIT");
         }

         if ((this.status(var2).equals("REVIEW") || this.status(var2).equals("ITEM_SUBMITTED")) && this.owner(var2, var1)) {
            var4.button("§a验收并支付", Type.PATH, "textures/items/emerald");
            var5.add("APPROVE");
         }

         if (this.status(var2).equals("COMPLETE") && this.owner(var2, var1) && this.data.getString(var3 + ".mail-status", "").equals("PENDING")) {
            var4.button("§a领取托管物品", Type.PATH, "textures/blocks/chest_front");
            var5.add("CLAIM");
         }

         if ((this.status(var2).equals("OPEN") || this.status(var2).equals("TAKEN")) && this.owner(var2, var1)) {
            var4.button(
               this.poolType(var2) ? "§e结束收购并结算" : (this.status(var2).equals("OPEN") ? "§c取消并退款" : "§e申请取消"), Type.PATH, "textures/items/redstone_dust"
            );
            var5.add("CANCEL");
         } else if (this.status(var2).equals("TAKEN") && this.worker(var2, var1) && this.data.getBoolean(var3 + ".cancel-requested")) {
            var4.button("§e同意取消并退款", Type.PATH, "textures/items/redstone_dust");
            var5.add("AGREE_CANCEL");
         }

         var4.button("§7返回列表", Type.PATH, "textures/blocks/barrier");
         var5.add("BACK");
         var4.validResultHandler(var4x -> Bukkit.getScheduler().runTask(this.plugin, () -> {
            if (var1.isOnline()) {
               int var5x = var4x.clickedButtonId();
               if (var5x >= 0 && var5x < var5.size()) {
                  String var6 = (String)var5.get(var5x);
                  switch (var6) {
                     case "TAKE":
                        this.take(var1, var2);
                        break;
                     case "SUBMIT":
                        if (this.itemType(var2)) {
                           this.deliver(var1, var2);
                        } else {
                           this.submit(var1, var2);
                        }
                        break;
                     case "POOL_DELIVER":
                        this.openPoolDelivery(var1, var2);
                        return;
                     case "APPROVE":
                        this.approve(var1, var2);
                        break;
                     case "CLAIM":
                        this.claimItem(var1, var2);
                        break;
                     case "CANCEL":
                        if (this.poolType(var2)) {
                           this.confirmPoolCloseForm(var1, var2);
                           return;
                        }

                        this.requestCancel(var1, var2);
                        break;
                     case "AGREE_CANCEL":
                        this.agreeCancel(var1, var2);
                        break;
                     case "BACK":
                        this.listForm(var1, this.pages.getOrDefault(var1.getUniqueId(), 0), this.myListings.getOrDefault(var1.getUniqueId(), false));
                        return;
                     default:
                        return;
                  }

                  this.detailForm(var1, var2);
               }
            }
         }));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var4.build());
      }
   }

   private void confirmPoolCloseForm(Player var1, String var2) {
      if (this.owner(var2, var1) && this.poolType(var2) && this.status(var2).equals("OPEN")) {
         SimpleForm var3 = SimpleForm.builder()
            .title("结束多人收购 #" + var2)
            .content(
               "已收 "
                  + this.data.getInt(this.root(var2) + ".submitted")
                  + "/"
                  + this.data.getInt(this.root(var2) + ".amount")
                  + "\n结束后按已交数量结算，未使用的预付款退回；不可继续收购。"
            )
            .button("§a确认结束并结算", Type.PATH, "textures/items/emerald")
            .button("§7继续收购", Type.PATH, "textures/blocks/barrier")
            .validResultHandler(var3x -> Bukkit.getScheduler().runTask(this.plugin, () -> {
               if (var1.isOnline()) {
                  if (var3x.clickedButtonId() == 0) {
                     this.requestCancel(var1, var2);
                  }

                  this.detailForm(var1, var2);
               }
            }))
            .build();
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var3);
      }
   }

   private void createForm(Player var1) {
      this.createForm(var1, "ITEM");
   }

   private void createForm(Player var1, String var2) {
      Material var3 = var1.getInventory().getItemInMainHand().getType();
      String var4 = var3.isItem() && !var3.isAir() ? this.itemName(var3) : this.itemName(Material.STONE);
      org.geysermc.cumulus.form.CustomForm.Builder var5 = !var2.equals("BUILD")
         ? CustomForm.builder()
            .title(var2.equals("POOL_ITEM") ? "发布多人长期收购" : "发布物品需求")
            .input("物品名称（默认手持物品，可输入中文名称）", "例如：白桦木楼梯", var4)
            .input("数量", "1-" + itemLimit(var2), var2.equals("POOL_ITEM") ? "1728" : "64")
            .input("预付报酬", "狗头币", var2.equals("POOL_ITEM") ? "1000" : "100")
         : CustomForm.builder().title("发布建造委托").input("施工说明", "4-80 字", "").input("预付报酬", "狗头币", "100");
      var5.validResultHandler(var3x -> Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (var1.isOnline()) {
            try {
               BountyMarketModule.Draft var4x;
               if (!var2.equals("BUILD")) {
                  Material var9 = this.materialFromInput(var3x.asInput(0));
                  int var6 = Integer.parseInt(var3x.asInput(1).strip());
                  int var7 = itemLimit(var2);
                  if (var9 == null || !var9.isItem() || var9.isAir() || var6 < 1 || var6 > var7) {
                     throw new IllegalArgumentException("物品或数量无效（1 到 " + var7 + "）");
                  }

                  var4x = new BountyMarketModule.Draft(var2, var9, var6, this.money(var3x.asInput(2).strip()), "收集 " + var6 + " 个 " + this.itemName(var9));
               } else {
                  String var5x = var3x.asInput(0).strip().replaceAll("[\\p{Cntrl}§]", "");
                  if (var5x.length() < 4 || var5x.length() > 80) {
                     throw new IllegalArgumentException("施工说明须为 4 到 80 字");
                  }

                  var4x = new BountyMarketModule.Draft("BUILD", null, 0, this.money(var3x.asInput(1).strip()), var5x);
               }

               this.confirmForm(var1, var4x);
            } catch (Exception var8) {
               var1.sendMessage("§c表单输入无效：" + var8.getMessage());
               this.createForm(var1, var2);
            }
         }
      }));
      FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var5.build());
   }

   private void confirmForm(Player var1, BountyMarketModule.Draft var2) {
      Builder var3 = SimpleForm.builder()
         .title("确认发布悬赏")
         .content(
            (!var2.type().equals("BUILD") ? this.itemName(var2.material()) + " × " + var2.amount() : var2.description())
               + "\n预扣报酬："
               + var2.reward()
               + " 狗头币\n确认后才会扣款并发布。"
               + (var2.type().equals("POOL_ITEM") ? "\n可提前结束；已交部分按比例结算，剩余退回。金额精确到 0.01。" : "")
         )
         .button("§a确认发布", Type.PATH, "textures/items/emerald")
         .button("§7返回修改", Type.PATH, "textures/blocks/barrier")
         .button("§7返回列表", Type.PATH, "textures/blocks/barrier");
      var3.validResultHandler(var3x -> Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (var1.isOnline()) {
            if (var3x.clickedButtonId() == 0) {
               this.create(var1, var2.type(), var2.material() == null ? "" : var2.material().name(), var2.amount(), var2.reward(), var2.description());
               this.listForm(var1, 0, true);
            } else if (var3x.clickedButtonId() == 1) {
               this.createForm(var1, var2.type());
            } else {
               this.listForm(var1, this.pages.getOrDefault(var1.getUniqueId(), 0), this.myListings.getOrDefault(var1.getUniqueId(), false));
            }
         }
      }));
      FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var3.build());
   }

   private record Draft(String type, Material material, int amount, double reward, String description) {
      BountyMarketModule.Draft withMaterial(Material var1) {
         return new BountyMarketModule.Draft(this.type, var1, this.amount, this.reward, this.description);
      }

      BountyMarketModule.Draft withAmount(int var1) {
         return new BountyMarketModule.Draft(this.type, this.material, var1, this.reward, this.description);
      }

      BountyMarketModule.Draft withReward(double var1) {
         return new BountyMarketModule.Draft(this.type, this.material, this.amount, var1, this.description);
      }

      BountyMarketModule.Draft withDescription(String var1) {
         return new BountyMarketModule.Draft(this.type, this.material, this.amount, this.reward, var1);
      }
   }
}
