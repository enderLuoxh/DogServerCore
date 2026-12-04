package com.fluxcraft.MiaoMenu.config;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

public final class ConfigManager {
   private final MiaoMenu module;

   public ConfigManager(MiaoMenu var1) {
      this.module = var1;
   }

   public void loadConfig() {
      this.module.reloadConfig();
   }

   public void checkAndRefreshMenus() {
   }

   public FileConfiguration getConfig() {
      return this.module.getConfig();
   }

   public boolean isCraftEngineEnabled() {
      return this.getConfig().getBoolean("settings.craftengine.enabled", false);
   }

   public Material getCraftEngineFallbackMaterial() {
      Material var1 = Material.matchMaterial(this.getConfig().getString("settings.craftengine.fallback-material", "STONE"));
      return var1 == null ? Material.STONE : var1;
   }
}
