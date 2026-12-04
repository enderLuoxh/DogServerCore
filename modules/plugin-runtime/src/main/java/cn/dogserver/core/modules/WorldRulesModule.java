package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import java.io.IOException;
import org.bukkit.GameRules;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.scheduler.BukkitRunnable;

public final class WorldRulesModule extends AbstractModule implements Listener {
   public WorldRulesModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "world-rules";
   }

   @Override
   public void enable() {
      this.migrateManagedBorders();
      this.register(this);

      for (World var2 : this.plugin.getServer().getWorlds()) {
         this.apply(var2);
      }

      (new BukkitRunnable() {
         @Override
         public void run() {
            for (World var2 : WorldRulesModule.this.plugin.getServer().getWorlds()) {
               WorldRulesModule.this.apply(var2);
            }
         }
      }).runTaskLater(this.plugin, 20L);
   }

   private void migrateManagedBorders() {
      YamlConfiguration var1 = this.plugin.configFiles().module("gameplay");
      boolean var2 = false;
      var2 |= this.setIfMissing(var1, "world-borders.enabled", true);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.home_world.enabled", true);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.home_world.center-x", 0.0);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.home_world.center-z", 0.0);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.home_world.size", 40000.0);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.home_world.warning-distance", 128);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.home_world.warning-time", 15);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.survival_world.enabled", true);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.survival_world.center-x", 0.0);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.survival_world.center-z", 0.0);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.survival_world.size", 80000.0);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.survival_world.warning-distance", 128);
      var2 |= this.setIfMissing(var1, "world-borders.worlds.survival_world.warning-time", 15);
      if (var2) {
         try {
            this.plugin.configFiles().save("gameplay");
            this.plugin.getLogger().info("[世界边界] 已补齐家园服与世界服托管配置；玩法专属世界保持由对应插件管理。");
         } catch (IOException var4) {
            this.plugin.getLogger().severe("[世界边界] 保存托管配置失败：" + var4.getMessage());
         }
      }
   }

   private boolean setIfMissing(YamlConfiguration var1, String var2, Object var3) {
      if (var1.contains(var2)) {
         return false;
      }

      var1.set(var2, var3);
      return true;
   }

   @Override
   public void disable() {
      this.unregister(this);
   }

   @EventHandler
   public void onWorldLoad(final WorldLoadEvent var1) {
      this.apply(var1.getWorld());
      (new BukkitRunnable() {
         @Override
         public void run() {
            WorldRulesModule.this.apply(var1.getWorld());
         }
      }).runTaskLater(this.plugin, 1L);
   }

   private void apply(World var1) {
      YamlConfiguration var2 = this.plugin.configFiles().module("gameplay");
      ConfigurationSection var3 = var2.getConfigurationSection("world-borders.worlds." + var1.getName());
      boolean var4 = var3 != null && var3.getBoolean("enabled", true) && var2.getBoolean("world-borders.enabled", true);
      if (var4 || !this.plugin.warzone().isWarzoneWorld(var1)) {
         if (var2.getBoolean("keep-inventory-all-worlds", true)) {
            var1.setGameRule(GameRules.KEEP_INVENTORY, true);
         }

         this.applyBorder(var1, var2);
      }
   }

   private void applyBorder(World var1, YamlConfiguration var2) {
      if (var2.getBoolean("world-borders.enabled", true)) {
         ConfigurationSection var3 = var2.getConfigurationSection("world-borders.worlds." + var1.getName());
         if (var3 != null && var3.getBoolean("enabled", true)) {
            double var4 = var3.getDouble("center-x", 0.0);
            double var6 = var3.getDouble("center-z", 0.0);
            WorldBorder var8 = var1.getWorldBorder();
            double var9 = Math.max(1.0, Math.min(var8.getMaxSize(), var3.getDouble("size", 5.999997E7F)));
            var8.setCenter(var4, var6);
            var8.setSize(var9);
            var8.setWarningDistance(Math.max(0, var3.getInt("warning-distance", 64)));
            var8.setWarningTime(Math.max(0, var3.getInt("warning-time", 15)));
         }
      }
   }
}
