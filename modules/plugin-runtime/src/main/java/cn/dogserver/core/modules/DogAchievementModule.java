package cn.dogserver.core.modules;

import cn.dogcoin.titles.DogTitles;
import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.homes.AchievementResidenceLimits;
import cn.dogserver.core.io.BatchedYamlIO;
import cn.dogserver.core.legacy.LegacyDelegateModule;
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
import org.bukkit.event.player.PlayerQuitEvent;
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
   private static final int[] ICON_SLOTS = {10, 12, 14, 16, 19, 21, 23, 25, 28, 30, 32, 34, 37, 39, 41, 43};
   private static final String FOOT_TRAVEL = "foot_travel";
   private static final String FOOT_TRAVEL_KIND = "FOOT_TRAVEL";
   private static final List<String> FOOT_TRAVEL_NAMES = List.of("出门走走", "走过山海", "行万里路");
   private static final List<Integer> FOOT_TRAVEL_TARGETS = List.of(1_000, 5_000, 10_000);
   private static final String FOOT_TRAVEL_FINAL = FOOT_TRAVEL + "_3";
   private static final List<String> FOOT_TRAVEL_TITLES =
      List.of("achievement_foot_travel_1", "achievement_foot_travel_2", "achievement_foot_travel");
   private static final int FOOT_TRAVEL_ACTIVE_DAYS = 120;

   private ConfigurationSection configuredDefinitions;
   private YamlConfiguration state;
   private Path file;
   private boolean dirty;
   private boolean readOnly = true;
   private boolean retrySave;
   private SignDays signs;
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
      this.readOnly = true;
      this.dirty = false;
      this.file = this.plugin.getDataFolder().toPath().resolve("data/achievements/state.yml");
      YamlConfiguration loaded = new YamlConfiguration();
      try {
         // An inaccessible file is not an empty first run.
         if (!Files.notExists(this.file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            loaded.loadFromString(Files.readString(this.file, StandardCharsets.UTF_8));
         }
      } catch (Exception error) {
         throw new IllegalStateException("成就进度不可读；原文件已保留", error);
      }
      // A previous write failure may have left a newer, frozen snapshot in memory.
      // Retry only after verifying that the destination is still readable.
      if (retrySave) {
         try {
            BatchedYamlIO.saveNow(plugin, file.toFile(), state);
            retrySave = false;
         } catch (IOException error) {
            throw new IllegalStateException("成就进度仍未保存，暂不重载旧数据", error);
         }
      } else {
         this.state = loaded;
      }

      this.zone = ZoneId.of(this.plugin.getConfig().getString("dog-achievements.timezone", "Asia/Shanghai"));
      ConfigurationSection existing = this.plugin.getConfig().getConfigurationSection("dog-achievements.definitions");
      if (existing != null && !existing.getKeys(false).isEmpty()) {
         this.configuredDefinitions = withFootTravelDefinitions(existing,
            this.plugin.getConfig().getBoolean("dog-achievements.foot-travel.enabled", true));
         ArrayList var1 = new ArrayList();

         for (String var3 : this.definitions().getKeys(false)) {
            if (!var3.endsWith("_2") && !var3.endsWith("_3")) {
               var1.add(var3);
            }
         }

         this.categoryIds = List.copyOf(var1);
         signs = new SignDays(this.plugin, this::signUpdated);
         signs.bind();
         this.loadHistoricalCounts("DogArena", "stats.yml", "wins", this.historicalArenaWins);
         this.loadHistoricalCounts("DogWarzone", "data.yml", "stats.extractions", this.historicalExtractions);
         this.register(this);
         this.plugin.kernel().onSecondGrid(this.id(), "dog-achievements-flush", 1200L, this::checkProgressAndFlush);
         AchievementResidenceLimits.start(this, super.plugin);
         for (Player player : Bukkit.getOnlinePlayers()) signs.request(player, true);
         this.readOnly = false;
      } else {
         throw new IllegalStateException("缺少 dog-achievements.definitions 配置");
      }
   }

   @Override
   public void disable() {
      if (signs != null) {
         signs.close();
         signs = null;
      }
      try {
         AchievementResidenceLimits.stop();
         this.plugin.kernel().cancel(this.id(), FLUSH_JOB);
         if (!this.readOnly) this.flush();
      } finally {
         this.readOnly = true;
         this.menus.clear();
      }
   }

   private ConfigurationSection definitions() {
      return this.configuredDefinitions;
   }

   static ConfigurationSection withFootTravelDefinitions(ConfigurationSection existing, boolean enabled) {
      if (!enabled) {
         return existing;
      }
      YamlConfiguration effective = new YamlConfiguration();
      // Keep the live config and existing categories intact. The built-in line needs no migration.
      for (String key : existing.getKeys(true)) {
         if (!existing.isConfigurationSection(key)) {
            effective.set(key, existing.get(key));
         }
      }
      for (int i = 0; i < FOOT_TRAVEL_NAMES.size(); i++) {
         String id = i == 0 ? FOOT_TRAVEL : FOOT_TRAVEL + "_" + (i + 1);
         if (!effective.contains(id)) {
            effective.set(id + ".kind", FOOT_TRAVEL_KIND);
            effective.set(id + ".category", "移动距离");
            effective.set(id + ".display", FOOT_TRAVEL_NAMES.get(i));
            effective.set(id + ".target", FOOT_TRAVEL_TARGETS.get(i));
         }
      }
      if (FOOT_TRAVEL_KIND.equals(effective.getString(FOOT_TRAVEL + ".kind"))) {
         effective.set(FOOT_TRAVEL_FINAL + ".minimum-distinct-days", FOOT_TRAVEL_ACTIVE_DAYS);
         for (int i = 0; i < FOOT_TRAVEL_TITLES.size(); i++) {
            String id = i == 0 ? FOOT_TRAVEL : FOOT_TRAVEL + "_" + (i + 1);
            effective.set(id + ".title-id", FOOT_TRAVEL_TITLES.get(i));
            effective.set(id + ".target", FOOT_TRAVEL_TARGETS.get(i));
            effective.set(id + ".category", "移动距离");
         }
      }
      return effective;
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

   static int threshold(ConfigurationSection defs,String name) {
      for(String suffix : List.of(".minimum-distinct-days",".min-active-days",".requiredDays",".required-days")) {
         if(defs.contains(name+suffix)) return Math.max(0,defs.getInt(name+suffix));
      }
      return 0;
   }
   private int requiredDays(String name) {return threshold(definitions(),name);}
   private boolean datesMet(UUID id,String name) {
      int days=requiredDays(name);
      return days==0 || signs.get(id)>=days;
   }
   public static String titleHint(ConfigurationSection config,String title,String original) {
      if(config==null)return original;
      var defs=config.getConfigurationSection("dog-achievements.definitions");
      if(defs==null)return original;
      for(String name:defs.getKeys(false)){
         if(!title.equals(defs.getString(name+".title-id")))continue;
         int days=threshold(defs,name);
         if(days<=0)return original;
         String label=original.replaceFirst("，且(?:在.*?个不同日期.*|累计签到.*)$","");
         if(label.isBlank())label=defs.getString(name+".display",name)+" "+defs.getInt(name+".target");
         return label+"，且累计签到满 "+days+" 天";
      }
      return original;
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
                           if (this.state.getInt(var13 + ".count") < this.target(var10)) {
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
                  && (this.state.getInt(var7 + ".count") < this.target(var5 + "_3"))) {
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
      this.tasks().next(() -> {
         if (var2.isOnline() && !readOnly) {
            signs.request(var2,true);
            this.reconcileHistorical(var2);
            this.grantPending(var2);
         }
      });
   }

   @EventHandler
   public void quit(PlayerQuitEvent event) {
      Player player = event.getPlayer();
      this.reconcileFootTravel(player);
      signs.forget(player.getUniqueId());

   }

   private void reconcileHistorical(Player var1) {
      if (!this.readOnly) {
         this.seedCategory(var1.getUniqueId(), "arena_pvp", this.historicalArenaWins.getOrDefault(var1.getUniqueId(), 0).intValue());
         this.seedCategory(var1.getUniqueId(), "raid_extract", this.historicalExtractions.getOrDefault(var1.getUniqueId(), 0).intValue());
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

         this.reconcileFootTravel(var1);
         this.seedCategory(var1.getUniqueId(), "builder", var4);
         this.seedCategory(var1.getUniqueId(), "miner", var2);
         this.flushBackground();
      }
   }

   private boolean footTravelEnabled() {
      return FOOT_TRAVEL_KIND.equals(this.definitions().getString(FOOT_TRAVEL + ".kind"));
   }

   @EventHandler
   public void signPluginDisabled(org.bukkit.event.server.PluginDisableEvent e){ signs.disabled(e.getPlugin()); }
   @EventHandler
   public void signPluginEnabled(org.bukkit.event.server.PluginEnableEvent e){
      if("LiteSignIn".equals(e.getPlugin().getName())) signs.bind();
   }
   private void checkProgressAndFlush() {
      for (Player player : Bukkit.getOnlinePlayers()) {
         signs.request(player,false);
         this.reconcileFootTravel(player);
      }
      this.flushBackground();
   }

   private void signUpdated(Player player){
      if(readOnly)return;
      grantPending(player,true);
   }

   private void evaluateGates(Player player) {
      if(readOnly)return;
      var id=player.getUniqueId();
      if(footTravelEnabled())evaluateDistance(player,true);
      for(String name:definitions().getKeys(false)){
         if(foot(name)||requiredDays(name)==0)continue;
         String path=root(id,name);
         if(!state.getBoolean(path+".earned") && state.getInt(path+".count")>=target(name) && datesMet(id,name)){
            state.set(path+".earned",true);
            dirty=true;
         }
      }
   }

   private void evaluateDistance(Player player) {evaluateDistance(player,false);}
   private void evaluateDistance(Player player,boolean onlyDated) {
      UUID id = player.getUniqueId();
      ProfileDistance distance = ProfileDistance.read(player);
      for (String name : List.of(FOOT_TRAVEL, FOOT_TRAVEL+"_2", FOOT_TRAVEL_FINAL)) {
         String key = root(id,name);
         if ((!onlyDated || requiredDays(name)>0) && foot(name) && !earned(id,name) && distance.reaches(target(name))
               && datesMet(id,name)) {
            state.set(key + (requiredDays(name)>0 ? ".signin-km.earned" : ".profile-km.earned"), true);
            dirty = true;
         }
      }
   }

   private boolean foot(String name) {
      return (name.equals(FOOT_TRAVEL) || name.equals(FOOT_TRAVEL + "_2") || name.equals(FOOT_TRAVEL_FINAL))
         && FOOT_TRAVEL_KIND.equals(definitions().getString(name+".kind"));
   }

   private boolean earned(UUID id, String name) {
      String key = root(id,name);
      if(requiredDays(name)>0){
         if(state.getBoolean(key+".title-granted"))return true;
         if(!datesMet(id,name))return false;
         if(!foot(name))return state.getInt(key+".count")>=target(name);
         return state.getBoolean(key+".signin-km.earned");
      }
      if (!foot(name)) return state.getBoolean(key+".earned");
      return state.getBoolean(key+".title-granted") || state.getBoolean(key+".profile-km.earned");
   }

   private void reconcileFootTravel(Player player) {
      if (readOnly || !footTravelEnabled()) return;
      UUID id = player.getUniqueId();
      evaluateDistance(player);
      for (String name : List.of(FOOT_TRAVEL, FOOT_TRAVEL+"_2", FOOT_TRAVEL_FINAL)) {
         if (earned(id,name) && !state.getBoolean(root(id,name)+".title-granted")) {
            grantPending(player);
            break;
         }
      }
   }


   private String achievementHeading(String category) {
      return this.definitions().getString(category + ".category",
         this.definitions().getString(category + ".display", category));
   }

   private boolean achievedForDisplay(UUID player, String id, ProfileDistance distance) {
      return foot(id)
         ? distance != null && distance.reaches(target(id)) && datesMet(player,id)
         : requiredDays(id)>0 ? state.getInt(root(player,id)+".count") >= target(id) && datesMet(player,id) : earned(player,id);
   }

   private List<String> achievementTierLines(Player viewer, String category, boolean bedrock) {
      UUID player = viewer.getUniqueId();
      ProfileDistance distance = foot(category) ? ProfileDistance.read(viewer) : null;
      String km = distance == null ? null : distance.kilometres();
      List<String> tiers = new ArrayList<>(3);
      for (int stage = 1; stage <= 3; stage++) {
         String id = stage == 1 ? category : category + "_" + stage;
         if (!this.definitions().contains(id)) continue;
         String key = this.root(player, id);
         String prefix = bedrock ? "  " : achievedForDisplay(player,id,distance) ? "§a" : "§7";
         String line = prefix + stage + "阶 " + (foot(id)
            ? km + "/" + this.target(id) + " 公里"
            : state.getInt(key+".count") + "/" + this.target(id));
         int days = this.requiredDays(id);
         if (days > 0) {
            int n=signs.get(player);
            line += (bedrock ? "；签到 " : " · 签到 ") + (n<0 ? "待同步" : Integer.toString(n)) + "/" + days + " 天";
         }
         tiers.add(line);
      }
      return tiers;
   }

   private String achievementBedrockContent(Player player) {
      List<String> groups = new ArrayList<>();
      for (String category : this.baseIds()) {
         List<String> tiers = this.achievementTierLines(player, category, true);
         groups.add(tiers.isEmpty() ? this.achievementHeading(category)
            : this.achievementHeading(category) + "\n" + String.join("\n", tiers));
      }
      return String.join("\n", groups);
   }

   private int achievementMenuRows() {
      return Math.max(4, 2 + (Math.min(this.categoryIds.size(), ICON_SLOTS.length) + 3) / 4);
   }

   private void seedCategory(UUID var1, String var2, long var3) {
      if (var3 > 0L) {
         for (int var5 = 1; var5 <= 3; var5++) {
            String var6 = var5 == 1 ? var2 : var2 + "_" + var5;
            if (this.definitions().contains(var6)) {
               String var7 = this.root(var1, var6);
               int var8 = this.state.getInt(var7 + ".count");
               int var9 = (int)Math.min(this.target(var6), Math.max(var8, var3));
               if (var9 > var8) {
                  this.state.set(var7 + ".count", var9);
                  this.dirty = true;
               }

               if (var9 >= this.target(var6) && datesMet(var1,var6) && !this.state.getBoolean(var7 + ".earned")) {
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
            int var8 = this.state.getInt(var4 + ".count");
            if (var8 < this.target(var2) || datesMet(var1.getUniqueId(),var2)) {
               int var7 = Math.min(this.target(var2), var8 + var3);
               if (var7 != var8) {
                  this.state.set(var4 + ".count", var7);
                  this.dirty = true;
               }

               if (var7 >= this.target(var2) && datesMet(var1.getUniqueId(),var2)) {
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

   private void grantPending(Player var1) {grantPending(var1,false);}
   private void grantPending(Player var1,boolean onlyDated) {
      if (this.readOnly) return;
      evaluateGates(var1);
      AchievementResidenceLimits.sync(this, var1);
      if (!(plugin.module("titles") instanceof LegacyDelegateModule module)) return;
      DogTitles titles = module.activeDelegate(DogTitles.class);
      if (titles == null) return;

      for (String name : definitions().getKeys(false)) {
         String key = root(var1.getUniqueId(), name) + ".title-granted";
         if ((onlyDated && requiredDays(name) == 0) || state.getBoolean(key) || !earned(var1.getUniqueId(), name)) continue;
         if (foot(name) && requiredDays(name) > 0 && !ProfileDistance.read(var1).reaches(target(name))) continue;
         String title = definitions().getString(name + ".title-id", "");
         if (!title.matches("[a-z0-9_]+")) continue;
         try {
            // Persist eligibility first. A retry after an interrupted acknowledgement reuses the same proof.
            if (dirty && !flush()) return;
            if (!titles.grantAchievementTitle(var1.getUniqueId(), title)) continue;
            state.set(key, true);
            dirty = true;
            if (!flush()) {
               state.set(key, null);
               return;
            }
            var1.sendMessage("§6[服务器成就] §a已解锁 " + definitions().getString(name + ".display", name) + "，获得永久头衔。");
         } catch (RuntimeException error) {
            plugin.getLogger().warning("成就头衔发放待重试：" + var1.getUniqueId() + "/" + name + ": " + error);
         }
      }
   }

   public boolean execute(CommandSender var1) {
      if (!(var1 instanceof Player var2)) {
         var1.sendMessage("请在游戏中查看成就。");
         return true;
      } else {
         if(signs.get(var2.getUniqueId())<0) signs.request(var2,false);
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

         Inventory var3 = Bukkit.createInventory(null, this.achievementMenuRows() * 9, "§6§l服务器成就");
         int var4 = 0;

         for (String var6 : this.baseIds()) {
            if (var4 >= ICON_SLOTS.length) {
               break;
            }

            String var7 = this.root(var2.getUniqueId(), var6);
            ProfileDistance travel = foot(var6) ? ProfileDistance.read(var2) : null;
            boolean var8 = achievedForDisplay(var2.getUniqueId(), var6, travel)
               && achievedForDisplay(var2.getUniqueId(), var6 + "_2", travel)
               && achievedForDisplay(var2.getUniqueId(), var6 + "_3", travel);
            ItemStack var9 = new ItemStack(var8 ? Material.NAME_TAG : Material.PAPER);
            ItemMeta var10 = var9.getItemMeta();
            var10.setDisplayName("§e" + this.achievementHeading(var6));
            var10.setLore(this.achievementTierLines(var2, var6, false));
            var9.setItemMeta(var10);
            var3.setItem(ICON_SLOTS[var4++], var9);
         }

         ItemStack var17 = new ItemStack(Material.BARRIER);
         ItemMeta var18 = var17.getItemMeta();
         var18.setDisplayName("§7返回上一页");
         var17.setItemMeta(var18);
         var3.setItem(var3.getSize() - 5, var17);
         this.menus.put(var2.getUniqueId(), var3);
         var2.openInventory(var3);
         return true;
      }
   }

   @EventHandler
   public void inventoryClick(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2 && var1.getView().getTopInventory() == this.menus.get(var2.getUniqueId())) {
         var1.setCancelled(true);
         if (var1.getRawSlot() == var1.getView().getTopInventory().getSize() - 5) {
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
      SimpleForm var9 = SimpleForm.builder()
         .title("服务器成就")
         .content(this.achievementBedrockContent(var1))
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
         YamlConfiguration snapshot = this.state;
         BatchedYamlIO.save(this.plugin, this.file.toFile(), snapshot).whenComplete((var1, var2) -> {
            if (var2 != null && this.plugin.isEnabled()) {
               Bukkit.getScheduler().runTask(this.plugin, () -> {
                  if (this.state != snapshot || this.readOnly) return;
                  this.retrySave = true;
                  this.readOnly = true;
                  this.plugin.getLogger().severe("成就进度保存失败；已暂停计数：" + var2);
               });
            }
         });
      }
   }

   private boolean flush() {
      if (!this.readOnly) {
         try {
            BatchedYamlIO.saveNow(this.plugin, this.file.toFile(), this.state);
            this.dirty = false;
            return true;
         } catch (IOException | RuntimeException var2) {
            this.retrySave = true;
            this.readOnly = true;
            this.plugin.getLogger().severe("成就进度保存失败；已暂停计数，避免异常奖励：" + var2);
         }
      }
      return false;
   }
}
