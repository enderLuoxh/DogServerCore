package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor.AbortPolicy;
import java.util.logging.FileHandler;
import java.util.logging.Formatter;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffectType;
import org.geysermc.floodgate.api.FloodgateApi;

public final class BedrockObservationModule extends AbstractModule implements Listener {
   private static final String JOB = "bedrock-observation";
   private final Map<UUID, BedrockObservationModule.State> states = new HashMap<>();
   private final ArrayDeque<UUID> rotation = new ArrayDeque<>();
   private ThreadPoolExecutor writer;
   private FileHandler file;
   private Logger audit;
   private boolean active;
   private int maxPlayers;
   private int sampleLimit;
   private int clickThreshold;
   private int consecutiveWindows;
   private int recordsPerPulse;
   private int recentLimit;
   private long cooldownNanos;
   private long budgetNanos;
   private double hoverThresholdSeconds;
   private double airSpeedThreshold;
   private Set<String> worlds;
   private Set<String> excludedWorlds;
   private final ArrayDeque<String> recent = new ArrayDeque<>();
   private long totalRecords;
   private long droppedRecords;

   public BedrockObservationModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "bedrock-observation";
   }

   @Override
   public void enable() {
      if (!Bukkit.getPluginManager().isPluginEnabled("floodgate")) {
         throw new IllegalStateException("基岩观察需要 Floodgate；Java 玩家不参与检测。");
      }

      String var1 = "bedrock-observation.";
      this.maxPlayers = clamp(this.plugin.getConfig().getInt(var1 + "max-tracked-players", 512), 1, 4096);
      this.sampleLimit = clamp(this.plugin.getConfig().getInt(var1 + "players-per-second", 32), 1, 128);
      this.clickThreshold = clamp(this.plugin.getConfig().getInt(var1 + "high-frequency-per-second", 25), 15, 200);
      this.consecutiveWindows = clamp(this.plugin.getConfig().getInt(var1 + "consecutive-windows", 3), 2, 10);
      this.recordsPerPulse = clamp(this.plugin.getConfig().getInt(var1 + "global-records-per-second", 4), 1, 16);
      this.recentLimit = clamp(this.plugin.getConfig().getInt(var1 + "recent-records", 30), 10, 100);
      this.hoverThresholdSeconds = clamp(this.plugin.getConfig().getDouble(var1 + "hover-seconds", 8.0), 2.0, 60.0);
      this.airSpeedThreshold = clamp(this.plugin.getConfig().getDouble(var1 + "air-speed-blocks-per-second", 12.0), 4.0, 100.0);
      this.cooldownNanos = TimeUnit.SECONDS.toNanos(clamp(this.plugin.getConfig().getInt(var1 + "record-cooldown-seconds", 300), 60, 3600));
      this.budgetNanos = TimeUnit.MICROSECONDS.toNanos(clamp(this.plugin.getConfig().getInt(var1 + "sample-budget-micros", 1000), 100, 5000));
      this.worlds = Set.copyOf(this.plugin.getConfig().getStringList(var1 + "worlds"));
      this.excludedWorlds = new HashSet<>();

      for (String var4 : this.plugin.getConfig().isList(var1 + "excluded-worlds")
         ? this.plugin.getConfig().getStringList(var1 + "excluded-worlds")
         : List.of("home_world")) {
         this.excludedWorlds.add(var4.toLowerCase(Locale.ROOT));
      }

      try {
         Path var7 = this.plugin.getDataFolder().toPath().resolve("logs");
         Files.createDirectories(var7);
         this.file = new FileHandler(var7.resolve("bedrock-observations-%g.log").toString(), 5242880, 3, true);
         this.file.setEncoding("UTF-8");
         this.file.setFormatter(new Formatter() {
            @Override
            public String format(LogRecord var1) {
               return var1.getInstant() + " " + var1.getMessage() + System.lineSeparator();
            }
         });
         this.audit = Logger.getLogger("DogCore.BedrockObservation." + UUID.randomUUID());
         this.audit.setUseParentHandlers(false);
         this.audit.addHandler(this.file);
         this.writer = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), var0 -> {
            Thread var1x = new Thread(var0, "DogCore-BedrockAudit");
            var1x.setDaemon(true);
            return var1x;
         }, new AbortPolicy());
         this.writer.allowCoreThreadTimeOut(true);
         this.active = true;
         this.register(this);

         for (Player var5 : Bukkit.getOnlinePlayers()) {
            this.track(var5);
         }

         this.plugin.kernel().onSecondGrid(this.id(), "bedrock-observation", 20L, this::sample);
      } catch (Exception var6) {
         this.disable();
         throw new IllegalStateException("无法初始化基岩观察日志", var6);
      }
   }

   @Override
   public void disable() {
      this.active = false;
      this.unregister(this);
      this.plugin.kernel().cancel(this.id(), "bedrock-observation");
      this.states.clear();
      this.rotation.clear();
      this.recent.clear();
      if (this.writer != null) {
         this.writer.shutdown();

         try {
            this.writer.awaitTermination(2L, TimeUnit.SECONDS);
         } catch (InterruptedException var2) {
            Thread.currentThread().interrupt();
         }

         this.writer.shutdownNow();
      }

      if (this.file != null) {
         if (this.audit != null) {
            this.audit.removeHandler(this.file);
         }

         this.file.close();
         this.file = null;
      }
   }

   private void track(Player var1) {
      if (this.active && !this.states.containsKey(var1.getUniqueId()) && this.states.size() < this.maxPlayers) {
         if (!this.excludedWorlds.contains(var1.getWorld().getName().toLowerCase(Locale.ROOT))) {
            if (this.worlds.isEmpty() || this.worlds.contains(var1.getWorld().getName())) {
               if (FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId())) {
                  BedrockObservationModule.State var2 = new BedrockObservationModule.State();
                  var2.graceUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(10L);
                  this.states.put(var1.getUniqueId(), var2);
                  this.rotation.addLast(var1.getUniqueId());
               }
            }
         }
      }
   }

   @EventHandler
   public void join(PlayerJoinEvent var1) {
      this.track(var1.getPlayer());
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      this.states.remove(var1.getPlayer().getUniqueId());
      this.rotation.remove(var1.getPlayer().getUniqueId());
   }

   @EventHandler
   public void world(PlayerChangedWorldEvent var1) {
      this.states.remove(var1.getPlayer().getUniqueId());
      this.rotation.remove(var1.getPlayer().getUniqueId());
      this.track(var1.getPlayer());
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void teleport(PlayerTeleportEvent var1) {
      this.grace(var1.getPlayer());
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void velocity(PlayerVelocityEvent var1) {
      this.grace(var1.getPlayer());
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void damage(EntityDamageEvent var1) {
      if (var1.getEntity() instanceof Player var2) {
         this.grace(var2);
      }
   }

   @EventHandler
   public void respawn(PlayerRespawnEvent var1) {
      this.grace(var1.getPlayer());
   }

   private void grace(Player var1) {
      BedrockObservationModule.State var2 = this.states.get(var1.getUniqueId());
      if (var2 != null) {
         var2.graceUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(8L);
         resetMovement(var2);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void swing(PlayerAnimationEvent var1) {
      BedrockObservationModule.State var2 = this.states.get(var1.getPlayer().getUniqueId());
      if (var2 != null && var1.getAnimationType() == PlayerAnimationType.ARM_SWING) {
         var2.swings = Math.min(10000, var2.swings + 1);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void interact(PlayerInteractEvent var1) {
      BedrockObservationModule.State var2 = this.states.get(var1.getPlayer().getUniqueId());
      if (var2 != null && var1.getHand() == EquipmentSlot.HAND && var1.getAction().name().startsWith("RIGHT_CLICK")) {
         var2.interactions = Math.min(10000, var2.interactions + 1);
      }
   }

   private void sample() {
      long var1 = System.nanoTime();
      boolean var3 = Bukkit.getTPS()[0] >= 18.0 && Bukkit.getAverageTickTime() < 55.0;
      int var4 = Math.min(this.sampleLimit, this.rotation.size());
      int var5 = this.recordsPerPulse;

      for (int var6 = 0; var6 < var4 && System.nanoTime() - var1 <= this.budgetNanos; var6++) {
         UUID var7 = this.rotation.removeFirst();
         this.rotation.addLast(var7);
         BedrockObservationModule.State var8 = this.states.get(var7);
         Player var9 = Bukkit.getPlayer(var7);
         if (var8 != null && var9 != null) {
            long var10 = System.nanoTime();
            double var12 = var8.sampleAt == 0L ? 0.0 : (var10 - var8.sampleAt) / 1.0E9;
            Location var14 = var9.getLocation();
            if (var3 && !(var12 < 0.75) && !(var12 > 2.5) && var10 >= var8.graceUntil && var9.getPing() <= 250) {
               double var15 = Math.max(var8.swings, var8.interactions) / var12;
               var8.fastWindows = var15 > this.clickThreshold ? var8.fastWindows + 1 : 0;
               if (var8.fastWindows >= this.consecutiveWindows) {
                  suspect(var8, 2, var15);
               }

               boolean var17 = var9.isDead()
                  || var9.getGameMode() != GameMode.SURVIVAL
                  || var9.getAllowFlight()
                  || var9.isFlying()
                  || var9.isGliding()
                  || var9.isRiptiding()
                  || var9.isInsideVehicle()
                  || var9.isSwimming()
                  || var9.isClimbing()
                  || var9.hasPotionEffect(PotionEffectType.LEVITATION)
                  || var9.hasPotionEffect(PotionEffectType.SLOW_FALLING)
                  || var9.hasPotionEffect(PotionEffectType.JUMP_BOOST)
                  || var9.hasPotionEffect(PotionEffectType.SPEED);
               if (!var17 && var8.previous != null && var8.previous.getWorld().equals(var14.getWorld()) && this.clearAir(var14)) {
                  double var18 = var14.getY() - var8.previous.getY();
                  double var20 = var14.getX() - var8.previous.getX();
                  double var22 = var14.getZ() - var8.previous.getZ();
                  double var24 = Math.sqrt(var20 * var20 + var22 * var22) / var12;
                  var8.hoverSeconds = var18 / var12 > -0.15 && var18 / var12 < 1.5 ? var8.hoverSeconds + var12 : 0.0;
                  var8.speedWindows = var24 > this.airSpeedThreshold ? var8.speedWindows + 1 : 0;
                  if (var8.hoverSeconds >= this.hoverThresholdSeconds && !this.plugin.warzone().isActiveMode(var9, "extraction")) {
                     suspect(var8, 0, var8.hoverSeconds);
                  }

                  if (var8.speedWindows >= this.consecutiveWindows) {
                     suspect(var8, 1, var24);
                  }
               } else {
                  resetMovement(var8);
               }
            } else {
               resetMovement(var8);
               var8.fastWindows = 0;
            }

            var8.previous = var14;
            var8.sampleAt = var10;
            var8.swings = 0;
            var8.interactions = 0;

            for (int var26 = 0; var26 < 3 && var5 > 0; var26++) {
               if (var8.pending[var26] > 0 && (var8.lastLog[var26] == 0L || var10 - var8.lastLog[var26] >= this.cooldownNanos)) {
                  String var16 = String.format(
                     Locale.ROOT,
                     "suspect-only player=%s uuid=%s world=%s xyz=%.1f,%.1f,%.1f kind=%s samples=%d peak=%.2f ping=%d tps=%.2f",
                     var9.getName().replaceAll("[\\r\\n\\t]", "_"),
                     var7,
                     var14.getWorld().getName(),
                     var14.getX(),
                     var14.getY(),
                     var14.getZ(),
                     new String[]{"air-movement", "air-speed", "high-frequency-events"}[var26],
                     var8.pending[var26],
                     var8.peak[var26],
                     var9.getPing(),
                     Bukkit.getTPS()[0]
                  );
                  if (this.submit(var16)) {
                     var8.lastLog[var26] = var10;
                     var8.pending[var26] = 0;
                     var8.peak[var26] = 0.0;
                     var5--;
                  }
               }
            }
         }
      }
   }

   private boolean clearAir(Location var1) {
      World var2 = var1.getWorld();

      for (int var3 = -1; var3 <= 1; var3++) {
         for (int var4 = -1; var4 <= 1; var4++) {
            int var5 = var1.getBlockX() + var3;
            int var6 = var1.getBlockZ() + var4;
            if (!var2.isChunkLoaded(var5 >> 4, var6 >> 4)) {
               return false;
            }

            for (int var7 = -2; var7 <= 1; var7++) {
               int var8 = var1.getBlockY() + var7;
               if (var8 < var2.getMinHeight() || var8 >= var2.getMaxHeight()) {
                  return false;
               }

               Block var9 = var2.getBlockAt(var5, var8, var6);
               if (!var9.getType().isAir()) {
                  return false;
               }
            }
         }
      }

      return true;
   }

   private boolean submit(String var1) {
      try {
         this.writer.execute(() -> this.audit.info(var1));
         this.totalRecords++;
         this.recent.addLast(var1);

         while (this.recent.size() > this.recentLimit) {
            this.recent.removeFirst();
         }

         return true;
      } catch (RejectedExecutionException var3) {
         this.droppedRecords++;
         return false;
      }
   }

   private static void suspect(BedrockObservationModule.State var0, int var1, double var2) {
      var0.pending[var1] = Math.min(1000000, var0.pending[var1] + 1);
      var0.peak[var1] = Math.max(var0.peak[var1], var2);
   }

   private static void resetMovement(BedrockObservationModule.State var0) {
      var0.previous = null;
      var0.hoverSeconds = 0.0;
      var0.speedWindows = 0;
   }

   private static int clamp(int var0, int var1, int var2) {
      return Math.max(var1, Math.min(var2, var0));
   }

   private static double clamp(double var0, double var2, double var4) {
      return Math.max(var2, Math.min(var4, var0));
   }

   public boolean execute(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("dogservercore.admin")) {
         this.plugin.language().send(var1, "no-permission");
         return true;
      }

      int var3 = 10;
      if (var2.length > 0) {
         try {
            var3 = clamp(Integer.parseInt(var2[0]), 1, this.recentLimit);
         } catch (NumberFormatException var8) {
            var1.sendMessage("§c用法：/dogcore observe [1-" + this.recentLimit + "]");
            return true;
         }
      }

      var1.sendMessage("§6基岩异常观察 §7- §f仅记录，不处罚");
      var1.sendMessage("§7已记录=" + this.totalRecords + "，写入队列丢弃=" + this.droppedRecords + "，当前跟踪=" + this.states.size() + "/" + this.maxPlayers);
      var1.sendMessage(
         "§7阈值：滞空 "
            + this.hoverThresholdSeconds
            + " 秒，空中速度 "
            + this.airSpeedThreshold
            + " 格/秒，连续窗口 "
            + this.consecutiveWindows
            + "，高频事件 "
            + this.clickThreshold
            + "/秒"
      );
      if (this.recent.isEmpty()) {
         var1.sendMessage("§8暂无观察记录。完整日志：plugins/DogServerCore/logs/bedrock-observations-*.log");
         return true;
      }

      int var4 = Math.max(0, this.recent.size() - var3);
      int var5 = 0;

      for (String var7 : this.recent) {
         if (var5++ >= var4) {
            var1.sendMessage("§8" + var7);
         }
      }

      return true;
   }

   private static final class State {
      Location previous;
      long sampleAt;
      long graceUntil;
      double hoverSeconds;
      int swings;
      int interactions;
      int fastWindows;
      int speedWindows;
      final long[] lastLog = new long[3];
      final int[] pending = new int[3];
      final double[] peak = new double[3];
   }
}
