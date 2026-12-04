package cn.dogserver.core;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.bukkit.configuration.file.YamlConfiguration;

public final class MigrationService {
   private final DogServerCore plugin;
   private final File dataDirectory;
   private final File backupDirectory;

   MigrationService(DogServerCore var1) {
      this.plugin = var1;
      this.dataDirectory = new File(var1.getDataFolder(), "data");
      this.backupDirectory = new File(this.dataDirectory, "migration/original");
      this.dataDirectory.mkdirs();
      this.backupDirectory.mkdirs();
   }

   public File dataFile(String var1) {
      return new File(this.dataDirectory, var1);
   }

   public File pluginDirectory(String var1) {
      return new File(this.plugin.getDataFolder().getParentFile(), var1);
   }

   public File markerFile(String var1) {
      File var2 = new File(this.dataDirectory, "migration/" + var1 + ".done");
      File var3 = new File(this.plugin.getDataFolder(), "migration/" + var1 + ".done");
      if (!var2.exists() && var3.isFile()) {
         try {
            var2.getParentFile().mkdirs();
            Files.copy(var3.toPath(), var2.toPath(), StandardCopyOption.REPLACE_EXISTING);
         } catch (IOException var5) {
            throw new IllegalStateException("迁移旧标记失败: " + var1, var5);
         }
      }

      return var2;
   }

   public void markDone(String var1, String var2) {
      File var3 = this.markerFile(var1);

      try {
         var3.getParentFile().mkdirs();
         Files.writeString(var3.toPath(), var2);
      } catch (IOException var5) {
         throw new IllegalStateException("写入迁移标记失败: " + var1, var5);
      }
   }

   public File importLegacyData(String var1, String var2, String var3) {
      File var4 = this.dataFile(var3);
      if (!var4.exists() && this.plugin.getConfig().getBoolean("migration.auto-import", true)) {
         File var5 = new File(this.plugin.getDataFolder().getParentFile(), var1 + "/" + var2);
         if (!var5.isFile()) {
            return var4;
         }

         try {
            File var6 = new File(this.backupDirectory, var1 + "-" + var2);
            Files.copy(var5.toPath(), var6.toPath(), StandardCopyOption.REPLACE_EXISTING);
            Files.copy(var5.toPath(), var4.toPath(), StandardCopyOption.REPLACE_EXISTING);
            this.plugin.getLogger().info("已只读迁移旧数据: " + var5.getPath() + " -> " + var4.getPath());
            return var4;
         } catch (IOException var7) {
            throw new IllegalStateException("迁移旧数据失败: " + var5.getPath(), var7);
         }
      } else {
         return var4;
      }
   }

   public YamlConfiguration importLegacyConfig(String var1, String var2, String var3, String var4) {
      YamlConfiguration var5 = this.plugin.configFiles().module(var2);
      File var6 = this.markerFile(var4);
      if (!var6.exists() && this.plugin.getConfig().getBoolean("migration.auto-import", true)) {
         File var7 = new File(this.plugin.getDataFolder().getParentFile(), var1 + "/config.yml");
         if (!var7.isFile()) {
            return var5;
         }

         YamlConfiguration var8 = YamlConfiguration.loadConfiguration(var7);

         for (String var10 : var8.getKeys(true)) {
            if (!var8.isConfigurationSection(var10)) {
               var5.set(var3 + "." + var10, var8.get(var10));
            }
         }

         try {
            this.plugin.configFiles().save(var2);
            File var12 = new File(this.backupDirectory, var1 + "-config.yml");
            Files.copy(var7.toPath(), var12.toPath(), StandardCopyOption.REPLACE_EXISTING);
            var6.getParentFile().mkdirs();
            Files.writeString(var6.toPath(), "imported-from=" + var7.getPath());
            return var5;
         } catch (IOException var11) {
            throw new IllegalStateException("迁移旧配置失败: " + var7.getPath(), var11);
         }
      } else {
         return var5;
      }
   }
}
