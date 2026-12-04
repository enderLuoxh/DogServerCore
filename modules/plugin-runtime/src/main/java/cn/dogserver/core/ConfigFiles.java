package cn.dogserver.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

public final class ConfigFiles {
   private final DogServerCore plugin;
   private final Map<String, YamlConfiguration> loaded = new HashMap<>();

   ConfigFiles(DogServerCore var1) {
      this.plugin = var1;

      for (String var3 : List.of("gameplay", "protection", "bedrock", "economy", "maintenance")) {
         this.module(var3);
      }
   }

   public YamlConfiguration module(String var1) {
      return this.loaded.computeIfAbsent(var1, this::load);
   }

   public void reload() {
      this.loaded.clear();
   }

   public synchronized void save(String var1) throws IOException {
      YamlConfiguration var2 = this.loaded.get(var1);
      if (var2 != null) {
         String var3 = "settings." + var1;
         this.plugin.getConfig().set(var3, null);
         copyLeaves(var2, this.plugin.getConfig(), var3);
         this.plugin.saveConfig();
      }
   }

   private YamlConfiguration load(String var1) {
      YamlConfiguration var2 = new YamlConfiguration();
      ConfigurationSection var3 = this.plugin.getConfig().getConfigurationSection("settings." + var1);
      if (var3 != null) {
         copyLeaves(var3, var2, "");
      }

      try (InputStream var4 = this.plugin.getResource("modules/" + var1 + ".yml")) {
         if (var4 != null) {
            YamlConfiguration var5 = YamlConfiguration.loadConfiguration(new InputStreamReader(var4, StandardCharsets.UTF_8));
            var2.setDefaults(var5);
         }

         return var2;
      } catch (IOException var9) {
         throw new IllegalStateException("读取模块默认配置失败: " + var1, var9);
      }
   }

   private static void copyLeaves(ConfigurationSection var0, ConfigurationSection var1, String var2) {
      for (Entry var4 : var0.getValues(false).entrySet()) {
         String var5 = var2.isEmpty() ? (String)var4.getKey() : var2 + "." + (String)var4.getKey();
         if (var4.getValue() instanceof ConfigurationSection var6) {
            copyLeaves(var6, var1, var5);
         } else {
            var1.set(var5, var4.getValue());
         }
      }
   }
}
