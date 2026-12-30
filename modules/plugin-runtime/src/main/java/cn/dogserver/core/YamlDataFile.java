package cn.dogserver.core;

import cn.dogserver.core.config.ConfigurationDocument;
import cn.dogserver.core.io.BatchedYamlIO;
import java.io.File;
import java.io.IOException;
import org.bukkit.configuration.file.YamlConfiguration;

public final class YamlDataFile {
   private final DogServerCore plugin;
   private final File file;
   private YamlConfiguration data;

   public YamlDataFile(DogServerCore var1, File var2) {
      this.plugin = var1;
      this.file = var2;
      this.data = this.readStrict();
   }

   public YamlConfiguration data() {
      return this.data;
   }

   public File file() {
      return this.file;
   }

   public void reload() {
      this.data = this.readStrict();
   }

   private YamlConfiguration readStrict() {
      if (!this.file.exists()) {
         return new YamlConfiguration();
      }

      try {
         return ConfigurationDocument.read(this.file.toPath());
      } catch (IOException var2) {
         throw new IllegalStateException("数据文件不可读，禁止按空数据继续保存: " + this.file.getName());
      }
   }

   public void saveAsync(String var1) {
      BatchedYamlIO.save(this.plugin, this.file, this.data);
   }

   public void saveNow() {
      BatchedYamlIO.saveUnchecked(this.plugin, this.file, this.data);
   }
}
