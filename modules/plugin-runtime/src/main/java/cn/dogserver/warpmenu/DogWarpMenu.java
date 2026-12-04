package cn.dogserver.warpmenu;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import cn.dogserver.experience.WarpWorldGuard;
import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import com.earth2me.essentials.Essentials;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class DogWarpMenu extends LegacyPluginAdapter implements Listener {
   private static final int[] CONTENT_SLOTS = new int[]{
      10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43
   };
   private static final String BEDROCK_WARP_ICON = "textures/items/ender_pearl";
   private static final String BEDROCK_ARROW_ICON = "textures/items/arrow";
   private Essentials essentials;
   private File playerWarpFile;
   private YamlConfiguration playerWarpData;
   private boolean playerWarpPersistenceHealthy = true;
   private final Map<String, DogWarpMenu.PlayerWarp> playerWarps = new LinkedHashMap<>();
   private final Map<UUID, DogWarpMenu.PendingInput> pendingInputs = new ConcurrentHashMap<>();
   private final Map<UUID, DogWarpMenu.BrowseState> browseStates = new HashMap<>();

   public DogWarpMenu(DogServerCore var1) {
      super(var1, "DogWarpMenu", "settings.warps", "data/warps");
   }

   @Override
   public void onEnable() {
      this.importLegacyDataFiles("DogWarpMenu", "player-warps.yml");
      this.saveDefaultConfig();
      this.getConfig().options().copyDefaults(true);
      this.saveConfig();
      if (!(this.getServer().getPluginManager().getPlugin("Essentials") instanceof Essentials var2)) {
         throw new IllegalStateException("未找到 EssentialsX");
      } else {
         this.essentials = var2;
         this.playerWarpFile = new File(this.getDataFolder(), "player-warps.yml");
         this.loadPlayerWarps();
         this.getServer().getPluginManager().registerEvents(this, this);
         this.getLogger().info("[公共传送菜单] 已启用：官方点、玩家公共点、双端菜单与评分系统均已加载。");
      }
   }

   @Override
   public void onDisable() {
      this.preparePlayerWarpData();
      this.saveYamlNow(this.playerWarpData, this.playerWarpFile);
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (var4.length > 0 && var4[0].equalsIgnoreCase("reload")) {
         if (!var1.hasPermission("dogwarpmenu.admin")) {
            var1.sendMessage(this.color("&c你没有重载公共传送菜单的权限。"));
            return true;
         } else {
            this.reloadConfig();
            this.loadPlayerWarps();
            var1.sendMessage(this.color("&a[公共传送菜单] 配置和玩家传送点数据已热重载。"));
            return true;
         }
      } else if (var4.length > 0 && var4[0].equalsIgnoreCase("admin")) {
         if (!(var1 instanceof Player var6)) {
            var1.sendMessage("管理界面只能由游戏内管理员打开。");
            return true;
         } else if (!var6.hasPermission("dogwarpmenu.admin")) {
            var6.sendMessage(this.color("&c你没有管理公共传送点的权限。"));
            return true;
         } else {
            this.openAdmin(var6);
            return true;
         }
      } else if (!(var1 instanceof Player var5)) {
         var1.sendMessage("玩家请使用 /warpmenu，控制台可使用 /warpmenu reload。");
         return true;
      } else {
         this.openPublic(var5, 0);
         return true;
      }
   }

   private void openPublic(Player var1, int var2) {
      this.browseStates.remove(var1.getUniqueId());
      if (this.isBedrock(var1)) {
         this.openCategoriesBedrock(var1);
      } else {
         this.openCategoriesJava(var1);
      }
   }

   private DogWarpMenu.WarpCategory categoryOf(String var1) {
      if (var1 == null) {
         return null;
      }

      for (DogWarpMenu.WarpCategory var5 : DogWarpMenu.WarpCategory.values()) {
         if (var5.world.equalsIgnoreCase(var1)) {
            return var5;
         }
      }

      return null;
   }

   private int[] categoryCounts() {
      int[] var1 = new int[DogWarpMenu.WarpCategory.values().length];

      for (String var3 : this.officialWarpNames()) {
         Location var4 = this.officialLocation(var3);
         DogWarpMenu.WarpCategory var5 = var4 != null && var4.getWorld() != null ? this.categoryOf(var4.getWorld().getName()) : null;
         if (var5 != null) {
            var1[var5.ordinal()]++;
         }
      }

      for (DogWarpMenu.PlayerWarp var7 : this.playerWarps.values()) {
         DogWarpMenu.WarpCategory var8 = this.categoryOf(var7.world);
         if (var8 != null) {
            var1[var8.ordinal()]++;
         }
      }

      return var1;
   }

   private void openCategoriesJava(Player var1) {
      int[] var2 = this.categoryCounts();
      Inventory var3 = this.createInventory(new DogWarpMenu.CategoriesHolder(), "&b&l公共传送点 · 选择区域");
      Material[] var4 = new Material[]{Material.GRASS_BLOCK, Material.COMPASS, Material.NETHERRACK, Material.END_STONE};
      int[] var5 = new int[]{19, 21, 23, 25};
      DogWarpMenu.WarpCategory[] var6 = DogWarpMenu.WarpCategory.values();

      for (int var7 = 0; var7 < var6.length; var7++) {
         var3.setItem(var5[var7], this.item(var4[var7], "&b&l" + var6[var7].label, List.of("&7公共传送点：&e" + var2[var7] + " 个", "&a点击查看")));
      }

      var3.setItem(40, this.item(Material.NAME_TAG, "&e&l搜索传送点", List.of("&7按名称搜索全部区域的传送点")));
      var3.setItem(46, this.item(Material.ENDER_CHEST, "&a&l我的公共传送点", List.of("&7创建和管理自己的地点")));
      if (var1.hasPermission("dogwarpmenu.admin")) {
         var3.setItem(47, this.item(Material.COMMAND_BLOCK, "&c&l管理员管理", List.of()));
      }

      var3.setItem(49, this.item(Material.BARRIER, "&c返回主页面", List.of()));
      var1.openInventory(var3);
   }

   private void openCategoriesBedrock(Player var1) {
      int[] var2 = this.categoryCounts();
      ArrayList<Runnable> var3 = new ArrayList();
      Builder var4 = SimpleForm.builder().title("§b§l公共传送点 · 选择区域").content("§7选择区域，或搜索传送点名称。");

      for (DogWarpMenu.WarpCategory var8 : DogWarpMenu.WarpCategory.values()) {
         var4.button("§b" + var8.label + "\n§7" + var2[var8.ordinal()] + " 个传送点", Type.PATH, "textures/items/ender_pearl");
         var3.add(() -> this.openPublicList(var1, var8, "", 0));
      }

      var4.button("§e搜索传送点", Type.PATH, "textures/items/name_tag");
      var3.add(() -> this.openSearchBedrock(var1, null));
      var4.button("§a我的公共传送点", Type.PATH, "textures/blocks/chest_front");
      var3.add(() -> this.openMine(var1));
      if (var1.hasPermission("dogwarpmenu.admin")) {
         var4.button("§c管理员管理", Type.PATH, "textures/blocks/command_block_front_mipmap");
         var3.add(() -> this.openAdmin(var1));
      }

      var4.button("§c返回主页面", Type.PATH, "textures/blocks/barrier");
      var3.add(() -> this.runBack(var1));
      this.handle(var4, var3);
      this.send(var1, var4.build());
   }

   private void openPublicList(Player var1, DogWarpMenu.WarpCategory var2, String var3, int var4) {
      List var5 = this.publicEntries(var2, var3);
      this.browseStates.put(var1.getUniqueId(), new DogWarpMenu.BrowseState(var2, var3, var4));
      if (this.isBedrock(var1)) {
         this.openPublicBedrock(var1, var5, var2, var3, var4);
      } else {
         this.openPublicJava(var1, var5, var2, var3, var4);
      }
   }

   private void returnToBrowse(Player var1) {
      DogWarpMenu.BrowseState var2 = this.browseStates.get(var1.getUniqueId());
      if (var2 == null) {
         this.openPublic(var1, 0);
      } else {
         this.openPublicList(var1, var2.category, var2.query, var2.page);
      }
   }

   private List<DogWarpMenu.WarpEntry> publicEntries(DogWarpMenu.WarpCategory var1, String var2) {
      ArrayList var3 = new ArrayList();

      for (String var5 : this.officialWarpNames()) {
         Location var6 = this.officialLocation(var5);
         if ((var1 == null || var6 != null && var6.getWorld() != null && var1 == this.categoryOf(var6.getWorld().getName()))
            && this.matchesSearch(var5, this.officialDisplay(var5), var2)) {
            var3.add(DogWarpMenu.WarpEntry.official(var5));
         }
      }

      this.playerWarps
         .values()
         .stream()
         .filter(var2x -> var1 == null || var1 == this.categoryOf(var2x.world))
         .filter(var2x -> this.matchesSearch(var2x.name, null, var2))
         .sorted(
            Comparator.comparingDouble(DogWarpMenu.PlayerWarp::averageRating)
               .reversed()
               .thenComparing(Comparator.<DogWarpMenu.PlayerWarp>comparingInt(var0 -> var0.visits).reversed())
               .thenComparing(var0 -> var0.name.toLowerCase(Locale.ROOT))
         )
         .forEach(var1x -> var3.add(DogWarpMenu.WarpEntry.player(var1x.id)));
      return var3;
   }

   private boolean matchesSearch(String var1, String var2, String var3) {
      if (var3 != null && !var3.isBlank()) {
         String var4 = var3.toLowerCase(Locale.ROOT);
         return var1.toLowerCase(Locale.ROOT).contains(var4) || var2 != null && var2.toLowerCase(Locale.ROOT).contains(var4);
      } else {
         return true;
      }
   }

   private List<String> officialWarpNames() {
      ArrayList var1 = new ArrayList<>(this.essentials.getWarps().getList());
      var1.sort(String.CASE_INSENSITIVE_ORDER);
      return var1;
   }

   private void openPublicJava(Player var1, List<DogWarpMenu.WarpEntry> var2, DogWarpMenu.WarpCategory var3, String var4, int var5) {
      int var6 = this.pages(var2.size(), CONTENT_SLOTS.length);
      int var7 = this.clampPage(var5, var6);
      DogWarpMenu.PublicHolder var8 = new DogWarpMenu.PublicHolder(var3, var4, var7, var6);
      Inventory var9 = this.createInventory(var8, "&b&l" + (var3 == null ? "搜索结果" : var3.label) + " &8(" + (var7 + 1) + "/" + var6 + ")");
      int var10 = var7 * CONTENT_SLOTS.length;

      for (int var11 = 0; var11 < CONTENT_SLOTS.length && var10 + var11 < var2.size(); var11++) {
         DogWarpMenu.WarpEntry var12 = (DogWarpMenu.WarpEntry)var2.get(var10 + var11);
         var8.entries.put(CONTENT_SLOTS[var11], var12);
         var9.setItem(CONTENT_SLOTS[var11], this.publicItem(var12));
      }

      if (var2.isEmpty()) {
         var9.setItem(22, this.item(Material.BARRIER, "&c&l暂无公共传送点", List.of("&7玩家可从本菜单创建自己的公共点", "&7每人最多 &e" + this.playerLimit(var1) + " &7个。")));
      }

      var9.setItem(45, var7 > 0 ? this.item(Material.ARROW, "&e上一页", List.of()) : this.filler());
      var9.setItem(
         46, this.item(Material.ENDER_CHEST, "&a&l我的公共传送点", List.of("&7创建和管理自己的公共地点", "&7当前：&e" + this.ownWarps(var1).size() + "/" + this.playerLimit(var1)))
      );
      if (var1.hasPermission("dogwarpmenu.admin")) {
         var9.setItem(47, this.item(Material.COMMAND_BLOCK, "&c&l管理员管理", List.of("&7管理官方点和全部玩家公共点")));
      }

      var9.setItem(48, this.item(Material.NAME_TAG, "&e搜索传送点", List.of("&7输入名称关键字")));
      var9.setItem(49, this.item(Material.BARRIER, "&c返回区域分类", List.of()));
      var9.setItem(53, var7 + 1 < var6 ? this.item(Material.ARROW, "&e下一页", List.of()) : this.filler());
      var1.openInventory(var9);
   }

   private void openPublicBedrock(Player var1, List<DogWarpMenu.WarpEntry> var2, DogWarpMenu.WarpCategory var3, String var4, int var5) {
      int var6 = Math.max(5, this.getConfig().getInt("menu.bedrock-page-size", 15));
      int var7 = this.pages(var2.size(), var6);
      int var8 = this.clampPage(var5, var7);
      int var9 = var8 * var6;
      int var10 = Math.min(var9 + var6, var2.size());
      ArrayList<Runnable> var11 = new ArrayList();
      Builder var12 = SimpleForm.builder()
         .title("§b§l" + (var3 == null ? "搜索结果" : var3.label))
         .content(var2.isEmpty() ? "§7没有找到传送点。" : "§7第 " + (var8 + 1) + "/" + var7 + " 页 · 共 " + var2.size() + " 个");

      for (int var13 = var9; var13 < var10; var13++) {
         DogWarpMenu.WarpEntry var14 = (DogWarpMenu.WarpEntry)var2.get(var13);
         var12.button(this.bedrockEntryText(var14), Type.PATH, "textures/items/ender_pearl");
         var11.add(() -> this.selectEntry(var1, var14));
      }

      if (var8 > 0) {
         var12.button("§e上一页", Type.PATH, "textures/items/arrow");
         var11.add(() -> this.openPublicList(var1, var3, var4, var8 - 1));
      }

      if (var8 + 1 < var7) {
         var12.button("§e下一页", Type.PATH, "textures/items/arrow");
         var11.add(() -> this.openPublicList(var1, var3, var4, var8 + 1));
      }

      var12.button("§e搜索传送点", Type.PATH, "textures/items/name_tag");
      var11.add(() -> this.openSearchBedrock(var1, var3));
      var12.button("§a我的公共传送点\n§7" + this.ownWarps(var1).size() + "/" + this.playerLimit(var1), Type.PATH, "textures/blocks/chest_front");
      var11.add(() -> this.openMine(var1));
      if (var1.hasPermission("dogwarpmenu.admin")) {
         var12.button("§c管理员管理", Type.PATH, "textures/blocks/command_block_front_mipmap");
         var11.add(() -> this.openAdmin(var1));
      }

      var12.button("§7返回区域分类", Type.PATH, "textures/blocks/barrier");
      var11.add(() -> this.openPublic(var1, 0));
      this.handle(var12, var11);
      this.send(var1, var12.build());
   }

   private ItemStack publicItem(DogWarpMenu.WarpEntry var1) {
      if (var1.official) {
         Location var4 = this.officialLocation(var1.key);
         ArrayList var5 = new ArrayList();
         var5.add("&6官方公共地点");
         this.addLocationLore(var5, var4);
         var5.add("&a点击传送");
         return this.item(Material.LODESTONE, "&6&l" + this.officialDisplay(var1.key), var5);
      }

      DogWarpMenu.PlayerWarp var2 = this.playerWarps.get(var1.key);
      if (var2 == null) {
         return this.item(Material.BARRIER, "&c地点已删除", List.of());
      }

      ArrayList var3 = new ArrayList();
      var3.add("&7发布者：&f" + var2.ownerName);
      var3.add("&7介绍：&f" + this.emptyAs(var2.description, "暂无介绍"));
      var3.add("&7评分：&e" + this.ratingText(var2) + " &8(" + var2.ratings.size() + "人)");
      var3.add("&7访问：&b" + var2.visits + " 次");
      this.addLocationLore(var3, var2.location());
      var3.add("&a点击查看详情");
      return this.item(Material.ENDER_EYE, "&b&l" + var2.name, var3);
   }

   private String bedrockEntryText(DogWarpMenu.WarpEntry var1) {
      if (var1.official) {
         return "§6§l[官方] " + this.officialDisplay(var1.key) + "\n§7点击传送";
      }

      DogWarpMenu.PlayerWarp var2 = this.playerWarps.get(var1.key);
      return var2 == null ? "§c地点已删除" : "§b§l" + var2.name + "\n§7" + var2.ownerName + " · " + this.ratingText(var2) + " · " + var2.visits + "次";
   }

   private void selectEntry(Player var1, DogWarpMenu.WarpEntry var2) {
      if (var2.official) {
         this.teleportOfficial(var1, var2.key);
      } else {
         this.openPlayerDetail(var1, var2.key);
      }
   }

   private void openPlayerDetail(Player var1, String var2) {
      DogWarpMenu.PlayerWarp var3 = this.playerWarps.get(var2);
      if (var3 == null) {
         var1.sendMessage(this.color("&c该公共传送点已经被删除。"));
         this.returnToBrowse(var1);
      } else {
         if (this.isBedrock(var1)) {
            this.openPlayerDetailBedrock(var1, var3);
         } else {
            this.openPlayerDetailJava(var1, var3);
         }
      }
   }

   private void openPlayerDetailJava(Player var1, DogWarpMenu.PlayerWarp var2) {
      DogWarpMenu.DetailHolder var3 = new DogWarpMenu.DetailHolder(var2.id);
      Inventory var4 = this.createInventory(var3, "&b&l地点详情：" + var2.name);
      var4.setItem(11, this.item(Material.ENDER_PEARL, "&a&l前往该地点", this.locationDescription(var2.location())));
      var4.setItem(
         13,
         this.item(
            Material.BOOK,
            "&f&l地点信息",
            List.of(
               "&7发布者：&f" + var2.ownerName,
               "&7介绍：&f" + this.emptyAs(var2.description, "暂无介绍"),
               "&7评分：&e" + this.ratingText(var2) + " &8(" + var2.ratings.size() + "人)",
               "&7访问：&b" + var2.visits + " 次"
            )
         )
      );
      if (!var2.owner.equals(var1.getUniqueId()) && var1.hasPermission("dogwarpmenu.rate")) {
         var4.setItem(15, this.item(Material.NETHER_STAR, "&e&l给该地点评分", List.of("&7每名玩家可评分一次，也可修改评分")));
      }

      if (var2.owner.equals(var1.getUniqueId())) {
         var4.setItem(16, this.item(Material.WRITABLE_BOOK, "&a管理我的地点", List.of()));
      }

      if (var1.hasPermission("dogwarpmenu.admin")) {
         var4.setItem(17, this.item(Material.REDSTONE_BLOCK, "&c管理员删除", List.of("&7强制移除此玩家地点")));
      }

      var4.setItem(49, this.item(Material.BARRIER, "&7返回公共列表", List.of()));
      var1.openInventory(var4);
   }

   private void openPlayerDetailBedrock(Player var1, DogWarpMenu.PlayerWarp var2) {
      ArrayList<Runnable> var3 = new ArrayList();
      Builder var4 = SimpleForm.builder()
         .title("§b§l" + var2.name)
         .content(
            "§f发布者：§b"
               + var2.ownerName
               + "\n§f介绍：§7"
               + this.emptyAs(var2.description, "暂无介绍")
               + "\n§f评分：§e"
               + this.ratingText(var2)
               + " §8("
               + var2.ratings.size()
               + "人)\n§f访问：§b"
               + var2.visits
               + " 次\n§f位置：§7"
               + this.locationLine(var2.location())
         );
      var4.button("§a前往该地点", Type.PATH, "textures/items/ender_pearl");
      var3.add(() -> this.teleportPlayerWarp(var1, var2.id));
      if (!var2.owner.equals(var1.getUniqueId()) && var1.hasPermission("dogwarpmenu.rate")) {
         var4.button("§e给该地点评分", Type.PATH, "textures/items/nether_star");
         var3.add(() -> this.openRating(var1, var2.id));
      }

      if (var2.owner.equals(var1.getUniqueId())) {
         var4.button("§a管理我的地点", Type.PATH, "textures/items/book_normal");
         var3.add(() -> this.openOwnManage(var1, var2.id));
      }

      if (var1.hasPermission("dogwarpmenu.admin")) {
         var4.button("§c管理员删除", Type.PATH, "textures/items/redstone_dust");
         var3.add(() -> this.confirm(var1, DogWarpMenu.ConfirmAction.ADMIN_PLAYER_DELETE, var2.id));
      }

      var4.button("§7返回公共列表", Type.PATH, "textures/blocks/barrier");
      var3.add(() -> this.returnToBrowse(var1));
      this.handle(var4, var3);
      this.send(var1, var4.build());
   }

   private void openMine(Player var1) {
      if (this.isBedrock(var1)) {
         this.openMineBedrock(var1);
      } else {
         this.openMineJava(var1);
      }
   }

   private List<DogWarpMenu.PlayerWarp> ownWarps(Player var1) {
      return this.playerWarps
         .values()
         .stream()
         .filter(var1x -> var1x.owner.equals(var1.getUniqueId()))
         .sorted(Comparator.comparingLong(var0 -> var0.createdAt))
         .toList();
   }

   private void openMineJava(Player var1) {
      List var2 = this.ownWarps(var1);
      DogWarpMenu.MineHolder var3 = new DogWarpMenu.MineHolder();
      Inventory var4 = this.createInventory(var3, "&a&l我的公共传送点 &8(" + var2.size() + "/" + this.playerLimit(var1) + ")");

      for (int var5 = 0; var5 < var2.size() && var5 < CONTENT_SLOTS.length; var5++) {
         DogWarpMenu.PlayerWarp var6 = (DogWarpMenu.PlayerWarp)var2.get(var5);
         var3.warps.put(CONTENT_SLOTS[var5], var6.id);
         var4.setItem(CONTENT_SLOTS[var5], this.publicItem(DogWarpMenu.WarpEntry.player(var6.id)));
      }

      if (var2.size() < this.playerLimit(var1) && var1.hasPermission("dogwarpmenu.create")) {
         var4.setItem(48, this.item(Material.LIME_DYE, "&a&l新增公共传送点", List.of("&7保存你当前站立的位置", "&7需要填写名称和介绍")));
      }

      var4.setItem(49, this.item(Material.BARRIER, "&7返回公共列表", List.of()));
      var1.openInventory(var4);
   }

   private void openMineBedrock(Player var1) {
      List var2 = this.ownWarps(var1);
      ArrayList<Runnable> var3 = new ArrayList();
      Builder var4 = SimpleForm.builder().title("§a§l我的公共传送点").content("§7你可以管理自己的地点。\n§f当前：§e" + var2.size() + "/" + this.playerLimit(var1));

      for (DogWarpMenu.PlayerWarp var6 : (java.lang.Iterable<DogWarpMenu.PlayerWarp>) var2) {
         var4.button("§b§l" + var6.name + "\n§7" + this.ratingText(var6) + " · " + var6.visits + "次", Type.PATH, "textures/items/ender_pearl");
         var3.add(() -> this.openOwnManage(var1, var6.id));
      }

      if (var2.size() < this.playerLimit(var1) && var1.hasPermission("dogwarpmenu.create")) {
         var4.button("§a新增公共传送点", Type.PATH, "textures/items/ender_pearl");
         var3.add(() -> this.openCreateBedrock(var1));
      }

      var4.button("§7返回公共列表", Type.PATH, "textures/blocks/barrier");
      var3.add(() -> this.openPublic(var1, 0));
      this.handle(var4, var3);
      this.send(var1, var4.build());
   }

   private void openOwnManage(Player var1, String var2) {
      DogWarpMenu.PlayerWarp var3 = this.playerWarps.get(var2);
      if (var3 != null && (var3.owner.equals(var1.getUniqueId()) || var1.hasPermission("dogwarpmenu.admin"))) {
         if (this.isBedrock(var1)) {
            this.openOwnManageBedrock(var1, var3);
         } else {
            this.openOwnManageJava(var1, var3);
         }
      } else {
         var1.sendMessage(this.color("&c你不能管理该传送点。"));
      }
   }

   private void openOwnManageJava(Player var1, DogWarpMenu.PlayerWarp var2) {
      DogWarpMenu.OwnManageHolder var3 = new DogWarpMenu.OwnManageHolder(var2.id);
      Inventory var4 = this.createInventory(var3, "&a&l管理地点：" + var2.name);
      var4.setItem(10, this.item(Material.ENDER_PEARL, "&a前往地点", List.of()));
      var4.setItem(12, this.item(Material.COMPASS, "&e更新为当前位置", List.of("&7会覆盖原来的落脚位置", "&c需要二次确认")));
      var4.setItem(14, this.item(Material.WRITABLE_BOOK, "&b修改介绍", List.of("&7当前：" + this.emptyAs(var2.description, "暂无介绍"))));
      var4.setItem(16, this.item(Material.LAVA_BUCKET, "&c删除地点", List.of("&7删除后无法恢复", "&c需要二次确认")));
      var4.setItem(49, this.item(Material.BARRIER, "&7返回我的地点", List.of()));
      var1.openInventory(var4);
   }

   private void openOwnManageBedrock(Player var1, DogWarpMenu.PlayerWarp var2) {
      ArrayList<Runnable> var3 = new ArrayList();
      Builder var4 = SimpleForm.builder()
         .title("§a管理 · " + var2.name)
         .content(
            "§f介绍：§7"
               + this.emptyAs(var2.description, "暂无介绍")
               + "\n§f评分：§e"
               + this.ratingText(var2)
               + "\n§f访问：§b"
               + var2.visits
               + " 次\n§f位置：§7"
               + this.locationLine(var2.location())
         );
      var4.button("§a前往地点", Type.PATH, "textures/items/ender_pearl");
      var3.add(() -> this.teleportPlayerWarp(var1, var2.id));
      var4.button("§e更新为当前位置", Type.PATH, "textures/items/compass_item");
      var3.add(() -> this.confirm(var1, DogWarpMenu.ConfirmAction.OWN_UPDATE, var2.id));
      var4.button("§b修改介绍", Type.PATH, "textures/items/book_writable");
      var3.add(() -> this.openDescriptionBedrock(var1, var2));
      var4.button("§c删除地点", Type.PATH, "textures/items/redstone_dust");
      var3.add(() -> this.confirm(var1, DogWarpMenu.ConfirmAction.OWN_DELETE, var2.id));
      var4.button("§7返回我的地点", Type.PATH, "textures/blocks/barrier");
      var3.add(() -> this.openMine(var1));
      this.handle(var4, var3);
      this.send(var1, var4.build());
   }

   private void beginCreateJava(Player var1) {
      if (this.canCreate(var1)) {
         var1.closeInventory();
         this.startInput(var1, new DogWarpMenu.PendingInput(DogWarpMenu.InputType.PLAYER_NAME, null, null));
         var1.sendMessage(this.color("&a[公共传送点] &f请在聊天输入地点名称（1-16字，只能使用中英文、数字、_或-）。"));
         var1.sendMessage(this.color("&7输入 &c取消 &7可退出，60秒内有效。"));
      }
   }

   private void openCreateBedrock(Player var1) {
      if (this.canCreate(var1)) {
         CustomForm var2 = CustomForm.builder()
            .title("§a§l新增公共传送点")
            .input("地点名称", "1-16字，只能使用中英文、数字、_或-", "")
            .input("地点介绍", "最多60字，例如：免费村民交易所", "")
            .validResultHandler(var2x -> this.sync(() -> this.createPlayerWarp(var1, var2x.asInput(0), var2x.asInput(1))))
            .build();
         this.send(var1, var2);
      }
   }

   private void beginSearchJava(Player var1, DogWarpMenu.WarpCategory var2) {
      var1.closeInventory();
      this.startInput(var1, new DogWarpMenu.PendingInput(DogWarpMenu.InputType.SEARCH, var2 == null ? null : var2.name(), null));
      var1.sendMessage(this.color("&e[公共传送点] &f请在聊天输入传送点名称关键字；输入 &c取消 &f退出，60秒内有效。"));
   }

   private void openSearchBedrock(Player var1, DogWarpMenu.WarpCategory var2) {
      org.geysermc.cumulus.form.CustomForm.Builder var3 = CustomForm.builder().title("§e搜索传送点");
      var3.input("传送点名称关键字", "留空显示全部", "");
      var3.validResultHandler(var3x -> this.sync(() -> {
         String var4 = this.cleanSearch(var3x.asInput(0));
         if (var4 == null) {
            var1.sendMessage(this.color("&c搜索词过长，请控制在32字以内。"));
         } else {
            this.openPublicList(var1, var2, var4, 0);
         }
      }));
      this.send(var1, var3.build());
   }

   private String cleanSearch(String var1) {
      if (var1 == null) {
         return "";
      }

      String var2 = var1.replace('§', ' ').replace('\n', ' ').replace('\r', ' ').trim();
      return var2.length() <= 32 ? var2 : null;
   }

   private void openDescriptionBedrock(Player var1, DogWarpMenu.PlayerWarp var2) {
      CustomForm var3 = CustomForm.builder()
         .title("§b修改地点介绍")
         .input("地点介绍", "最多60字", var2.description)
         .validResultHandler(var3x -> this.sync(() -> this.updateDescription(var1, var2.id, var3x.asInput(0))))
         .build();
      this.send(var1, var3);
   }

   @EventHandler
   public void onChat(AsyncPlayerChatEvent var1) {
      DogWarpMenu.PendingInput var2 = this.pendingInputs.remove(var1.getPlayer().getUniqueId());
      if (var2 != null) {
         var1.setCancelled(true);
         String var3 = var1.getMessage().trim();
         this.sync(() -> this.handleInput(var1.getPlayer(), var2, var3));
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      this.pendingInputs.remove(var1.getPlayer().getUniqueId());
      this.browseStates.remove(var1.getPlayer().getUniqueId());
   }

   private void handleInput(Player var1, DogWarpMenu.PendingInput var2, String var3) {
      if (!var3.equalsIgnoreCase("取消") && !var3.equalsIgnoreCase("cancel")) {
         switch (var2.type) {
            case PLAYER_NAME:
               String var7 = this.cleanName(var3);
               if (var7 == null) {
                  var1.sendMessage(this.color("&c名称无效，操作已取消。"));
                  return;
               }

               this.startInput(var1, new DogWarpMenu.PendingInput(DogWarpMenu.InputType.PLAYER_DESCRIPTION, null, var7));
               var1.sendMessage(this.color("&a名称：&f" + var7 + "&a。请继续在聊天输入地点介绍（最多60字，输入“无”可留空）。"));
               break;
            case PLAYER_DESCRIPTION:
               this.createPlayerWarp(var1, var2.value, var3.equals("无") ? "" : var3);
               break;
            case EDIT_DESCRIPTION:
               this.updateDescription(var1, var2.warpId, var3.equals("无") ? "" : var3);
               break;
            case OFFICIAL_NAME:
               String var6 = this.cleanName(var3);
               if (var6 == null) {
                  var1.sendMessage(this.color("&c名称无效，操作已取消。"));
               } else if (this.essentials.getWarps().isWarp(var6)) {
                  this.confirm(var1, DogWarpMenu.ConfirmAction.OFFICIAL_OVERWRITE, var6);
               } else {
                  this.saveOfficialWarp(var1, var6);
               }
               break;
            case SEARCH:
               String var4 = this.cleanSearch(var3);
               if (var4 == null) {
                  var1.sendMessage(this.color("&c搜索词过长，请控制在32字以内。"));
                  return;
               }

               DogWarpMenu.WarpCategory var5 = var2.warpId == null ? null : DogWarpMenu.WarpCategory.valueOf(var2.warpId);
               this.openPublicList(var1, var5, var4, 0);
         }
      } else {
         var1.sendMessage(this.color("&e已取消操作。"));
      }
   }

   private void startInput(Player var1, DogWarpMenu.PendingInput var2) {
      this.pendingInputs.put(var1.getUniqueId(), var2);
      Bukkit.getScheduler().runTaskLater(this, () -> {
         if (this.pendingInputs.remove(var1.getUniqueId(), var2) && var1.isOnline()) {
            var1.sendMessage(this.color("&e公共传送点输入已超时，请重新操作。"));
         }
      }, 1200L);
   }

   private boolean canCreate(Player var1) {
      if (!var1.hasPermission("dogwarpmenu.create")) {
         var1.sendMessage(this.color("&c你没有创建公共传送点的权限。"));
         return false;
      } else if (this.ownWarps(var1).size() >= this.playerLimit(var1)) {
         var1.sendMessage(this.color("&c你最多只能创建 " + this.playerLimit(var1) + " 个公共传送点，请先删除旧地点。"));
         return false;
      } else {
         return this.validateCreationLocation(var1, var1.getLocation());
      }
   }

   private void createPlayerWarp(Player var1, String var2, String var3) {
      if (this.canCreate(var1)) {
         String var4 = this.cleanName(var2);
         if (var4 == null) {
            var1.sendMessage(this.color("&c名称无效：只能使用1-16个中英文、数字、下划线或短横线。"));
            if (this.isBedrock(var1)) {
               this.openCreateBedrock(var1);
            }
         } else {
            boolean var5 = this.ownWarps(var1).stream().anyMatch(var1x -> var1x.name.equalsIgnoreCase(var4));
            if (var5) {
               var1.sendMessage(this.color("&c你已经有一个同名公共传送点。"));
            } else {
               String var6 = this.cleanDescription(var3);
               Location var7 = var1.getLocation();
               DogWarpMenu.PlayerWarp var8 = new DogWarpMenu.PlayerWarp();
               var8.id = UUID.randomUUID().toString();
               var8.owner = var1.getUniqueId();
               var8.ownerName = var1.getName();
               var8.name = var4;
               var8.description = var6;
               var8.setLocation(var7);
               var8.createdAt = System.currentTimeMillis();
               this.playerWarps.put(var8.id, var8);
               this.savePlayerWarps();
               var1.sendMessage(this.color("&a已创建公共传送点：&f" + var4 + "&a。其他玩家现在可以在菜单中查看、传送和评分。"));
               this.openMine(var1);
            }
         }
      }
   }

   private void updateDescription(Player var1, String var2, String var3) {
      DogWarpMenu.PlayerWarp var4 = this.playerWarps.get(var2);
      if (var4 != null && (var4.owner.equals(var1.getUniqueId()) || var1.hasPermission("dogwarpmenu.admin"))) {
         var4.description = this.cleanDescription(var3);
         this.savePlayerWarps();
         var1.sendMessage(this.color("&a地点介绍已更新。"));
         this.openOwnManage(var1, var4.id);
      } else {
         var1.sendMessage(this.color("&c你不能修改该地点。"));
      }
   }

   private void updatePlayerWarpLocation(Player var1, String var2, boolean var3) {
      DogWarpMenu.PlayerWarp var4 = this.playerWarps.get(var2);
      if (var4 != null && (var3 || var4.owner.equals(var1.getUniqueId()))) {
         if (this.validateCreationLocation(var1, var1.getLocation())) {
            var4.setLocation(var1.getLocation());
            this.savePlayerWarps();
            var1.sendMessage(this.color("&a公共传送点 &f" + var4.name + " &a已更新为当前位置。"));
            if (var3 && !var4.owner.equals(var1.getUniqueId())) {
               this.openAdminPlayerWarps(var1);
            } else {
               this.openOwnManage(var1, var4.id);
            }
         }
      } else {
         var1.sendMessage(this.color("&c你不能修改该地点。"));
      }
   }

   private void deletePlayerWarp(Player var1, String var2, boolean var3) {
      DogWarpMenu.PlayerWarp var4 = this.playerWarps.get(var2);
      if (var4 != null && (var3 || var4.owner.equals(var1.getUniqueId()))) {
         this.playerWarps.remove(var2);
         this.savePlayerWarps();
         var1.sendMessage(this.color("&a已删除公共传送点：&f" + var4.name));
         if (var3 && !var4.owner.equals(var1.getUniqueId())) {
            this.openAdminPlayerWarps(var1);
         } else {
            this.openMine(var1);
         }
      } else {
         var1.sendMessage(this.color("&c你不能删除该地点。"));
      }
   }

   private void openRating(Player var1, String var2) {
      DogWarpMenu.PlayerWarp var3 = this.playerWarps.get(var2);
      if (var3 != null && !var3.owner.equals(var1.getUniqueId()) && var1.hasPermission("dogwarpmenu.rate")) {
         if (this.isBedrock(var1)) {
            ArrayList<Runnable> var4 = new ArrayList();
            Builder var5 = SimpleForm.builder().title("§e评分 · " + var3.name).content("§7请选择1至5星，可随时修改自己的评分。");

            for (int var6 = 1; var6 <= 5; var6++) {
               int var7 = var6;
               var5.button("§e" + "★".repeat(var6) + "§8" + "☆".repeat(5 - var6), Type.PATH, "textures/items/nether_star");
               var4.add(() -> this.rate(var1, var3.id, var7));
            }

            var5.button("§7返回", Type.PATH, "textures/blocks/barrier");
            var4.add(() -> this.openPlayerDetail(var1, var3.id));
            this.handle(var5, var4);
            this.send(var1, var5.build());
         } else {
            DogWarpMenu.RatingHolder var8 = new DogWarpMenu.RatingHolder(var3.id);
            Inventory var9 = this.createInventory(var8, "&e&l评分：" + var3.name);

            for (int var10 = 1; var10 <= 5; var10++) {
               int var11 = 19 + var10;
               var8.ratings.put(var11, var10);
               var9.setItem(
                  var11, this.item(Material.NETHER_STAR, "&e" + "★".repeat(var10) + "&8" + "☆".repeat(5 - var10), List.of("&7点击提交 " + var10 + " 星评分"))
               );
            }

            var9.setItem(49, this.item(Material.BARRIER, "&7返回地点详情", List.of()));
            var1.openInventory(var9);
         }
      }
   }

   private void rate(Player var1, String var2, int var3) {
      DogWarpMenu.PlayerWarp var4 = this.playerWarps.get(var2);
      if (var4 != null && !var4.owner.equals(var1.getUniqueId()) && var1.hasPermission("dogwarpmenu.rate")) {
         var4.ratings.put(var1.getUniqueId().toString(), Math.max(1, Math.min(5, var3)));
         this.savePlayerWarps();
         var1.sendMessage(this.color("&a已为 &f" + var4.name + " &a提交 &e" + var3 + " 星&a评分。"));
         this.openPlayerDetail(var1, var4.id);
      } else {
         var1.sendMessage(this.color("&c无法评分该地点。"));
      }
   }

   private void teleportOfficial(Player var1, String var2) {
      if (!this.essentials.getWarps().isWarp(var2)) {
         var1.sendMessage(this.color("&c该官方传送点已被删除。"));
      } else {
         var1.performCommand("warp " + var2);
      }
   }

   private void teleportPlayerWarp(Player var1, String var2) {
      DogWarpMenu.PlayerWarp var3 = this.playerWarps.get(var2);
      if (var3 == null) {
         var1.sendMessage(this.color("&c该玩家传送点已被删除。"));
      } else {
         Location var4 = var3.location();
         if (var4 == null || var4.getWorld() == null) {
            var1.sendMessage(this.color("&c该传送点所在世界暂未加载，已阻止传送；传送点仍保留。"));
         } else if (!this.isSafe(var4)) {
            this.removeUnsafeWarp(var1, var2, var4);
         } else {
            int var5 = Math.max(0, this.getConfig().getInt("teleport.delay-seconds", 3));
            Location var6 = var1.getLocation().clone();
            if (var5 > 0) {
               var1.sendMessage(this.color("&e" + var5 + "秒后传送到 &f" + var3.name + "&e，请勿移动。"));
            }

            Bukkit.getScheduler().runTaskLater(this, () -> {
               if (var1.isOnline()) {
                  if (var5 <= 0 || var1.getWorld().equals(var6.getWorld()) && !(var1.getLocation().distanceSquared(var6) > 0.25)) {
                     DogWarpMenu.PlayerWarp var6x = this.playerWarps.get(var2);
                     if (var6x == null || !var4.equals(var6x.location())) {
                        var1.sendMessage(this.color("&e该传送点在等待期间已更新或删除，请重新打开菜单。"));
                     } else if (!this.isSafe(var4)) {
                        this.removeUnsafeWarp(var1, var2, var4);
                     } else {
                        WarpWorldGuard.teleport(var1, var4).thenAccept(var3xx -> this.sync(() -> {
                           if (var3xx) {
                              DogWarpMenu.PlayerWarp var4xx = this.playerWarps.get(var2);
                              if (var4xx != null) {
                                 var4xx.visits++;
                                 this.savePlayerWarps();
                              }
                           } else {
                              var1.sendMessage(this.color("&c传送失败，请稍后再试。"));
                           }
                        }));
                     }
                  } else {
                     var1.sendMessage(this.color("&c你移动了，传送已取消。"));
                  }
               }
            }, var5 * 20L);
         }
      }
   }

   private void removeUnsafeWarp(Player var1, String var2, Location var3) {
      DogWarpMenu.PlayerWarp var4 = this.playerWarps.get(var2);
      if (var4 == null || !var3.equals(var4.location())) {
         var1.sendMessage(this.color("&e传送点已更新，请重试。"));
      } else if (!this.playerWarpPersistenceHealthy) {
         var1.sendMessage(this.color("&c该传送点落脚位置不安全；数据文件读取异常，暂不自动删除，请联系管理员。"));
      } else {
         this.playerWarps.remove(var2);
         this.savePlayerWarps();
         this.getLogger()
            .warning(
               "公共传送点落脚位置不安全，已自动移除：id="
                  + var2
                  + " name="
                  + var4.name
                  + " owner="
                  + var4.owner
                  + " world="
                  + var4.world
                  + " xyz="
                  + var4.x
                  + ","
                  + var4.y
                  + ","
                  + var4.z
            );
         var1.sendMessage(this.color("&c该传送点落脚位置不安全，已自动从公共列表移除；未传送。"));
         Player var5 = Bukkit.getPlayer(var4.owner);
         if (var5 != null && var5.isOnline() && !var5.equals(var1)) {
            var5.sendMessage(this.color("&e你的公共传送点 &f" + var4.name + " &e因落脚位置不安全已自动移除。"));
         }
      }
   }

   private void openAdmin(Player var1) {
      if (var1.hasPermission("dogwarpmenu.admin")) {
         if (this.isBedrock(var1)) {
            this.openAdminBedrock(var1);
         } else {
            this.openAdminJava(var1);
         }
      }
   }

   private void openAdminJava(Player var1) {
      DogWarpMenu.AdminHolder var2 = new DogWarpMenu.AdminHolder();
      Inventory var3 = this.createInventory(var2, "&c&l公共传送点管理");
      var3.setItem(20, this.item(Material.LIME_DYE, "&a新增/覆盖官方点", List.of("&7以当前位置创建 Essentials 官方点")));
      var3.setItem(22, this.item(Material.COMPASS, "&e更新官方点位置", List.of("&7选择官方点并更新为当前位置")));
      var3.setItem(24, this.item(Material.LAVA_BUCKET, "&c删除官方点", List.of("&7选择并永久删除官方点")));
      var3.setItem(31, this.item(Material.PLAYER_HEAD, "&b管理玩家公共点", List.of("&7处理任意玩家发布的地点")));
      var3.setItem(49, this.item(Material.BARRIER, "&7返回公共列表", List.of()));
      var1.openInventory(var3);
   }

   private void openAdminBedrock(Player var1) {
      ArrayList<Runnable> var2 = new ArrayList();
      Builder var3 = SimpleForm.builder()
         .title("§c§l公共传送点管理")
         .content("§7官方点使用 EssentialsX；玩家点由本插件保存。所有删除操作都有二次确认。")
         .button("§a新增/覆盖官方点", Type.PATH, "textures/items/ender_pearl")
         .button("§e更新官方点位置", Type.PATH, "textures/items/compass_item")
         .button("§c删除官方点", Type.PATH, "textures/items/redstone_dust")
         .button("§b管理玩家公共点", Type.PATH, "textures/items/book_normal")
         .button("§7返回公共列表", Type.PATH, "textures/blocks/barrier");
      var2.add(() -> this.openOfficialNameBedrock(var1));
      var2.add(() -> this.openOfficialList(var1, DogWarpMenu.OfficialAction.UPDATE));
      var2.add(() -> this.openOfficialList(var1, DogWarpMenu.OfficialAction.DELETE));
      var2.add(() -> this.openAdminPlayerWarps(var1));
      var2.add(() -> this.openPublic(var1, 0));
      this.handle(var3, var2);
      this.send(var1, var3.build());
   }

   private void beginOfficialNameJava(Player var1) {
      var1.closeInventory();
      this.startInput(var1, new DogWarpMenu.PendingInput(DogWarpMenu.InputType.OFFICIAL_NAME, null, null));
      var1.sendMessage(this.color("&c[官方传送点] &f请在聊天输入名称；若同名点已存在，将要求二次确认覆盖。"));
   }

   private void openOfficialNameBedrock(Player var1) {
      CustomForm var2 = CustomForm.builder().title("§a新增/覆盖官方点").input("官方点名称", "1-16字，只能使用中英文、数字、_或-", "").validResultHandler(var2x -> this.sync(() -> {
         String var3 = this.cleanName(var2x.asInput(0));
         if (var3 == null) {
            var1.sendMessage(this.color("&c名称无效。"));
         } else if (this.essentials.getWarps().isWarp(var3)) {
            this.confirm(var1, DogWarpMenu.ConfirmAction.OFFICIAL_OVERWRITE, var3);
         } else {
            this.saveOfficialWarp(var1, var3);
         }
      })).build();
      this.send(var1, var2);
   }

   private void openOfficialList(Player var1, DogWarpMenu.OfficialAction var2) {
      List var3 = this.officialWarpNames();
      if (this.isBedrock(var1)) {
         ArrayList<Runnable> var4 = new ArrayList();
         Builder var5 = SimpleForm.builder()
            .title(var2 == DogWarpMenu.OfficialAction.UPDATE ? "§e更新官方点" : "§c删除官方点")
            .content(var3.isEmpty() ? "§7目前没有官方点。" : "§7选择一个官方传送点。");

         for (String var7 : (java.lang.Iterable<String>) var3) {
            var5.button("§f" + this.officialDisplay(var7), Type.PATH, "textures/items/ender_pearl");
            var4.add(
               () -> this.confirm(
                  var1, var2 == DogWarpMenu.OfficialAction.UPDATE ? DogWarpMenu.ConfirmAction.OFFICIAL_UPDATE : DogWarpMenu.ConfirmAction.OFFICIAL_DELETE, var7
               )
            );
         }

         var5.button("§7返回", Type.PATH, "textures/blocks/barrier");
         var4.add(() -> this.openAdmin(var1));
         this.handle(var5, var4);
         this.send(var1, var5.build());
      } else {
         DogWarpMenu.OfficialListHolder var8 = new DogWarpMenu.OfficialListHolder(var2);
         Inventory var9 = this.createInventory(var8, var2 == DogWarpMenu.OfficialAction.UPDATE ? "&e&l更新官方点" : "&c&l删除官方点");

         for (int var10 = 0; var10 < var3.size() && var10 < CONTENT_SLOTS.length; var10++) {
            String var11 = (String)var3.get(var10);
            var8.warps.put(CONTENT_SLOTS[var10], var11);
            var9.setItem(
               CONTENT_SLOTS[var10],
               this.item(
                  var2 == DogWarpMenu.OfficialAction.UPDATE ? Material.COMPASS : Material.LAVA_BUCKET,
                  (var2 == DogWarpMenu.OfficialAction.UPDATE ? "&e" : "&c") + this.officialDisplay(var11),
                  this.locationDescription(this.officialLocation(var11))
               )
            );
         }

         var9.setItem(49, this.item(Material.BARRIER, "&7返回管理页", List.of()));
         var1.openInventory(var9);
      }
   }

   private void saveOfficialWarp(Player var1, String var2) {
      try {
         this.essentials.getWarps().setWarp(this.essentials.getUser(var1), var2, var1.getLocation());
         var1.sendMessage(this.color("&a官方传送点 &f" + var2 + " &a已保存为当前位置。"));
      } catch (Exception var4) {
         var1.sendMessage(this.color("&c保存官方传送点失败：" + var4.getMessage()));
      }

      this.openAdmin(var1);
   }

   private void deleteOfficialWarp(Player var1, String var2) {
      try {
         this.essentials.getWarps().removeWarp(var2);
         var1.sendMessage(this.color("&a已删除官方传送点：&f" + var2));
      } catch (Exception var4) {
         var1.sendMessage(this.color("&c删除官方传送点失败：" + var4.getMessage()));
      }

      this.openAdmin(var1);
   }

   private void openAdminPlayerWarps(Player var1) {
      this.openAdminPlayerWarps(var1, 0);
   }

   private void openAdminPlayerWarps(Player var1, int var2) {
      var var3 = new ArrayList<>(this.playerWarps.values());
      var3.sort(Comparator.comparing(var0 -> var0.ownerName.toLowerCase(Locale.ROOT)));
      if (this.isBedrock(var1)) {
         byte var4 = 20;
         int var5 = this.pages(var3.size(), var4);
         int var6 = this.clampPage(var2, var5);
         int var7 = var6 * var4;
         int var8 = Math.min(var7 + var4, var3.size());
         ArrayList<Runnable> var9 = new ArrayList();
         Builder var10 = SimpleForm.builder().title("§b管理玩家公共点").content("§7共 " + var3.size() + " 个玩家地点。第 " + (var6 + 1) + "/" + var5 + " 页。");

         for (int var11 = var7; var11 < var8; var11++) {
            DogWarpMenu.PlayerWarp var12 = (DogWarpMenu.PlayerWarp)var3.get(var11);
            var10.button("§f" + var12.name + "\n§7" + var12.ownerName + " · " + this.ratingText(var12), Type.PATH, "textures/items/ender_pearl");
            var9.add(() -> this.openAdminPlayerDetail(var1, var12.id));
         }

         if (var6 > 0) {
            var10.button("§e上一页", Type.PATH, "textures/items/arrow");
            var9.add(() -> this.openAdminPlayerWarps(var1, var6 - 1));
         }

         if (var6 + 1 < var5) {
            var10.button("§e下一页", Type.PATH, "textures/items/arrow");
            var9.add(() -> this.openAdminPlayerWarps(var1, var6 + 1));
         }

         var10.button("§7返回", Type.PATH, "textures/blocks/barrier");
         var9.add(() -> this.openAdmin(var1));
         this.handle(var10, var9);
         this.send(var1, var10.build());
      } else {
         int var13 = this.pages(var3.size(), CONTENT_SLOTS.length);
         int var14 = this.clampPage(var2, var13);
         int var15 = var14 * CONTENT_SLOTS.length;
         DogWarpMenu.AdminPlayerListHolder var16 = new DogWarpMenu.AdminPlayerListHolder(var14, var13);
         Inventory var17 = this.createInventory(var16, "&b&l管理玩家公共点 &8(" + (var14 + 1) + "/" + var13 + ")");

         for (int var18 = 0; var18 < CONTENT_SLOTS.length && var15 + var18 < var3.size(); var18++) {
            DogWarpMenu.PlayerWarp var19 = (DogWarpMenu.PlayerWarp)var3.get(var15 + var18);
            var16.warps.put(CONTENT_SLOTS[var18], var19.id);
            var17.setItem(CONTENT_SLOTS[var18], this.publicItem(DogWarpMenu.WarpEntry.player(var19.id)));
         }

         var17.setItem(45, var14 > 0 ? this.item(Material.ARROW, "&e上一页", List.of()) : this.filler());
         var17.setItem(49, this.item(Material.BARRIER, "&7返回管理页", List.of()));
         var17.setItem(53, var14 + 1 < var13 ? this.item(Material.ARROW, "&e下一页", List.of()) : this.filler());
         var1.openInventory(var17);
      }
   }

   private void openAdminPlayerDetail(Player var1, String var2) {
      DogWarpMenu.PlayerWarp var3 = this.playerWarps.get(var2);
      if (var3 == null) {
         this.openAdminPlayerWarps(var1);
      } else {
         if (this.isBedrock(var1)) {
            ArrayList<Runnable> var4 = new ArrayList();
            Builder var5 = SimpleForm.builder()
               .title("§c管理 · " + var3.name)
               .content("§f发布者：§b" + var3.ownerName + "\n§f介绍：§7" + this.emptyAs(var3.description, "暂无介绍") + "\n§f位置：§7" + this.locationLine(var3.location()))
               .button("§a前往查看", Type.PATH, "textures/items/ender_pearl")
               .button("§e更新为管理员当前位置", Type.PATH, "textures/items/compass_item")
               .button("§c强制删除", Type.PATH, "textures/items/redstone_dust")
               .button("§7返回", Type.PATH, "textures/blocks/barrier");
            var4.add(() -> this.teleportPlayerWarp(var1, var3.id));
            var4.add(() -> this.confirm(var1, DogWarpMenu.ConfirmAction.ADMIN_PLAYER_UPDATE, var3.id));
            var4.add(() -> this.confirm(var1, DogWarpMenu.ConfirmAction.ADMIN_PLAYER_DELETE, var3.id));
            var4.add(() -> this.openAdminPlayerWarps(var1));
            this.handle(var5, var4);
            this.send(var1, var5.build());
         } else {
            DogWarpMenu.AdminPlayerDetailHolder var6 = new DogWarpMenu.AdminPlayerDetailHolder(var3.id);
            Inventory var7 = this.createInventory(var6, "&c&l管理：" + var3.name);
            var7.setItem(11, this.item(Material.ENDER_PEARL, "&a前往查看", List.of()));
            var7.setItem(13, this.item(Material.COMPASS, "&e更新为当前位置", List.of("&7需要二次确认")));
            var7.setItem(15, this.item(Material.LAVA_BUCKET, "&c强制删除", List.of("&7需要二次确认")));
            var7.setItem(49, this.item(Material.BARRIER, "&7返回玩家点列表", List.of()));
            var1.openInventory(var7);
         }
      }
   }

   private void confirm(Player var1, DogWarpMenu.ConfirmAction var2, String var3) {
      boolean var4 = var2 == DogWarpMenu.ConfirmAction.OFFICIAL_OVERWRITE
         || var2 == DogWarpMenu.ConfirmAction.OFFICIAL_UPDATE
         || var2 == DogWarpMenu.ConfirmAction.OFFICIAL_DELETE;
      String var5 = var4 ? this.officialDisplay(var3) : (this.playerWarps.containsKey(var3) ? this.playerWarps.get(var3).name : "已删除地点");
      if (this.isBedrock(var1)) {
         SimpleForm var6 = SimpleForm.builder()
            .title("§c§l二次确认")
            .content("§7确定要执行此操作吗？\n§f目标：§e" + var5)
            .button("§c确认执行", Type.PATH, "textures/items/emerald")
            .button("§a取消", Type.PATH, "textures/blocks/barrier")
            .validResultHandler(var4x -> this.sync(() -> {
               if (var4x.clickedButtonId() == 0) {
                  this.executeConfirm(var1, var2, var3);
               } else {
                  this.cancelConfirm(var1, var2, var3);
               }
            }))
            .build();
         this.send(var1, var6);
      } else {
         DogWarpMenu.ConfirmHolder var8 = new DogWarpMenu.ConfirmHolder(var2, var3);
         Inventory var7 = this.createInventory(var8, "&c&l确认操作：" + var5);
         var7.setItem(20, this.item(Material.LIME_WOOL, "&a确认执行", List.of("&7目标：&f" + var5)));
         var7.setItem(24, this.item(Material.RED_WOOL, "&c取消", List.of()));
         var1.openInventory(var7);
      }
   }

   private void executeConfirm(Player var1, DogWarpMenu.ConfirmAction var2, String var3) {
      switch (var2) {
         case OWN_UPDATE:
            this.updatePlayerWarpLocation(var1, var3, false);
            break;
         case OWN_DELETE:
            this.deletePlayerWarp(var1, var3, false);
            break;
         case ADMIN_PLAYER_UPDATE:
            this.updatePlayerWarpLocation(var1, var3, true);
            break;
         case ADMIN_PLAYER_DELETE:
            this.deletePlayerWarp(var1, var3, true);
            break;
         case OFFICIAL_OVERWRITE:
         case OFFICIAL_UPDATE:
            this.saveOfficialWarp(var1, var3);
            break;
         case OFFICIAL_DELETE:
            this.deleteOfficialWarp(var1, var3);
      }
   }

   private void cancelConfirm(Player var1, DogWarpMenu.ConfirmAction var2, String var3) {
      switch (var2) {
         case OWN_UPDATE:
         case OWN_DELETE:
            this.openOwnManage(var1, var3);
            break;
         case ADMIN_PLAYER_UPDATE:
         case ADMIN_PLAYER_DELETE:
            this.openAdminPlayerDetail(var1, var3);
            break;
         default:
            this.openAdmin(var1);
      }
   }

   @EventHandler
   public void onInventoryClick(InventoryClickEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof DogWarpMenu.MenuHolder var3) {
         var1.setCancelled(true);
         if (var1.getWhoClicked() instanceof Player var5) {
            int var6 = var1.getRawSlot();
            if (var6 >= 0 && var6 < var1.getView().getTopInventory().getSize()) {
               if (var3 instanceof DogWarpMenu.CategoriesHolder) {
                  DogWarpMenu.WarpCategory var7 = switch (var6) {
                     case 19 -> DogWarpMenu.WarpCategory.HOME;
                     default -> null;
                     case 21 -> DogWarpMenu.WarpCategory.SURVIVAL;
                     case 23 -> DogWarpMenu.WarpCategory.NETHER;
                     case 25 -> DogWarpMenu.WarpCategory.END;
                  };
                  if (var7 != null) {
                     this.openPublicList(var5, var7, "", 0);
                  } else if (var6 == 40) {
                     this.beginSearchJava(var5, null);
                  } else if (var6 == 46) {
                     this.openMine(var5);
                  } else if (var6 == 47 && var5.hasPermission("dogwarpmenu.admin")) {
                     this.openAdmin(var5);
                  } else if (var6 == 49) {
                     var5.closeInventory();
                     this.runBack(var5);
                  }
               } else if (var3 instanceof DogWarpMenu.PublicHolder var8) {
                  if (var6 == 45 && var8.page > 0) {
                     this.openPublicList(var5, var8.category, var8.query, var8.page - 1);
                  } else if (var6 == 46) {
                     this.openMine(var5);
                  } else if (var6 == 47 && var5.hasPermission("dogwarpmenu.admin")) {
                     this.openAdmin(var5);
                  } else if (var6 == 48) {
                     this.beginSearchJava(var5, var8.category);
                  } else if (var6 == 49) {
                     this.openPublic(var5, 0);
                  } else if (var6 == 53 && var8.page + 1 < var8.pageCount) {
                     this.openPublicList(var5, var8.category, var8.query, var8.page + 1);
                  } else if (var8.entries.containsKey(var6)) {
                     this.selectEntry(var5, var8.entries.get(var6));
                  }
               } else if (var3 instanceof DogWarpMenu.MineHolder var9) {
                  if (var6 == 48) {
                     this.beginCreateJava(var5);
                  } else if (var6 == 49) {
                     this.openPublic(var5, 0);
                  } else if (var9.warps.containsKey(var6)) {
                     this.openOwnManage(var5, var9.warps.get(var6));
                  }
               } else if (var3 instanceof DogWarpMenu.DetailHolder var10) {
                  if (var6 == 11) {
                     this.teleportPlayerWarp(var5, var10.warpId);
                  } else if (var6 == 15) {
                     this.openRating(var5, var10.warpId);
                  } else if (var6 == 16) {
                     this.openOwnManage(var5, var10.warpId);
                  } else if (var6 == 17 && var5.hasPermission("dogwarpmenu.admin")) {
                     this.confirm(var5, DogWarpMenu.ConfirmAction.ADMIN_PLAYER_DELETE, var10.warpId);
                  } else if (var6 == 49) {
                     this.returnToBrowse(var5);
                  }
               } else if (var3 instanceof DogWarpMenu.OwnManageHolder var11) {
                  if (var6 == 10) {
                     this.teleportPlayerWarp(var5, var11.warpId);
                  } else if (var6 == 12) {
                     this.confirm(var5, DogWarpMenu.ConfirmAction.OWN_UPDATE, var11.warpId);
                  } else if (var6 == 14) {
                     this.beginEditDescriptionJava(var5, var11.warpId);
                  } else if (var6 == 16) {
                     this.confirm(var5, DogWarpMenu.ConfirmAction.OWN_DELETE, var11.warpId);
                  } else if (var6 == 49) {
                     this.openMine(var5);
                  }
               } else if (var3 instanceof DogWarpMenu.RatingHolder var12) {
                  if (var6 == 49) {
                     this.openPlayerDetail(var5, var12.warpId);
                  } else if (var12.ratings.containsKey(var6)) {
                     this.rate(var5, var12.warpId, var12.ratings.get(var6));
                  }
               } else if (var3 instanceof DogWarpMenu.AdminHolder) {
                  if (var6 == 20) {
                     this.beginOfficialNameJava(var5);
                  } else if (var6 == 22) {
                     this.openOfficialList(var5, DogWarpMenu.OfficialAction.UPDATE);
                  } else if (var6 == 24) {
                     this.openOfficialList(var5, DogWarpMenu.OfficialAction.DELETE);
                  } else if (var6 == 31) {
                     this.openAdminPlayerWarps(var5);
                  } else if (var6 == 49) {
                     this.openPublic(var5, 0);
                  }
               } else if (var3 instanceof DogWarpMenu.OfficialListHolder var13) {
                  if (var6 == 49) {
                     this.openAdmin(var5);
                  } else if (var13.warps.containsKey(var6)) {
                     this.confirm(
                        var5,
                        var13.action == DogWarpMenu.OfficialAction.UPDATE
                           ? DogWarpMenu.ConfirmAction.OFFICIAL_UPDATE
                           : DogWarpMenu.ConfirmAction.OFFICIAL_DELETE,
                        var13.warps.get(var6)
                     );
                  }
               } else if (var3 instanceof DogWarpMenu.AdminPlayerListHolder var14) {
                  if (var6 == 45 && var14.page > 0) {
                     this.openAdminPlayerWarps(var5, var14.page - 1);
                  } else if (var6 == 49) {
                     this.openAdmin(var5);
                  } else if (var6 == 53 && var14.page + 1 < var14.pageCount) {
                     this.openAdminPlayerWarps(var5, var14.page + 1);
                  } else if (var14.warps.containsKey(var6)) {
                     this.openAdminPlayerDetail(var5, var14.warps.get(var6));
                  }
               } else if (var3 instanceof DogWarpMenu.AdminPlayerDetailHolder var15) {
                  if (var6 == 11) {
                     this.teleportPlayerWarp(var5, var15.warpId);
                  } else if (var6 == 13) {
                     this.confirm(var5, DogWarpMenu.ConfirmAction.ADMIN_PLAYER_UPDATE, var15.warpId);
                  } else if (var6 == 15) {
                     this.confirm(var5, DogWarpMenu.ConfirmAction.ADMIN_PLAYER_DELETE, var15.warpId);
                  } else if (var6 == 49) {
                     this.openAdminPlayerWarps(var5);
                  }
               } else if (var3 instanceof DogWarpMenu.ConfirmHolder var16) {
                  if (var6 == 20) {
                     this.executeConfirm(var5, var16.action, var16.key);
                  } else if (var6 == 24) {
                     this.cancelConfirm(var5, var16.action, var16.key);
                  }
               }
            }
         }
      }
   }

   private void beginEditDescriptionJava(Player var1, String var2) {
      var1.closeInventory();
      this.startInput(var1, new DogWarpMenu.PendingInput(DogWarpMenu.InputType.EDIT_DESCRIPTION, var2, null));
      var1.sendMessage(this.color("&b[公共传送点] &f请在聊天输入新的地点介绍（最多60字，输入“无”可清空）。"));
   }

   @EventHandler
   public void onInventoryDrag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof DogWarpMenu.MenuHolder) {
         var1.setCancelled(true);
      }
   }

   private boolean validateCreationLocation(Player var1, Location var2) {
      List var3 = this.getConfig().getStringList("creation.allowed-worlds");
      if (var3.isEmpty() || var2.getWorld() == null || !var3.contains(var2.getWorld().getName())) {
         var1.sendMessage(this.color("&c当前世界不允许创建公共传送点。"));
         return false;
      }

      if (!this.isSafe(var2)) {
         var1.sendMessage(this.color("&c当前位置不是安全落脚点：脚下需有安全方块，脚部和头部不能被阻挡。"));
         return false;
      }

      try {
         ClaimedResidence var4;
         if (Bukkit.getPluginManager().isPluginEnabled("Residence")
            && (var4 = Residence.getInstance().getResidenceManager().getByLoc(var2)) != null
            && !var4.isOwner(var1)
            && !var4.isTrusted(var1)
            && !var1.hasPermission("dogwarpmenu.admin")) {
            var1.sendMessage(this.color("&c不能在不属于你、也未信任你的领地里创建公共传送点。"));
            return false;
         }
      } catch (Throwable var5) {
         this.getLogger().warning("检查 Residence 领地归属失败：" + var5.getMessage());
      }

      return true;
   }

   private boolean isSafe(Location var1) {
      if (var1 != null && var1.getWorld() != null) {
         Block var2 = var1.getBlock();
         Block var3 = var2.getRelative(0, 1, 0);
         Block var4 = var2.getRelative(0, -1, 0);
         Material var5 = var4.getType();
         if (var2.getType().isSolid() || var3.getType().isSolid() || !var5.isSolid()) {
            return WarpWorldGuard.checked(false, var1);
         } else {
            return !this.dangerousSpace(var2.getType()) && !this.dangerousSpace(var3.getType())
               ? WarpWorldGuard.checked(
                  var5 != Material.MAGMA_BLOCK
                     && var5 != Material.CACTUS
                     && var5 != Material.CAMPFIRE
                     && var5 != Material.SOUL_CAMPFIRE
                     && var5 != Material.POINTED_DRIPSTONE,
                  var1
               )
               : WarpWorldGuard.checked(false, var1);
         }
      } else {
         return WarpWorldGuard.checked(false, var1);
      }
   }

   private boolean dangerousSpace(Material var1) {
      return var1 == Material.LAVA
         || var1 == Material.WATER
         || var1 == Material.FIRE
         || var1 == Material.SOUL_FIRE
         || var1 == Material.POWDER_SNOW
         || var1 == Material.COBWEB
         || var1 == Material.SWEET_BERRY_BUSH
         || var1 == Material.WITHER_ROSE
         || var1 == Material.POINTED_DRIPSTONE;
   }

   private int playerLimit(Player var1) {
      return Math.max(1, this.getConfig().getInt("limits.player-max", 3));
   }

   private String cleanName(String var1) {
      if (var1 == null) {
         return null;
      }

      String var2 = var1.trim();
      return var2.matches("[\\p{L}\\p{N}_-]{1,16}") ? var2 : null;
   }

   private String cleanDescription(String var1) {
      if (var1 == null) {
         return "";
      }

      String var2 = var1.replace('§', ' ').replace('\n', ' ').replace('\r', ' ').trim();
      return var2.length() > 60 ? var2.substring(0, 60) : var2;
   }

   private void loadPlayerWarps() {
      YamlConfiguration var1 = new YamlConfiguration();
      this.playerWarpPersistenceHealthy = true;
      if (this.playerWarpFile.isFile()) {
         try {
            var1.load(this.playerWarpFile);
         } catch (IOException | InvalidConfigurationException var9) {
            Exception var2 = var9;
            File var3 = new File(this.playerWarpFile.getParentFile(), this.playerWarpFile.getName() + ".bak");

            try {
               var1 = new YamlConfiguration();
               var1.load(var3);
               this.getLogger().severe("玩家公共传送点主文件损坏，已从 .bak 安全副本恢复；请检查磁盘。原因：" + var2.getMessage());
            } catch (IOException | InvalidConfigurationException var8) {
               this.playerWarpPersistenceHealthy = false;
               this.getLogger().severe("玩家公共传送点文件及安全副本均无法读取。为防止覆盖原数据，本次运行禁止写入：" + var9.getMessage());
               return;
            }
         }
      }

      LinkedHashMap var10 = new LinkedHashMap();
      ConfigurationSection var11 = var1.getConfigurationSection("warps");
      if (var11 == null) {
         this.playerWarps.clear();
         this.playerWarpData = var1;
      } else {
         for (String var5 : var11.getKeys(false)) {
            try {
               DogWarpMenu.PlayerWarp var6 = DogWarpMenu.PlayerWarp.load(var5, var11.getConfigurationSection(var5));
               if (var6 != null) {
                  var10.put(var5, var6);
               }
            } catch (Exception var7) {
               this.getLogger().warning("跳过损坏的玩家公共点 " + var5 + "：" + var7.getMessage());
            }
         }

         this.playerWarps.clear();
         this.playerWarps.putAll(var10);
         this.playerWarpData = var1;
      }
   }

   private void savePlayerWarps() {
      if (this.playerWarpPersistenceHealthy && this.playerWarpData != null && this.playerWarpFile != null) {
         this.preparePlayerWarpData();
         this.saveYamlAsync(this.playerWarpData, this.playerWarpFile, "player-warps");
      }
   }

   private void preparePlayerWarpData() {
      if (this.playerWarpPersistenceHealthy && this.playerWarpData != null && this.playerWarpFile != null) {
         this.playerWarpData.set("warps", null);

         for (DogWarpMenu.PlayerWarp var2 : this.playerWarps.values()) {
            var2.save(this.playerWarpData, "warps." + var2.id);
         }
      }
   }

   private Inventory createInventory(DogWarpMenu.MenuHolder var1, String var2) {
      Inventory var3;
      var1.inventory = var3 = Bukkit.createInventory(var1, 54, this.color(var2));
      ItemStack var4 = this.filler();

      for (int var5 = 0; var5 < var3.getSize(); var5++) {
         var3.setItem(var5, var4);
      }

      return var3;
   }

   private ItemStack filler() {
      return this.item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, " ", List.of());
   }

   private ItemStack item(Material var1, String var2, List<String> var3) {
      ItemStack var4 = new ItemStack(var1);
      ItemMeta var5 = var4.getItemMeta();
      if (var5 != null) {
         var5.setDisplayName(this.color(var2));
         ArrayList var6 = new ArrayList();

         for (String var8 : var3) {
            var6.add(this.color(var8));
         }

         var5.setLore(var6);
         var5.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
         var4.setItemMeta(var5);
      }

      return var4;
   }

   private void addLocationLore(List<String> var1, Location var2) {
      if (var2 != null && var2.getWorld() != null) {
         var1.add("&7世界：&f" + this.worldName(var2.getWorld().getName()));
         var1.add("&7坐标：&f" + var2.getBlockX() + ", " + var2.getBlockY() + ", " + var2.getBlockZ());
      }
   }

   private List<String> locationDescription(Location var1) {
      return List.of("&7" + this.locationLine(var1));
   }

   private String locationLine(Location var1) {
      return var1 != null && var1.getWorld() != null
         ? this.worldName(var1.getWorld().getName()) + " · " + var1.getBlockX() + ", " + var1.getBlockY() + ", " + var1.getBlockZ()
         : "世界未加载";
   }

   private Location officialLocation(String var1) {
      try {
         return this.essentials.getWarps().getWarp(var1);
      } catch (Exception var3) {
         return null;
      }
   }

   private String officialDisplay(String var1) {
      return this.getConfig().getString("official-settings." + var1.toLowerCase(Locale.ROOT).replace('.', '_') + ".display-name", var1.replace('_', ' '));
   }

   private String worldName(String var1) {
      return this.getConfig().getString("world-names." + var1, var1);
   }

   private String ratingText(DogWarpMenu.PlayerWarp var1) {
      return var1.ratings.isEmpty() ? "暂无评分" : String.format(Locale.ROOT, "%.1f★", var1.averageRating());
   }

   private String emptyAs(String var1, String var2) {
      return var1 != null && !var1.isBlank() ? var1 : var2;
   }

   private int pages(int var1, int var2) {
      return Math.max(1, (var1 + var2 - 1) / var2);
   }

   private int clampPage(int var1, int var2) {
      return Math.max(0, Math.min(var1, var2 - 1));
   }

   private String color(String var1) {
      return ChatColor.translateAlternateColorCodes('&', var1 == null ? "" : var1);
   }

   private boolean isBedrock(Player var1) {
      try {
         return FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (Throwable var3) {
         return false;
      }
   }

   private void sync(Runnable var1) {
      Bukkit.getScheduler().runTask(this, var1);
   }

   private void send(Player var1, Form var2) {
      FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var2);
   }

   private void handle(Builder var1, List<Runnable> var2) {
      var1.validResultHandler(var2x -> this.sync(() -> {
         int var2xx = var2x.clickedButtonId();
         if (var2xx >= 0 && var2xx < var2.size()) {
            ((Runnable)var2.get(var2xx)).run();
         }
      }));
   }

   private void runBack(Player var1) {
      String var2 = this.getConfig().getString("menu.back-command", "dgeysermenu open main");
      if (var2 != null && !var2.isBlank()) {
         var1.performCommand(var2.startsWith("/") ? var2.substring(1) : var2);
      }
   }

   private static final class AdminHolder extends DogWarpMenu.MenuHolder {
   }

   private static final class AdminPlayerDetailHolder extends DogWarpMenu.MenuHolder {
      private final String warpId;

      private AdminPlayerDetailHolder(String var1) {
         this.warpId = var1;
      }
   }

   private static final class AdminPlayerListHolder extends DogWarpMenu.MenuHolder {
      private final int page;
      private final int pageCount;
      private final Map<Integer, String> warps = new HashMap<>();

      private AdminPlayerListHolder(int var1, int var2) {
         this.page = var1;
         this.pageCount = var2;
      }
   }

   private static final class BrowseState {
      private final DogWarpMenu.WarpCategory category;
      private final String query;
      private final int page;

      private BrowseState(DogWarpMenu.WarpCategory var1, String var2, int var3) {
         this.category = var1;
         this.query = var2;
         this.page = var3;
      }
   }

   private static final class CategoriesHolder extends DogWarpMenu.MenuHolder {
   }

   private enum ConfirmAction {
      OWN_UPDATE,
      OWN_DELETE,
      ADMIN_PLAYER_UPDATE,
      ADMIN_PLAYER_DELETE,
      OFFICIAL_OVERWRITE,
      OFFICIAL_UPDATE,
      OFFICIAL_DELETE;
   }

   private static final class ConfirmHolder extends DogWarpMenu.MenuHolder {
      private final DogWarpMenu.ConfirmAction action;
      private final String key;

      private ConfirmHolder(DogWarpMenu.ConfirmAction var1, String var2) {
         this.action = var1;
         this.key = var2;
      }
   }

   private static final class DetailHolder extends DogWarpMenu.MenuHolder {
      private final String warpId;

      private DetailHolder(String var1) {
         this.warpId = var1;
      }
   }

   private enum InputType {
      PLAYER_NAME,
      PLAYER_DESCRIPTION,
      EDIT_DESCRIPTION,
      OFFICIAL_NAME,
      SEARCH;
   }

   private abstract static class MenuHolder implements InventoryHolder {
      private Inventory inventory;

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }

   private static final class MineHolder extends DogWarpMenu.MenuHolder {
      private final Map<Integer, String> warps = new HashMap<>();
   }

   private enum OfficialAction {
      UPDATE,
      DELETE;
   }

   private static final class OfficialListHolder extends DogWarpMenu.MenuHolder {
      private final DogWarpMenu.OfficialAction action;
      private final Map<Integer, String> warps = new HashMap<>();

      private OfficialListHolder(DogWarpMenu.OfficialAction var1) {
         this.action = var1;
      }
   }

   private static final class OwnManageHolder extends DogWarpMenu.MenuHolder {
      private final String warpId;

      private OwnManageHolder(String var1) {
         this.warpId = var1;
      }
   }

   private static final class PendingInput {
      private final DogWarpMenu.InputType type;
      private final String warpId;
      private final String value;

      private PendingInput(DogWarpMenu.InputType var1, String var2, String var3) {
         this.type = var1;
         this.warpId = var2;
         this.value = var3;
      }
   }

   private static final class PlayerWarp {
      private String id;
      private UUID owner;
      private String ownerName;
      private String name;
      private String description = "";
      private String world;
      private double x;
      private double y;
      private double z;
      private float yaw;
      private float pitch;
      private long createdAt;
      private int visits;
      private final Map<String, Integer> ratings = new HashMap<>();

      private void setLocation(Location var1) {
         this.world = var1.getWorld().getName();
         this.x = var1.getX();
         this.y = var1.getY();
         this.z = var1.getZ();
         this.yaw = var1.getYaw();
         this.pitch = var1.getPitch();
         WarpWorldGuard.captured(this, var1);
      }

      private Location location() {
         return WarpWorldGuard.location(this);
      }

      private double averageRating() {
         return this.ratings.values().stream().mapToInt(Integer::intValue).average().orElse(0.0);
      }

      private void save(YamlConfiguration var1, String var2) {
         var1.set(var2 + ".owner", this.owner.toString());
         var1.set(var2 + ".owner-name", this.ownerName);
         var1.set(var2 + ".name", this.name);
         var1.set(var2 + ".description", this.description);
         var1.set(var2 + ".location.world", this.world);
         var1.set(var2 + ".location.x", this.x);
         var1.set(var2 + ".location.y", this.y);
         var1.set(var2 + ".location.z", this.z);
         var1.set(var2 + ".location.yaw", this.yaw);
         var1.set(var2 + ".location.pitch", this.pitch);
         var1.set(var2 + ".created-at", this.createdAt);
         var1.set(var2 + ".visits", this.visits);
         var1.set(var2 + ".ratings", this.ratings);
         WarpWorldGuard.saved(this, var1, var2);
      }

      private static DogWarpMenu.PlayerWarp load(String var0, ConfigurationSection var1) {
         if (var1 == null) {
            return (DogWarpMenu.PlayerWarp)WarpWorldGuard.loaded(null, var1);
         }

         DogWarpMenu.PlayerWarp var2 = new DogWarpMenu.PlayerWarp();
         var2.id = var0;
         var2.owner = UUID.fromString(var1.getString("owner"));
         var2.ownerName = var1.getString("owner-name", "未知玩家");
         var2.name = var1.getString("name", "未命名地点");
         var2.description = var1.getString("description", "");
         var2.world = var1.getString("location.world", "");
         var2.x = var1.getDouble("location.x");
         var2.y = var1.getDouble("location.y");
         var2.z = var1.getDouble("location.z");
         var2.yaw = (float)var1.getDouble("location.yaw");
         var2.pitch = (float)var1.getDouble("location.pitch");
         var2.createdAt = var1.getLong("created-at");
         var2.visits = var1.getInt("visits");
         ConfigurationSection var3 = var1.getConfigurationSection("ratings");
         if (var3 != null) {
            for (String var5 : var3.getKeys(false)) {
               var2.ratings.put(var5, Math.max(1, Math.min(5, var3.getInt(var5))));
            }
         }

         return (DogWarpMenu.PlayerWarp)WarpWorldGuard.loaded(var2, var1);
      }
   }

   private static final class PublicHolder extends DogWarpMenu.MenuHolder {
      private final DogWarpMenu.WarpCategory category;
      private final String query;
      private final int page;
      private final int pageCount;
      private final Map<Integer, DogWarpMenu.WarpEntry> entries = new HashMap<>();

      private PublicHolder(DogWarpMenu.WarpCategory var1, String var2, int var3, int var4) {
         this.category = var1;
         this.query = var2;
         this.page = var3;
         this.pageCount = var4;
      }
   }

   private static final class RatingHolder extends DogWarpMenu.MenuHolder {
      private final String warpId;
      private final Map<Integer, Integer> ratings = new HashMap<>();

      private RatingHolder(String var1) {
         this.warpId = var1;
      }
   }

   private enum WarpCategory {
      HOME("home_world", "家园服"),
      SURVIVAL("survival_world", "世界服主世界"),
      NETHER("survival_world_nether", "世界服地狱"),
      END("survival_world_the_end", "世界服末地");

      private final String world;
      private final String label;

      WarpCategory(String nullxx, String nullxxx) {
         this.world = nullxx;
         this.label = nullxxx;
      }
   }

   private static final class WarpEntry {
      private final boolean official;
      private final String key;

      private WarpEntry(boolean var1, String var2) {
         this.official = var1;
         this.key = var2;
      }

      private static DogWarpMenu.WarpEntry official(String var0) {
         return new DogWarpMenu.WarpEntry(true, var0);
      }

      private static DogWarpMenu.WarpEntry player(String var0) {
         return new DogWarpMenu.WarpEntry(false, var0);
      }
   }
}
