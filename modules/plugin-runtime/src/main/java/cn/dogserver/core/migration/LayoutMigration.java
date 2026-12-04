package cn.dogserver.core.migration;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

public final class LayoutMigration {
   private final Path input;
   private final Path output;
   private final YamlConfiguration unified = new YamlConfiguration();
   private final List<String> manifest = new ArrayList<>();
   private final Set<Path> handled = new HashSet<>();
   private int copied;
   private int configurations;
   private static final Map<String, String> MODULES = Map.ofEntries(
      Map.entry("DogTitles", "titles"),
      Map.entry("DogActivities", "activities"),
      Map.entry("DogRedPacket", "red-packet"),
      Map.entry("DogServerFeatures", "survival"),
      Map.entry("DogSkinSync", "skins"),
      Map.entry("DogWarpMenu", "warps"),
      Map.entry("DogPlayerShopBridge", "player-shops"),
      Map.entry("BedrockEconomyShopForm", "shop-form"),
      Map.entry("BedrockGuildForm", "guild"),
      Map.entry("qRTP", "random-teleport")
   );
   private static final Map<String, Set<String>> STATE_KEYS = Map.of(
      "DogTitles",
      Set.of("owned", "selected", "admin-grants", "migrations"),
      "DogActivities",
      Set.of("players", "codes"),
      "DogRedPacket",
      Set.of("active"),
      "DogServerFeatures",
      Set.of("players")
   );

   LayoutMigration(Path var1, Path var2) {
      this.input = var1;
      this.output = var2;
   }

   public static void main(String[] var0) throws Exception {
      if (var0.length != 2) {
         throw new IllegalArgumentException("input output required");
      }

      Path var1 = Path.of(var0[0]).toRealPath();
      Path var2 = Path.of(var0[1]).toAbsolutePath().normalize();
      if (var2.startsWith(var1) || var1.startsWith(var2)) {
         throw new IOException("Input and output must be separate");
      }

      if (Files.exists(var2)) {
         throw new IOException("Output already exists; refusing overwrite");
      }

      new LayoutMigration(var1, var2).run();
   }

   private void run() throws Exception {
      Files.createDirectories(this.output);
      Path var1 = this.input.resolve("DogServerCore");
      Path var2 = this.input.resolve("MiaoMenu");
      YamlConfiguration var3 = read(var1.resolve("config.yml"));
      copySection(var3, this.unified, "");
      this.unified.set("schema-version", 2);
      this.unified.set("modules.menu", true);
      this.unified.set("modules.bedrock-auth", true);
      this.unified.set("bedrock-auth.timeout-seconds", 15);
      this.unified.set("bedrock-auth.retry-ticks", 20);
      this.unified.setComments("bedrock-auth", List.of("仅为 Floodgate 当前已验证连接处理 AuthMe；不会按昵称或 UUID 外形免密码。"));
      this.unified.setComments("bedrock-auth.timeout-seconds", List.of("入服身份与认证等待上限，单位秒，范围 5～60；超时保留 AuthMe 保护。"));
      this.unified.setComments("bedrock-auth.retry-ticks", List.of("已验证基岩玩家尚未完成认证时的重试间隔，范围 5～100 tick；默认每秒一次。"));
      this.unified.setComments("schema-version", List.of("配置结构版本，由迁移程序维护，请勿手动更改。"));
      this.unified.options().setHeader(List.of("DogServerCore 统一配置迁移预览", "尚未用于生产：必须由新版 Core 配置服务读取。", "玩家进度、归属与运行状态保存在 data，不放入本文件。"));
      this.handled.add(var1.resolve("config.yml"));
      this.record(var1.resolve("config.yml"), "config:root");
      Path var4 = var1.resolve("modules");
      if (Files.isDirectory(var4)) {
         try (Stream<java.nio.file.Path> var5 = Files.list(var4)) {
            for (Path var7 : (java.lang.Iterable<Path>) var5.sorted().toList()) {
               if (var7.toString().endsWith(".yml")) {
                  String var8 = stem(var7);
                  this.importConfig(var7, "settings." + var8, Set.of(), null);
               }
            }
         }
      }

      Path var38 = var1.resolve("legacy");
      if (Files.isDirectory(var38)) {
         try (Stream<java.nio.file.Path> var39 = Files.list(var38)) {
            for (Path var44 : (java.lang.Iterable<Path>) var39.sorted().toList()) {
               String var9 = var44.getFileName().toString();
               String var10 = MODULES.get(var9);
               if (var10 == null) {
                  throw new IOException("Unmapped module: " + var9);
               }

               Path var11 = var44.resolve("config.yml");
               if (Files.exists(var11)) {
                  if (var9.equals("qRTP") && var3.contains("random-teleport")) {
                     this.copy(var11, "data/migration/archive/legacy/qRTP/config.yml");
                  } else {
                     this.importConfig(
                        var11,
                        var9.equals("qRTP") ? "random-teleport" : "features." + var10,
                        STATE_KEYS.getOrDefault(var9, Set.of()),
                        "data/" + var10 + "/state.yml"
                     );
                  }
               }

               try (Stream<java.nio.file.Path> var12 = Files.walk(var44)) {
                  for (Path var14 : (java.lang.Iterable<Path>) var12.filter(var0 -> Files.isRegularFile(var0)).sorted().toList()) {
                     if (!this.handled.contains(var14)) {
                        String var15 = var44.relativize(var14).toString().replace('\\', '/');
                        if (!var15.endsWith(".bak") && !var15.startsWith("backups/")) {
                           String var16 = "data/" + (var9.equals("qRTP") ? "qrtp" : var10) + "/" + var15;
                           Path var17 = var1.resolve(var16);
                           if (Files.isRegularFile(var17)) {
                              this.copy(var14, "data/migration/archive/legacy/" + var9 + "/" + var15);
                           } else {
                              this.copy(var14, var16);
                           }
                        } else {
                           this.copy(var14, "data/migration/archive/legacy/" + var9 + "/" + var15);
                        }
                     }
                  }
               }
            }
         }
      }

      Path var40 = this.input.resolve("DogServerBackup");
      if (Files.isRegularFile(var40.resolve("config.yml"))) {
         this.importConfig(var40.resolve("config.yml"), "backup", Set.of(), null);
         this.unified.set("modules.backup", true);

         try (Stream<java.nio.file.Path> var42 = Files.walk(var40)) {
            for (Path var51 : (java.lang.Iterable<Path>) var42.filter(var0 -> Files.isRegularFile(var0)).sorted().toList()) {
               if (!this.handled.contains(var51)) {
                  this.copy(var51, "data/backup/" + var40.relativize(var51).toString().replace('\\', '/'));
               }
            }
         }
      } else {
         this.unified.set("modules.backup", false);
         this.unified.setComments("modules.backup", List.of("未提供旧备份配置，暂不启用；导入 backup 段并核对保存路径后再开启，避免写错磁盘。"));
      }

      Path var43 = this.input.resolve("QQWhitelistBridge");
      if (Files.isRegularFile(var43.resolve("config.yml"))) {
         this.importConfig(var43.resolve("config.yml"), "features.qq", Set.of(), null);

         try (InputStream var46 = LayoutMigration.class.getClassLoader().getResourceAsStream("legacy/QQWhitelistBridge/config.yml")) {
            if (var46 != null) {
               YamlConfiguration var52 = YamlConfiguration.loadConfiguration(new InputStreamReader(var46, StandardCharsets.UTF_8));

               for (String var65 : var52.getKeys(true)) {
                  if (!var52.isConfigurationSection(var65) && !this.unified.contains("features.qq." + var65, true)) {
                     this.unified.set("features.qq." + var65, var52.get(var65));
                  }
               }
            }
         }

         this.unified.set("modules.qq-bridge", true);

         try (Stream<java.nio.file.Path> var47 = Files.walk(var43)) {
            for (Path var60 : (java.lang.Iterable<Path>) var47.filter(var0 -> Files.isRegularFile(var0)).sorted().toList()) {
               if (!this.handled.contains(var60)) {
                  this.copy(var60, "data/qq/" + var43.relativize(var60).toString().replace('\\', '/'));
               }
            }
         }
      } else {
         this.unified.set("modules.qq-bridge", false);
      }

      this.unified.setComments("settings", List.of("基础规则设置，按功能分类；不会在打开菜单或玩家移动时重新读取文件。"));
      this.unified.setComments("features", List.of("功能设置；玩家进度、兑换记录、归属和缓存统一保存在 data 子目录。"));
      this.unified.setComments("menu", List.of("菜单通用开关和显示设置；具体页面独立保存在 data/menu/java_menus 与 bedrock_menus。"));
      this.unified.setComments("backup", List.of("备份模块设置，从原 DogServerBackup/config.yml 迁入；密码和路径保持原值。"));
      if (Files.isDirectory(var2)) {
         Path var48 = var2.resolve("config.yml");
         if (Files.exists(var48)) {
            this.importConfig(var48, "menu", Set.of(), null);
         }

         this.unified.set("menu.pages", null);

         for (String var61 : List.of("java_menus", "bedrock_menus")) {
            Path var66 = var2.resolve(var61);
            if (Files.isDirectory(var66)) {
               try (Stream<java.nio.file.Path> var70 = Files.walk(var66)) {
                  for (Path var72 : (java.lang.Iterable<Path>) var70.filter(var0 -> Files.isRegularFile(var0)).sorted().toList()) {
                     if (var72.toString().endsWith(".yml")) {
                        if (!var72.getParent().equals(var66)) {
                           throw new IOException("Nested menu needs explicit mapping: " + var72.getFileName());
                        }

                        String var73 = stem(var72);
                        if (var73.contains(".")) {
                           throw new IOException("Menu name contains YAML path separator: " + var73);
                        }

                        this.copy(var72, "data/menu/" + var61 + "/" + var72.getFileName());
                     }
                  }
               }
            }
         }

         try (Stream<java.nio.file.Path> var55 = Files.walk(var2)) {
            for (Path var67 : (java.lang.Iterable<Path>) var55.filter(var0 -> Files.isRegularFile(var0)).sorted().toList()) {
               if (!this.handled.contains(var67)) {
                  this.copy(var67, "data/menu/" + var2.relativize(var67).toString().replace('\\', '/'));
               }
            }
         }
      }

      this.moveContent("features.titles.titles", "data/titles/titles.yml", "titles");
      this.moveContent("features.shop-form.official-shop.items", "data/shop-form/items.yml", "official-shop.items");

      try (Stream<java.nio.file.Path> var49 = Files.walk(var1)) {
         for (Path var63 : (java.lang.Iterable<Path>) var49.filter(var0 -> Files.isRegularFile(var0)).sorted().toList()) {
            if (!this.handled.contains(var63)) {
               String var68 = var1.relativize(var63).toString().replace('\\', '/');
               if (!var68.startsWith("data/") && !var68.startsWith("lang/") && !var68.startsWith("logs/")) {
                  if (!var68.startsWith("migration/")) {
                     throw new IOException("Unclassified input: " + var68);
                  }

                  this.copy(var63, "data/" + var68);
               } else {
                  this.copy(var63, var68);
               }
            }
         }
      }

      this.annotateConfiguration();
      this.unified.save(this.output.resolve("config.yml").toFile());
      YamlConfiguration var50 = read(this.output.resolve("config.yml"));

      for (String var64 : this.unified.getKeys(true)) {
         if (!this.unified.isConfigurationSection(var64) && !Objects.equals(this.unified.get(var64), var50.get(var64))) {
            throw new IOException("YAML roundtrip mismatch: " + var64);
         }
      }

      Files.createDirectories(this.output.resolve("data/migration"));
      Files.write(this.output.resolve("data/migration/input-sha256.tsv"), this.manifest);

      long var58;
      try (Stream<java.nio.file.Path> var69 = Files.walk(this.input)) {
         var58 = var69.filter(var0 -> Files.isRegularFile(var0)).count();
      }

      if (var58 != this.handled.size()) {
         throw new IOException("Input coverage mismatch " + var58 + " vs " + this.handled.size());
      }

      if (var58 != this.manifest.size()) {
         throw new IOException("Manifest coverage mismatch");
      }

      System.out.println("Input files covered=" + var58 + "; configurations=" + this.configurations + "; copied=" + this.copied);
      System.out.println("Preview only: runtime integration is required before deployment.");
   }

   private void annotateConfiguration() {
      Map var1 = Map.ofEntries(
         Map.entry("enabled", "是否启用该功能"),
         Map.entry("worlds", "生效世界列表"),
         Map.entry("permission", "所需权限节点"),
         Map.entry("command", "触发后执行的命令"),
         Map.entry("interval-ticks", "检查间隔（20 tick 约等于 1 秒）"),
         Map.entry("interval-seconds", "检查间隔（秒）"),
         Map.entry("cooldown-seconds", "冷却时间（秒）"),
         Map.entry("timeout-seconds", "等待超时时间（秒）"),
         Map.entry("max-backups", "最多保留的正式备份数量"),
         Map.entry("backup-folder", "整服备份保存目录"),
         Map.entry("backup-password", "备份加密密码；留空表示不加密"),
         Map.entry("material", "使用的 Minecraft 物品或方块类型"),
         Map.entry("title", "界面或提示标题"),
         Map.entry("message", "发送给玩家的提示内容"),
         Map.entry("sound", "播放的 Minecraft 音效"),
         Map.entry("slot", "物品在界面中的格子编号"),
         Map.entry("amount", "物品数量"),
         Map.entry("price", "价格"),
         Map.entry("chance", "触发概率"),
         Map.entry("limit", "数量上限")
      );

      for (String var3 : new TreeSet<>(this.unified.getKeys(true))) {
         if (!this.unified.isConfigurationSection(var3)) {
            String var4 = var3.substring(var3.lastIndexOf(46) + 1);
            if (var3.contains(".")) {
               var3.substring(0, var3.lastIndexOf(46));
            } else {
               String var10000 = "核心";
            }

            String var6 = (String) (var1.getOrDefault(var4, "功能参数：" + var4));
            String var7 = this.unified.getComments(var3).stream().filter(Objects::nonNull).filter(var0 -> !var0.isBlank()).findFirst().orElse("");
            String var8 = containsChinese(var7) && var7.length() <= 48 ? var7 : var6;
            this.unified.setComments(var3, List.of(var8.endsWith("。") ? var8 : var8 + "。"));
         }
      }
   }

   private static boolean containsChinese(String var0) {
      return var0.codePoints().anyMatch(var0x -> var0x >= 19968 && var0x <= 40959);
   }

   private void moveContent(String var1, String var2, String var3) throws Exception {
      ConfigurationSection var4 = this.unified.getConfigurationSection(var1);
      if (var4 != null) {
         YamlConfiguration var5 = new YamlConfiguration();
         ConfigurationSection var6 = var5.createSection(var3);
         copySection(var4, var6, "");
         Path var7 = this.output.resolve(var2);
         if (Files.exists(var7)) {
            throw new IOException("Content destination collision: " + var2);
         }

         Files.createDirectories(var7.getParent());
         var5.save(var7.toFile());
         this.unified.set(var1, null);
         this.copied++;
      }
   }

   private void importConfig(Path var1, String var2, Set<String> var3, String var4) throws Exception {
      YamlConfiguration var5 = read(var1);
      YamlConfiguration var6 = new YamlConfiguration();
      ConfigurationSection var7 = this.unified.getConfigurationSection(var2);
      if (var7 == null) {
         var7 = this.unified.createSection(var2);
      }

      for (String var9 : var5.getKeys(false)) {
         if (var3.contains(var9)) {
            copyValue(var5, var9, var6, var9);
         } else {
            copyValue(var5, var9, var7, var9);
         }
      }

      if (!var6.getKeys(false).isEmpty()) {
         Path var12 = this.output.resolve(var4);
         if (Files.exists(var12) || Files.exists(this.input.resolve("DogServerCore").resolve(var4))) {
            throw new IOException("State destination collision: " + var4);
         }

         Files.createDirectories(var12.getParent());
         var6.save(var12.toFile());
         YamlConfiguration var13 = read(var12);

         for (String var11 : var6.getKeys(true)) {
            if (!var6.isConfigurationSection(var11) && !Objects.equals(var6.get(var11), var13.get(var11))) {
               throw new IOException("State mismatch: " + var11);
            }
         }
      }

      this.handled.add(var1);
      this.configurations++;
      this.record(var1, "config:" + var2);
   }

   private static void copySection(ConfigurationSection var0, ConfigurationSection var1, String var2) {
      for (String var4 : var0.getKeys(false)) {
         copyValue(var0, var4, var1, var4);
      }
   }

   private static void copyValue(ConfigurationSection var0, String var1, ConfigurationSection var2, String var3) {
      ConfigurationSection var4 = var0.getConfigurationSection(var1);
      if (var4 != null) {
         ConfigurationSection var5 = var2.createSection(var3);
         copySection(var4, var5, "");
      } else {
         var2.set(var3, var0.get(var1));
      }

      var2.setComments(var3, var0.getComments(var1));
      var2.setInlineComments(var3, var0.getInlineComments(var1));
   }

   private static YamlConfiguration read(Path var0) throws Exception {
      YamlConfiguration var1 = new YamlConfiguration();
      var1.load(var0.toFile());
      return var1;
   }

   private void copy(Path var1, String var2) throws Exception {
      Path var3 = this.output.resolve(var2).normalize();
      if (!var3.startsWith(this.output)) {
         throw new IOException("Unsafe target");
      }

      Files.createDirectories(var3.getParent());
      if (Files.exists(var3)) {
         throw new IOException("Destination collision: " + var2);
      }

      Files.copy(var1, var3);
      if (!hash(var1).equals(hash(var3))) {
         throw new IOException("Copy mismatch: " + var2);
      }

      this.handled.add(var1);
      this.copied++;
      this.record(var1, var2);
   }

   private void record(Path var1, String var2) throws Exception {
      this.manifest.add(hash(var1) + "\t" + this.input.relativize(var1) + "\t" + var2);
   }

   private static String hash(Path var0) throws Exception {
      MessageDigest var1 = MessageDigest.getInstance("SHA-256");

      try (InputStream var2 = Files.newInputStream(var0)) {
         byte[] var3 = new byte[65536];

         int var4;
         while ((var4 = var2.read(var3)) != -1) {
            var1.update(var3, 0, var4);
         }
      }

      return HexFormat.of().formatHex(var1.digest());
   }

   private static String stem(Path var0) {
      String var1 = var0.getFileName().toString();
      return var1.substring(0, var1.length() - 4);
   }
}
