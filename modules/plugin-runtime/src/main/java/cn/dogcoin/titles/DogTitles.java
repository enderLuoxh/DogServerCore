package cn.dogcoin.titles;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.types.PrefixNode;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class DogTitles extends LegacyPluginAdapter implements Listener {
   private static final String PULSE_JOB_ID = "titles-expiry-sync";
   private static final int TITLE_PREFIX_PRIORITY = 120;
   private static final long PERMANENT_OWNERSHIP = -1L;
   private static final String LIMITED_MENU_TITLE = "&d&l限定永久称号";
   private static final List<String> FOOT_TRAVEL_TITLES = List.of(
      "achievement_foot_travel_1", "achievement_foot_travel_2", "achievement_foot_travel"
   );
   private Economy economy;
   private LuckPerms luckPerms;
   private PlaceholderExpansion placeholderExpansion;
   private final Map<UUID, List<String>> openTitleMenus = new HashMap<>();
   private final Map<UUID, Integer> openTitlePages = new HashMap<>();

   public DogTitles(DogServerCore var1) {
      super(
         var1,
         "DogTitles",
         "features.titles",
         "data/titles",
         Map.of("titles", "titles.yml", "owned", "state.yml", "selected", "state.yml", "admin-grants", "state.yml", "migrations", "state.yml")
      );
   }

   @Override
   public void onEnable() {
      this.saveDefaultConfig();
      this.getConfig().options().copyDefaults(true);
      applyFootTravelTitles(this.getConfig());
      this.saveConfig();
      this.removeAnniversaryTitleOnce();
      this.purgeUnverifiedPermanentOwnerships();
      this.economy = this.service(Economy.class);
      this.luckPerms = this.service(LuckPerms.class);
      if (this.economy != null && this.luckPerms != null) {
         this.getServer().getPluginManager().registerEvents(this, this);
         Bukkit.getScheduler().runTask(this, () -> this.getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
            public void onChat(AsyncChatEvent var1) {
               DogTitles.this.onModernChat(var1);
            }
         }, this));
         this.registerPlaceholders();
         this.core().kernel().onSecondGrid("titles", "titles-expiry-sync", 1200L, () -> this.getServer().getOnlinePlayers().forEach(this::syncSelectedTitle));
         this.getLogger().info("[称号系统] v1.4.3 已启用：Java/基岩动态菜单、限时购买、权限化称号管理与发放审计。");
      } else {
         throw new IllegalStateException("未找到 Vault 或 LuckPerms 服务");
      }
   }

   private void registerPlaceholders() {
      if (!this.getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
         this.getLogger().warning("[限时称号系统] 未找到 PlaceholderAPI，TAB称号变量不会注册。");
      } else {
         this.placeholderExpansion = new PlaceholderExpansion() {
            @Override
            public String getIdentifier() {
               return "dogtitles";
            }

            @Override
            public String getAuthor() {
               return "大黑狗服务器";
            }

            @Override
            public String getVersion() {
               return DogTitles.this.getDescription().getVersion();
            }

            @Override
            public boolean persist() {
               return true;
            }

            @Override
            public String onPlaceholderRequest(Player var1, String var2) {
               if (var1 == null) {
                  return "";
               } else if (var2.equalsIgnoreCase("tab_name")) {
                  return DogTitles.this.decoratedName(var1);
               } else {
                  return var2.equalsIgnoreCase("tag_prefix") ? DogTitles.this.decoratedPrefix(var1) : null;
               }
            }
         };
         this.placeholderExpansion.register();
      }
   }

   @Override
   public void onDisable() {
      this.core().kernel().cancel("titles", "titles-expiry-sync");
      if (this.placeholderExpansion != null) {
         this.placeholderExpansion.unregister();
         this.placeholderExpansion = null;
      }
   }

   private <T> T service(Class<T> var1) {
      RegisteredServiceProvider var2 = this.getServer().getServicesManager().getRegistration(var1);
      return (T)(var2 == null ? null : var2.getProvider());
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (var2.getName().equalsIgnoreCase("titleadmin")) {
         return this.handleAdminCommand(var1, var4);
      } else if (!(var1 instanceof Player var5)) {
         var1.sendMessage("仅玩家可用。");
         return true;
      } else if (!var2.getName().equalsIgnoreCase("titles") && var4.length != 0) {
         String var6 = var4[0].toLowerCase(Locale.ROOT);
         if (var6.equals("menu") || var6.equals("open")) {
            this.openTitleMenu(var5, 0);
            return true;
         }

         if (var6.equals("off")) {
            this.hide(var5, true);
            return true;
         }

         if (var4.length >= 2 && (var6.equals("buy") || var6.equals("use") || var6.equals("select"))) {
            String var7 = var4[1].toLowerCase(Locale.ROOT);
            if (!this.getConfig().contains("titles." + var7)) {
               var5.sendMessage(this.c("&c没有这个称号。"));
               return true;
            }

            boolean var8 = this.isActive(var5.getUniqueId(), var7);
            if (var6.equals("buy")) {
               if (!this.isPurchasable(var7)) {
                  String var9 = unlockHint(var7);
                  var5.sendMessage(this.c(var9.isBlank() ? "&c该称号不能购买。" : "&c成就称号不能购买。&7解锁条件：&f" + var9));
                  return true;
               }

               if (var8) {
                  var5.sendMessage(this.c("&e你已经拥有该称号，剩余 " + this.remaining(var5.getUniqueId(), var7) + "。"));
               } else {
                  this.purchase(var5, var7, false);
               }

               return true;
            } else {
               if (!var8 && !this.isPurchasable(var7)) {
                  var5.sendMessage(this.c("&c你尚未获得这个永久限定称号，不能购买。"));
                  return true;
               }

               if (!var8 && var6.equals("use")) {
                  var5.sendMessage(this.c("&c该称号未拥有或已到期，请在称号菜单查看。"));
                  return true;
               }

               if (!var8 && !this.purchase(var5, var7, true)) {
                  return true;
               }

               if (var8) {
                  this.apply(var5, var7, true);
               }

               return true;
            }
         } else {
            this.openTitleMenu(var5, 0);
            return true;
         }
      } else {
         this.openTitleMenu(var5, 0);
         return true;
      }
   }

   private boolean handleAdminCommand(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("dogtitles.admin")) {
         var1.sendMessage(this.c("&c你没有称号管理权限。"));
         return true;
      }

      if (var2.length != 0 && !var2[0].equalsIgnoreCase("help")) {
         String var3 = var2[0].toLowerCase(Locale.ROOT);
         if (!var3.equals("create") && !var3.equals("add")) {
            if (!var3.equals("createshop") && !var3.equals("shop")) {
               if (var3.equals("grant") || var3.equals("give")) {
                  return this.grantTitle(var1, var2);
               }

               if (var3.equals("revoke") || var3.equals("take")) {
                  return this.revokeTitle(var1, var2);
               }

               if (var3.equals("delete")) {
                  if (var2.length != 2) {
                     var1.sendMessage("用法: titleadmin delete <称号编号>");
                     return true;
                  } else {
                     this.deleteTitle(var1, var2[1].toLowerCase(Locale.ROOT));
                     return true;
                  }
               } else if (var3.equals("list")) {
                  var1.sendMessage("称号列表: " + String.join(", ", this.titleKeys()));
                  return true;
               } else if (var3.equals("reload")) {
                  this.flushSplitNow("state.yml");
                  this.reloadConfig();
                  applyFootTravelTitles(this.getConfig());
                  this.saveConfig();
                  this.purgeUnverifiedPermanentOwnerships();
                  this.getServer().getOnlinePlayers().forEach(this::syncSelectedTitle);
                  var1.sendMessage("称号配置已重载，Java与基岩菜单内容已同步更新。");
                  return true;
               } else {
                  this.sendAdminHelp(var1);
                  return true;
               }
            } else {
               if (var2.length < 5) {
                  var1.sendMessage("用法: titleadmin createshop <英文编号> <价格> <天数> <带颜色代码的称号>");
                  return true;
               }

               String var7 = var2[1].toLowerCase(Locale.ROOT);
               if (!var7.matches("[a-z0-9_-]{2,32}")) {
                  var1.sendMessage("称号编号只能使用2-32位小写英文、数字、下划线或横线。");
                  return true;
               }

               if (this.getConfig().contains("titles." + var7)) {
                  var1.sendMessage("该编号已存在，如需修改请编辑 config.yml 后执行 titleadmin reload。");
                  return true;
               }

               int var10;
               double var11;
               try {
                  var11 = Double.parseDouble(var2[2]);
                  var10 = Integer.parseInt(var2[3]);
               } catch (NumberFormatException var9) {
                  var1.sendMessage("价格和天数必须是数字。");
                  return true;
               }

               if (!(var11 < 0.0) && var10 >= 1) {
                  String var8 = String.join(" ", Arrays.copyOfRange(var2, 4, var2.length)).replace('§', '&');
                  this.getConfig().set("titles." + var7 + ".display", var8);
                  this.getConfig().set("titles." + var7 + ".prefix", var8 + " &r");
                  this.getConfig().set("titles." + var7 + ".price", var11);
                  this.getConfig().set("titles." + var7 + ".duration-days", var10);
                  this.getConfig().set("titles." + var7 + ".purchasable", true);
                  this.getConfig().set("titles." + var7 + ".permanent", false);
                  this.getConfig().set("titles." + var7 + ".material", "NAME_TAG");
                  this.getConfig().set("titles." + var7 + ".bedrock-icon", "textures/items/name_tag");
                  this.getConfig().set("titles." + var7 + ".menu-order", this.nextMenuOrder());
                  this.flushSplitNow("titles.yml");
                  var1.sendMessage("已创建商城称号 " + var7 + "，Java与基岩菜单已自动更新。");
                  return true;
               } else {
                  var1.sendMessage("价格不能小于0，天数必须至少为1天。");
                  return true;
               }
            }
         } else if (var2.length < 3) {
            var1.sendMessage("用法: titleadmin create <英文编号> <带颜色代码的称号>");
            return true;
         } else {
            String var4 = var2[1].toLowerCase(Locale.ROOT);
            if (!var4.matches("[a-z0-9_-]{2,32}")) {
               var1.sendMessage("称号编号只能使用2-32位小写英文、数字、下划线或横线。");
               return true;
            } else if (this.getConfig().contains("titles." + var4)) {
               var1.sendMessage("该编号已存在，如需修改请编辑 config.yml 后执行 titleadmin reload。");
               return true;
            } else {
               String var5 = String.join(" ", Arrays.copyOfRange(var2, 2, var2.length)).replace('§', '&');
               this.getConfig().set("titles." + var4 + ".display", var5);
               this.getConfig().set("titles." + var4 + ".prefix", var5 + " &r");
               this.getConfig().set("titles." + var4 + ".purchasable", false);
               this.getConfig().set("titles." + var4 + ".permanent", true);
               this.getConfig().set("titles." + var4 + ".material", "NAME_TAG");
               this.getConfig().set("titles." + var4 + ".bedrock-icon", "textures/items/name_tag");
               this.getConfig().set("titles." + var4 + ".menu-order", this.nextMenuOrder());
               this.flushSplitNow("titles.yml");
               var1.sendMessage("已创建永久限定称号 " + var4 + "。Java与基岩菜单会自动显示，无需修改MiaoMenu。");
               return true;
            }
         }
      } else {
         this.sendAdminHelp(var1);
         return true;
      }
   }

   private void sendAdminHelp(CommandSender var1) {
      var1.sendMessage("[称号管理]");
      var1.sendMessage("titleadmin create <英文编号> <称号>  - 创建不可购买的永久限定称号");
      var1.sendMessage("titleadmin createshop <英文编号> <价格> <天数> <称号> - 创建限时商城称号");
      var1.sendMessage("titleadmin grant <玩家名> <编号> [equip] - 永久发放，可选立即佩戴");
      var1.sendMessage("titleadmin revoke <玩家名> <编号> - 收回称号");
      var1.sendMessage("titleadmin delete <编号> - 删除称号及其发放记录");
      var1.sendMessage("titleadmin list | reload");
      var1.sendMessage("玩家名可以包含空格；基岩玩家请填写服务器内显示的完整名称。颜色示例: &6&l[一周年庆]");
   }

   /** Main-thread achievement delivery. An existing permanent grant keeps its original proof. */
   public boolean grantAchievementTitle(UUID player, String title) {
      if (!isEnabled() || !Bukkit.isPrimaryThread() || !title.matches("[a-z0-9_]+")
            || !getConfig().isConfigurationSection("titles." + title) || !isPermanentTitle(title)) return false;
      migrateLegacyOwned(player);
      String owned = ownedPath(player, title);
      String proof = grantProofPath(player, title);
      Object previousOwned = getConfig().get(owned);
      Object previousProof = getConfig().get(proof);
      boolean alreadyOwned = getConfig().getLong(owned, 0L) == PERMANENT_OWNERSHIP && hasPermanentGrantProof(player, title);
      if (!alreadyOwned) {
         getConfig().set(owned, PERMANENT_OWNERSHIP);
         getConfig().set(proof, System.currentTimeMillis());
      }
      try {
         // Even an existing in-memory grant may still be waiting for the delayed save.
         flushSplitNow("state.yml");
      } catch (RuntimeException failure) {
         getConfig().set(owned, previousOwned);
         getConfig().set(proof, previousProof);
         throw failure;
      }
      if (!alreadyOwned) getLogger().info("[称号发放审计] 服务器成就向 " + player + " 发放永久称号 " + title);
      return isActiveReadOnly(player, title) && hasPermanentGrantProof(player, title);
   }

   private boolean grantTitle(CommandSender var1, String[] var2) {
      if (var2.length < 3) {
         var1.sendMessage("用法: titleadmin grant <玩家名> <称号编号> [equip]");
         return true;
      }

      boolean var4 = var2[var2.length - 1].equalsIgnoreCase("equip") || var2[var2.length - 1].equalsIgnoreCase("佩戴");
      int var3 = var4 ? var2.length - 2 : var2.length - 1;
      if (var3 <= 1) {
         var1.sendMessage("玩家名或称号编号缺失。");
         return true;
      }

      String var6 = var2[var3].toLowerCase(Locale.ROOT);
      if (!this.getConfig().contains("titles." + var6)) {
         var1.sendMessage("没有称号: " + var6);
         return true;
      }

      String var7 = String.join(" ", Arrays.copyOfRange(var2, 1, var3));
      OfflinePlayer var8 = this.resolvePlayer(var7);
      this.getConfig().set(this.ownedPath(var8.getUniqueId(), var6), -1L);
      this.getConfig().set(this.grantProofPath(var8.getUniqueId(), var6), System.currentTimeMillis());
      this.saveConfig();
      this.getLogger().info("[称号发放审计] " + var1.getName() + " 向 " + var8.getName() + " (" + var8.getUniqueId() + ") 发放永久称号 " + var6 + (var4 ? "，并立即佩戴。" : "。"));
      Player var9 = var8.getPlayer();
      if (var4 && var9 != null) {
         this.apply(var9, var6, false);
      }

      if (var9 != null) {
         var9.sendMessage(this.c("&a服务器向你发放了永久限定称号 " + this.display(var6) + (var4 ? "&a，已为你佩戴。" : "&a，请在称号菜单中佩戴。")));
      }

      var1.sendMessage("已永久发放 " + var6 + " 给 " + var8.getName() + " (" + var8.getUniqueId() + ")" + (var4 ? "，在线时已佩戴。" : "。"));
      return true;
   }

   private boolean revokeTitle(CommandSender var1, String[] var2) {
      if (var2.length < 3) {
         var1.sendMessage("用法: titleadmin revoke <玩家名> <称号编号>");
         return true;
      }

      String var3 = var2[var2.length - 1].toLowerCase(Locale.ROOT);
      String var4 = String.join(" ", Arrays.copyOfRange(var2, 1, var2.length - 1));
      OfflinePlayer var5 = this.resolvePlayer(var4);
      this.getConfig().set(this.ownedPath(var5.getUniqueId(), var3), null);
      this.getConfig().set(this.grantProofPath(var5.getUniqueId(), var3), null);
      if (this.selected(var5.getUniqueId()).equalsIgnoreCase(var3)) {
         this.getConfig().set("selected." + var5.getUniqueId(), null);
      }

      this.saveConfig();
      Player var6 = var5.getPlayer();
      if (var6 != null) {
         this.syncSelectedTitle(var6);
         var6.sendMessage(this.c("&e你的称号 " + this.display(var3) + " &e已被服务器收回。"));
      }

      var1.sendMessage("已从 " + var5.getName() + " 收回称号 " + var3 + "。");
      return true;
   }

   private void deleteTitle(CommandSender var1, String var2) {
      if (!this.getConfig().contains("titles." + var2)) {
         var1.sendMessage("没有称号: " + var2);
      } else {
         this.getConfig().set("titles." + var2, null);
         ConfigurationSection var3 = this.getConfig().getConfigurationSection("owned");
         if (var3 != null) {
            for (String var5 : var3.getKeys(false)) {
               this.getConfig().set("owned." + var5 + "." + var2, null);
            }
         }

         ConfigurationSection var8 = this.getConfig().getConfigurationSection("selected");
         if (var8 != null) {
            for (String var6 : var8.getKeys(false)) {
               if (var2.equalsIgnoreCase(var8.getString(var6, ""))) {
                  this.getConfig().set("selected." + var6, null);
               }
            }
         }

         ConfigurationSection var10 = this.getConfig().getConfigurationSection("admin-grants");
         if (var10 != null) {
            for (String var7 : var10.getKeys(false)) {
               this.getConfig().set("admin-grants." + var7 + "." + var2, null);
            }
         }

         this.flushSplitNow("titles.yml");
         this.saveConfig();
         this.getServer().getOnlinePlayers().forEach(this::syncSelectedTitle);
         var1.sendMessage("已删除称号 " + var2 + " 及其所有发放记录。");
      }
   }

   private OfflinePlayer resolvePlayer(String var1) {
      Player var2 = Bukkit.getPlayerExact(var1);
      if (var2 != null) {
         return var2;
      }

      for (OfflinePlayer var6 : Bukkit.getOfflinePlayers()) {
         if (var6.getName() != null && var6.getName().equalsIgnoreCase(var1)) {
            return var6;
         }
      }

      try {
         return Bukkit.getOfflinePlayer(UUID.fromString(var1));
      } catch (IllegalArgumentException var7) {
         return Bukkit.getOfflinePlayer(var1);
      }
   }

   private String unlockHint(String id) {
      String hint=getConfig().getString("titles."+id+".unlock-hint","");
      return core()==null ? hint : cn.dogserver.core.modules.DogAchievementModule.titleHint(core().getConfig(),id,hint);
   }

   private static void applyFootTravelTitles(FileConfiguration configuration) {
      // Bukkit getters with explicit fallbacks skip defaults; materialize the definitions.
      var defaults = configuration.getDefaults();
      for (String id : FOOT_TRAVEL_TITLES) {
         String path = "titles." + id;
         var definition = defaults == null ? null : defaults.getConfigurationSection(path);
         if (definition == null || definition.getString("unlock-hint", "").isBlank()) {
            throw new IllegalStateException("Missing built-in achievement title: " + id);
         }
         definition.getValues(false).forEach((field, value) -> configuration.set(path + "." + field, value));
         configuration.set(path + ".price", null);
         configuration.set(path + ".duration-days", null);
      }
   }

   private int nextMenuOrder() {
      return this.titleKeys().stream().mapToInt(var1 -> this.getConfig().getInt("titles." + var1 + ".menu-order", 0)).max().orElse(0) + 10;
   }

   private void openTitleMenu(Player var1, int var2) {
      if (this.isBedrock(var1)) {
         this.openBedrockTitleMenu(var1);
      } else {
         this.openJavaTitleMenu(var1, var2);
      }
   }

   private void openJavaTitleMenu(Player var1, int var2) {
      List var3 = this.titleKeys();
      int var4 = Math.max(1, (var3.size() + 44) / 45);
      int var5 = Math.max(0, Math.min(var2, var4 - 1));
      int var6 = var5 * 45;
      int var7 = Math.min(var6 + 45, var3.size());
      ArrayList var8 = new ArrayList(var3.subList(var6, var7));
      Inventory var9 = Bukkit.createInventory(null, 54, this.c("&d&l称号中心 &8(" + (var5 + 1) + "/" + var4 + ")"));

      for (int var10 = 0; var10 < var8.size(); var10++) {
         var9.setItem(var10, this.titleItem(var1, (String)var8.get(var10)));
      }

      var9.setItem(45, this.menuItem(Material.ARROW, "&7上一页", List.of("&8没有上一页")));
      var9.setItem(48, this.menuItem(Material.BARRIER, "&7返回个人中心", List.of("&7点击返回")));
      var9.setItem(49, this.menuItem(Material.GRAY_DYE, "&e隐藏当前称号", List.of("&7拥有状态不会改变")));
      var9.setItem(53, this.menuItem(Material.ARROW, "&7下一页", List.of("&8没有下一页")));
      var1.openInventory(var9);
      this.openTitleMenus.put(var1.getUniqueId(), var8);
      this.openTitlePages.put(var1.getUniqueId(), var5);
   }

   private ItemStack titleItem(Player var1, String var2) {
      Material var3;
      try {
         var3 = Material.valueOf(this.getConfig().getString("titles." + var2 + ".material", "NAME_TAG").toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException var6) {
         var3 = Material.NAME_TAG;
      }

      ItemStack item = this.menuItem(var3, this.display(var2), this.titleLore(var1.getUniqueId(), var2));
      if (FOOT_TRAVEL_TITLES.contains(var2)) {
         ItemMeta meta = item.getItemMeta();
         meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
         item.setItemMeta(meta);
      }
      return item;
   }

   private List<String> titleLore(UUID player, String var2) {
      ArrayList<String> var4 = new ArrayList<>();
      if (this.isActiveReadOnly(player, var2)) {
         var4.add("&a已拥有 · " + this.remaining(player, var2));
         var4.add("&e点击佩戴");
      } else if (this.isPurchasable(var2)) {
         var4.add("&7价格：&e" + this.formatMoney(this.getConfig().getDouble("titles." + var2 + ".price")) + " 狗头币");
         var4.add("&7有效期：&b" + Math.max(1, this.getConfig().getInt("titles." + var2 + ".duration-days", 30)) + " 天");
         var4.add("&e点击购买并佩戴");
      } else {
         String var5 = unlockHint(var2);
         if (!var5.isBlank()) {
            var4.add("&d成就解锁 · &c不可购买");
            var4.add("&7条件：&f" + var5);
         } else {
            var4.add("&d永久限定称号");
            var4.add("&c尚未获得 · 无法购买");
         }
      }

      return var4;
   }

   private ItemStack menuItem(Material var1, String var2, List<String> var3) {
      ItemStack var4 = new ItemStack(var1);
      ItemMeta var5 = var4.getItemMeta();
      var5.setDisplayName(this.c(var2));
      var5.setLore(var3.stream().map(this::c).collect(Collectors.toList()));
      var4.setItemMeta(var5);
      return var4;
   }

   private void openBedrockTitleMenu(Player var1) {
      List var2 = this.titleKeys();
      Builder var3 = SimpleForm.builder().title("§d§l称号中心").content("§7商城称号可购买；成就称号需完成条件，不可购买。\n§f点击已拥有称号即可佩戴。");

      for (String var5 : (java.lang.Iterable<String>) var2) {
         var3.button(
            this.bedrock(this.display(var5)) + "\n" + this.bedrockTitleStatus(var1.getUniqueId(), var5),
            Type.PATH,
            this.getConfig().getString("titles." + var5 + ".bedrock-icon", "textures/items/name_tag")
         );
      }

      var3.button("§e隐藏当前称号\n§7拥有状态不会改变", Type.PATH, "textures/ui/cancel");
      var3.button("§7返回上一页", Type.PATH, "textures/blocks/barrier");
      var3.validResultHandler(var3x -> Bukkit.getScheduler().runTask(this, () -> {
         int var4 = var3x.clickedButtonId();
         if (var4 >= 0 && var4 < var2.size()) {
            this.selectFromMenu(var1, (String)var2.get(var4));
         } else if (var4 == var2.size()) {
            this.hide(var1, true);
         } else if (var4 == var2.size() + 1) {
            var1.performCommand("dgeysermenu open personal_appearance");
         }
      }));
      FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var3.build());
   }

   private String bedrockTitleStatus(UUID player, String var5) {
      String var6 = unlockHint(var5);
      return this.isActiveReadOnly(player, var5)
         ? "§a已拥有 · " + this.remaining(player, var5) + " · 点击佩戴"
         : (
            this.isPurchasable(var5)
               ? "§e"
                  + this.formatMoney(this.getConfig().getDouble("titles." + var5 + ".price"))
                  + "币/"
                  + Math.max(1, this.getConfig().getInt("titles." + var5 + ".duration-days", 30))
                  + "天 · 点击购买"
               : (var6.isBlank() ? "§d永久限定 · §c尚未获得" : "§c不可购买 · §7条件：" + var6)
         );
   }

   private void selectFromMenu(Player var1, String var2) {
      if (this.isActive(var1.getUniqueId(), var2)) {
         this.apply(var1, var2, true);
      } else if (this.isPurchasable(var2)) {
         this.purchase(var1, var2, true);
      } else {
         String var3 = unlockHint(var2);
         var1.sendMessage(this.c(var3.isBlank() ? "&c该称号尚未获得，无法购买。" : "&c成就称号不能购买。&7解锁条件：&f" + var3));
      }
   }

   private List<String> titleKeys() {
      ConfigurationSection var1 = this.getConfig().getConfigurationSection("titles");
      if (var1 == null) {
         return Collections.emptyList();
      }

      ArrayList<String> var2 = new ArrayList<>(var1.getKeys(false));
      var2.removeAll(FOOT_TRAVEL_TITLES);
      var2.sort(
         (var1x, var2x) -> {
            int var3 = Integer.compare(
               this.getConfig().getInt("titles." + var1x + ".menu-order", 0), this.getConfig().getInt("titles." + var2x + ".menu-order", 0)
            );
            return var3 != 0 ? var3 : var1x.compareToIgnoreCase(var2x);
         }
      );
      for (String id : FOOT_TRAVEL_TITLES) {
         if (var1.isConfigurationSection(id)) {
            var2.add(id);
         }
      }
      return var2;
   }

   private boolean isPurchasable(String var1) {
      return !this.isPermanentTitle(var1) && this.getConfig().getBoolean("titles." + var1 + ".purchasable", true);
   }

   private boolean isPermanentTitle(String var1) {
      return FOOT_TRAVEL_TITLES.contains(var1) || this.getConfig().getBoolean("titles." + var1 + ".permanent", false);
   }

   private boolean isBedrock(Player var1) {
      try {
         return this.getServer().getPluginManager().isPluginEnabled("floodgate") && FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (Throwable var3) {
         return false;
      }
   }

   private String bedrock(String var1) {
      return (var1 == null ? "" : var1).replace('&', '§');
   }

   private boolean purchase(Player var1, String var2, boolean var3) {
      if (!this.isPurchasable(var2)) {
         var1.sendMessage(this.c("&c这是永久限定称号，不能购买，只能由服务器管理员发放。"));
         return false;
      }

      double var4 = this.getConfig().getDouble("titles." + var2 + ".price");
      int var6 = Math.max(1, this.getConfig().getInt("titles." + var2 + ".duration-days", 30));
      if (!this.economy.has(var1, var4)) {
         var1.sendMessage(this.c("&c狗头币不足，需要 " + this.formatMoney(var4) + " 狗头币。"));
         return false;
      }

      EconomyResponse var7 = this.economy.withdrawPlayer(var1, var4);
      if (!var7.transactionSuccess()) {
         var1.sendMessage(this.c("&c扣款失败，请稍后再试。"));
         return false;
      }

      long var8 = System.currentTimeMillis() + Duration.ofDays(var6).toMillis();
      this.getConfig().set(this.ownedPath(var1.getUniqueId(), var2), var8);
      this.saveConfig();
      var1.sendMessage(this.c("&a已购买 " + this.display(var2) + " &a，有效期 " + var6 + " 天。"));
      if (var3) {
         this.apply(var1, var2, true);
      }

      return true;
   }

   private boolean isActive(UUID var1, String var2) {
      this.migrateLegacyOwned(var1);
      String var3 = this.ownedPath(var1, var2);
      long var4 = this.getConfig().getLong(var3, 0L);
      if (var4 == -1L) {
         if (this.isPermanentTitle(var2) && this.hasPermanentGrantProof(var1, var2)) {
            return true;
         }

         this.removeUnverifiedPermanentOwnership(var1, var2);
         return false;
      } else {
         if (!FOOT_TRAVEL_TITLES.contains(var2) && var4 > System.currentTimeMillis()) {
            return true;
         }

         if (var4 != 0L) {
            this.getConfig().set(var3, null);
            this.saveConfig();
         }

         return false;
      }
   }

   private boolean isActiveReadOnly(UUID var1, String var2) {
      long var3 = this.getConfig().getLong(this.ownedPath(var1, var2), 0L);
      return var3 != -1L ? !FOOT_TRAVEL_TITLES.contains(var2) && var3 > System.currentTimeMillis()
         : this.isPermanentTitle(var2) && this.hasPermanentGrantProof(var1, var2);
   }

   private void migrateLegacyOwned(UUID var1) {
      String var2 = "owned." + var1;
      if (this.getConfig().isList(var2)) {
         List var3 = this.getConfig().getStringList(var2);
         this.getConfig().set(var2, null);
         long var4 = System.currentTimeMillis();

         for (String var7 : (java.lang.Iterable<String>) var3) {
            if (this.isPermanentTitle(var7)) {
               this.getLogger().warning("[称号异常记录清理] 拒绝把旧版持有记录自动转换为永久限定称号: 玩家 " + var1 + "，称号 " + var7 + "。永久称号只能由管理员通过 titleadmin grant 发放。");
            } else {
               int var8 = Math.max(1, this.getConfig().getInt("titles." + var7 + ".duration-days", 30));
               this.getConfig().set(this.ownedPath(var1, var7), var4 + Duration.ofDays(var8).toMillis());
            }
         }

         this.saveConfig();
      }
   }

   private String remaining(UUID var1, String var2) {
      if (this.getConfig().getLong(this.ownedPath(var1, var2), 0L) == -1L) {
         return "永久";
      }

      long var3 = Math.max(0L, this.getConfig().getLong(this.ownedPath(var1, var2)) - System.currentTimeMillis());
      long var5 = var3 / 86400000L;
      long var7 = var3 % 86400000L / 3600000L;
      return var5 > 0L ? var5 + "天" + var7 + "小时" : Math.max(1L, var7) + "小时";
   }

   private void apply(Player var1, String var2, boolean var3) {
      if (!this.isActive(var1.getUniqueId(), var2)) {
         this.hide(var1, false);
         if (var3) {
            var1.sendMessage(this.c("&c该称号已经到期。"));
         }
      } else {
         User var4 = this.luckPerms.getPlayerAdapter(Player.class).getUser(var1);
         this.clearTitlePrefix(var4);
         String var5 = this.c(this.getConfig().getString("titles." + var2 + ".prefix", ""));
         var4.data().add(PrefixNode.builder(var5, 120).build());
         this.luckPerms.getUserManager().saveUser(var4);
         this.getConfig().set("selected." + var1.getUniqueId(), var2);
         this.saveConfig();
         this.refreshDisplayName(var1);
         if (var3) {
            String var6 = this.isPermanentTitle(var2) ? "永久有效" : "剩余 " + this.remaining(var1.getUniqueId(), var2);
            var1.sendMessage(this.c("&a已佩戴 " + this.display(var2) + " &a，" + var6 + "。"));
         }
      }
   }

   private void hide(Player var1, boolean var2) {
      User var3 = this.luckPerms.getPlayerAdapter(Player.class).getUser(var1);
      this.clearTitlePrefix(var3);
      this.luckPerms.getUserManager().saveUser(var3);
      this.getConfig().set("selected." + var1.getUniqueId(), null);
      this.saveConfig();
      this.refreshDisplayName(var1);
      if (var2) {
         var1.sendMessage(this.c("&e已隐藏当前称号，拥有状态不受影响。"));
      }
   }

   private void clearTitlePrefix(User var1) {
      var1.data().clear(this::isTitlePrefix);
   }

   private boolean isTitlePrefix(Node var1) {
      PrefixNode var2;
      return var1 instanceof PrefixNode && (var2 = (PrefixNode)var1).getPriority() == 120;
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent var1) {
      this.getServer().getScheduler().runTaskLater(this, () -> this.syncSelectedTitle(var1.getPlayer()), 20L);
   }

   @EventHandler(ignoreCancelled = true)
   public void onTitleMenuClick(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player) {
         Player var2 = (Player)var1.getWhoClicked();
         List var3 = this.openTitleMenus.get(var2.getUniqueId());
         if (var3 != null) {
            var1.setCancelled(true);
            int var4 = var1.getRawSlot();
            int var5 = this.openTitlePages.getOrDefault(var2.getUniqueId(), 0);
            if (var4 >= 0 && var4 < var3.size()) {
               this.selectFromMenu(var2, (String)var3.get(var4));
               Bukkit.getScheduler().runTask(this, () -> this.openJavaTitleMenu(var2, var5));
            } else {
               if (var4 == 45 && var5 > 0) {
                  Bukkit.getScheduler().runTask(this, () -> this.openJavaTitleMenu(var2, var5 - 1));
               } else if (var4 == 53 && (var5 + 1) * 45 < this.titleKeys().size()) {
                  Bukkit.getScheduler().runTask(this, () -> this.openJavaTitleMenu(var2, var5 + 1));
               } else if (var4 == 49) {
                  this.hide(var2, true);
                  Bukkit.getScheduler().runTask(this, () -> this.openJavaTitleMenu(var2, var5));
               } else if (var4 == 48) {
                  var2.closeInventory();
                  Bukkit.getScheduler().runTask(this, () -> var2.performCommand("dogpersonal"));
               }
            }
         }
      }
   }

   @EventHandler
   public void onTitleMenuClose(InventoryCloseEvent var1) {
      this.openTitleMenus.remove(var1.getPlayer().getUniqueId());
      this.openTitlePages.remove(var1.getPlayer().getUniqueId());
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      this.openTitleMenus.remove(var1.getPlayer().getUniqueId());
      this.openTitlePages.remove(var1.getPlayer().getUniqueId());
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onChat(AsyncPlayerChatEvent var1) {
      Player var2 = var1.getPlayer();
      var2.setDisplayName(this.decoratedName(var2));
      var1.setFormat("%1$s" + this.c(this.getConfig().getString("chat.separator", "&7: &f")) + "%2$s");
   }

   private void onModernChat(AsyncChatEvent var1) {
      String var2 = this.decoratedName(var1.getPlayer());
      TextComponent var3 = LegacyComponentSerializer.legacySection().deserialize(var2);
      TextComponent var4 = LegacyComponentSerializer.legacySection().deserialize(this.c(this.getConfig().getString("chat.separator", "&7: &f")));
      var1.renderer((var2x, var3x, var4x, var5) -> var3.append(var4).append(var4x.colorIfAbsent(NamedTextColor.WHITE)));
   }

   private void syncSelectedTitle(Player var1) {
      String var2 = this.selected(var1.getUniqueId());
      if (var2.isBlank()) {
         User var3 = this.luckPerms.getPlayerAdapter(Player.class).getUser(var1);
         this.clearTitlePrefix(var3);
         this.luckPerms.getUserManager().saveUser(var3);
         this.refreshDisplayName(var1);
      } else if (this.getConfig().contains("titles." + var2) && this.isActive(var1.getUniqueId(), var2)) {
         this.apply(var1, var2, false);
      } else {
         this.hide(var1, false);
         var1.sendMessage(this.c("&e你佩戴的限时称号已到期，已自动移除。"));
      }
   }

   private void refreshDisplayName(Player var1) {
      var1.setDisplayName(this.decoratedName(var1));
   }

   private String decoratedName(Player var1) {
      return this.decoratedPrefix(var1) + ChatColor.WHITE + var1.getName();
   }

   private String decoratedPrefix(Player var1) {
      User var2 = this.luckPerms.getPlayerAdapter(Player.class).getUser(var1);
      String var3 = this.effectiveRankGroup(var1, var2);
      String var4 = this.getConfig().getString("chat.rank-prefixes." + var3, this.getConfig().getString("chat.rank-prefixes.default", "&7[玩家] &f"));
      String var5 = this.selected(var1.getUniqueId());
      boolean var6 = !var5.isBlank() && this.getConfig().contains("titles." + var5) && this.isActiveReadOnly(var1.getUniqueId(), var5);
      boolean var7 = this.getConfig().getBoolean("chat.hide-default-rank-when-title-selected", true);
      StringBuilder var8 = new StringBuilder();
      if (!var6 || !var7 || !var3.equals("default")) {
         var8.append(var4);
      }

      if (var6) {
         var8.append(this.getConfig().getString("titles." + var5 + ".prefix", ""));
      }

      var8.append("&f");
      return this.c(var8.toString());
   }

   private String effectiveRankGroup(Player var1, User var2) {
      String var3 = this.getConfig().getString("chat.owner-name", "enderLuoxh");
      if (var1.isOp() && var1.getName().equalsIgnoreCase(var3)) {
         return "owner";
      }

      HashSet var4 = new HashSet();

      for (Group var6 : var2.getInheritedGroups(var2.getQueryOptions())) {
         var4.add(var6.getName().toLowerCase(Locale.ROOT));
      }

      for (String var9 : List.of("owner", "admin", "moderator", "vip")) {
         if (var4.contains(var9)) {
            return var9;
         }
      }

      String var8 = var2.getPrimaryGroup().toLowerCase(Locale.ROOT);
      return this.getConfig().contains("chat.rank-prefixes." + var8) ? var8 : "default";
   }

   private String selected(UUID var1) {
      return this.getConfig().getString("selected." + var1, "");
   }

   private String ownedPath(UUID var1, String var2) {
      return "owned." + var1 + "." + var2;
   }

   private String grantProofPath(UUID var1, String var2) {
      return "admin-grants." + var1 + "." + var2;
   }

   private boolean hasPermanentGrantProof(UUID var1, String var2) {
      return this.getConfig().getLong(this.grantProofPath(var1, var2), 0L) > 0L;
   }

   private void removeUnverifiedPermanentOwnership(UUID var1, String var2) {
      this.getConfig().set(this.ownedPath(var1, var2), null);
      if (this.selected(var1).equalsIgnoreCase(var2)) {
         this.getConfig().set("selected." + var1, null);
      }

      this.saveConfig();
      this.getLogger().warning("[称号异常记录清理] 已移除没有后台发放凭证的永久称号: 玩家 " + var1 + "，称号 " + var2 + "。");
   }

   private void purgeUnverifiedPermanentOwnerships() {
      ConfigurationSection var1 = this.getConfig().getConfigurationSection("owned");
      if (var1 != null) {
         int var2 = 0;

         for (String var4 : new ArrayList<>(var1.getKeys(false))) {
            UUID var5;
            try {
               var5 = UUID.fromString(var4);
            } catch (IllegalArgumentException var11) {
               continue;
            }

            ConfigurationSection var6 = var1.getConfigurationSection(var4);
            if (var6 != null) {
               for (String var8 : new ArrayList<>(var6.getKeys(false))) {
                  long var9 = this.getConfig().getLong(this.ownedPath(var5, var8), 0L);
                  if (var9 == -1L && this.isPermanentTitle(var8) && !this.hasPermanentGrantProof(var5, var8)) {
                     this.getConfig().set(this.ownedPath(var5, var8), null);
                     if (this.selected(var5).equalsIgnoreCase(var8)) {
                        this.getConfig().set("selected." + var5, null);
                     }

                     var2++;
                     this.getLogger().warning("[称号异常记录清理] 已移除没有后台发放凭证的永久称号: 玩家 " + var5 + "，称号 " + var8 + "。");
                  }
               }
            }
         }

         if (var2 > 0) {
            this.saveConfig();
            this.getLogger().warning("[称号异常记录清理] 本次共移除 " + var2 + " 条异常永久称号记录。");
         }
      }
   }

   private void removeAnniversaryTitleOnce() {
      String var1 = "migrations.anniversary-1-removed";
      if (!this.getConfig().getBoolean(var1, false)) {
         String var2 = "anniversary_1";
         this.getConfig().set("titles." + var2, null);
         ConfigurationSection var3 = this.getConfig().getConfigurationSection("owned");
         if (var3 != null) {
            for (String var5 : new ArrayList<>(var3.getKeys(false))) {
               this.getConfig().set("owned." + var5 + "." + var2, null);
            }
         }

         ConfigurationSection var8 = this.getConfig().getConfigurationSection("selected");
         if (var8 != null) {
            for (String var6 : new ArrayList<>(var8.getKeys(false))) {
               if (var2.equalsIgnoreCase(var8.getString(var6, ""))) {
                  this.getConfig().set("selected." + var6, null);
               }
            }
         }

         ConfigurationSection var10 = this.getConfig().getConfigurationSection("admin-grants");
         if (var10 != null) {
            for (String var7 : new ArrayList<>(var10.getKeys(false))) {
               this.getConfig().set("admin-grants." + var7 + "." + var2, null);
            }
         }

         this.getConfig().set(var1, true);
         this.saveConfig();
      }
   }

   private String display(String var1) {
      return this.getConfig().getString("titles." + var1 + ".display", var1);
   }

   private String formatMoney(double var1) {
      return var1 == Math.rint(var1) ? Long.toString((long)var1) : String.format(Locale.ROOT, "%.2f", var1);
   }

   private String c(String var1) {
      return ChatColor.translateAlternateColorCodes('&', var1 == null ? "" : var1);
   }
}
