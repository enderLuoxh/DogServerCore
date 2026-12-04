package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.homes.AchievementResidenceLimits;
import cn.dogserver.core.io.BatchedYamlIO;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class DogAchievementModule extends AbstractModule implements Listener {
   private static final String FLUSH_JOB = "dog-achievements-flush";
   private final Map<UUID, Inventory> menus = new HashMap<>();
   private static final int[] ICON_SLOTS = new int[]{10, 12, 14, 16, 19, 21, 23, 25};
   private YamlConfiguration state;
   private Path file;
   private boolean dirty;
   private boolean readOnly;
   private ZoneId zone;
   private List<String> categoryIds = List.of();
   private final Map<UUID, Integer> historicalArenaWins = new HashMap<>();
   private final Map<UUID, Integer> historicalExtractions = new HashMap<>();

   public DogAchievementModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "dog-achievements";
   }

   @Override
   public void enable() {
      this.file = this.plugin.getDataFolder().toPath().resolve("data/achievements/state.yml");
      this.state = new YamlConfiguration();
      if (Files.exists(this.file)) {
         try {
            this.state.load(this.file.toFile());
         } catch (Exception var4) {
            throw new IllegalStateException("成就进度不可读；原文件已保留", var4);
         }
      }

      this.zone = ZoneId.of(this.plugin.getConfig().getString("dog-achievements.timezone", "Asia/Shanghai"));
      if (this.definitions() != null && !this.definitions().getKeys(false).isEmpty()) {
         ArrayList var1 = new ArrayList();

         for (String var3 : this.definitions().getKeys(false)) {
            if (!var3.endsWith("_2") && !var3.endsWith("_3")) {
               var1.add(var3);
            }
         }

         this.categoryIds = List.copyOf(var1);
         this.loadHistoricalCounts("DogArena", "stats.yml", "wins", this.historicalArenaWins);
         this.loadHistoricalCounts("DogWarzone", "data.yml", "stats.extractions", this.historicalExtractions);
         this.register(this);
         this.plugin.commonPulse().register("dog-achievements-flush", 1200L, this::flushBackground);
         AchievementResidenceLimits.start(this, super.plugin);
      } else {
         throw new IllegalStateException("缺少 dog-achievements.definitions 配置");
      }
   }

   @Override
   public void disable() {
      AchievementResidenceLimits.stop();
      this.plugin.commonPulse().unregister("dog-achievements-flush");
      this.flush();
      this.menus.clear();
   }

   private ConfigurationSection definitions() {
      return this.plugin.getConfig().getConfigurationSection("dog-achievements.definitions");
   }

   private String root(UUID var1, String var2) {
      return "players." + var1 + "." + var2;
   }

   private String today() {
      return LocalDate.now(this.zone).toString();
   }

   private void loadHistoricalCounts(String var1, String var2, String var3, Map<UUID, Integer> var4) {
      Plugin var5 = Bukkit.getPluginManager().getPlugin(var1);
      if (var5 != null) {
         File var6 = new File(var5.getDataFolder(), var2);
         if (var6.isFile()) {
            YamlConfiguration var7 = new YamlConfiguration();

            try {
               var7.load(var6);
               ConfigurationSection var8 = var7.getConfigurationSection("players");
               if (var8 == null) {
                  return;
               }

               for (String var10 : var8.getKeys(false)) {
                  try {
                     var4.put(UUID.fromString(var10), Math.max(0, var7.getInt("players." + var10 + "." + var3)));
                  } catch (IllegalArgumentException var12) {
                  }
               }
            } catch (Exception var13) {
               var4.clear();
               this.plugin.getLogger().warning(var1 + "历史战绩无法读取，已跳过回填：" + var13);
            }
         }
      }
   }

   private int target(String var1) {
      return Math.max(1, this.definitions().getInt(var1 + ".target", 1));
   }

   private int requiredDays(String var1) {
      return Math.max(0, this.definitions().getInt(var1 + ".minimum-distinct-days", 0));
   }

   private int activeDays(String var1) {
      return this.state.getInt(var1 + ".distinct-days", 0);
   }

   private List<String> baseIds() {
      return this.categoryIds;
   }

   private boolean accepted(Player var1) {
      return var1.getGameMode() == GameMode.SURVIVAL
         && this.plugin.getConfig().getStringList("dog-achievements.allowed-worlds").contains(var1.getWorld().getName());
   }

   public void report(Plugin var1, Player var2, String var3, String var4, int var5, long var6) {
      if (!this.readOnly && var2 != null && var2.isOnline() && Bukkit.isPrimaryThread() && var5 > 0) {
         String var8 = var1 == null ? "" : var1.getName();
         if (var8.equals("DogArena") || var8.equals("DogWarzone")) {
            if (var4 != null && !var4.isBlank() && var4.length() <= 128) {
               if (var6 > 0L && var6 <= System.currentTimeMillis()) {
                  for (String var10 : this.definitions().getKeys(false)) {
                     String var11 = this.definitions().getString(var10 + ".kind", "").toUpperCase(Locale.ROOT);
                     if (var11.equals(var3)) {
                        String var12 = this.definitions().getString(var10 + ".source", "");
                        if (var12.equals(var8) && !this.state.getBoolean(this.root(var2.getUniqueId(), var10) + ".earned")) {
                           String var13 = this.root(var2.getUniqueId(), var10);
                           if (this.state.getInt(var13 + ".count") < this.target(var10) || !this.state.getBoolean(var13 + ".days." + this.today())) {
                              String var14 = this.root(var2.getUniqueId(), var10) + ".receipts." + this.receiptKey(var8 + ":" + var3 + ":" + var4);
                              if (!this.state.contains(var14)) {
                                 this.state.set(var14, true);
                                 this.dirty = true;
                                 this.increment(var2, var10, var5);
                              }
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private String receiptKey(String var1) {
      try {
         byte[] var2 = MessageDigest.getInstance("SHA-256").digest(var1.getBytes(StandardCharsets.UTF_8));
         return HexFormat.of().formatHex(var2);
      } catch (NoSuchAlgorithmException var3) {
         throw new IllegalStateException(var3);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void blockBreak(BlockBreakEvent var1) {
      if (this.accepted(var1.getPlayer())) {
         this.countEvent(var1.getPlayer(), "BLOCK_BREAK", var1.getBlock().getType());
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void blockPlace(BlockPlaceEvent var1) {
      if (this.accepted(var1.getPlayer())) {
         this.countEvent(var1.getPlayer(), "BLOCK_PLACE", var1.getBlockPlaced().getType());
      }
   }

   private void countEvent(Player var1, String var2, Material var3) {
      if (!this.readOnly) {
         for (String var5 : this.baseIds()) {
            if (var2.equals(this.definitions().getString(var5 + ".kind"))) {
               String var6 = this.root(var1.getUniqueId(), var5);
               String var7 = this.root(var1.getUniqueId(), var5 + "_3");
               if (!this.state.getBoolean(var7 + ".earned")
                  && (this.state.getInt(var7 + ".count") < this.target(var5 + "_3") || !this.state.getBoolean(var7 + ".days." + this.today()))) {
                  List var8 = this.definitions().getStringList(var5 + ".materials");
                  if (var8.isEmpty() || var8.contains(var3.name())) {
                     if (!this.today().equals(this.state.getString(var6 + ".daily-date"))) {
                        this.state.set(var6 + ".daily-count", 0);
                        this.state.set(var6 + ".daily-date", this.today());
                     }

                     String var9 = var6 + ".daily-count";
                     int var10 = Math.max(1, this.definitions().getInt(var5 + ".daily-cap", 256));
                     if (this.state.getInt(var9) < var10) {
                        this.state.set(var9, this.state.getInt(var9) + 1);

                        for (int var11 = 1; var11 <= 3; var11++) {
                           String var12 = var11 == 1 ? var5 : var5 + "_" + var11;
                           if (this.definitions().contains(var12)) {
                              this.increment(var1, var12, 1);
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void playerDeath(PlayerDeathEvent var1) {
      if (!this.readOnly) {
         Player var2 = var1.getEntity();
         Player var3 = var2.getKiller();
         if (var3 != null && !var3.equals(var2) && this.accepted(var3) && this.accepted(var2)) {
            for (String var5 : this.definitions().getKeys(false)) {
               if ("PVP_KILL".equals(this.definitions().getString(var5 + ".kind"))) {
                  String var6 = this.root(var3.getUniqueId(), var5) + ".opponents." + var2.getUniqueId();
                  if (!this.today().equals(this.state.getString(var6))) {
                     this.state.set(var6, this.today());
                     this.increment(var3, var5, 1);
                  }
               }
            }
         }
      }
   }

   @EventHandler
   public void join(PlayerJoinEvent var1) {
      Player var2 = var1.getPlayer();
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (var2.isOnline()) {
            this.reconcileHistorical(var2);
            this.grantPending(var2);
         }
      });
   }

   private void reconcileHistorical(Player var1) {
      if (!this.readOnly) {
         this.seedCategory(var1, "arena_pvp", this.historicalArenaWins.getOrDefault(var1.getUniqueId(), 0).intValue());
         this.seedCategory(var1, "raid_extract", this.historicalExtractions.getOrDefault(var1.getUniqueId(), 0).intValue());
         long var2 = 0L;
         long var4 = 0L;

         for (Material var9 : Material.values()) {
            if (var9.isBlock()) {
               var2 += var1.getStatistic(Statistic.MINE_BLOCK, var9);
               if (var9.isItem()) {
                  var4 += var1.getStatistic(Statistic.USE_ITEM, var9);
               }
            }
         }

         this.seedCategory(var1, "builder", var4);
         this.seedCategory(var1, "miner", var2);
         this.flushBackground();
      }
   }

   private void seedCategory(Player var1, String var2, long var3) {
      if (var3 > 0L) {
         for (int var5 = 1; var5 <= 3; var5++) {
            String var6 = var5 == 1 ? var2 : var2 + "_" + var5;
            if (this.definitions().contains(var6)) {
               String var7 = this.root(var1.getUniqueId(), var6);
               int var8 = this.state.getInt(var7 + ".count");
               int var9 = (int)Math.min(this.target(var6), Math.max(var8, var3));
               if (var9 > var8) {
                  this.state.set(var7 + ".count", var9);
                  this.dirty = true;
               }

               if (var9 >= this.target(var6) && this.activeDays(var7) >= this.requiredDays(var6) && !this.state.getBoolean(var7 + ".earned")) {
                  this.state.set(var7 + ".earned", true);
                  this.dirty = true;
               }
            }
         }
      }
   }

   private void increment(Player var1, String var2, int var3) {
      if (!this.readOnly) {
         String var4 = this.root(var1.getUniqueId(), var2);
         if (!this.state.getBoolean(var4 + ".earned")) {
            boolean var5 = false;
            if (this.requiredDays(var2) > 0) {
               String var6 = var4 + ".days." + this.today();
               if (!this.state.getBoolean(var6)) {
                  this.state.set(var6, true);
                  this.state.set(var4 + ".distinct-days", this.activeDays(var4) + 1);
                  this.dirty = true;
                  var5 = true;
               }
            }

            int var8 = this.state.getInt(var4 + ".count");
            if (var8 < this.target(var2) || var5 || this.activeDays(var4) >= this.requiredDays(var2)) {
               int var7 = Math.min(this.target(var2), var8 + var3);
               if (var7 != var8) {
                  this.state.set(var4 + ".count", var7);
                  this.dirty = true;
               }

               if (var7 >= this.target(var2) && this.activeDays(var4) >= this.requiredDays(var2)) {
                  this.state.set(var4 + ".earned", true);
                  this.dirty = true;
                  this.flush();
                  if (!this.readOnly) {
                     this.grantPending(var1);
                  }
               }
            }
         }
      }
   }

   private void grantPending(Player var1) {
      AchievementResidenceLimits.sync(this, var1);
      if (!this.readOnly) {
         for (String var3 : this.definitions().getKeys(false)) {
            String var4 = this.root(var1.getUniqueId(), var3);
            if (this.state.getBoolean(var4 + ".earned") && !this.state.getBoolean(var4 + ".title-granted")) {
               String var5 = this.definitions().getString(var3 + ".title-id", "");
               if (var5.matches("[a-z0-9_]+") && this.knownTitle(var5)) {
                  try {
                     if (Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "titleadmin grant " + var1.getName() + " " + var5)) {
                        this.state.set(var4 + ".title-granted", true);
                        this.dirty = true;
                        this.flush();
                        var1.sendMessage("§6[服务器成就] §a已解锁 " + this.definitions().getString(var3 + ".display", var3) + "，获得永久头衔。");
                     }
                  } catch (Exception var7) {
                     this.plugin.getLogger().warning("成就头衔发放待重试：" + var1.getUniqueId() + "/" + var3 + ": " + var7);
                  }
               }
            }
         }
      }
   }

   private boolean knownTitle(String var1) {
      Path var2 = this.plugin.getDataFolder().toPath().resolve("data/titles/titles.yml");
      if (!Files.exists(var2)) {
         return false;
      }

      YamlConfiguration var3 = new YamlConfiguration();

      try {
         var3.load(var2.toFile());
         return var3.isConfigurationSection("titles." + var1);
      } catch (Exception var5) {
         this.plugin.getLogger().warning("成就头衔配置无法读取：" + var5);
         return false;
      }
   }

   public boolean execute(CommandSender var1) {
      if (!(var1 instanceof Player var2)) {
         var1.sendMessage("请在游戏中查看成就。");
         return true;
      } else {
         this.reconcileHistorical(var2);
         this.grantPending(var2);
         if (Bukkit.getPluginManager().isPluginEnabled("floodgate")) {
            try {
               if (FloodgateApi.getInstance().isFloodgatePlayer(var2.getUniqueId())) {
                  this.openBedrock(var2);
                  return true;
               }
            } catch (Throwable var16) {
            }
         }

         Inventory var3 = Bukkit.createInventory(null, 36, "§6§l服务器成就");
         int var4 = 0;

         for (String var6 : this.baseIds()) {
            if (var4 >= ICON_SLOTS.length) {
               break;
            }

            String var7 = this.root(var2.getUniqueId(), var6);
            boolean var8 = this.state.getBoolean(var7 + ".earned")
               && this.state.getBoolean(this.root(var2.getUniqueId(), var6 + "_2") + ".earned")
               && this.state.getBoolean(this.root(var2.getUniqueId(), var6 + "_3") + ".earned");
            ItemStack var9 = new ItemStack(var8 ? Material.NAME_TAG : Material.PAPER);
            ItemMeta var10 = var9.getItemMeta();
            var10.setDisplayName("§e" + this.definitions().getString(var6 + ".category", this.definitions().getString(var6 + ".display", var6)));
            ArrayList var11 = new ArrayList();

            for (int var12 = 1; var12 <= 3; var12++) {
               String var13 = var12 == 1 ? var6 : var6 + "_" + var12;
               if (this.definitions().contains(var13)) {
                  String var14 = this.root(var2.getUniqueId(), var13);
                  String var15 = this.requiredDays(var13) > 0 ? " · 活跃 " + this.activeDays(var14) + "/" + this.requiredDays(var13) + " 天" : "";
                  var11.add(
                     (this.state.getBoolean(var14 + ".earned") ? "§a" : "§7")
                        + var12
                        + "阶 "
                        + this.state.getInt(var14 + ".count")
                        + "/"
                        + this.target(var13)
                        + var15
                  );
               }
            }

            var10.setLore(var11);
            var9.setItemMeta(var10);
            var3.setItem(ICON_SLOTS[var4++], var9);
         }

         ItemStack var17 = new ItemStack(Material.BARRIER);
         ItemMeta var18 = var17.getItemMeta();
         var18.setDisplayName("§7返回上一页");
         var17.setItemMeta(var18);
         var3.setItem(31, var17);
         this.menus.put(var2.getUniqueId(), var3);
         var2.openInventory(var3);
         return true;
      }
   }

   @EventHandler
   public void inventoryClick(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2 && var1.getView().getTopInventory() == this.menus.get(var2.getUniqueId())) {
         var1.setCancelled(true);
         if (var1.getRawSlot() == 31) {
            this.openParent(var2);
         }
      }
   }

   @EventHandler
   public void inventoryDrag(InventoryDragEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2 && var1.getView().getTopInventory() == this.menus.get(var2.getUniqueId())) {
         var1.setCancelled(true);
      }
   }

   private void openBedrock(Player var1) {
      ArrayList var2 = new ArrayList();

      for (String var4 : this.baseIds()) {
         StringBuilder var5 = new StringBuilder(this.definitions().getString(var4 + ".category", this.definitions().getString(var4 + ".display", var4)));

         for (int var6 = 1; var6 <= 3; var6++) {
            String var7 = var6 == 1 ? var4 : var4 + "_" + var6;
            if (this.definitions().contains(var7)) {
               String var8 = this.root(var1.getUniqueId(), var7);
               var5.append("\n  ").append(var6).append("阶 ").append(this.state.getInt(var8 + ".count")).append("/").append(this.target(var7));
               if (this.requiredDays(var7) > 0) {
                  var5.append("；活跃 ").append(this.activeDays(var8)).append("/").append(this.requiredDays(var7)).append(" 天");
               }
            }
         }

         var2.add(var5.toString());
      }

      SimpleForm var9 = SimpleForm.builder()
         .title("服务器成就")
         .content(String.join("\n", var2))
         .button("返回上一页", Type.PATH, "textures/blocks/barrier")
         .validResultHandler(var2x -> Bukkit.getScheduler().runTask(this.plugin, () -> {
            if (var1.isOnline()) {
               this.openParent(var1);
            }
         }))
         .build();
      FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var9);
   }

   private void openParent(Player var1) {
      Bukkit.dispatchCommand(var1, "dgeysermenu open " + (this.isBedrock(var1) ? "main" : "personal"));
   }

   private boolean isBedrock(Player var1) {
      if (!Bukkit.getPluginManager().isPluginEnabled("floodgate")) {
         return false;
      }

      try {
         return FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (Throwable var3) {
         return false;
      }
   }

   private void flushBackground() {
      if (this.dirty && !this.readOnly) {
         this.dirty = false;
         BatchedYamlIO.save(this.plugin, this.file.toFile(), this.state).whenComplete((var1, var2) -> {
            if (var2 != null && this.plugin.isEnabled()) {
               Bukkit.getScheduler().runTask(this.plugin, () -> {
                  this.readOnly = true;
                  this.plugin.getLogger().severe("成就进度保存失败；已暂停计数：" + var2);
               });
            }
         });
      }
   }

   private void flush() {
      if (!this.readOnly) {
         try {
            BatchedYamlIO.saveNow(this.plugin, this.file.toFile(), this.state);
            this.dirty = false;
         } catch (IOException var2) {
            this.readOnly = true;
            this.plugin.getLogger().severe("成就进度保存失败；已暂停计数，避免异常奖励：" + var2);
         }
      }
   }
}
