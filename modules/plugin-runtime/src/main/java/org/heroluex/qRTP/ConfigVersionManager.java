package org.heroluex.qRTP;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

final class ConfigVersionManager {
   static final String CURRENT_CONFIG_SCHEMA_VERSION = "1.1";
   static final String CURRENT_MESSAGES_SCHEMA_VERSION = "1.1";
   private static final String VERSION_KEY = "version";
   private static final String LEGACY_VERSION_KEY = "config-version";
   private static final DateTimeFormatter BACKUP_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
   private static final List<ConfigVersionManager.ConfigMigrationStep> CONFIG_MIGRATIONS = List.of(
      new ConfigVersionManager.ConfigMigrationStep("1.0", "1.1", ConfigVersionManager::migrateConfig10To11)
   );
   private static final List<ConfigVersionManager.MessagesMigrationStep> MESSAGES_MIGRATIONS = List.of(
      new ConfigVersionManager.MessagesMigrationStep("1.0", "1.1", ConfigVersionManager::migrateMessages10To11)
   );
   private static final List<String> CONFIG_MESSAGE_KEYS = List.of(
      "prefix",
      "message-format",
      "message-wrapper",
      "format",
      "cooldown-message",
      "countdown-message",
      "countdown-cancel-message",
      "safe-teleport-message",
      "biome-safe-teleport-message",
      "teleport-message",
      "no-permission-message",
      "not-allowed-world-message",
      "not-whitelisted-world-message",
      "already-processing-message",
      "queue-full-message",
      "request-queued-message",
      "search-start-message",
      "search-timeout-message",
      "teleport-failed-message",
      "invalid-state-message",
      "world-not-found-message",
      "qrtp-usage-message",
      "reload-success-message",
      "reload-failed-message",
      "reload-cancelled-message",
      "sound-invalid-message",
      "player-only-message",
      "title",
      "subtitle",
      "actionbar",
      "rtp-world-usage-message",
      "rtp-biome-usage-message",
      "invalid-biome-message",
      "rtpas-usage-message",
      "rtpas-invalid-mode-message",
      "player-not-online-message",
      "admin-queue-full-message",
      "admin-rtp-success-message",
      "admin-rtp-failed-message",
      "update-available-message"
   );

   private ConfigVersionManager() {
   }

   static void updateAll(QRTP var0) {
      File var3 = ensureResource(var0, "config.yml");
      File var4 = ensureResource(var0, "messages.yml");
      if (var3 != null && var4 != null) {
         YamlConfiguration var5 = YamlConfiguration.loadConfiguration(var3);
         YamlConfiguration var6 = YamlConfiguration.loadConfiguration(var4);
         YamlConfiguration var7 = loadDefaults(var0, "config.yml");
         YamlConfiguration var8 = loadDefaults(var0, "messages.yml");
         String var9 = readSchemaVersion(var0, var5, "config.yml");
         String var10 = readSchemaVersion(var0, var6, "messages.yml");
         boolean var11 = compareVersions(var9, "1.1") > 0;
         boolean var2 = compareVersions(var10, "1.1") > 0;
         if (var11) {
            var0.getLogger()
               .warning("config.yml schema version " + var9 + " is newer than this qRTP build expects (1.1). It will not be migrated automatically.");
         }

         if (var2) {
            var0.getLogger()
               .warning("messages.yml schema version " + var10 + " is newer than this qRTP build expects (1.1). It will not be migrated automatically.");
         }

         ConfigVersionManager.MigrationContext var13 = new ConfigVersionManager.MigrationContext(var0, var5, var6, var8);
         boolean var14 = !var11 && (compareVersions(var9, "1.1") < 0 || hasMissingDefaults(var5, var7) || hasDeprecatedConfigKeys(var5));
         boolean var15 = !var2 && (compareVersions(var10, "1.1") < 0 || hasMissingDefaults(var6, var8) || hasDeprecatedMessagesKeys(var6));
         boolean var16 = hasConfigMessageKeys(var5);
         if (var14 && var16 && var2) {
            var0.getLogger()
               .warning(
                  "config.yml contains legacy message keys, but messages.yml is newer than this qRTP build supports. Skipping config migration to avoid losing message values."
               );
            var14 = false;
         }

         if (var14 || var15) {
            File var17 = null;
            File var18 = null;
            if (var14 && (var17 = createBackup(var0, var3)) == null) {
               var0.getLogger().warning("Could not create a backup for config.yml. Config migration skipped.");
               var14 = false;
            }

            if (var15 && (var18 = createBackup(var0, var4)) == null) {
               var0.getLogger().warning("Could not create a backup for messages.yml. Message migration skipped.");
               var15 = false;
            }

            if (var14 || var15) {
               boolean var1 = var14 && var16 && !var2;
               if (var1 && !var15) {
                  var18 = createBackup(var0, var4);
                  if (var18 == null) {
                     var0.getLogger().warning("Could not create a backup for messages.yml. Config migration skipped to avoid losing legacy message values.");
                     var1 = false;
                     var14 = false;
                  } else {
                     var15 = true;
                  }
               }

               if (var14 || var15) {
                  String var20 = var9;
                  String var21 = var10;

                  try {
                     if (var14) {
                        var20 = migrateConfig(var0, var13, var9, var1);
                        if (compareVersions(var20, "1.1") < 0) {
                           var0.getLogger().warning("config.yml could not be migrated all the way to schema version 1.1. Leaving version as " + var20 + ".");
                        }

                        mergeMissingDefaults(var0, var5, var7);
                        var5.set("version", var20);
                        var5.set("config-version", null);
                     }

                     if (var15) {
                        var21 = migrateMessages(var0, var6, var10);
                        if (compareVersions(var21, "1.1") < 0) {
                           var0.getLogger().warning("messages.yml could not be migrated all the way to schema version 1.1. Leaving version as " + var21 + ".");
                        }

                        mergeMissingDefaults(var0, var6, var8);
                        var6.set("version", var21);
                        var6.set("config-version", null);
                     }

                     if (var14) {
                        var5.save(var3);
                        var0.getLogger().info("Migrated config.yml to schema version " + var20 + ". Backup: " + var17.getName());
                        var0.getLogger()
                           .warning("config.yml was rewritten by Bukkit's YAML writer; custom comments/formatting may be normalized. Your backup was kept.");
                     }

                     if (var15) {
                        var6.save(var4);
                        var0.getLogger().info("Migrated messages.yml to schema version " + var21 + ". Backup: " + var18.getName());
                        var0.getLogger()
                           .warning("messages.yml was rewritten by Bukkit's YAML writer; custom comments/formatting may be normalized. Your backup was kept.");
                     }
                  } catch (IOException | RuntimeException var23) {
                     var0.getLogger().warning("Config/message migration failed: " + var23.getMessage());
                     if (var17 != null) {
                        var0.getLogger().warning("config.yml backup remains at " + var17.getAbsolutePath());
                     }

                     if (var18 != null) {
                        var0.getLogger().warning("messages.yml backup remains at " + var18.getAbsolutePath());
                     }
                  }
               }
            }
         }
      }
   }

   private static File ensureResource(QRTP var0, String var1) {
      File var2 = new File(var0.getDataFolder(), var1);
      if (!var2.exists()) {
         var0.saveResource(var1, false);
         var0.getLogger().info(var1 + " was missing and has been created with schema version " + (var1.equals("config.yml") ? "1.1" : "1.1") + ".");
      }

      return var2;
   }

   private static String migrateConfig(QRTP var0, ConfigVersionManager.MigrationContext var1, String var2, boolean var3) {
      String var4 = var2;

      while (compareVersions(var4, "1.1") < 0) {
         ConfigVersionManager.ConfigMigrationStep var5 = findConfigMigrationStep(var4);
         if (var5 == null) {
            var0.getLogger()
               .warning(
                  "No config migration path registered from schema version " + var4 + " to 1.1. Keeping existing values and applying missing defaults only."
               );
            return var4;
         }

         var0.getLogger().warning("Migrating config.yml schema " + var5.fromVersion() + " -> " + var5.toVersion() + ".");
         var5.action().apply(var0, var1, var3);
         var4 = var5.toVersion();
      }

      if (compareVersions(var4, "1.1") == 0) {
         cleanupConfig11(var0, var1, var3);
      }

      return var4;
   }

   private static String migrateMessages(QRTP var0, YamlConfiguration var1, String var2) {
      String var3 = var2;

      while (compareVersions(var3, "1.1") < 0) {
         ConfigVersionManager.MessagesMigrationStep var4 = findMessagesMigrationStep(var3);
         if (var4 == null) {
            var0.getLogger()
               .warning(
                  "No messages migration path registered from schema version " + var3 + " to 1.1. Keeping existing values and applying missing defaults only."
               );
            return var3;
         }

         var0.getLogger().warning("Migrating messages.yml schema " + var4.fromVersion() + " -> " + var4.toVersion() + ".");
         var4.action().apply(var0, var1);
         var3 = var4.toVersion();
      }

      return var3;
   }

   private static void migrateConfig10To11(QRTP var0, ConfigVersionManager.MigrationContext var1, boolean var2) {
      migrateMessageKeys(var0, var1, var2);
      migrateWorldFilter(var0, var1.config);
      migrateSoundSettings(var0, var1.config);
   }

   private static void migrateMessages10To11(QRTP var0, YamlConfiguration var1) {
      var1.set("config-version", null);
   }

   private static ConfigVersionManager.ConfigMigrationStep findConfigMigrationStep(String var0) {
      for (ConfigVersionManager.ConfigMigrationStep var2 : CONFIG_MIGRATIONS) {
         if (var2.fromVersion().equals(var0)) {
            return var2;
         }
      }

      return null;
   }

   private static ConfigVersionManager.MessagesMigrationStep findMessagesMigrationStep(String var0) {
      for (ConfigVersionManager.MessagesMigrationStep var2 : MESSAGES_MIGRATIONS) {
         if (var2.fromVersion().equals(var0)) {
            return var2;
         }
      }

      return null;
   }

   private static void cleanupConfig11(QRTP var0, ConfigVersionManager.MigrationContext var1, boolean var2) {
      migrateMessageKeys(var0, var1, var2);
      migrateWorldFilter(var0, var1.config);
      migrateSoundSettings(var0, var1.config);
      var1.config.set("config-version", null);
   }

   private static void migrateMessageKeys(QRTP var0, ConfigVersionManager.MigrationContext var1, boolean var2) {
      for (String var4 : CONFIG_MESSAGE_KEYS) {
         if (var1.config.contains(var4, true)) {
            if (var2) {
               moveConfigValueToMessages(var0, var1, var4, var4);
            } else {
               var0.getLogger()
                  .warning(
                     "Removed legacy message key '"
                        + var4
                        + "' from config.yml. messages.yml was not writable for this migration, so verify the value in messages.yml."
                  );
            }

            var1.config.set(var4, null);
         }
      }
   }

   private static void moveConfigValueToMessages(QRTP var0, ConfigVersionManager.MigrationContext var1, String var2, String var3) {
      Object var4 = var1.config.get(var2);
      Object var5 = var1.defaultMessages.get(var3);
      Object var6 = var1.messages.get(var3);
      if (var1.messages.contains(var3, true) && !Objects.equals(var6, var5)) {
         var0.getLogger()
            .warning("Removed legacy config.yml key '" + var2 + "'. messages.yml already defines '" + var3 + "', so the messages.yml value was kept.");
      } else {
         var1.messages.set(var3, var4);
         var0.getLogger().warning("Moved legacy config.yml key '" + var2 + "' to messages.yml key '" + var3 + "'.");
      }
   }

   private static void migrateWorldFilter(QRTP var0, YamlConfiguration var1) {
      boolean var3 = var1.contains("world-whitelist", true);
      boolean var4 = var1.contains("world-blacklist", true);
      if (var3 || var4) {
         List var5 = var3 ? var1.getStringList("world-whitelist") : List.of();
         List var2 = var4 ? var1.getStringList("world-blacklist") : List.of();
         if (!var1.isConfigurationSection("world-filter")) {
            if (!var5.isEmpty()) {
               List var7 = subtractIgnoreCase(var5, var2);
               var1.set("world-filter.mode", "WHITELIST");
               var1.set("world-filter.worlds", var7);
               var0.getLogger().warning("Migrated legacy world-whitelist into world-filter.mode=WHITELIST and world-filter.worlds.");
               if (!var2.isEmpty()) {
                  var0.getLogger()
                     .warning("Legacy world-blacklist had precedence over world-whitelist; blacklisted worlds were removed from the migrated whitelist.");
               }
            } else {
               var1.set("world-filter.mode", "BLACKLIST");
               var1.set("world-filter.worlds", new ArrayList(var2));
               var0.getLogger().warning("Migrated legacy world-blacklist into world-filter.mode=BLACKLIST and world-filter.worlds.");
            }
         } else {
            var0.getLogger().warning("Removed legacy world-whitelist/world-blacklist keys because world-filter is already configured.");
         }

         var1.set("world-whitelist", null);
         var1.set("world-blacklist", null);
      }
   }

   private static List<String> subtractIgnoreCase(List<String> var0, List<String> var1) {
      LinkedHashSet var2 = new LinkedHashSet();

      for (String var4 : var1) {
         if (var4 != null) {
            var2.add(var4.toLowerCase(Locale.ROOT));
         }
      }

      ArrayList var6 = new ArrayList();

      for (String var5 : var0) {
         if (var5 != null && !var2.contains(var5.toLowerCase(Locale.ROOT))) {
            var6.add(var5);
         }
      }

      return var6;
   }

   private static void migrateSoundSettings(QRTP var0, YamlConfiguration var1) {
      if (var1.contains("sound", true)) {
         if (!var1.contains("sounds.teleport", true)) {
            var1.set("sounds.teleport", var1.get("sound"));
            var0.getLogger().warning("Renamed legacy config key 'sound' to 'sounds.teleport'.");
         } else {
            var0.getLogger().warning("Removed legacy config key 'sound'; sounds.teleport is already configured.");
         }

         var1.set("sound", null);
      }

      if (var1.contains("countdown-sound", true)) {
         if (!var1.contains("sounds.countdown", true)) {
            var1.set("sounds.countdown", var1.get("countdown-sound"));
            var0.getLogger().warning("Renamed legacy config key 'countdown-sound' to 'sounds.countdown'.");
         } else {
            var0.getLogger().warning("Removed legacy config key 'countdown-sound'; sounds.countdown is already configured.");
         }

         var1.set("countdown-sound", null);
      }
   }

   private static String readSchemaVersion(QRTP var0, YamlConfiguration var1, String var2) {
      String var3 = var1.getString("version");
      if (var3 != null && !var3.isBlank()) {
         return var3.trim();
      }

      if (var1.contains("config-version", true)) {
         var0.getLogger().warning(var2 + " uses legacy 'config-version'. Treating it as schema 1.0 and migrating to the new 'version' field.");
      } else {
         var0.getLogger().warning(var2 + " is missing schema version. Treating it as schema 1.0.");
      }

      return "1.0";
   }

   private static YamlConfiguration loadDefaults(QRTP var0, String var1) {
      try (InputStreamReader var2 = new InputStreamReader(
            Objects.requireNonNull(var0.getResource(var1), "Missing bundled resource " + var1), StandardCharsets.UTF_8
         )) {
         return YamlConfiguration.loadConfiguration(var2);
      } catch (IOException | NullPointerException var7) {
         var0.getLogger().warning("Could not load bundled default " + var1 + ": " + var7.getMessage());
         return new YamlConfiguration();
      }
   }

   private static boolean hasDeprecatedConfigKeys(YamlConfiguration var0) {
      if (!var0.contains("config-version", true)
         && !var0.contains("world-whitelist", true)
         && !var0.contains("world-blacklist", true)
         && !var0.contains("sound", true)
         && !var0.contains("countdown-sound", true)) {
         for (String var2 : CONFIG_MESSAGE_KEYS) {
            if (var0.contains(var2, true)) {
               return true;
            }
         }

         return false;
      } else {
         return true;
      }
   }

   private static boolean hasConfigMessageKeys(YamlConfiguration var0) {
      for (String var2 : CONFIG_MESSAGE_KEYS) {
         if (var0.contains(var2, true)) {
            return true;
         }
      }

      return false;
   }

   private static boolean hasDeprecatedMessagesKeys(YamlConfiguration var0) {
      return var0.contains("config-version", true);
   }

   private static boolean hasMissingDefaults(YamlConfiguration var0, YamlConfiguration var1) {
      for (String var3 : var1.getKeys(true)) {
         if (!var1.isConfigurationSection(var3) && !var0.contains(var3, true)) {
            return true;
         }
      }

      return false;
   }

   private static void mergeMissingDefaults(QRTP var0, YamlConfiguration var1, YamlConfiguration var2) {
      mergeMissingDefaults(var0, var1, var2, "");
   }

   private static void mergeMissingDefaults(QRTP var0, YamlConfiguration var1, ConfigurationSection var2, String var3) {
      for (String var5 : var2.getKeys(false)) {
         String var6 = var3.isEmpty() ? var5 : var3 + "." + var5;
         if (var2.isConfigurationSection(var5)) {
            if (var1.contains(var6, true) && !var1.isConfigurationSection(var6)) {
               var0.getLogger().warning("Could not safely migrate key '" + var6 + "' because the existing value is not a section. Keeping user value.");
            } else {
               if (!var1.isConfigurationSection(var6)) {
                  var1.createSection(var6);
               }

               ConfigurationSection var8;
               if ((var8 = var2.getConfigurationSection(var5)) != null) {
                  mergeMissingDefaults(var0, var1, var8, var6);
               }
            }
         } else if (var1.isConfigurationSection(var6)) {
            var0.getLogger().warning("Could not safely add default key '" + var6 + "' because the existing value is a section. Keeping user value.");
         } else if (!var1.contains(var6, true)) {
            var1.set(var6, var2.get(var5));
         }
      }
   }

   private static int compareVersions(String var0, String var1) {
      String[] var2 = normalizeVersion(var0).split("\\.");
      String[] var3 = normalizeVersion(var1).split("\\.");
      int var4 = Math.max(var2.length, var3.length);

      for (int var5 = 0; var5 < var4; var5++) {
         int var7 = parsePart(var2, var5);
         int var6;
         if (var7 != (var6 = parsePart(var3, var5))) {
            return Integer.compare(var7, var6);
         }
      }

      return 0;
   }

   private static String normalizeVersion(String var0) {
      return var0 != null && !var0.isBlank() ? var0.trim().replaceFirst("^[vV]", "") : "1.0";
   }

   private static int parsePart(String[] var0, int var1) {
      if (var1 >= var0.length) {
         return 0;
      }

      try {
         return Integer.parseInt(var0[var1].replaceAll("[^0-9].*$", ""));
      } catch (NumberFormatException var3) {
         return 0;
      }
   }

   private static File createBackup(QRTP var0, File var1) {
      File var2 = new File(var0.getDataFolder(), "backups");
      if (!var2.exists() && !var2.mkdirs()) {
         var0.getLogger().warning("Could not create backup directory: " + var2.getAbsolutePath());
         return null;
      }

      String var3 = var1.getName().toLowerCase(Locale.ROOT).endsWith(".yml") ? var1.getName().substring(0, var1.getName().length() - 4) : var1.getName();
      String var4 = LocalDateTime.now().format(BACKUP_TIMESTAMP);
      File var5 = new File(var2, var3 + "-" + var4 + ".yml.bak");

      for (int var6 = 1; var5.exists(); var6++) {
         var5 = new File(var2, var3 + "-" + var4 + "-" + var6 + ".yml.bak");
      }

      try {
         Files.copy(var1.toPath(), var5.toPath(), StandardCopyOption.COPY_ATTRIBUTES);
         var0.getLogger().info("Created backup for " + var1.getName() + ": " + var5.getAbsolutePath());
         return var5;
      } catch (IOException var8) {
         var0.getLogger().warning("Could not backup " + var1.getName() + ": " + var8.getMessage());
         return null;
      }
   }

   @FunctionalInterface
   private interface ConfigMigrationAction {
      void apply(QRTP var1, ConfigVersionManager.MigrationContext var2, boolean var3);
   }

   private record ConfigMigrationStep(String fromVersion, String toVersion, ConfigVersionManager.ConfigMigrationAction action) {
   }

   @FunctionalInterface
   private interface MessagesMigrationAction {
      void apply(QRTP var1, YamlConfiguration var2);
   }

   private record MessagesMigrationStep(String fromVersion, String toVersion, ConfigVersionManager.MessagesMigrationAction action) {
   }

   private record MigrationContext(QRTP plugin, YamlConfiguration config, YamlConfiguration messages, YamlConfiguration defaultMessages) {
   }
}
