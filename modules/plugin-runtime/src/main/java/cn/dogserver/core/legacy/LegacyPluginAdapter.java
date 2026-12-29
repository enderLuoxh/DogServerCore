package cn.dogserver.core.legacy;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.io.LegacyYamlBridge;
import io.papermc.paper.plugin.configuration.PluginMeta;
import io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.HandlerList;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginBase;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginLoader;
import org.jetbrains.annotations.Nullable;

public abstract class LegacyPluginAdapter extends PluginBase {
   private final DogServerCore core;
   private final String legacyName;
   private final File dataFolder;
   private final File configFile;
   private final String unifiedConfigSection;
   private final Map<String, String> splitConfigFiles;
   private final AtomicLong configGeneration = new AtomicLong();
   private final AtomicBoolean configSaveScheduled = new AtomicBoolean();
   private final ConcurrentHashMap<String, AtomicLong> dataGenerations = new ConcurrentHashMap<>();
   private final ConcurrentHashMap<String, Object> dataWriteLocks = new ConcurrentHashMap<>();
   private volatile boolean enabled;
   private volatile boolean naggable = true;
   private YamlConfiguration config;

   protected LegacyPluginAdapter(DogServerCore var1, String var2) {
      this(var1, var2, null, "data/" + var2.toLowerCase(), Map.of());
   }

   protected LegacyPluginAdapter(DogServerCore var1, String var2, String var3, String var4) {
      this(var1, var2, var3, var4, Map.of());
   }

   protected LegacyPluginAdapter(DogServerCore var1, String var2, String var3, String var4, Map<String, String> var5) {
      this.core = var1;
      this.legacyName = var2;
      this.unifiedConfigSection = var3;
      this.dataFolder = new File(var1.getDataFolder(), var4);
      this.configFile = new File(this.dataFolder, "config.yml");
      this.splitConfigFiles = Map.copyOf(var5);
   }

   public final DogServerCore core() {
      return this.core;
   }

   public final String legacyName() {
      return this.legacyName;
   }

   protected final void cancelOwnTasks() {
      // Legacy delegates share Core's Bukkit plugin name; cancel by identity, not plugin equality.
      for (var task : getServer().getScheduler().getPendingTasks()) {
         if (task.getOwner() == this) task.cancel();
      }
   }

   final void unregisterOwnListeners() {
      for (var list : HandlerList.getHandlerLists()) {
         for (var listener : list.getRegisteredListeners()) {
            if (listener.getPlugin() == this) list.unregister(listener);
         }
      }
   }

   public final void setModuleEnabled(boolean var1) {
      this.enabled = var1;
   }

   public final void flushConfig() {
      if (this.config != null && this.persistConfigOnDisable()) {
         this.configSaveScheduled.set(false);
         this.configGeneration.incrementAndGet();
         this.persistConfig();
      }
   }

   protected boolean persistConfigOnDisable() {
      return true;
   }

   final void flushBeforeReplacement() {
      if (config == null || !persistConfigOnDisable()) return;
      if (core.isEnabled()) {
         // Invalidate queued snapshots and serialize with an active writer, without waiting for a Bukkit tick.
         flushConfigNow();
      } else {
         flushConfig();
      }
   }

   protected final void flushConfigNow() {
      if (this.config != null) {
         this.configSaveScheduled.set(false);
         this.configGeneration.incrementAndGet();
         this.persistConfig(true);
      }
   }

   private void saveYamlAsyncBeforeBatch(YamlConfiguration var1, File var2, String var3) {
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
         } catch (IOException | IllegalStateException var8) {
            throw new IllegalStateException("导入旧插件数据失败: " + var9, var8);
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
      File var3 = this.core.getDataFolder().getParentFile();
      File[] var4 = new File[]{new File(this.core.getDataFolder(), "legacy/" + var1), new File(var3, var1)};

      try {
         Files.createDirectories(this.dataFolder.toPath());

         for (String var8 : var2) {
            File var9 = new File(this.dataFolder, var8);
            if (!var9.isFile() || var9.length() <= 0L) {
               for (File var13 : var4) {
                  File var14 = new File(var13, var8);
                  if (var14.isFile() && var14.length() > 0L) {
                     Files.copy(var14.toPath(), var9.toPath(), StandardCopyOption.REPLACE_EXISTING);
                     break;
                  }
               }
            }
         }
      } catch (IOException var15) {
         throw new IllegalStateException("导入旧模块数据失败: " + var1, var15);
      }
   }

   @Override
   public final File getDataFolder() {
      return this.dataFolder;
   }

   @Override
   public final PluginDescriptionFile getDescription() {
      return this.core.getDescription();
   }

   @Override
   public final PluginMeta getPluginMeta() {
      return this.core.getPluginMeta();
   }

   @Override
   public final FileConfiguration getConfig() {
      if (this.config == null) {
         this.reloadConfig();
      }

      return this.config;
   }

   @Override
   public final InputStream getResource(String var1) {
      return this.core.getResource("legacy/" + this.legacyName + "/" + var1);
   }

   @Override
   public final void saveConfig() {
      if (this.config != null && this.configSaveScheduled.compareAndSet(false, true)) {
         this.core.getServer().getScheduler().runTaskLater(this, () -> {
            this.configSaveScheduled.set(false);
            if (this.config != null && this.enabled) {
               long var1 = this.configGeneration.incrementAndGet();
               this.persistConfig();
            }
         }, 20L);
      }
   }

   @Override
   public final void saveDefaultConfig() {
      if (!this.splitConfigFiles.isEmpty()) {
         this.reloadConfig();
         this.persistConfig();
      } else {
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
   }

   @Override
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

   @Override
   public final void reloadConfig() {
      if (this.unifiedConfigSection != null) {
         this.core.reloadConfig();
         this.config = new YamlConfiguration();
         ConfigurationSection var1 = this.core.getConfig().getConfigurationSection(this.unifiedConfigSection);
         if (var1 != null) {
            copyLeafValues(var1, this.config, "");
         }
      } else {
         this.config = YamlConfiguration.loadConfiguration(this.configFile);
      }

      for (String var2 : new LinkedHashSet<>(this.splitConfigFiles.values())) {
         File var3 = new File(this.dataFolder, var2);
         if (var3.isFile()) {
            YamlConfiguration var4 = YamlConfiguration.loadConfiguration(var3);

            for (Entry var6 : this.splitConfigFiles.entrySet()) {
               if (((String)var6.getValue()).equals(var2)) {
                  copyRoute(var4, this.config, (String)var6.getKey());
               }
            }
         }
      }

      if (!this.splitConfigFiles.isEmpty()) {
         this.loadOldCombinedConfig();
      }

      try (InputStream var11 = this.getResource("config.yml")) {
         if (var11 != null) {
            YamlConfiguration var12 = YamlConfiguration.loadConfiguration(new InputStreamReader(var11, StandardCharsets.UTF_8));
            this.config.setDefaults(var12);
         }
      } catch (IOException var9) {
         this.getLogger().warning("读取 " + this.legacyName + " 默认配置失败: " + var9.getMessage());
      }
   }

   private void writeUnifiedConfig() {
      if (this.unifiedConfigSection != null && this.config != null) {
         for (String var2 : this.splitConfigFiles.keySet()) {
            this.core.getConfig().set(this.unifiedConfigSection + "." + var2, null);
         }

         for (String var4 : this.config.getKeys(true)) {
            if (!this.config.isConfigurationSection(var4) && !this.isSplitKey(var4)) {
               this.core.getConfig().set(this.unifiedConfigSection + "." + var4, this.config.get(var4));
            }
         }

         this.core.saveConfig();
      }
   }

   private void persistConfig() {
      this.persistConfig(false);
   }

   private void persistConfig(boolean var1) {
      persistConfig(var1, null);
   }

   /** Commit just the routed document. Leave unrelated configuration edits and scheduled saves alone. */
   protected final void flushSplitNow(String fileName) {
      if (config == null || !splitConfigFiles.containsValue(fileName)) throw new IllegalStateException("Unknown split file: " + fileName);
      persistConfig(true, fileName);
   }

   private void persistConfig(boolean var1, String onlyFile) {
      if (this.config != null) {
         LinkedHashMap var2 = new LinkedHashMap();

         for (Entry var4 : this.splitConfigFiles.entrySet()) {
            if (onlyFile != null && !onlyFile.equals(var4.getValue())) continue;
            YamlConfiguration var5 = (YamlConfiguration) (var2.computeIfAbsent((String)var4.getValue(), var0 -> new YamlConfiguration()));
            Object var6 = this.config.get((String)var4.getKey());
            if (var6 instanceof ConfigurationSection var7) {
               copyLeafValues(var7, var5, (String)var4.getKey());
            } else if (var6 != null) {
               var5.set((String)var4.getKey(), var6);
            }
         }

         for (Entry var10 : (java.lang.Iterable<Entry>) var2.entrySet()) {
            File var12 = new File(this.dataFolder, (String)var10.getKey());
            if (var1) {
               this.saveYamlNow((YamlConfiguration)var10.getValue(), var12);
            } else {
               this.saveYamlAsync((YamlConfiguration)var10.getValue(), var12, "module-config-" + this.legacyName + "-" + (String)var10.getKey());
            }
         }

         if (onlyFile != null) return;
         if (this.unifiedConfigSection != null) {
            this.writeUnifiedConfig();
         } else {
            YamlConfiguration var9 = new YamlConfiguration();

            for (String var13 : this.config.getKeys(true)) {
               if (!this.config.isConfigurationSection(var13) && !this.isSplitKey(var13)) {
                  var9.set(var13, this.config.get(var13));
               }
            }

            if (!var9.getKeys(false).isEmpty()) {
               if (var1) {
                  this.saveYamlNow(var9, this.configFile);
               } else {
                  this.saveYamlAsync(var9, this.configFile, "module-config-" + this.legacyName);
               }
            }
         }
      }
   }

   private boolean isSplitKey(String var1) {
      for (String var3 : this.splitConfigFiles.keySet()) {
         if (var1.equals(var3) || var1.startsWith(var3 + ".")) {
            return true;
         }
      }

      return false;
   }

   private void loadOldCombinedConfig() {
      File var1 = this.core.getDataFolder().getParentFile();
      File[] var2 = new File[]{
         new File(this.core.getDataFolder(), "legacy/" + this.legacyName + "/config.yml"), new File(var1, this.legacyName + "/config.yml")
      };

      for (File var6 : var2) {
         if (var6.isFile() && var6.length() > 0L) {
            YamlConfiguration var7 = YamlConfiguration.loadConfiguration(var6);

            for (String var9 : this.splitConfigFiles.keySet()) {
               if (!this.config.contains(var9, true) && var7.contains(var9, true)) {
                  Object var10 = var7.get(var9);
                  if (var10 instanceof ConfigurationSection var11) {
                     copyLeafValues(var11, this.config, var9);
                  } else {
                     this.config.set(var9, var10);
                  }
               }
            }

            return;
         }
      }
   }

   private static void copyRoute(ConfigurationSection var0, ConfigurationSection var1, String var2) {
      Object var3 = var0.get(var2);
      if (var3 instanceof ConfigurationSection var4) {
         copyLeafValues(var4, var1, var2);
      } else if (var3 != null) {
         var1.set(var2, var3);
      }
   }

   private static void copyLeafValues(ConfigurationSection var0, ConfigurationSection var1, String var2) {
      for (Entry var4 : var0.getValues(false).entrySet()) {
         String var5 = var2.isEmpty() ? (String)var4.getKey() : var2 + "." + (String)var4.getKey();
         if (var4.getValue() instanceof ConfigurationSection var6) {
            copyLeafValues(var6, var1, var5);
         } else {
            var1.set(var5, var4.getValue());
         }
      }
   }

   @Override
   public final PluginLoader getPluginLoader() {
      return this.core.getPluginLoader();
   }

   @Override
   public final Server getServer() {
      return this.core.getServer();
   }

   @Override
   public final boolean isEnabled() {
      return this.enabled;
   }

   @Override
   public void onDisable() {
   }

   @Override
   public void onLoad() {
   }

   @Override
   public void onEnable() {
   }

   @Override
   public final boolean isNaggable() {
      return this.naggable;
   }

   @Override
   public final void setNaggable(boolean var1) {
      this.naggable = var1;
   }

   @Nullable
   @Override
   public final ChunkGenerator getDefaultWorldGenerator(String var1, @Nullable String var2) {
      return null;
   }

   @Nullable
   @Override
   public final BiomeProvider getDefaultBiomeProvider(String var1, @Nullable String var2) {
      return null;
   }

   @Override
   public final Logger getLogger() {
      return this.core.getLogger();
   }

   @Override
   public final LifecycleEventManager<Plugin> getLifecycleManager() {
      return this.core.getLifecycleManager();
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
         throw new IllegalStateException("保存 " + this.legacyName + " 数据失败: " + var1, var11);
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

   protected final void saveYamlAsync(YamlConfiguration var1, File var2, String var3) {
      if (Bukkit.isPrimaryThread()) {
         LegacyYamlBridge.save(this, var1, var2, var3);
      } else {
         this.saveYamlAsyncBeforeBatch(var1, var2, var3);
      }
   }
}
