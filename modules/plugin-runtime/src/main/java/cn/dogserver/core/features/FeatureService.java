package cn.dogserver.core.features;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.ModuleTaskScope;
import cn.dogserver.core.config.ConfigurationDocument;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;

public abstract class FeatureService implements CommandExecutor, TabCompleter {
   private final ModuleTaskScope taskScope;
   private final Set<Listener> listeners = Collections.newSetFromMap(new IdentityHashMap<>());
   private final DogServerCore core;
   private final String legacyName;
   private final File dataFolder;
   private final File configFile;
   private final String unifiedConfigSection;
   private final AtomicLong configGeneration = new AtomicLong();
   private final AtomicBoolean configSaveScheduled = new AtomicBoolean();
   private final ConcurrentHashMap<String, AtomicLong> dataGenerations = new ConcurrentHashMap<>();
   private final ConcurrentHashMap<String, Object> dataWriteLocks = new ConcurrentHashMap<>();
   private volatile boolean enabled;
   private YamlConfiguration config;
   private String loadedSettings;

   public final ModuleTaskScope taskScope() {
      return this.taskScope;
   }

   public final void listen(Listener var1) {
      this.listeners.add(var1);
      this.core.getServer().getPluginManager().registerEvents(var1, this.core);
   }

   public final void releaseResources() {
      this.taskScope.close();
      this.listeners.forEach(HandlerList::unregisterAll);
      this.listeners.clear();
   }

   protected FeatureService(DogServerCore var1, String var2) {
      this(
         var1,
         var2,
         var1.getConfig().getInt("schema-version", 1) >= 2 ? "features." + featureId(var2) : null,
         var1.getConfig().getInt("schema-version", 1) >= 2 ? "data/" + featureId(var2) : "legacy/" + var2
      );
   }

   private static String featureId(String var0) {
      if ("DogTitles".equals(var0)) {
         return "titles";
      } else if ("DogActivities".equals(var0)) {
         return "activities";
      } else if ("DogRedPacket".equals(var0)) {
         return "red-packet";
      } else if ("DogServerFeatures".equals(var0)) {
         return "survival";
      } else if ("DogSkinSync".equals(var0)) {
         return "skins";
      } else if ("DogWarpMenu".equals(var0)) {
         return "warps";
      } else if ("DogPlayerShopBridge".equals(var0)) {
         return "player-shops";
      } else if ("BedrockEconomyShopForm".equals(var0)) {
         return "shop-form";
      } else if ("QQWhitelistBridge".equals(var0)) {
         return "qq";
      } else if ("BedrockGuildForm".equals(var0)) {
         return "guild";
      } else {
         throw new IllegalArgumentException(var0);
      }
   }

   private Set<String> stateKeys() {
      if (this.core.getConfig().getInt("schema-version", 1) < 2) {
         return Set.of();
      }

      return switch (this.legacyName) {
         case "DogTitles" -> Set.of("owned", "selected", "admin-grants", "migrations");
         case "DogActivities" -> Set.of("players", "codes");
         case "DogRedPacket" -> Set.of("active");
         case "DogServerFeatures" -> Set.of("players");
         default -> Set.of();
      };
   }

   private Map<String, String> contentFiles() {
      return switch (this.legacyName) {
         case "DogTitles" -> Map.of("titles", "titles.yml");
         case "DogActivities" -> Map.of();
         case "BedrockEconomyShopForm" -> Map.of("official-shop.items", "items.yml");
         default -> Map.of();
      };
   }

   protected FeatureService(DogServerCore var1, String var2, String var3, String var4) {
      this.core = var1;
      this.taskScope = new ModuleTaskScope(var1);
      this.legacyName = var2;
      this.unifiedConfigSection = var3;
      this.dataFolder = new File(var1.getDataFolder(), var4);
      this.configFile = new File(this.dataFolder, "config.yml");
   }

   public final DogServerCore core() {
      return this.core;
   }

   public final String legacyName() {
      return this.legacyName;
   }

   public final void setModuleEnabled(boolean var1) {
      this.enabled = var1;
   }

   public final void flushConfig() {
      if (this.config != null) {
         this.configSaveScheduled.set(false);
         this.configGeneration.incrementAndGet();
         if (this.unifiedConfigSection != null) {
            this.persistUnified(true);
         } else {
            this.writeYaml(this.configFile, this.config.saveToString());
         }
      }
   }

   protected final void saveYamlAsync(YamlConfiguration var1, File var2, String var3) {
      if (var1 != null && var2 != null) {
         String var4 = var2.getAbsolutePath();
         AtomicLong var5 = this.dataGenerations.computeIfAbsent(var4, var0 -> new AtomicLong());
         long var6 = var5.incrementAndGet();
         String var8 = var1.saveToString();
         this.core.asyncTasks().runIo(var3, () -> this.writeYamlIfCurrent(var2, var8, var5, var6));
      }
   }

   protected final void saveYamlNow(YamlConfiguration var1, File var2) {
      if (var1 != null && var2 != null) {
         String var3 = var2.getAbsolutePath();
         this.dataGenerations.computeIfAbsent(var3, var0 -> new AtomicLong()).incrementAndGet();
         synchronized (this.dataWriteLocks.computeIfAbsent(var3, var0 -> new Object())) {
            this.writeYaml(var2, var1.saveToString());
         }
      }
   }

   protected final void importLegacyFolderIfEmpty(String var1) {
      if (this.core.getConfig().getInt("schema-version", 1) < 2) {
         if (this.dataFolder.exists()) {
            File[] var2 = this.dataFolder.listFiles();
            if (var2 != null && var2.length > 0) {
               return;
            }
         }

         File var9 = new File(this.core.getDataFolder().getParentFile(), var1);
         if (var9.isDirectory() && !var9.equals(this.dataFolder)) {
            try (Stream<java.nio.file.Path> var3 = Files.walk(var9.toPath())) {
               var3.forEach(var2x -> {
                  try {
                     Path var3x = (Path) (var9.toPath().relativize(var2x));
                     Path var4 = this.dataFolder.toPath().resolve(var3x);
                     if (Files.isDirectory(var2x)) {
                        Files.createDirectories(var4);
                     } else if (!Files.exists(var4)) {
                        Files.createDirectories(var4.getParent());
                        Files.copy(var2x, var4);
                     }
                  } catch (IOException var5) {
                     throw new IllegalStateException(var5);
                  }
               });
               this.getLogger().info("已保留原目录并导入 " + var1 + " 数据到 DogServerCore/legacy/" + this.legacyName);
            } catch (IOException | IllegalStateException var8) {
               throw new IllegalStateException("导入旧插件数据失败: " + var9, var8);
            }
         }
      }
   }

   protected final void importLegacyConfigToUnifiedSection(String var1) {
      if (this.unifiedConfigSection != null && !this.core.getConfig().contains(this.unifiedConfigSection, true)) {
         File var2 = this.core.getDataFolder().getParentFile();
         File[] var3 = new File[]{new File(this.core.getDataFolder(), "legacy/" + var1 + "/config.yml"), new File(var2, var1 + "/config.yml")};

         for (File var7 : var3) {
            if (var7.isFile()) {
               YamlConfiguration var8 = YamlConfiguration.loadConfiguration(var7);
               this.config = new YamlConfiguration();
               copyLeafValues(var8, this.config, "");
               this.writeUnifiedConfig();
               this.getLogger().info("[配置迁移] 已将 " + var7.getPath() + " 导入 DogServerCore/config.yml -> " + this.unifiedConfigSection);
               return;
            }
         }
      }
   }

   protected final void importLegacyDataFiles(String var1, String... var2) {
      if (this.dataFolder.exists()) {
         File[] var3 = this.dataFolder.listFiles();
         if (var3 != null && var3.length > 0) {
            return;
         }
      }

      File var16 = this.core.getDataFolder().getParentFile();
      File[] var4 = new File[]{new File(this.core.getDataFolder(), "legacy/" + var1), new File(var16, var1)};

      for (File var8 : var4) {
         if (var8.isDirectory()) {
            try {
               Files.createDirectories(this.dataFolder.toPath());

               for (String var12 : var2) {
                  File var13 = new File(var8, var12);
                  File var14 = new File(this.dataFolder, var12);
                  if (var13.isFile() && !var14.exists()) {
                     Files.copy(var13.toPath(), var14.toPath());
                  }
               }

               this.getLogger().info("[数据迁移] 已将 " + var1 + " 的运行数据导入 DogServerCore/data/qrtp");
               return;
            } catch (IOException var15) {
               throw new IllegalStateException("导入旧模块数据失败: " + var8, var15);
            }
         }
      }
   }

   public final File getDataFolder() {
      return this.dataFolder;
   }

   public final PluginMeta getPluginMeta() {
      return this.core.getPluginMeta();
   }

   public final FileConfiguration getConfig() {
      if (this.config == null) {
         this.reloadConfig();
      }

      return this.config;
   }

   public final InputStream getResource(String var1) {
      return this.core.getResource("legacy/" + this.legacyName + "/" + var1);
   }

   public final void saveConfig() {
      if (this.config != null && this.configSaveScheduled.compareAndSet(false, true)) {
         this.taskScope.later(() -> {
            this.configSaveScheduled.set(false);
            if (this.config != null && this.enabled) {
               long var1 = this.configGeneration.incrementAndGet();
               if (this.unifiedConfigSection != null) {
                  this.persistUnified(false);
               } else {
                  String var3 = this.config.saveToString();
                  this.core.asyncTasks().runIo("legacy-config-" + this.legacyName, () -> {
                     if (var1 == this.configGeneration.get()) {
                        this.writeYaml(this.configFile, var3);
                     }
                  });
               }
            }
         }, 20L);
      }
   }

   public final void saveDefaultConfig() {
      if (this.unifiedConfigSection != null) {
         if (!this.core.getConfig().contains(this.unifiedConfigSection, true)) {
            try (InputStream var1 = this.getResource("config.yml")) {
               if (var1 != null) {
                  this.config = YamlConfiguration.loadConfiguration(new InputStreamReader(var1, StandardCharsets.UTF_8));
                  this.writeUnifiedConfig();
               }
            } catch (IOException var6) {
               throw new IllegalStateException("读取内置配置失败: " + this.legacyName, var6);
            }
         }
      } else if (!this.configFile.isFile()) {
         this.saveResource("config.yml", false);
      }

      this.reloadConfig();
   }

   public final void saveResource(String var1, boolean var2) {
      String var3 = var1.replace('\\', '/');

      try (InputStream var4 = this.getResource(var3)) {
         if (var4 == null) {
            throw new IllegalArgumentException("找不到内置资源: " + var3);
         }

         File var5 = new File(this.dataFolder, var3);
         if (!var5.exists() || var2) {
            Files.createDirectories(var5.toPath().getParent());
            Files.copy(var4, var5.toPath(), StandardCopyOption.REPLACE_EXISTING);
         }
      } catch (IOException var9) {
         throw new IllegalStateException("保存内置资源失败: " + var3, var9);
      }
   }

   public final void reloadConfig() {
      if (this.unifiedConfigSection != null) {
         if (this.core.getConfig().getInt("schema-version", 1) < 2) {
            this.core.reloadConfig();
         }

         this.config = new YamlConfiguration();
         ConfigurationSection var1 = this.core.getConfig().getConfigurationSection(this.unifiedConfigSection);
         if (var1 != null) {
            copyLeafValues(var1, this.config, "");
         }

         if (!this.stateKeys().isEmpty()) {
            File var2 = new File(this.dataFolder, "state.yml");
            if (var2.isFile()) {
               try {
                  YamlConfiguration var3 = ConfigurationDocument.read(var2.toPath());

                  for (String var5 : var3.getKeys(false)) {
                     if (!this.stateKeys().contains(var5)) {
                        throw new IllegalStateException("未知运行状态字段: " + this.legacyName + "/" + var5);
                     }
                  }

                  ConfigurationDocument.copy(var3, this.config);
               } catch (IOException var10) {
                  throw new IllegalStateException("运行数据不可读，已停止该模块以保护原数据: " + this.legacyName, var10);
               }
            }
         }

         for (Entry var17 : this.contentFiles().entrySet()) {
            File var20 = new File(this.dataFolder, (String)var17.getValue());
            if (var20.isFile()) {
               try {
                  YamlConfiguration var21 = ConfigurationDocument.read(var20.toPath());
                  if (!var21.contains((String)var17.getKey())) {
                     throw new IllegalStateException("缺少内容根节点 " + (String)var17.getKey());
                  }

                  copyPath(var21, (String)var17.getKey(), this.config);
               } catch (IOException var7) {
                  throw new IllegalStateException("内容数据不可读，已停止该模块以保护原数据: " + var20, var7);
               }
            }
         }
      } else {
         this.config = YamlConfiguration.loadConfiguration(this.configFile);
      }

      try (InputStream var11 = this.getResource("config.yml")) {
         if (var11 != null) {
            YamlConfiguration var14 = YamlConfiguration.loadConfiguration(new InputStreamReader(var11, StandardCharsets.UTF_8));
            this.config.setDefaults(var14);
         }
      } catch (IOException var9) {
         this.getLogger().warning("读取 " + this.legacyName + " 默认配置失败: " + var9.getMessage());
      }

      if (this.unifiedConfigSection != null) {
         YamlConfiguration var12 = ConfigurationDocument.cloneYaml(this.config);

         for (String var18 : this.stateKeys()) {
            var12.set(var18, null);
         }

         for (String var19 : this.contentFiles().keySet()) {
            var12.set(var19, null);
         }

         this.loadedSettings = var12.saveToString();
      }
   }

   private void writeUnifiedConfig() {
      this.persistUnified(true);
   }

   private void persistUnified(boolean var1) {
      if (this.unifiedConfigSection != null && this.config != null) {
         YamlConfiguration var2 = ConfigurationDocument.cloneYaml(this.config);
         YamlConfiguration var3 = new YamlConfiguration();

         for (String var5 : this.stateKeys()) {
            if (var2.contains(var5)) {
               ConfigurationSection var6 = var2.getConfigurationSection(var5);
               if (var6 != null) {
                  ConfigurationDocument.copy(var6, var3.createSection(var5));
               } else {
                  var3.set(var5, var2.get(var5));
               }

               var2.set(var5, null);
            }
         }

         for (Entry var10 : this.contentFiles().entrySet()) {
            if (var2.contains((String)var10.getKey())) {
               YamlConfiguration var12 = new YamlConfiguration();
               copyPath(var2, (String)var10.getKey(), var12);
               var2.set((String)var10.getKey(), null);
               File var7 = new File(this.dataFolder, (String)var10.getValue());
               if (var1) {
                  this.saveYamlNow(var12, var7);
               } else {
                  this.saveYamlAsync(var12, var7, "content-" + this.legacyName);
               }
            }
         }

         String var9 = var2.saveToString();
         if (!this.core.isReloadingModules() && (this.loadedSettings == null || !this.loadedSettings.equals(var9))) {
            this.core.getConfig().set(this.unifiedConfigSection, null);
            ConfigurationDocument.copy(var2, this.core.getConfig().createSection(this.unifiedConfigSection));
            this.core.saveConfig();
            this.loadedSettings = var9;
         }

         if (!this.stateKeys().isEmpty()) {
            File var11 = new File(this.dataFolder, "state.yml");
            if (var1) {
               this.saveYamlNow(var3, var11);
            } else {
               this.saveYamlAsync(var3, var11, "state-" + this.legacyName);
            }
         }
      }
   }

   private static void copyPath(ConfigurationSection var0, String var1, ConfigurationSection var2) {
      ConfigurationSection var3 = var0.getConfigurationSection(var1);
      if (var3 != null) {
         ConfigurationDocument.copy(var3, var2.createSection(var1));
      } else {
         var2.set(var1, var0.get(var1));
      }
   }

   private static void copyLeafValues(ConfigurationSection var0, ConfigurationSection var1, String var2) {
      if (var2.isEmpty()) {
         ConfigurationDocument.copy(var0, var1);
      } else {
         for (Entry var4 : var0.getValues(false).entrySet()) {
            String var5 = var2.isEmpty() ? (String)var4.getKey() : var2 + "." + (String)var4.getKey();
            if (var4.getValue() instanceof ConfigurationSection var6) {
               copyLeafValues(var6, var1, var5);
            } else {
               var1.set(var5, var4.getValue());
            }
         }
      }
   }

   public final Server getServer() {
      return this.core.getServer();
   }

   public final boolean isEnabled() {
      return this.enabled;
   }

   public void onDisable() {
   }

   public void onEnable() {
   }

   public final Logger getLogger() {
      return this.core.getLogger();
   }

   public final PluginCommand getCommand(String var1) {
      return this.core.getCommand(var1);
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      return false;
   }

   @Override
   public List<String> onTabComplete(CommandSender var1, Command var2, String var3, String[] var4) {
      return List.of();
   }

   private void writeYaml(File var1, String var2) {
      try {
         Files.createDirectories(var1.toPath().getParent());
         File var3 = new File(var1.getParentFile(), var1.getName() + ".tmp");
         File var4 = new File(var1.getParentFile(), var1.getName() + ".bak");
         FileOutputStream var5 = new FileOutputStream(var3);

         try {
            var5.write(var2.getBytes(StandardCharsets.UTF_8));
            var5.getFD().sync();
         } catch (Throwable var10) {
            try {
               var5.close();
            } catch (Throwable var8) {
               var10.addSuppressed(var8);
            }

            throw var10;
         }

         var5.close();
         if (var1.isFile() && var1.length() > 0L) {
            Files.copy(var1.toPath(), var4.toPath(), StandardCopyOption.REPLACE_EXISTING);
         }

         try {
            Files.move(var3.toPath(), var1.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         } catch (IOException var9) {
            Files.move(var3.toPath(), var1.toPath(), StandardCopyOption.REPLACE_EXISTING);
         }
      } catch (IOException var11) {
         this.getLogger().severe("保存 " + this.legacyName + " 数据失败: " + var11.getMessage());
      }
   }

   private void writeYamlIfCurrent(File var1, String var2, AtomicLong var3, long var4) {
      String var6 = var1.getAbsolutePath();
      synchronized (this.dataWriteLocks.computeIfAbsent(var6, var0 -> new Object())) {
         if (var4 == var3.get()) {
            this.writeYaml(var1, var2);
         }
      }
   }
}
