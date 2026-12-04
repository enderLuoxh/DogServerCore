package cn.dogserver.core;

import cn.dogcoin.activities.DogActivities;
import cn.dogcoin.redpacket.DogRedPacket;
import cn.dogcoin.titles.DogTitles;
import cn.dogserver.backup.DogServerBackup;
import cn.dogserver.buyback.ShopBuybackPricingModule;
import cn.dogserver.buyback.ShulkerBuyback;
import cn.dogserver.core.audit.CoreProtectWorldFilter;
import cn.dogserver.core.chunks.ChunkMaintenance;
import cn.dogserver.core.config.ConfigurationDocument;
import cn.dogserver.core.features.FeatureModule;
import cn.dogserver.core.homes.PersonalHomes;
import cn.dogserver.core.io.BatchedYamlIO;
import cn.dogserver.core.legacy.LegacyDelegateModule;
import cn.dogserver.core.modules.BedrockAdvancementModule;
import cn.dogserver.core.modules.BedrockAuthenticationModule;
import cn.dogserver.core.modules.BedrockItemGuardModule;
import cn.dogserver.core.modules.BedrockObservationModule;
import cn.dogserver.core.modules.BountyMarketModule;
import cn.dogserver.core.modules.ChunkHopperModule;
import cn.dogserver.core.modules.ClockSaleGuardModule;
import cn.dogserver.core.modules.CommandSafetyModule;
import cn.dogserver.core.modules.CreatureTransportModule;
import cn.dogserver.core.modules.DailyQuestsModule;
import cn.dogserver.core.modules.DogAchievementModule;
import cn.dogserver.core.modules.EntityCleanerModule;
import cn.dogserver.core.modules.MatrixCompatibilityModule;
import cn.dogserver.core.modules.MenuClockModule;
import cn.dogserver.core.modules.OnlineWeaponEnchantGuardModule;
import cn.dogserver.core.modules.PaidFlightModule;
import cn.dogserver.core.modules.PermanentBlockExploitGuardModule;
import cn.dogserver.core.modules.ProfileLogSummaryModule;
import cn.dogserver.core.modules.RedstoneGuardModule;
import cn.dogserver.core.modules.ResidenceFormBridgeModule;
import cn.dogserver.core.modules.ResidencePlacementGuardModule;
import cn.dogserver.core.modules.ResidencePricingModule;
import cn.dogserver.core.modules.ResidenceRefundGuard;
import cn.dogserver.core.modules.ResidenceSubzoneModule;
import cn.dogserver.core.modules.SelectiveAuditModule;
import cn.dogserver.core.modules.ShopLanguageModule;
import cn.dogserver.core.modules.StaffMenuModule;
import cn.dogserver.core.modules.StatsModule;
import cn.dogserver.core.modules.StockMarketModule;
import cn.dogserver.core.modules.TntLimiterModule;
import cn.dogserver.core.modules.TpaModule;
import cn.dogserver.core.modules.TrashRecoveryModule;
import cn.dogserver.core.modules.WorldRulesModule;
import cn.dogserver.core.modules.WorldTravelModule;
import cn.dogserver.core.performance.EnchantAuditBuffer;
import cn.dogserver.core.spawners.SpawnerLimiter;
import cn.dogserver.daily.Integration;
import cn.dogserver.experience.CageShop;
import cn.dogserver.experience.ExperienceMenus;
import cn.dogserver.experience.WarpWorldGuard;
import cn.dogserver.fixes.DogSurvivalFixes;
import cn.dogserver.guildform.BedrockGuildForm;
import cn.dogserver.playershop.DogPlayerShopBridge;
import cn.dogserver.qq.QQWhitelistBridge;
import cn.dogserver.shopform.BedrockEconomyShopForm;
import cn.dogserver.skins.DogSkinSync;
import cn.dogserver.stock.ProgressBridge;
import cn.dogserver.warpmenu.DogWarpMenu;
import com.fluxcraft.MiaoMenu.MiaoMenu;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Map.Entry;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.heroluex.qRTP.QRTP;

public final class DogServerCore extends JavaPlugin {
   private static final Map<String, String> LEGACY_COMMAND_MODULES = legacyCommandModules();
   private static final List<String> BOUND_COMMANDS = List.of(
      "dogcore",
      "achievements",
      "stats",
      "resform",
      "tntlimit",
      "entityclean",
      "trash",
      "sellsafe",
      "buyfly",
      "flight",
      "redstoneguard",
      "tpaform",
      "titles",
      "title",
      "titleadmin",
      "daily",
      "redeem",
      "redeemadmin",
      "redpacket",
      "grab",
      "warpmenu",
      "bedrockshop",
      "guildform",
      "dogskin",
      "rtp",
      "rtpas",
      "qrtp",
      "vein",
      "resui",
      "restpui",
      "playershop",
      "creaturecage",
      "worldtravel",
      "qqstatus",
      "stock",
      "dogachievements",
      "dogbounty",
      "dogpersonal",
      "dogstaff"
   );
   private YamlConfiguration unifiedConfiguration;
   private boolean reloadingModules;
   private ConfigFiles configFiles;
   private LanguageService language;
   private AsyncTaskPool asyncTasks;
   private CommonPulseScheduler commonPulse;
   private WarzoneContextBridge warzoneContext;
   private MigrationService migration;
   private ModuleRegistry modules;
   private ChunkMaintenance chunkMaintenance;
   private StartupConsoleQuiet startupConsole;
   private MiaoMenu menuModule;

   public boolean isReloadingModules() {
      return this.reloadingModules;
   }

   @Override
   public FileConfiguration getConfig() {
      if (this.unifiedConfiguration == null) {
         this.reloadConfig();
      }

      return this.unifiedConfiguration;
   }

   @Override
   public void reloadConfig() {
      try {
         Path var1 = this.getDataFolder().toPath().resolve("config.yml");

         YamlConfiguration var3;
         try (InputStream var2 = this.getResource("config.yml")) {
            if (var2 == null) {
               throw new IOException("缺少内置配置");
            }

            var3 = ConfigurationDocument.parse(new String(var2.readAllBytes(), StandardCharsets.UTF_8));
         }

         YamlConfiguration var9 = Files.exists(var1) ? ConfigurationDocument.read(var1) : new YamlConfiguration();
         var9.setDefaults(var3);
         this.unifiedConfiguration = var9;
      } catch (IOException var8) {
         throw new IllegalStateException("Core 配置无法读取，未覆盖旧配置；请检查 YAML 格式和文件权限。", var8);
      }
   }

   @Override
   public void saveConfig() {
      try {
         String var1 = this.getConfig().saveToString();
         ConfigurationDocument.parse(var1);
         ConfigurationDocument.writeAtomic(this.getDataFolder().toPath().resolve("config.yml"), var1);
      } catch (IOException var2) {
         throw new IllegalStateException("Core 配置保存失败，原文件已保留。", var2);
      }
   }

   public MiaoMenu menuModule() {
      return this.menuModule;
   }

   public boolean tryOpenModernMenu(Player var1, String var2) {
      if (this.menuModule == null) {
         return false;
      }
      // rc14 invokes this exact missing symbol; MiaoMenu and its superclasses have
      // no matching method. Preserve the existing linkage failure rather than
      // silently introduce a new menu route during an internal-only migration.
      throw new NoSuchMethodError("'boolean com.fluxcraft.MiaoMenu.MiaoMenu.tryOpenModernMenu(org.bukkit.entity.Player, java.lang.String)'");
   }

   @Override
   public void onLoad() {
      if (this.getConfig().getBoolean("logging.quiet-startup-console", true)) {
         try {
            this.startupConsole = new StartupConsoleQuiet(this);
            this.startupConsole.install();
         } catch (LinkageError | RuntimeException var2) {
            this.getLogger().warning("启动日志精简不可用，保留原始日志：" + var2);
         }
      }
   }

   public void reportCareerProgress(Plugin var1, Player var2, String var3, String var4, int var5, long var6) {
      ProgressBridge.report(this, var1, var2, var3, var4, var5, var6);
   }

   @Override
   public void onEnable() {
      this.saveDefaultConfig();
      if (this.startupConsole != null) {
         this.startupConsole.watchStartup();
      }

      this.configFiles = new ConfigFiles(this);
      this.language = new LanguageService(this);
      this.asyncTasks = this.createAsyncPool();
      this.commonPulse = new CommonPulseScheduler(this);
      this.commonPulse.start();
      this.warzoneContext = new WarzoneContextBridge(this);
      this.migration = new MigrationService(this);
      this.modules = new ModuleRegistry(this);
      this.registerModules();
      this.bindCommands();
      this.modules.enableConfigured();
      this.chunkMaintenance = new ChunkMaintenance(this);
      this.chunkMaintenance.start();

      try {
         OptionalDependencies.check("shop-buyback-pricing");
         this.beginBuybackPricing();
      } catch (RuntimeException | LinkageError var9) {
         this.getLogger().warning("[依赖隔离] shop-buyback-pricing 已跳过此阶段：".concat(var9.toString()));
      }

      this.getLogger().info("已启用");

      try {
         OptionalDependencies.check("ShulkerBuyback");
         ShulkerBuyback.enable(this);
      } catch (RuntimeException | LinkageError var8) {
         this.getLogger().warning("[依赖隔离] ShulkerBuyback 已跳过此阶段：".concat(var8.toString()));
      }

      try {
         OptionalDependencies.check("PersonalHomes");
         PersonalHomes.enable(this);
      } catch (RuntimeException | LinkageError var7) {
         this.getLogger().warning("[依赖隔离] PersonalHomes 已跳过此阶段：".concat(var7.toString()));
      }

      try {
         OptionalDependencies.check("WarpWorldGuard");
         WarpWorldGuard.enable(this);
      } catch (RuntimeException | LinkageError var6) {
         this.getLogger().warning("[依赖隔离] WarpWorldGuard 已跳过此阶段：".concat(var6.toString()));
      }

      try {
         OptionalDependencies.check("ExperienceMenus");
         ExperienceMenus.enable(this);
      } catch (RuntimeException | LinkageError var5) {
         this.getLogger().warning("[依赖隔离] ExperienceMenus 已跳过此阶段：".concat(var5.toString()));
      }

      try {
         OptionalDependencies.check("CageShop");
         CageShop var1 = new CageShop();
         Bukkit.getPluginManager().registerEvents(var1, this);
      } catch (RuntimeException | LinkageError var4) {
         this.getLogger().warning("[依赖隔离] CageShop 已跳过此阶段：".concat(var4.toString()));
      }

      try {
         OptionalDependencies.check("SpawnerLimiter");
         SpawnerLimiter.enable(this);
      } catch (RuntimeException | LinkageError var3) {
         this.getLogger().warning("[依赖隔离] SpawnerLimiter 已跳过此阶段：".concat(var3.toString()));
      }

      try {
         OptionalDependencies.check("CoreProtectWorldFilter");
         CoreProtectWorldFilter.register(this);
      } catch (RuntimeException | LinkageError var2) {
         this.getLogger().warning("[依赖隔离] CoreProtectWorldFilter 已跳过此阶段：".concat(var2.toString()));
      }

      OptionalDependencies.watch(this, this.modules);
   }

   private void beginBuybackPricing() {
      AbstractModule var1 = this.modules.modules().get("shop-buyback-pricing");
      if (var1 instanceof ShopBuybackPricingModule var2 && var2.isEnabled()) {
         var2.begin();
      }
   }

   private void disableModulesBeforeYamlClose() {
      try {
         ShulkerBuyback.disable(this);
      } catch (RuntimeException | LinkageError var1) {
         this.getLogger().warning("[依赖隔离] ShulkerBuyback 已跳过此阶段：".concat(var1.toString()));
      }

      if (this.startupConsole != null) {
         this.startupConsole.close();
      }

      if (this.modules != null) {
         this.modules.disableAll();
      }

      if (this.asyncTasks != null) {
         this.asyncTasks.close();
      }

      if (this.commonPulse != null) {
         this.commonPulse.close();
      }
   }

   private void registerModules() {
      try {
         this.modules.register(new DogServerBackup(this));
      } catch (RuntimeException | LinkageError var52) {
         this.getLogger().warning("[依赖隔离] DogServerBackup 已跳过此阶段：".concat(var52.toString()));
      }

      try {
         this.modules.register(new BedrockAuthenticationModule(this));
      } catch (RuntimeException | LinkageError var51) {
         this.getLogger().warning("[依赖隔离] BedrockAuthenticationModule 已跳过此阶段：".concat(var51.toString()));
      }

      try {
         this.menuModule = new MiaoMenu(this);
         this.modules.register(this.menuModule);
      } catch (RuntimeException | LinkageError var50) {
         this.getLogger().warning("[依赖隔离] MiaoMenu 已跳过此阶段：".concat(var50.toString()));
      }

      try {
         ;
      } catch (RuntimeException | LinkageError var49) {
         this.getLogger().warning("[模块初始化] 已移除的模块：".concat(var49.toString()));
      }

      try {
         this.modules.register(new BedrockAdvancementModule(this));
      } catch (RuntimeException | LinkageError var48) {
         this.getLogger().warning("[依赖隔离] BedrockAdvancementModule 已跳过此阶段：".concat(var48.toString()));
      }

      try {
         this.modules.register(new CreatureTransportModule(this));
      } catch (RuntimeException | LinkageError var47) {
         this.getLogger().warning("[依赖隔离] CreatureTransportModule 已跳过此阶段：".concat(var47.toString()));
      }

      try {
         this.modules.register(new WorldRulesModule(this));
      } catch (RuntimeException | LinkageError var46) {
         this.getLogger().warning("[依赖隔离] WorldRulesModule 已跳过此阶段：".concat(var46.toString()));
      }

      try {
         this.modules.register(new WorldTravelModule(this));
      } catch (RuntimeException | LinkageError var45) {
         this.getLogger().warning("[依赖隔离] WorldTravelModule 已跳过此阶段：".concat(var45.toString()));
      }

      try {
         this.modules.register(new StatsModule(this));
      } catch (RuntimeException | LinkageError var44) {
         this.getLogger().warning("[依赖隔离] StatsModule 已跳过此阶段：".concat(var44.toString()));
      }

      try {
         this.modules.register(new StockMarketModule(this));
      } catch (RuntimeException | LinkageError var43) {
         this.getLogger().warning("[依赖隔离] StockMarketModule 已跳过此阶段：".concat(var43.toString()));
      }

      try {
         this.modules.register(new DogAchievementModule(this));
      } catch (RuntimeException | LinkageError var42) {
         this.getLogger().warning("[依赖隔离] DogAchievementModule 已跳过此阶段：".concat(var42.toString()));
      }

      try {
         this.modules.register(new BountyMarketModule(this));
      } catch (RuntimeException | LinkageError var41) {
         this.getLogger().warning("[依赖隔离] BountyMarketModule 已跳过此阶段：".concat(var41.toString()));
      }

      try {
         this.modules.register(new ResidencePlacementGuardModule(this));
      } catch (RuntimeException | LinkageError var40) {
         this.getLogger().warning("[依赖隔离] ResidencePlacementGuardModule 已跳过此阶段：".concat(var40.toString()));
      }

      try {
         this.modules.register(new ResidenceFormBridgeModule(this));
      } catch (RuntimeException | LinkageError var39) {
         this.getLogger().warning("[依赖隔离] ResidenceFormBridgeModule 已跳过此阶段：".concat(var39.toString()));
      }

      try {
         this.modules.register(new SelectiveAuditModule(this));
      } catch (RuntimeException | LinkageError var38) {
         this.getLogger().warning("[依赖隔离] SelectiveAuditModule 已跳过此阶段：".concat(var38.toString()));
      }

      try {
         this.modules.register(new ShopLanguageModule(this));
      } catch (RuntimeException | LinkageError var37) {
         this.getLogger().warning("[依赖隔离] ShopLanguageModule 已跳过此阶段：".concat(var37.toString()));
      }

      try {
         ;
      } catch (RuntimeException | LinkageError var36) {
         this.getLogger().warning("[模块初始化] 商店兼容检查失败：".concat(var36.toString()));
      }

      try {
         this.modules.register(new ShopBuybackPricingModule(this));
      } catch (RuntimeException | LinkageError var35) {
         this.getLogger().warning("[依赖隔离] ShopBuybackPricingModule 已跳过此阶段：".concat(var35.toString()));
      }

      try {
         this.modules.register(new TntLimiterModule(this));
      } catch (RuntimeException | LinkageError var34) {
         this.getLogger().warning("[依赖隔离] TntLimiterModule 已跳过此阶段：".concat(var34.toString()));
      }

      if (this.getServer().getPluginManager().isPluginEnabled("packetevents")) {
         try {
            this.modules.register(new CommandSafetyModule(this));
         } catch (RuntimeException | LinkageError var33) {
            this.getLogger().warning("[依赖隔离] CommandSafetyModule 已跳过此阶段：".concat(var33.toString()));
         }
      } else {
         try {
            this.modules.register(new AbstractModule(this) {
               @Override
               public String id() {
                  return "command-safety";
               }

               @Override
               public void enable() {
                  throw new IllegalStateException("缺少 PacketEvents，指令安全模块未启用；其他模块继续运行。");
               }

               @Override
               public void disable() {
               }
            });
         } catch (RuntimeException | LinkageError var32) {
            this.getLogger().warning("[依赖隔离] DogServerCore$1 已跳过此阶段：".concat(var32.toString()));
         }
      }

      try {
         this.modules.register(new BedrockObservationModule(this));
      } catch (RuntimeException | LinkageError var31) {
         this.getLogger().warning("[依赖隔离] BedrockObservationModule 已跳过此阶段：".concat(var31.toString()));
      }

      try {
         this.modules.register(new PermanentBlockExploitGuardModule(this));
      } catch (RuntimeException | LinkageError var30) {
         this.getLogger().warning("[依赖隔离] PermanentBlockExploitGuardModule 已跳过此阶段：".concat(var30.toString()));
      }

      try {
         this.modules.register(new BedrockItemGuardModule(this));
      } catch (RuntimeException | LinkageError var29) {
         this.getLogger().warning("[依赖隔离] BedrockItemGuardModule 已跳过此阶段：".concat(var29.toString()));
      }

      try {
         this.modules.register(new OnlineWeaponEnchantGuardModule(this));
      } catch (RuntimeException | LinkageError var28) {
         this.getLogger().warning("[依赖隔离] OnlineWeaponEnchantGuardModule 已跳过此阶段：".concat(var28.toString()));
      }

      try {
         this.modules.register(new TrashRecoveryModule(this));
      } catch (RuntimeException | LinkageError var27) {
         this.getLogger().warning("[依赖隔离] TrashRecoveryModule 已跳过此阶段：".concat(var27.toString()));
      }

      try {
         this.modules.register(new EntityCleanerModule(this));
      } catch (RuntimeException | LinkageError var26) {
         this.getLogger().warning("[依赖隔离] EntityCleanerModule 已跳过此阶段：".concat(var26.toString()));
      }

      try {
         this.modules.register(new MenuClockModule(this));
      } catch (RuntimeException | LinkageError var25) {
         this.getLogger().warning("[依赖隔离] MenuClockModule 已跳过此阶段：".concat(var25.toString()));
      }

      try {
         this.modules.register(new StaffMenuModule(this));
      } catch (RuntimeException | LinkageError var24) {
         this.getLogger().warning("[依赖隔离] StaffMenuModule 已跳过此阶段：".concat(var24.toString()));
      }

      try {
         this.modules.register(new MatrixCompatibilityModule(this));
      } catch (RuntimeException | LinkageError var23) {
         this.getLogger().warning("[依赖隔离] MatrixCompatibilityModule 已跳过此阶段：".concat(var23.toString()));
      }

      try {
         this.modules.register(new PaidFlightModule(this));
      } catch (RuntimeException | LinkageError var22) {
         this.getLogger().warning("[依赖隔离] PaidFlightModule 已跳过此阶段：".concat(var22.toString()));
      }

      try {
         this.modules.register(new RedstoneGuardModule(this));
      } catch (RuntimeException | LinkageError var21) {
         this.getLogger().warning("[依赖隔离] RedstoneGuardModule 已跳过此阶段：".concat(var21.toString()));
      }

      try {
         this.modules.register(new TpaModule(this));
      } catch (RuntimeException | LinkageError var20) {
         this.getLogger().warning("[依赖隔离] TpaModule 已跳过此阶段：".concat(var20.toString()));
      }

      try {
         this.modules.register(new LegacyDelegateModule(this, "titles", () -> new DogTitles(this)));
      } catch (RuntimeException | LinkageError var19) {
         this.getLogger().warning("[依赖隔离] titles 已跳过此阶段：".concat(var19.toString()));
      }

      try {
         this.modules.register(new FeatureModule(this, "qq-bridge", () -> new QQWhitelistBridge(this)));
      } catch (RuntimeException | LinkageError var18) {
         this.getLogger().warning("[依赖隔离] qq-bridge 已跳过此阶段：".concat(var18.toString()));
      }

      try {
         this.modules.register(new LegacyDelegateModule(this, "activities", () -> new DogActivities(this)));
      } catch (RuntimeException | LinkageError var17) {
         this.getLogger().warning("[依赖隔离] activities 已跳过此阶段：".concat(var17.toString()));
      }

      try {
         this.modules.register(new LegacyDelegateModule(this, "red-packet", () -> new DogRedPacket(this)));
      } catch (RuntimeException | LinkageError var16) {
         this.getLogger().warning("[依赖隔离] red-packet 已跳过此阶段：".concat(var16.toString()));
      }

      try {
         this.modules.register(new LegacyDelegateModule(this, "warp-menu", () -> new DogWarpMenu(this)));
      } catch (RuntimeException | LinkageError var15) {
         this.getLogger().warning("[依赖隔离] warp-menu 已跳过此阶段：".concat(var15.toString()));
      }

      try {
         this.modules.register(new LegacyDelegateModule(this, "bedrock-shop-form", () -> new BedrockEconomyShopForm(this)));
      } catch (RuntimeException | LinkageError var14) {
         this.getLogger().warning("[依赖隔离] bedrock-shop-form 已跳过此阶段：".concat(var14.toString()));
      }

      try {
         this.modules.register(new LegacyDelegateModule(this, "bedrock-guild-form", () -> new BedrockGuildForm(this)));
      } catch (RuntimeException | LinkageError var13) {
         this.getLogger().warning("[依赖隔离] bedrock-guild-form 已跳过此阶段：".concat(var13.toString()));
      }

      try {
         ;
      } catch (RuntimeException | LinkageError var12) {
         this.getLogger().warning("[模块初始化] 已移除的模块：".concat(var12.toString()));
      }

      try {
         this.modules.register(new LegacyDelegateModule(this, "skin-sync", () -> new DogSkinSync(this)));
      } catch (RuntimeException | LinkageError var11) {
         this.getLogger().warning("[依赖隔离] skin-sync 已跳过此阶段：".concat(var11.toString()));
      }

      try {
         this.modules.register(new LegacyDelegateModule(this, "random-teleport", () -> new QRTP(this)));
      } catch (RuntimeException | LinkageError var10) {
         this.getLogger().warning("[依赖隔离] random-teleport 已跳过此阶段：".concat(var10.toString()));
      }

      try {
         this.modules.register(new LegacyDelegateModule(this, "survival-features", () -> new DogSurvivalFixes(this), "Vault", "Residence"));
      } catch (RuntimeException | LinkageError var9) {
         this.getLogger().warning("[依赖隔离] survival-features 已跳过此阶段：".concat(var9.toString()));
      }

      try {
         this.modules.register(new LegacyDelegateModule(this, "player-shop-bridge", () -> new DogPlayerShopBridge(this), "QuickShop-Hikari", "Residence"));
      } catch (RuntimeException | LinkageError var8) {
         this.getLogger().warning("[依赖隔离] player-shop-bridge 已跳过此阶段：".concat(var8.toString()));
      }

      try {
         this.modules.register(new ChunkHopperModule(this));
      } catch (RuntimeException | LinkageError var7) {
         this.getLogger().warning("[依赖隔离] ChunkHopperModule 已跳过此阶段：".concat(var7.toString()));
      }

      try {
         this.modules.register(new ClockSaleGuardModule(this));
      } catch (RuntimeException | LinkageError var6) {
         this.getLogger().warning("[依赖隔离] ClockSaleGuardModule 已跳过此阶段：".concat(var6.toString()));
      }

      try {
         this.modules.register(new ProfileLogSummaryModule(this));
      } catch (RuntimeException | LinkageError var5) {
         this.getLogger().warning("[依赖隔离] ProfileLogSummaryModule 已跳过此阶段：".concat(var5.toString()));
      }

      try {
         this.modules.register(new ResidenceSubzoneModule(this));
      } catch (RuntimeException | LinkageError var4) {
         this.getLogger().warning("[依赖隔离] ResidenceSubzoneModule 已跳过此阶段：".concat(var4.toString()));
      }

      try {
         this.modules.register(new ResidencePricingModule(this));
      } catch (RuntimeException | LinkageError var3) {
         this.getLogger().warning("[依赖隔离] ResidencePricingModule 已跳过此阶段：".concat(var3.toString()));
      }

      try {
         this.modules.register(new ResidenceRefundGuard(this));
      } catch (RuntimeException | LinkageError var2) {
         this.getLogger().warning("[依赖隔离] ResidenceRefundGuard 已跳过此阶段：".concat(var2.toString()));
      }

      try {
         this.modules.register(new EnchantAuditBuffer(this));
      } catch (RuntimeException | LinkageError var1) {
         this.getLogger().warning("[依赖隔离] EnchantAuditBuffer 已跳过此阶段：".concat(var1.toString()));
      }

      Integration.register(this.modules, this);
   }

   private void bindCommands() {
      for (String var2 : BOUND_COMMANDS) {
         this.bind(var2);
      }
   }

   private void bind(String var1) {
      PluginCommand var2 = Objects.requireNonNull(this.getCommand(var1), "plugin.yml 缺少命令: " + var1);
      var2.setExecutor(this::dispatchCommand);
      var2.setTabCompleter(this::completeCommand);
   }

   private boolean dispatchCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (var2.getName().equalsIgnoreCase("daily")) {
         return DailyQuestsModule.route(this, var1, var4);
      }

      String var5 = var2.getName().toLowerCase(Locale.ROOT);
      if (var5.equals("dogcore")) {
         return this.coreCommand(var1, var4);
      }

      String var6 = LEGACY_COMMAND_MODULES.get(var5);
      if (var6 != null) {
         AbstractModule var28 = this.modules.modules().get(var6);
         if (var28 instanceof LegacyDelegateModule var29 && var29.isEnabled()) {
            return var29.execute(var1, var2, var3, var4);
         } else if (var28 instanceof FeatureModule var30 && var30.isEnabled()) {
            return var30.execute(var1, var2, var3, var4);
         } else {
            var1.sendMessage("§c该功能当前未启用，请联系管理员查看 /dogcore 状态。");
            return true;
         }
      } else {
         switch (var5) {
            case "achievements":
               AbstractModule var27 = this.modules.modules().get("bedrock-advancements");
               return var27 instanceof BedrockAdvancementModule var47 && var47.isEnabled() && var47.execute(var1);
            case "stats":
               AbstractModule var26 = this.modules.modules().get("stats");
               return var26 instanceof StatsModule var46 && var46.isEnabled() && var46.execute(var1, var4);
            case "stock":
               AbstractModule var25 = this.modules.modules().get("stock-market");
               return var25 instanceof StockMarketModule var45 && var45.isEnabled() && var45.execute(var1, var4);
            case "dogachievements":
               AbstractModule var24 = this.modules.modules().get("dog-achievements");
               return var24 instanceof DogAchievementModule var44 && var44.isEnabled() && var44.execute(var1);
            case "dogbounty":
               AbstractModule var23 = this.modules.modules().get("bounty-market");
               return var23 instanceof BountyMarketModule var43 && var43.isEnabled() && var43.execute(var1, var4);
            case "dogpersonal":
               AbstractModule var22 = this.modules.modules().get("staff-menu");
               return var22 instanceof StaffMenuModule var42 && var42.isEnabled() && var42.personal(var1);
            case "dogstaff":
               AbstractModule var21 = this.modules.modules().get("staff-menu");
               return var21 instanceof StaffMenuModule var41 && var41.isEnabled() && var41.admin(var1);
            case "resform":
               AbstractModule var20 = this.modules.modules().get("residence-form-bridge");
               return var20 instanceof ResidenceFormBridgeModule var40 && var40.isEnabled() && var40.execute(var1);
            case "tntlimit":
               AbstractModule var19 = this.modules.modules().get("tnt-limiter");
               return var19 instanceof TntLimiterModule var39 && var39.isEnabled() && var39.execute(var1, var4);
            case "entityclean":
               AbstractModule var18 = this.modules.modules().get("entity-cleaner");
               return var18 instanceof EntityCleanerModule var38 && var38.isEnabled() && var38.execute(var1);
            case "trash":
               AbstractModule var17 = this.modules.modules().get("trash-recovery");
               return var17 instanceof TrashRecoveryModule var37 && var37.isEnabled() && var37.execute(var1, var4);
            case "sellsafe":
               AbstractModule var16 = this.modules.modules().get("menu-clock");
               return var16 instanceof MenuClockModule var36 && var36.isEnabled() && var36.execute(var1);
            case "buyfly":
               AbstractModule var15 = this.modules.modules().get("paid-flight");
               return var15 instanceof PaidFlightModule var35 && var35.isEnabled() && var35.executeBuy(var1, var4);
            case "flight":
               AbstractModule var14 = this.modules.modules().get("paid-flight");
               return var14 instanceof PaidFlightModule var34 && var34.isEnabled() && var34.executeToggle(var1);
            case "redstoneguard":
               AbstractModule var13 = this.modules.modules().get("redstone-guard");
               return var13 instanceof RedstoneGuardModule var33 && var33.isEnabled() && var33.execute(var1, var4);
            case "tpaform":
               AbstractModule var12 = this.modules.modules().get("tpa");
               return var12 instanceof TpaModule var32 && var32.isEnabled() && var32.execute(var1);
            case "creaturecage":
               AbstractModule var11 = this.modules.modules().get("creature-transport");
               return var11 instanceof CreatureTransportModule var31 && var31.isEnabled() && var31.execute(var1, var4);
            case "worldtravel":
               AbstractModule var7 = this.modules.modules().get("world-travel");
               return var7 instanceof WorldTravelModule var10 && var10.isEnabled() && var10.execute(var1, var4);
            default:
               return false;
         }
      }
   }

   private List<String> completeCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      String var5 = var2.getName().toLowerCase(Locale.ROOT);
      if (var5.equals("dogcore")) {
         if (var4.length == 1) {
            return startsWith(List.of("check", "reload", "exploit", "observe", "chunks"), var4[0]);
         }

         if (var4.length == 2 && var4[0].equalsIgnoreCase("chunks")
               && var1 instanceof org.bukkit.command.ConsoleCommandSender) {
            return startsWith(List.of("scan", "new-season"), var4[1]);
         }

         if (var4.length >= 2 && var4[0].equalsIgnoreCase("exploit") && var1.hasPermission("dogservercore.admin")) {
            AbstractModule var10 = this.modules.modules().get("permanent-block-exploit-guard");
            if (var10 instanceof PermanentBlockExploitGuardModule var13 && var13.isEnabled()) {
               return var13.complete(Arrays.copyOfRange(var4, 1, var4.length));
            }
         }

         if (var4.length == 2 && var4[0].equalsIgnoreCase("reload") && var1.hasPermission("dogservercore.admin")) {
            ArrayList var11 = new ArrayList<>(this.modules.modules().keySet());
            var11.add("all");
            return startsWith(var11, var4[1]);
         } else {
            return List.of();
         }
      } else {
         String var6 = LEGACY_COMMAND_MODULES.get(var5);
         if (var5.equals("worldtravel")) {
            AbstractModule var12 = this.modules.modules().get("world-travel");
            return var12 instanceof WorldTravelModule var15 && var15.isEnabled() ? var15.complete(var4) : List.of();
         } else {
            AbstractModule var7 = var6 == null ? null : this.modules.modules().get(var6);
            if (var7 instanceof LegacyDelegateModule var8 && var8.isEnabled()) {
               List var16 = var8.complete(var1, var2, var3, var4);
               return var16 == null ? List.of() : var16;
            } else if (var7 instanceof FeatureModule var14 && var14.isEnabled()) {
               List var9 = var14.complete(var1, var2, var3, var4);
               return var9 == null ? List.of() : var9;
            } else {
               return List.of();
            }
         }
      }
   }

   private boolean coreCommand(CommandSender var1, String[] var2) {
      if (var2.length > 0 && var2[0].equalsIgnoreCase("chunks") && this.chunkMaintenance != null) {
         return this.chunkMaintenance.command(var1, var2);
      }
      if (var2.length > 0 && var2[0].equalsIgnoreCase("check")) {
         return this.runSelfCheck(var1);
      }

      if (var2.length > 0 && var2[0].equalsIgnoreCase("observe")) {
         AbstractModule var13 = this.modules.modules().get("bedrock-observation");
         if (var13 instanceof BedrockObservationModule var15 && var15.isEnabled()) {
            return var15.execute(var1, Arrays.copyOfRange(var2, 1, var2.length));
         } else {
            var1.sendMessage("§c基岩异常观察模块当前未启用。");
            return true;
         }
      } else if (var2.length > 0 && var2[0].equalsIgnoreCase("exploit")) {
         AbstractModule var12 = this.modules.modules().get("permanent-block-exploit-guard");
         if (var12 instanceof PermanentBlockExploitGuardModule var14 && var14.isEnabled()) {
            return var14.execute(var1, Arrays.copyOfRange(var2, 1, var2.length));
         } else {
            var1.sendMessage("§c高风险机器保护模块当前未启用。");
            return true;
         }
      } else if (var2.length > 0 && var2[0].equalsIgnoreCase("reload")) {
         if (!var1.hasPermission("dogservercore.admin")) {
            this.language.send(var1, "no-permission");
            return true;
         }

         this.reloadingModules = true;

         try {
            this.reloadConfig();
            this.configFiles.reload();
            this.language.reload();
            if (var2.length > 1 && !var2[1].equalsIgnoreCase("all")) {
               String var11 = var2[1].toLowerCase(Locale.ROOT);
               if (!this.modules.reload(var11)) {
                  var1.sendMessage("§c不存在模块: " + var11);
                  return true;
               }

               if (var11.equals("shop-buyback-pricing")) {
                  this.beginBuybackPricing();
               }

               if (this.modules.failures().containsKey(var11)) {
                  var1.sendMessage("§c模块重载失败，已隔离: " + var11 + "；请查看控制台。");
               } else {
                  var1.sendMessage("§a已安全重载模块: " + var11);
               }

               return true;
            } else {
               this.modules.disableAll();
               this.asyncTasks.close();
               this.asyncTasks = this.createAsyncPool();
               this.modules.enableConfigured();
               this.beginBuybackPricing();
               if (this.modules.failures().isEmpty()) {
                  this.language.send(var1, "reload-complete");
               } else {
                  var1.sendMessage("§e重载结束，但部分模块未启用: " + String.join(", ", this.modules.failures().keySet()));
               }

               return true;
            }
         } catch (IllegalStateException var9) {
            var1.sendMessage("§c重载未完成：" + var9.getMessage());
            return true;
         } finally {
            this.reloadingModules = false;
         }
      } else {
         var1.sendMessage(this.language.text("status-header"));

         for (Entry var4 : this.modules.modules().entrySet()) {
            String var5 = ((AbstractModule)var4.getValue()).isEnabled() ? this.language.text("status-enabled") : this.language.text("status-disabled");
            String var6 = this.modules.failures().get(var4.getKey());
            var1.sendMessage(" §7- §f" + (String)var4.getKey() + ": " + var5 + (var6 == null ? "" : " §8(" + var6 + ")"));
         }

         var1.sendMessage(
            this.language
               .text(
                  "async-status", Map.of("active", Integer.toString(this.asyncTasks.activeCount()), "queued", Integer.toString(this.asyncTasks.queuedCount()))
               )
         );
         return true;
      }
   }

   private boolean runSelfCheck(CommandSender var1) {
      if (!var1.hasPermission("dogservercore.admin")) {
         this.language.send(var1, "no-permission");
         return true;
      }

      ArrayList var2 = new ArrayList();
      int var3 = 0;

      for (Entry var5 : this.modules.modules().entrySet()) {
         if (((AbstractModule)var5.getValue()).isEnabled()) {
            var3++;
         }

         if (this.modules.failures().containsKey(var5.getKey())) {
            var2.add("模块失败: " + (String)var5.getKey() + " - " + this.modules.failures().get(var5.getKey()));
         }
      }

      for (String var13 : BOUND_COMMANDS) {
         if (this.getCommand(var13) == null) {
            var2.add("命令未注册: /" + var13);
         }
      }

      for (String var14 : List.of("serverbackup", "dgeysermenu")) {
         if (this.getCommand(var14) == null) {
            var2.add("内嵌命令未注册: /" + var14);
         }
      }

      Path var12 = this.getDataFolder().toPath().resolve("data/menu");
      this.checkMenuDirectory(var12.resolve("java_menus"), "Java", var2);
      this.checkMenuDirectory(var12.resolve("bedrock_menus"), "基岩", var2);

      for (String var6 : List.of(
         "com.fluxcraft.MiaoMenu.MiaoMenu",
         "cn.dogserver.qq.QQWhitelistBridge",
         "cn.dogserver.backup.DogServerBackup",
         "cn.dogserver.core.modules.BedrockAuthenticationModule",
         "cn.dogcoin.titles.DogTitles"
      )) {
         try {
            Class.forName(var6, false, this.getClassLoader());
         } catch (LinkageError | ClassNotFoundException var9) {
            var2.add("核心组件缺失或不兼容: " + var6);
         }
      }

      Map var16 = Map.of(
         "PlaceholderAPI", "变量与头衔", "floodgate", "基岩身份识别", "Geyser-Spigot", "基岩互通", "Matrix", "反作弊兼容", "Residence", "领地功能", "QuickShop-Hikari", "玩家箱子商店"
      );

      for (Entry var7 : (java.lang.Iterable<Entry>) var16.entrySet()) {
         if (!this.getServer().getPluginManager().isPluginEnabled((String)var7.getKey())) {
            var2.add("依赖未启用: " + (String)var7.getKey() + "（" + (String)var7.getValue() + "）");
         }
      }

      String var18 = this.getConfig().getString("settings.proxy-type", "none").toLowerCase(Locale.ROOT);
      if (!Set.of("none", "bungee", "bungeecord", "velocity").contains(var18)) {
         var2.add("settings.proxy-type 无效: " + var18);
      }

      var1.sendMessage(
         "§6[DogServerCore 自检] §f版本 "
            + this.getDescription().getVersion()
            + "，模块 "
            + var3
            + "/"
            + this.modules.modules().size()
            + "，异步队列 "
            + this.asyncTasks.queuedCount()
      );
      if (var2.isEmpty()) {
         var1.sendMessage("§a自检通过：核心类、命令、双端菜单、依赖和模块状态均正常。");
      } else {
         var1.sendMessage("§e发现 " + var2.size() + " 项需要处理：");

         for (String var8 : (java.lang.Iterable<String>) var2) {
            var1.sendMessage(" §7- §f" + var8);
         }
      }

      return true;
   }

   private void checkMenuDirectory(Path var1, String var2, List<String> var3) {
      if (!Files.isDirectory(var1)) {
         var3.add(var2 + "菜单目录不存在: " + var1.getFileName());
      } else {
         try (Stream<java.nio.file.Path> var4 = Files.list(var1)) {
            if (var4.noneMatch(var0 -> Files.isRegularFile(var0))) {
               var3.add(var2 + "菜单目录为空");
            }
         } catch (IOException var9) {
            var3.add(var2 + "菜单目录无法读取: " + var9.getMessage());
         }
      }
   }

   private AsyncTaskPool createAsyncPool() {
      return new AsyncTaskPool(
         this,
         this.getConfig().getInt("async.core-threads", 1),
         this.getConfig().getInt("async.max-threads", 2),
         this.getConfig().getInt("async.queue-capacity", 128)
      );
   }

   private static Map<String, String> legacyCommandModules() {
      LinkedHashMap var0 = new LinkedHashMap();

      for (String var2 : List.of("titles", "title", "titleadmin")) {
         var0.put(var2, "titles");
      }

      for (String var5 : List.of("daily", "redeem", "redeemadmin")) {
         var0.put(var5, "activities");
      }

      for (String var6 : List.of("redpacket", "grab")) {
         var0.put(var6, "red-packet");
      }

      var0.put("warpmenu", "warp-menu");
      var0.put("bedrockshop", "bedrock-shop-form");
      var0.put("guildform", "bedrock-guild-form");
      var0.put("dogskin", "skin-sync");
      var0.put("rtp", "random-teleport");
      var0.put("rtpas", "random-teleport");
      var0.put("qrtp", "random-teleport");
      var0.put("vein", "survival-features");
      var0.put("resui", "survival-features");
      var0.put("restpui", "survival-features");
      var0.put("playershop", "player-shop-bridge");
      var0.put("qqstatus", "qq-bridge");
      return Map.copyOf(var0);
   }

   private static List<String> startsWith(List<String> var0, String var1) {
      String var2 = var1.toLowerCase(Locale.ROOT);
      return var0.stream().filter(var1x -> var1x.toLowerCase(Locale.ROOT).startsWith(var2)).sorted().toList();
   }

   public ConfigFiles configFiles() {
      return this.configFiles;
   }

   public LanguageService language() {
      return this.language;
   }

   public AsyncTaskPool asyncTasks() {
      return this.asyncTasks;
   }

   public CommonPulseScheduler commonPulse() {
      return this.commonPulse;
   }

   public MigrationService migration() {
      return this.migration;
   }

   public WarzoneContextBridge warzone() {
      return this.warzoneContext;
   }

   public AbstractModule module(String var1) {
      return this.modules == null ? null : this.modules.modules().get(var1);
   }

   @Override
   public void onDisable() {
      if (this.chunkMaintenance != null) this.chunkMaintenance.close();
      try {
         SpawnerLimiter.disable();
      } catch (RuntimeException | LinkageError var6) {
         this.getLogger().warning("[依赖隔离] SpawnerLimiter 已跳过此阶段：".concat(var6.toString()));
      }

      try {
         ExperienceMenus.disable();
      } catch (RuntimeException | LinkageError var5) {
         this.getLogger().warning("[依赖隔离] ExperienceMenus 已跳过此阶段：".concat(var5.toString()));
      }

      try {
         WarpWorldGuard.disable();
      } catch (RuntimeException | LinkageError var4) {
         this.getLogger().warning("[依赖隔离] WarpWorldGuard 已跳过此阶段：".concat(var4.toString()));
      }

      try {
         PersonalHomes.disable();
      } catch (RuntimeException | LinkageError var3) {
         this.getLogger().warning("[依赖隔离] PersonalHomes 已跳过此阶段：".concat(var3.toString()));
      }

      try {
         this.disableModulesBeforeYamlClose();
      } catch (Throwable var2) {
         BatchedYamlIO.close(this);
         throw var2;
      }

      BatchedYamlIO.close(this);
   }
}
