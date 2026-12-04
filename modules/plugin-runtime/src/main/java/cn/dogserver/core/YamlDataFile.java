package cn.dogserver.core;

import cn.dogserver.core.config.ConfigurationDocument;
import cn.dogserver.core.io.BatchedYamlIO;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.configuration.file.YamlConfiguration;

public final class YamlDataFile {
   private final DogServerCore plugin;
   private final File file;
   private final AtomicLong generation = new AtomicLong();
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

   private synchronized void writeIfCurrent(String var1, long var2) {
      if (var2 == this.generation.get()) {
         this.writeLocked(var1);
      }
   }

   private synchronized void write(String var1) {
      this.writeLocked(var1);
   }

   private void writeLocked(String var1) {
      try {
         Files.createDirectories(this.file.toPath().getParent());
         File var2 = new File(this.file.getParentFile(), this.file.getName() + ".tmp");
         Files.writeString(var2.toPath(), var1, StandardCharsets.UTF_8);

         try {
            Files.move(var2.toPath(), this.file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         } catch (AtomicMoveNotSupportedException var4) {
            Files.move(var2.toPath(), this.file.toPath(), StandardCopyOption.REPLACE_EXISTING);
         }
      } catch (IOException var5) {
         this.plugin.getLogger().severe("保存数据 " + this.file.getName() + " 失败: " + var5.getMessage());
      }
   }
}
