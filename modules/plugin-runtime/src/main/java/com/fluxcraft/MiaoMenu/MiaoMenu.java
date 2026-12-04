package com.fluxcraft.MiaoMenu;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.config.ConfigurationDocument;
import cn.dogserver.stock.MenuLinks;
import com.fluxcraft.MiaoMenu.bedrockmenu.BedrockMenuManager;
import com.fluxcraft.MiaoMenu.commands.CommandManager;
import com.fluxcraft.MiaoMenu.config.ConfigManager;
import com.fluxcraft.MiaoMenu.integration.CraftEngineIntegration;
import com.fluxcraft.MiaoMenu.javamenu.JavaMenuListener;
import com.fluxcraft.MiaoMenu.javamenu.JavaMenuManager;
import com.fluxcraft.MiaoMenu.javamenu.JavaMenuVisibilityListener;
import com.fluxcraft.MiaoMenu.listeners.ClockInteractionListener;
import com.fluxcraft.MiaoMenu.managers.MenuClockManager;
import com.fluxcraft.MiaoMenu.managers.SoundsClock;
import com.fluxcraft.MiaoMenu.menu.action.ActionRegistry;
import com.fluxcraft.MiaoMenu.proxy.ProxyManager;
import com.fluxcraft.MiaoMenu.utils.Lang;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.geysermc.floodgate.api.FloodgateApi;

public final class MiaoMenu extends AbstractModule {
   private ConfigManager configManager;
   private JavaMenuManager javaMenuManager;
   private BedrockMenuManager bedrockMenuManager;
   private ProxyManager proxyManager;
   private YamlConfiguration config;
   private volatile long generation;
   private volatile Map<String, YamlConfiguration> javaPages = Map.of();
   private volatile Map<String, YamlConfiguration> bedrockPages = Map.of();

   public long generation() {
      return this.generation;
   }

   public MiaoMenu(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "menu";
   }

   public DogServerCore owner() {
      return this.plugin;
   }

   public Server getServer() {
      return this.plugin.getServer();
   }

   public Logger getLogger() {
      return this.plugin.getLogger();
   }

   public File getDataFolder() {
      return new File(this.plugin.getDataFolder(), "data/menu");
   }

   public YamlConfiguration getConfig() {
      return this.config;
   }

   public ConfigManager getConfigManager() {
      return this.configManager;
   }

   public JavaMenuManager getJavaMenuManager() {
      return this.javaMenuManager;
   }

   public BedrockMenuManager getBedrockMenuManager() {
      return this.bedrockMenuManager;
   }

   public ProxyManager getProxyManager() {
      return this.proxyManager;
   }

   @Override
   public void enable() {
      this.generation++;
      if (this.getServer().getPluginManager().isPluginEnabled("MiaoMenu")) {
         throw new IllegalStateException("检测到独立 MiaoMenu；为避免重复菜单，本次不启用内置菜单。");
      }

      this.reloadConfig();
      this.loadMenuPages();
      Lang.init(this);
      this.configManager = new ConfigManager(this);
      CraftEngineIntegration var1 = new CraftEngineIntegration(
         this, this.configManager.isCraftEngineEnabled(), this.configManager.getCraftEngineFallbackMaterial()
      );
      SoundsClock var2 = new SoundsClock(this);
      ActionRegistry var3 = new ActionRegistry(this.plugin);
      this.javaMenuManager = new JavaMenuManager(this, var1, var2);
      this.bedrockMenuManager = new BedrockMenuManager(this, var3, var2);
      this.javaMenuManager.loadAllMenus();
      this.bedrockMenuManager.loadAllMenus();
      this.proxyManager = new ProxyManager(this);
      this.proxyManager.initialize();
      this.register(new JavaMenuListener(this, var3));
      this.register(new JavaMenuVisibilityListener(this));
      this.register(new ClockInteractionListener(new MenuClockManager(this, NamespacedKey.fromString("miaomenu:menu_clock"))));
      CommandManager var4 = new CommandManager(this);
      PluginCommand var5 = this.plugin.getCommand("dgeysermenu");
      if (var5 != null) {
         var5.setExecutor(var4);
         var5.setTabCompleter(var4);
      }
   }

   public void reloadConfig() {
      ConfigurationSection var1 = this.plugin.getConfig().getConfigurationSection("menu");
      if (var1 == null) {
         throw new IllegalStateException("缺少 menu 配置，请先完成菜单数据迁移。");
      }

      this.config = ConfigurationDocument.cloneYaml(var1);
   }

   public YamlConfiguration menuPage(String var1, String var2) {
      if (var2 != null && var2.matches("[A-Za-z0-9_-]+")) {
         YamlConfiguration var3 = (var1.equals("java") ? this.javaPages : this.bedrockPages).get(var2);
         return var3 == null ? null : ConfigurationDocument.cloneYaml(var3);
      } else {
         return null;
      }
   }

   public Set<String> menuPageNames(String var1) {
      return (var1.equals("java") ? this.javaPages : this.bedrockPages).keySet();
   }

   private void loadMenuPages() {
      MenuLinks.upgrade(this.owner());
      this.javaPages = this.loadMenuDirectory("java_menus");
      this.bedrockPages = this.loadMenuDirectory("bedrock_menus");
   }

   private Map<String, YamlConfiguration> loadMenuDirectory(String var1) {
      File var2 = new File(this.getDataFolder(), var1);
      File[] var3 = var2.listFiles(var0 -> var0.isFile() && var0.getName().endsWith(".yml"));
      if (var3 != null && var3.length != 0) {
         Arrays.sort(var3, Comparator.comparing(File::getName));
         LinkedHashMap var4 = new LinkedHashMap();

         for (File var8 : var3) {
            String var9 = var8.getName().substring(0, var8.getName().length() - 4);
            if (!var9.matches("[A-Za-z0-9_-]+")) {
               throw new IllegalStateException("菜单文件名无效: " + var8.getName());
            }

            try {
               YamlConfiguration var10 = ConfigurationDocument.read(var8.toPath());
               if (var1.equals("java_menus") && var9.equals("personal")) {
                  String var11 = "items.sign_render_mode.lore";
                  List<String> var12 = var10.getStringList(var11);
                  if (var12.stream().anyMatch(var0 -> var0.contains("只显示准星指向"))) {
                     var10.set(var11, var12.stream().map(var0 -> var0.contains("只显示准星指向") ? "&7低性能模式：5 格内显示告示牌文字" : var0).toList());
                  }
               }

               var4.put(var9, var10);
            } catch (IOException var13) {
               throw new IllegalStateException("菜单配置无法读取: " + var8.getName(), var13);
            }
         }

         return Collections.unmodifiableMap(var4);
      } else {
         throw new IllegalStateException("菜单目录为空: " + var2);
      }
   }

   public void openSmartMenu(Player var1, String var2) {
      if (this.isEnabled() && var1.isOnline()) {
         boolean var3 = this.getServer().getPluginManager().isPluginEnabled("floodgate") && FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
         if (var3) {
            this.bedrockMenuManager.openMenu(var1, var2);
         } else {
            this.javaMenuManager.openMenu(var1, var2);
         }
      }
   }

   public void runLater(Runnable var1, long var2) {
      this.tasks().later(var1, var2);
   }

   @Override
   public void disable() {
      this.generation++;
      if (this.bedrockMenuManager != null) {
         this.bedrockMenuManager.shutdown();
      }

      for (String var4 : new String[]{"BungeeCord", "velocity:player"}) {
         if (this.proxyManager != null) {
            this.getServer().getMessenger().unregisterIncomingPluginChannel(this.plugin, var4, this.proxyManager);
         }
      }

      for (String var9 : new String[]{"dgeysermenu"}) {
         PluginCommand var5 = this.plugin.getCommand(var9);
         if (var5 != null) {
            var5.setExecutor((var0, var1, var2, var3) -> {
               var0.sendMessage("菜单功能未启用，请联系管理员。");
               return true;
            });
            var5.setTabCompleter((var0, var1, var2, var3) -> List.of());
         }
      }

      Lang.init(null);
   }
}
