package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.YamlDataFile;
import cn.dogserver.core.compat.MatrixAdapterVersion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.geysermc.floodgate.api.FloodgateApi;

public final class PaidFlightModule extends AbstractModule implements Listener {
   private static final String PULSE_JOB_ID = "paid-flight-enforcement";
   private final Map<UUID, PermissionAttachment> matrixBypasses = new HashMap<>();
   private Economy economy;
   private NamespacedKey miningKey;
   private YamlDataFile state;

   public PaidFlightModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "paid-flight";
   }

   @Override
   public void enable() {
      RegisteredServiceProvider var1 = this.plugin.getServer().getServicesManager().getRegistration(Economy.class);
      if (var1 == null) {
         throw new IllegalStateException("Vault 经济服务未加载");
      }

      this.economy = (Economy)var1.getProvider();
      this.plugin.migration().importLegacyConfig("DogCoinFlight", "economy", "flight", "paid-flight-config-v1");
      this.state = new YamlDataFile(this.plugin, this.plugin.migration().dataFile("paid-flight.yml"));
      this.migrateEmbeddedPlayerData();
      this.miningKey = new NamespacedKey(this.plugin, "bedrock_air_mining");
      this.register(this);
      this.plugin
         .commonPulse()
         .register("paid-flight-enforcement", Math.max(20L, this.config().getLong("flight.audit-interval-ticks", 20L)), this::enforceFlights);
   }

   @Override
   public void disable() {
      this.unregister(this);
      this.plugin.commonPulse().unregister("paid-flight-enforcement");

      for (Player var2 : this.plugin.getServer().getOnlinePlayers()) {
         this.removeMiningFix(var2);
         this.revokeFlightBypass(var2);
      }

      this.matrixBypasses.clear();
      if (this.state != null) {
         this.state.saveNow();
         this.state = null;
      }

      this.economy = null;
   }

   private YamlConfiguration config() {
      return this.plugin.configFiles().module("economy");
   }

   private YamlConfiguration data() {
      return this.state.data();
   }

   private void migrateEmbeddedPlayerData() {
      String var1 = "paid-flight-player-data-v1";
      if (!this.plugin.migration().markerFile(var1).exists()) {
         YamlConfiguration var2 = this.config();

         for (String var4 : List.of("remaining-seconds", "active-until", "enabled")) {
            String var5 = "flight." + var4;
            if (var2.isConfigurationSection(var5)) {
               for (String var7 : var2.getConfigurationSection(var5).getKeys(false)) {
                  this.data().set(var4 + "." + var7, var2.get(var5 + "." + var7));
               }

               var2.set(var5, null);
            }
         }

         try {
            this.plugin.configFiles().save("economy");
            this.state.saveNow();
            this.plugin.migration().markDone(var1, "moved DogCoinFlight player state into data/paid-flight.yml");
         } catch (Exception var8) {
            throw new IllegalStateException("迁移付费飞行玩家数据失败", var8);
         }
      }
   }

   public boolean executeBuy(CommandSender var1, String[] var2) {
      if (!(var1 instanceof Player var3)) {
         this.plugin.language().send(var1, "player-only");
         return true;
      } else {
         if (var2.length == 0) {
            this.plugin.language().send(var3, "flight.packages");
            return true;
         }

         String var4 = "flight.packages." + var2[0].toLowerCase(Locale.ROOT);
         if (!this.config().isConfigurationSection(var4)) {
            this.plugin.language().send(var3, "flight.packages");
            return true;
         }

         long var5 = this.config().getLong(var4 + ".seconds");
         double var7 = this.config().getDouble(var4 + ".price");
         if (var5 <= 0L || var7 < 0.0) {
            this.plugin.language().send(var3, "flight.invalid-package");
         } else if (!this.economy.has(var3, var7)) {
            var3.sendMessage(this.plugin.language().text("flight.not-enough", Map.of("price", this.money(var7))));
         } else if (!this.economy.withdrawPlayer(var3, var7).transactionSuccess()) {
            this.plugin.language().send(var3, "flight.withdraw-failed");
         } else {
            this.addTime(var3, var5);
            var3.sendMessage(
               this.plugin
                  .language()
                  .text("flight.purchased", Map.of("added", this.formatSeconds(var5), "remaining", this.formatSeconds(this.remaining(var3))))
            );
            if (this.isAllowedWorld(var3) && !this.isFlightEnabled(var3)) {
               this.enableFlight(var3);
            } else {
               this.saveState();
            }
         }

         return true;
      }
   }

   public boolean executeToggle(CommandSender var1) {
      if (var1 instanceof Player var2) {
         if (this.isCreative(var2)) {
            this.plugin.language().send(var2, "flight.creative");
         } else if (this.isFlightEnabled(var2)) {
            this.pause(var2, true);
         } else if (!this.isAllowedWorld(var2)) {
            this.plugin.language().send(var2, "flight.home-only");
         } else if (this.remaining(var2) <= 0L) {
            this.plugin.language().send(var2, "flight.no-time");
         } else {
            this.enableFlight(var2);
         }

         return true;
      } else {
         this.plugin.language().send(var1, "player-only");
         return true;
      }
   }

   private void enableFlight(Player var1) {
      long var2 = this.remaining(var1);
      if (var2 > 0L) {
         this.setRemaining(var1, 0L);
         this.setActiveUntil(var1, System.currentTimeMillis() + var2 * 1000L);
         this.setFlightEnabled(var1, true);
         this.grantFlightBypass(var1);
         var1.setAllowFlight(true);
         var1.sendMessage(this.plugin.language().text("flight.enabled", Map.of("remaining", this.formatSeconds(var2))));
         this.saveState();
      }
   }

   private void pause(Player var1, boolean var2) {
      long var3 = this.remaining(var1);
      this.setRemaining(var1, var3);
      this.setActiveUntil(var1, 0L);
      this.setFlightEnabled(var1, false);
      this.removeMiningFix(var1);
      this.revokeFlightBypass(var1);
      if (!this.isCreative(var1)) {
         if (var1.isFlying()) {
            var1.setFlying(false);
         }

         var1.setAllowFlight(false);
      }

      this.saveState();
      if (var2) {
         var1.sendMessage(this.plugin.language().text("flight.disabled", Map.of("remaining", this.formatSeconds(var3))));
      }
   }

   private void addTime(Player var1, long var2) {
      if (this.isFlightEnabled(var1)) {
         this.setActiveUntil(var1, this.activeUntil(var1) + var2 * 1000L);
      } else {
         this.setRemaining(var1, this.remaining(var1) + var2);
      }
   }

   private void enforceFlights() {
      for (Player var2 : this.plugin.getServer().getOnlinePlayers()) {
         if (this.isCreative(var2)) {
            this.removeMiningFix(var2);
         } else if (!this.isAllowedWorld(var2)) {
            if (this.isFlightEnabled(var2)) {
               this.pause(var2, false);
               this.plugin.language().send(var2, "flight.world-paused");
            } else {
               this.revokeOutsideAllowedWorld(var2);
            }
         } else if (this.isFlightEnabled(var2) && this.remaining(var2) <= 0L) {
            this.pause(var2, false);
            this.plugin.language().send(var2, "flight.expired");
         } else {
            if (this.isFlightEnabled(var2) && !var2.getAllowFlight()) {
               var2.setAllowFlight(true);
            }

            this.updateMiningFix(var2);
         }
      }
   }

   private void updateMiningFix(Player var1) {
      boolean var2 = this.isBedrock(var1) && this.isFlightEnabled(var1) && this.isAllowedWorld(var1) && var1.isFlying();
      AttributeInstance var3 = var1.getAttribute(Attribute.BLOCK_BREAK_SPEED);
      if (var3 != null) {
         AttributeModifier var4 = var3.getModifiers().stream().filter(var1x -> var1x.getKey().equals(this.miningKey)).findFirst().orElse(null);
         if (var2 && var4 == null) {
            double var5 = Math.max(1.0, this.config().getDouble("flight.bedrock-air-mining-multiplier", 5.0));
            var3.addTransientModifier(new AttributeModifier(this.miningKey, var5 - 1.0, Operation.ADD_SCALAR));
         } else if (!var2 && var4 != null) {
            var3.removeModifier(var4);
         }
      }
   }

   private void removeMiningFix(Player var1) {
      AttributeInstance var2 = var1.getAttribute(Attribute.BLOCK_BREAK_SPEED);
      if (var2 != null && this.miningKey != null) {
         for (AttributeModifier var4 : new ArrayList<>(var2.getModifiers())) {
            if (var4.getKey().equals(this.miningKey)) {
               var2.removeModifier(var4);
            }
         }
      }
   }

   private boolean isBedrock(Player var1) {
      try {
         return FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (Throwable var3) {
         return false;
      }
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent var1) {
      this.plugin.getServer().getScheduler().runTask(this.plugin, () -> this.restore(var1.getPlayer()));
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      this.removeMiningFix(var1.getPlayer());
      this.revokeFlightBypass(var1.getPlayer());
   }

   @EventHandler
   public void onRespawn(PlayerRespawnEvent var1) {
      this.plugin.getServer().getScheduler().runTask(this.plugin, () -> this.restore(var1.getPlayer()));
   }

   @EventHandler
   public void onWorld(PlayerChangedWorldEvent var1) {
      this.plugin.getServer().getScheduler().runTask(this.plugin, () -> this.restore(var1.getPlayer()));
   }

   @EventHandler
   public void onGameMode(PlayerGameModeChangeEvent var1) {
      this.plugin.getServer().getScheduler().runTask(this.plugin, () -> this.restore(var1.getPlayer()));
   }

   @EventHandler
   public void onTeleport(PlayerTeleportEvent var1) {
      if (!var1.isCancelled()) {
         this.plugin.getServer().getScheduler().runTask(this.plugin, () -> this.restore(var1.getPlayer()));
      }
   }

   @EventHandler
   public void onDamage(EntityDamageEvent var1) {
      if (var1.getEntity() instanceof Player var2 && this.isFlightEnabled(var2)) {
         this.plugin.getServer().getScheduler().runTask(this.plugin, () -> this.restore(var2));
      }
   }

   @EventHandler
   public void onToggleFlight(PlayerToggleFlightEvent var1) {
      this.plugin.getServer().getScheduler().runTask(this.plugin, () -> this.updateMiningFix(var1.getPlayer()));
   }

   private void restore(Player var1) {
      if (!var1.isOnline()) {
         this.matrixBypasses.remove(var1.getUniqueId());
      } else {
         if (var1.isDead()) {
            return;
         }

         if (this.isCreative(var1)) {
            this.removeMiningFix(var1);
            this.revokeFlightBypass(var1);
         } else if (!this.isAllowedWorld(var1)) {
            if (this.isFlightEnabled(var1)) {
               this.pause(var1, false);
            } else {
               this.revokeOutsideAllowedWorld(var1);
            }
         } else if (this.isFlightEnabled(var1) && this.remaining(var1) > 0L) {
            this.grantFlightBypass(var1);
            var1.setAllowFlight(true);
            this.updateMiningFix(var1);
         } else {
            this.removeMiningFix(var1);
         }
      }
   }

   private void revokeOutsideAllowedWorld(Player var1) {
      this.removeMiningFix(var1);
      this.revokeFlightBypass(var1);
      if (var1.isFlying()) {
         var1.setFlying(false);
      }

      var1.setAllowFlight(false);
   }

   private void grantFlightBypass(Player var1) {
      if (!MatrixAdapterVersion.supportsCurrentLegacyBridge()) {
         this.revokeFlightBypass(var1);
         return;
      }
      PermissionAttachment var2 = this.matrixBypasses.get(var1.getUniqueId());
      if (var2 == null
         || !var1.hasPermission("matrix.bypass.move")
         || !var1.hasPermission("matrix.bypass.block")
         || !var1.hasPermission("matrix.bypass.velocity")) {
         if (var2 != null) {
            this.revokeFlightBypass(var1);
         }

         PermissionAttachment var3 = var1.addAttachment(this.plugin);
         var3.setPermission("matrix.bypass.move", true);
         var3.setPermission("matrix.bypass.block", true);
         var3.setPermission("matrix.bypass.velocity", true);
         var1.recalculatePermissions();
         this.matrixBypasses.put(var1.getUniqueId(), var3);
      }
   }

   private void revokeFlightBypass(Player var1) {
      PermissionAttachment var2 = this.matrixBypasses.remove(var1.getUniqueId());
      if (var2 != null) {
         try {
            var1.removeAttachment(var2);
         } catch (IllegalArgumentException var4) {
         }

         var1.recalculatePermissions();
      }
   }

   private long remaining(Player var1) {
      return this.isFlightEnabled(var1)
         ? Math.max(0L, (this.activeUntil(var1) - System.currentTimeMillis() + 999L) / 1000L)
         : this.data().getLong("remaining-seconds." + var1.getUniqueId(), 0L);
   }

   private void setRemaining(Player var1, long var2) {
      this.data().set("remaining-seconds." + var1.getUniqueId(), Math.max(0L, var2));
   }

   private long activeUntil(Player var1) {
      return this.data().getLong("active-until." + var1.getUniqueId(), 0L);
   }

   private void setActiveUntil(Player var1, long var2) {
      this.data().set("active-until." + var1.getUniqueId(), var2);
   }

   private boolean isFlightEnabled(Player var1) {
      return this.data().getBoolean("enabled." + var1.getUniqueId(), false);
   }

   private void setFlightEnabled(Player var1, boolean var2) {
      this.data().set("enabled." + var1.getUniqueId(), var2);
   }

   private boolean isAllowedWorld(Player var1) {
      List<String> var2 = this.config().getStringList("flight.allowed-worlds");
      List<String> var3 = this.config().getStringList("flight.allowed-world-keys");
      if (var2.isEmpty() && var3.isEmpty()) {
         return false;
      }

      boolean var4 = var2.isEmpty() || var2.stream().anyMatch(var1x -> var1x.equalsIgnoreCase(var1.getWorld().getName()));
      String worldKey = var1.getWorld().getKey().toString();
      boolean var6 = var3.isEmpty() || var3.stream().anyMatch(var1x -> var1x.equalsIgnoreCase(worldKey));
      return var4 && var6;
   }

   private boolean isCreative(Player var1) {
      return var1.getGameMode() == GameMode.CREATIVE || var1.getGameMode() == GameMode.SPECTATOR;
   }

   private void saveState() {
      this.state.saveAsync("付费飞行数据保存");
   }

   private String money(double var1) {
      return var1 == Math.rint(var1) ? Long.toString((long)var1) : String.format(Locale.ROOT, "%.2f", var1);
   }

   private String formatSeconds(long var1) {
      long var3 = var1 / 86400L;
      long var5 = var1 % 86400L / 3600L;
      long var7 = var1 % 3600L / 60L;
      long var9 = var1 % 60L;
      return (var3 > 0L ? var3 + "天" : "")
         + (var5 > 0L ? var5 + "小时" : "")
         + (var7 > 0L ? var7 + "分钟" : "")
         + (var3 == 0L && var5 == 0L && var7 == 0L ? var9 + "秒" : "");
   }
}
