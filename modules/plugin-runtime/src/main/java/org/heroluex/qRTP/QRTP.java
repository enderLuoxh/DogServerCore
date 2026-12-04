package org.heroluex.qRTP;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Biome;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

public final class QRTP extends LegacyPluginAdapter implements Listener {
   private File playerDataFile;
   private YamlConfiguration playerData;
   private FileConfiguration messages;
   private RtpSettings settings;
   private SafeLocationValidator safeLocationValidator;
   private final Map<UUID, Long> cooldowns = new HashMap<>();
   private final Map<UUID, CountdownSession> countdowns = new HashMap<>();
   private final Map<UUID, RtpRequest> activeRequests = new HashMap<>();
   private final Queue<RtpRequest> requestQueue = new ArrayDeque<>();
   private List<String> worldTabSuggestions = List.of();
   private List<String> biomeTabSuggestions = List.of();
   private int runningSearches = 0;
   private boolean processingQueue = false;
   private boolean syncChunkLoadWarningLogged = false;
   private final MiniMessage miniMessage = MiniMessage.miniMessage();
   private Method asyncChunkLoadMethod;
   private boolean asyncChunkLoadMethodChecked = false;
   private volatile QRTP.UpdateStatus updateStatus;
   private volatile boolean updateCheckRunning = false;
   private volatile long lastUpdateCheckMillis = 0L;
   private QrtpExpansion placeholderExpansion;
   private boolean stopping;

   public QRTP(DogServerCore var1) {
      super(var1, "qRTP", "random-teleport", "data/qrtp");
   }

   @Override
   public void onEnable() {
      this.importLegacyConfigToUnifiedSection("qRTP");
      this.importLegacyDataFiles("qRTP", "messages.yml", "playerdata.yml");
      this.stopping = false;
      this.saveDefaultConfig();
      this.repairLegacyDefaultMessages();
      this.reloadConfig();
      this.loadMessages();
      this.settings = RtpSettingsLoader.load(this);
      this.safeLocationValidator = new SafeLocationValidator(this.settings);
      this.logWorldFilterMappings();
      this.asyncChunkLoadMethod = this.detectAsyncChunkLoadMethod();
      this.refreshTabSuggestions();
      this.getLogger().info("[随机传送] 核心模块已启用。");
      this.loadPlayerData();
      this.getServer().getPluginManager().registerEvents(this, this);
      if (this.getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
         this.placeholderExpansion = new QrtpExpansion(this, this.playerData, this.playerDataFile);
         this.placeholderExpansion.register();
      }
   }

   @Override
   public void onDisable() {
      this.stopping = true;
      this.cancelAllRtpWork(false, null);
      if (this.placeholderExpansion != null) {
         this.placeholderExpansion.unregister();
         this.placeholderExpansion = null;
      }

      this.savePlayerData();
   }

   private Method detectAsyncChunkLoadMethod() {
      for (World var2 : this.getServer().getWorlds()) {
         Method var3 = this.findAsyncChunkLoadMethod(var2);
         if (var3 != null) {
            this.asyncChunkLoadMethodChecked = true;
            return var3;
         }
      }

      this.asyncChunkLoadMethodChecked = true;
      this.getLogger().fine("Paper async chunk loading was not detected. qRTP will use bounded sync chunk loading fallback.");
      return null;
   }

   private Method findAsyncChunkLoadMethod(World var1) {
      Class var2 = var1.getClass();

      try {
         return var2.getMethod("getChunkAtAsync", int.class, int.class, boolean.class, boolean.class);
      } catch (NoSuchMethodException var6) {
         try {
            return var2.getMethod("getChunkAtAsync", int.class, int.class, boolean.class);
         } catch (NoSuchMethodException var5) {
            return null;
         }
      }
   }

   private void startUpdateCheck() {
      if (!this.getConfig().getBoolean("updates.check-for-updates", true)) {
         this.updateStatus = null;
      } else if (!this.updateCheckRunning) {
         long var1 = Math.max(1L, this.getConfig().getLong("updates.check-interval-minutes", 60L)) * 60000L;
         long var3 = System.currentTimeMillis();
         if (this.lastUpdateCheckMillis <= 0L || var3 - this.lastUpdateCheckMillis >= var1) {
            String var5 = this.getConfig().getString("updates.modrinth-project", "qrtp");
            if (var5 != null && !var5.isBlank()) {
               this.updateCheckRunning = true;
               this.lastUpdateCheckMillis = var3;
               this.getServer().getScheduler().runTaskAsynchronously(this, () -> {
                  try {
                     String var2 = this.fetchLatestModrinthVersion(var5);
                     if (var2 != null && !var2.isBlank()) {
                        String var3x = this.getDescription().getVersion();
                        if (this.isNewerVersion(var2, var3x)) {
                           this.updateStatus = new QRTP.UpdateStatus(var2);
                           this.getLogger().warning("A newer qRTP version is available on Modrinth: current " + var3x + ", latest " + var2 + ".");
                        } else {
                           this.updateStatus = null;
                           this.getLogger().fine("qRTP is up to date. Current: " + var3x + ", latest: " + var2 + ".");
                        }

                        return;
                     }

                     this.getLogger().fine("qRTP update check returned no version.");
                  } catch (IOException | InterruptedException | RuntimeException var7) {
                     if (var7 instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                     }

                     this.getLogger().fine("qRTP update check failed: " + var7.getMessage());
                     return;
                  } finally {
                     this.updateCheckRunning = false;
                  }
               });
            } else {
               this.getLogger().warning("updates.modrinth-project is empty. Skipping qRTP update check.");
            }
         }
      }
   }

   private String fetchLatestModrinthVersion(String var1) throws IOException, InterruptedException {
      String var2 = URLEncoder.encode(var1, StandardCharsets.UTF_8);
      URI var3 = URI.create("https://api.modrinth.com/v2/project/" + var2 + "/version?loaders=%5B%22paper%22,%22spigot%22,%22purpur%22%5D");
      HttpRequest var4 = HttpRequest.newBuilder(var3)
         .timeout(Duration.ofSeconds(5L))
         .header("User-Agent", "qRTP/" + this.getDescription().getVersion() + " (Minecraft plugin update check)")
         .GET()
         .build();
      HttpResponse var5 = HttpClient.newHttpClient().send(var4, BodyHandlers.ofString());
      if (var5.statusCode() >= 200 && var5.statusCode() < 300) {
         Matcher var6 = Pattern.compile("\"version_number\"\\s*:\\s*\"([^\"]+)\"").matcher((CharSequence)var5.body());
         return var6.find() ? var6.group(1) : null;
      } else {
         this.getLogger().fine("Modrinth update check returned HTTP " + var5.statusCode() + ".");
         return null;
      }
   }

   private boolean isNewerVersion(String var1, String var2) {
      String var3 = var1.replaceFirst("^[vV]", "");
      String var4 = var2.replaceFirst("^[vV]", "");
      String[] var5 = var3.split("[^0-9]+");
      String[] var6 = var4.split("[^0-9]+");
      int var7 = Math.max(var5.length, var6.length);

      for (int var8 = 0; var8 < var7; var8++) {
         int var10 = this.parseVersionPart(var5, var8);
         int var9;
         if (var10 > (var9 = this.parseVersionPart(var6, var8))) {
            return true;
         }

         if (var10 < var9) {
            return false;
         }
      }

      return !var3.equalsIgnoreCase(var4) && var1.compareToIgnoreCase(var2) > 0;
   }

   private int parseVersionPart(String[] var1, int var2) {
      if (var2 < var1.length && !var1[var2].isBlank()) {
         try {
            return Integer.parseInt(var1[var2]);
         } catch (NumberFormatException var4) {
            return 0;
         }
      } else {
         return 0;
      }
   }

   @Override
   public boolean onCommand(@NotNull CommandSender var1, @NotNull Command var2, @NotNull String var3, @NotNull String[] var4) {
      if (var2.getName().equalsIgnoreCase("qrtp")) {
         return this.handleQrtpCommand(var1, var4);
      } else if (var2.getName().equalsIgnoreCase("rtpas")) {
         return this.handleAdminRtp(var1, var4);
      } else if (!var2.getName().equalsIgnoreCase("rtp")) {
         return false;
      } else if (!(var1 instanceof Player var5)) {
         this.sendToSender(var1, this.formatMessage("player-only-message"));
         return true;
      } else {
         return this.handlePlayerRtp(var5, var4);
      }
   }

   @Override
   public List<String> onTabComplete(@NotNull CommandSender var1, @NotNull Command var2, @NotNull String var3, @NotNull String[] var4) {
      if (var2.getName().equalsIgnoreCase("qrtp")) {
         return var4.length == 1 && var1.hasPermission("qrtp.admin.reload") ? this.filterSuggestions(List.of("reload"), var4[0]) : Collections.emptyList();
      }

      if (!var2.getName().equalsIgnoreCase("rtp")) {
         return Collections.emptyList();
      }

      Player var5;
      if (!(var1 instanceof Player) || !(var5 = (Player)var1).hasPermission("qrtp.rtp")) {
         return Collections.emptyList();
      }

      if (var4.length == 1) {
         ArrayList var6 = new ArrayList(2);
         if (var5.hasPermission("qrtp.rtp.world")) {
            var6.add("world");
         }

         if (var5.hasPermission("qrtp.rtp.biome")) {
            var6.add("biome");
         }

         return this.filterSuggestions(var6, var4[0]);
      } else {
         if (var4.length == 2) {
            if (var4[0].equalsIgnoreCase("world") && var5.hasPermission("qrtp.rtp.world")) {
               return this.filterSuggestions(this.worldTabSuggestions, var4[1]);
            }

            if (var4[0].equalsIgnoreCase("biome") && var5.hasPermission("qrtp.rtp.biome")) {
               return this.filterSuggestions(this.biomeTabSuggestions, var4[1]);
            }
         }

         return Collections.emptyList();
      }
   }

   private boolean handleQrtpCommand(CommandSender var1, String[] var2) {
      if (var2.length != 1 || !var2[0].equalsIgnoreCase("reload")) {
         this.sendToSender(var1, this.formatMessage("qrtp-usage-message"));
         return true;
      }

      if (!var1.hasPermission("qrtp.admin.reload")) {
         this.sendToSender(var1, this.formatMessage("no-permission-message"));
         return true;
      }

      try {
         ConfigVersionManager.updateAll(this);
         this.reloadConfig();
         FileConfiguration var3 = this.loadMessagesConfiguration();
         RtpSettings var4 = RtpSettingsLoader.load(this);
         this.messages = var3;
         this.settings = var4;
         this.safeLocationValidator = new SafeLocationValidator(this.settings);
         this.asyncChunkLoadMethod = this.detectAsyncChunkLoadMethod();
         this.refreshTabSuggestions();
         this.cancelAllRtpWork(true, "reload-cancelled-message");
         this.sendToSender(var1, this.formatMessage("reload-success-message"));
      } catch (RuntimeException var5) {
         this.getLogger().warning("Failed to reload qRTP: " + var5.getMessage());
         this.sendToSender(var1, this.formatMessage("reload-failed-message"));
      }

      return true;
   }

   private boolean handleAdminRtp(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("qrtp.admin.rtpas")) {
         this.sendToSender(var1, this.formatMessage("no-permission-message"));
         return true;
      }

      if (var2.length < 3) {
         this.sendToSender(var1, this.formatMessage("rtpas-usage-message"));
         return true;
      }

      Player var3 = this.getServer().getPlayer(var2[0]);
      if (var3 == null) {
         this.sendToSender(var1, this.formatMessage("player-not-online-message", Map.of("{player}", var2[0])));
         return true;
      }

      String var4 = var2[1].toLowerCase(Locale.ROOT);
      World var5 = var3.getWorld();
      Biome var6 = null;
      if (var4.equals("world")) {
         var5 = this.getServer().getWorld(var2[2]);
         if (var5 == null) {
            this.sendToSender(var1, this.formatMessage("world-not-found-message", Map.of("{world}", var2[2])));
            return true;
         }
      } else {
         if (!var4.equals("biome")) {
            this.sendToSender(var1, this.formatMessage("rtpas-invalid-mode-message"));
            return true;
         }

         var6 = this.parseBiome(var2[2]);
         if (var6 == null) {
            this.sendToSender(var1, this.formatMessage("invalid-biome-message", Map.of("{biome}", var2[2])));
            return true;
         }
      }

      this.submitRtpRequest(var3, var5, var6, false, var1);
      return true;
   }

   private boolean handlePlayerRtp(Player var1, String[] var2) {
      if (!var1.hasPermission("qrtp.rtp")) {
         this.sendToPlayer(var1, this.formatMessage("no-permission-message"));
         return true;
      }

      World var3 = var1.getWorld();
      Biome var4 = null;
      if (var2.length >= 1) {
         String var5 = var2[0].toLowerCase(Locale.ROOT);
         if (var5.equals("world")) {
            if (var2.length < 2) {
               this.sendToPlayer(var1, this.formatMessage("rtp-world-usage-message"));
               return true;
            }

            if (!var1.hasPermission("qrtp.rtp.world")) {
               this.sendToPlayer(var1, this.formatMessage("no-permission-message"));
               return true;
            }

            var3 = this.getServer().getWorld(var2[1]);
            if (var3 == null) {
               this.sendToPlayer(var1, this.formatMessage("world-not-found-message", Map.of("{world}", var2[1])));
               return true;
            }
         } else if (var5.equals("biome")) {
            if (var2.length < 2) {
               this.sendToPlayer(var1, this.formatMessage("rtp-biome-usage-message"));
               return true;
            }

            if (!var1.hasPermission("qrtp.rtp.biome")) {
               this.sendToPlayer(var1, this.formatMessage("no-permission-message"));
               return true;
            }

            var4 = this.parseBiome(var2[1]);
            if (var4 == null) {
               this.sendToPlayer(var1, this.formatMessage("invalid-biome-message", Map.of("{biome}", var2[1])));
               return true;
            }
         }
      }

      if (!this.isWorldAllowed(var1, var3)) {
         return true;
      }

      if (this.isActive(var1.getUniqueId())) {
         this.sendToPlayer(var1, this.formatMessage("already-processing-message"));
         return true;
      }

      if (this.isOnCooldown(var1)) {
         return true;
      }

      if (!this.isPlayerReady(var1)) {
         this.sendToPlayer(var1, this.formatMessage("invalid-state-message"));
         return true;
      }

      if (this.settings.countdownSeconds > 0 && !this.hasBypass(var1, "qrtp.bypass.countdown")) {
         this.startCountdown(var1, var3, var4);
      } else {
         this.submitRtpRequest(var1, var3, var4, true, null);
      }

      return true;
   }

   private void startCountdown(final Player var1, final World var2, final Biome var3) {
      final UUID var4 = var1.getUniqueId();
      final Location var5 = var1.getLocation().clone();
      BukkitRunnable var6 = new BukkitRunnable() {
         private int seconds = QRTP.this.settings.countdownSeconds;

         @Override
         public void run() {
            if (!var1.isOnline()) {
               QRTP.this.cancelCountdown(var4, false, null);
            } else if (!QRTP.this.isPlayerReady(var1)) {
               QRTP.this.cancelCountdown(var4, true, "invalid-state-message");
            } else if (QRTP.this.settings.countdownCancelOnMove && QRTP.this.hasMoved(var5, var1.getLocation())) {
               QRTP.this.cancelCountdown(var4, true, "countdown-cancel-message");
            } else if (this.seconds <= 0) {
               QRTP.this.countdowns.remove(var4);
               this.cancel();
               QRTP.this.submitRtpRequest(var1, var2, var3, true, null);
            } else {
               QRTP.this.showTitleToPlayer(
                  var1, QRTP.this.formatVisualMessage("countdown-message", Map.of("{countdown}", String.valueOf(this.seconds))), Component.empty()
               );
               QRTP.this.playSoundByName(var1, QRTP.this.settings.countdownSoundName);
               this.seconds--;
            }
         }
      };
      BukkitTask var7 = var6.runTaskTimer(this, 0L, 20L);
      this.countdowns.put(var4, new CountdownSession(var5, var7));
   }

   private void submitRtpRequest(Player var1, World var2, Biome var3, boolean var4, CommandSender var5) {
      UUID var6 = var1.getUniqueId();
      if (this.isActive(var6)) {
         this.sendToPlayer(var1, this.formatMessage("already-processing-message"));
      } else if (!this.isPlayerReady(var1)) {
         this.sendToPlayer(var1, this.formatMessage("invalid-state-message"));
      } else {
         RtpRequest var7 = new RtpRequest(
            var6,
            var2.getName(),
            var3,
            this.settings.safeTeleportEnabled,
            this.hasBypass(var1, "qrtp.bypass.safeteleport"),
            var4,
            var5,
            System.currentTimeMillis(),
            this.settings.timeoutMillis
         );
         this.activeRequests.put(var6, var7);
         if (this.runningSearches < this.settings.maxConcurrentSearches) {
            this.startSearch(var7);
            this.sendToPlayer(var1, this.formatMessage("search-start-message"));
         } else if (this.requestQueue.size() >= this.settings.queueSize) {
            this.activeRequests.remove(var6);
            if (this.settings.debugValidationRejections) {
               this.getLogger().info("Rejecting RTP request for " + var6 + ": queue full (" + this.requestQueue.size() + "/" + this.settings.queueSize + ")");
            }

            this.sendToPlayer(var1, this.formatMessage("queue-full-message"));
            if (var5 != null && var5 != var1) {
               this.sendToSender(var5, this.formatMessage("admin-queue-full-message", Map.of("{player}", var1.getName())));
            }
         } else {
            this.requestQueue.add(var7);
            this.sendToPlayer(var1, this.formatMessage("request-queued-message"));
         }
      }
   }

   private void startSearch(final RtpRequest var1) {
      var1.running = true;
      this.runningSearches++;
      BukkitRunnable var2 = new BukkitRunnable() {
         @Override
         public void run() {
            QRTP.this.processSearchTick(var1);
         }
      };
      var1.task = var2.runTaskTimer(this, 0L, 1L);
   }

   private void processSearchTick(RtpRequest var1) {
      if (this.isExpired(var1)) {
         this.failSearchLimit(var1, this.noSafeLocationMessageKey(var1, "search-timeout-message"), "timeout");
      } else {
         Player var2 = this.getServer().getPlayer(var1.playerId);
         if (var2 == null || !var2.isOnline()) {
            this.finishRequestLifecycle(var1);
         } else if (!this.isPlayerReady(var2)) {
            this.failRequest(var1, "invalid-state-message");
         } else {
            World var3 = this.getServer().getWorld(var1.worldName);
            if (var3 == null) {
               this.failRequest(var1, "world-not-found-message");
            } else if (!var1.loadingChunks) {
               if (var1.pendingCandidate != null) {
                  RtpCandidate var4 = var1.pendingCandidate;
                  var1.pendingCandidate = null;
                  QRTP.CandidateOutcome var5 = this.tryPreparedCandidate(var1, var2, var3, var4);
                  if (var5 == QRTP.CandidateOutcome.TELEPORTED || var5 == QRTP.CandidateOutcome.FAILED || var5 == QRTP.CandidateOutcome.WAITING) {
                     return;
                  }
               }

               int var8 = this.getSearchAttemptsForTick(var3);

               for (int var9 = 0; var9 < var8 && var1.attempts < this.settings.maxAttempts; var9++) {
                  if (this.isExpired(var1)) {
                     this.failSearchLimit(var1, this.noSafeLocationMessageKey(var1, "search-timeout-message"), "timeout");
                     return;
                  }

                  var1.attempts++;
                  RtpCandidate var7 = this.createCandidate(var3, var2.getLocation());
                  QRTP.CandidateOutcome var6;
                  if (var7 != null
                     && (
                        (var6 = this.tryPreparedCandidate(var1, var2, var3, var7)) == QRTP.CandidateOutcome.TELEPORTED
                           || var6 == QRTP.CandidateOutcome.FAILED
                           || var6 == QRTP.CandidateOutcome.WAITING
                     )) {
                     return;
                  }
               }

               if (var1.attempts >= this.settings.maxAttempts) {
                  this.failSearchLimit(var1, this.noSafeLocationMessageKey(var1, "safe-teleport-message"), "max attempts reached");
               }

               return;
            }
         }
      }
   }

   private RtpCandidate createCandidate(World var1, Location var2) {
      ThreadLocalRandom var3 = ThreadLocalRandom.current();
      double var4 = (double)this.settings.minRadius * this.settings.minRadius;
      double var6 = (double)this.settings.radius * this.settings.radius;
      double var8 = this.settings.minRadius == this.settings.radius ? this.settings.radius : Math.sqrt(var3.nextDouble(var4, var6));
      double var10 = var3.nextDouble(0.0, Math.PI * 2);
      double var12 = this.getSearchCenterX(var1, var2);
      double var14 = this.getSearchCenterZ(var1, var2);
      double var16 = var12 + Math.cos(var10) * var8;
      double var18 = var14 + Math.sin(var10) * var8;
      if (this.settings.respectWorldBorder && !this.isInsideWorldBorder(var1, var16, var18)) {
         this.logRejectedCandidate(new Location(var1, var16, 0.0, var18), "bounds", "candidate is outside world border");
         return null;
      } else {
         int var20 = (int)Math.floor(var16);
         int var21 = (int)Math.floor(var18);
         return new RtpCandidate(var20, var21);
      }
   }

   private double getSearchCenterX(World var1, Location var2) {
      return switch (this.settings.searchCenterMode) {
         case "CUSTOM" -> this.settings.searchCenterX;
         case "PLAYER" -> var2 != null ? var2.getX() : var1.getSpawnLocation().getX();
         case "ZERO" -> 0.0;
         default -> var1.getSpawnLocation().getX();
      };
   }

   private double getSearchCenterZ(World var1, Location var2) {
      return switch (this.settings.searchCenterMode) {
         case "CUSTOM" -> this.settings.searchCenterZ;
         case "PLAYER" -> var2 != null ? var2.getZ() : var1.getSpawnLocation().getZ();
         case "ZERO" -> 0.0;
         default -> var1.getSpawnLocation().getZ();
      };
   }

   private int getSearchAttemptsForTick(World var1) {
      return !this.settings.loadedChunksOnly
            && !this.settings.generatedChunksOnly
            && this.settings.generateChunks
            && this.getAsyncChunkLoadMethod(var1) == null
         ? 1
         : this.settings.attemptsPerTick;
   }

   private QRTP.CandidateOutcome tryPreparedCandidate(RtpRequest var1, Player var2, World var3, RtpCandidate var4) {
      QRTP.ChunkPreparationResult var6 = this.prepareCandidateChunks(var1, var3, var4, 0);
      if (var6 == QRTP.ChunkPreparationResult.LOADING) {
         return QRTP.CandidateOutcome.WAITING;
      }

      if (var6 == QRTP.ChunkPreparationResult.FAILED) {
         return QRTP.CandidateOutcome.REJECTED;
      }

      Location var7 = this.resolvePreparedCandidate(var1, var3, var4);
      if (var7 == null) {
         return QRTP.CandidateOutcome.REJECTED;
      }

      String var8 = var1.targetBiome != null ? "matching-biome-unsafe-landing" : "base-landing";
      ValidationResult var9 = this.validateBaseCandidate(var7, var1, var8);
      if (!var9.safe()) {
         return QRTP.CandidateOutcome.REJECTED;
      }

      int var10 = this.getValidationChunkRadius(this.shouldUseFullSafety(var1));
      if (var10 > 0) {
         QRTP.ChunkPreparationResult var11 = this.prepareCandidateChunks(var1, var3, var4, var10);
         if (var11 == QRTP.ChunkPreparationResult.LOADING) {
            return QRTP.CandidateOutcome.WAITING;
         }

         if (var11 == QRTP.ChunkPreparationResult.FAILED) {
            return QRTP.CandidateOutcome.REJECTED;
         }
      }

      QRTP.TeleportResult var5;
      if ((var5 = this.teleportPlayer(var2, var7, var1.applyCooldown, this.shouldUseFullSafety(var1), var1.targetBiome))
         == QRTP.TeleportResult.VALIDATION_FAILED) {
         return QRTP.CandidateOutcome.REJECTED;
      } else {
         this.finishRequestLifecycle(var1);
         if (var5 == QRTP.TeleportResult.SUCCESS) {
            this.notifyFeedback(var1, "admin-rtp-success-message", Map.of("{player}", var2.getName()));
            return QRTP.CandidateOutcome.TELEPORTED;
         } else {
            this.notifyFeedback(var1, "admin-rtp-failed-message", Map.of("{player}", var2.getName()));
            return QRTP.CandidateOutcome.FAILED;
         }
      }
   }

   private Location resolvePreparedCandidate(RtpRequest var1, World var2, RtpCandidate var3) {
      return RtpLandingSearch.resolve(this, var1, var2, var3);
   }

   private boolean matchesTargetBiome(RtpRequest var1, World var2, int var3, int var4, int var5, String var6) {
      return this.matchesTargetBiome(var1.targetBiome, var2, var3, var4, var5, var6);
   }

   private boolean matchesTargetBiome(Biome var1, World var2, int var3, int var4, int var5, String var6) {
      if (var1 == null) {
         return true;
      }

      if (var2 == null) {
         this.logRejectedCandidate(null, var6, "world is null during target biome check");
         return false;
      }

      int var7 = this.clampBiomeY(var2, var4);
      Biome var8 = var2.getBiome(var3, var7, var5);
      if (var8 == var1) {
         return true;
      }

      this.logRejectedCandidate(new Location(var2, var3 + 0.5, var7 + 1.0, var5 + 0.5), var6, "wrong biome: expected " + var1.name() + ", got " + var8.name());
      return false;
   }

   private int clampBiomeY(World var1, int var2) {
      return Math.max(var1.getMinHeight(), Math.min(var1.getMaxHeight() - 1, var2));
   }

   private ValidationResult validateCandidate(Location var1, RtpRequest var2, String var3) {
      ValidationResult var4 = this.safeLocationValidator.validate(var1, this.shouldUseFullSafety(var2), var2.targetBiome);
      if (!var4.safe()) {
         this.logRejectedCandidate(var1, var3, var4.reason());
      }

      return var4;
   }

   private ValidationResult validateBaseCandidate(Location var1, RtpRequest var2, String var3) {
      ValidationResult var4 = this.safeLocationValidator.validateBase(var1, this.shouldUseFullSafety(var2), var2.targetBiome);
      if (!var4.safe()) {
         this.logRejectedCandidate(var1, var3, var4.reason());
      }

      return var4;
   }

   private boolean shouldUseFullSafety(RtpRequest var1) {
      return var1.safeTeleport && !var1.bypassSafeTeleport;
   }

   private String noSafeLocationMessageKey(RtpRequest var1, String var2) {
      return var1.targetBiome != null ? "biome-safe-teleport-message" : var2;
   }

   private void failSearchLimit(RtpRequest var1, String var2, String var3) {
      this.logSearchStop(var1, var3);
      this.failRequest(var1, var2);
   }

   private void logSearchStop(RtpRequest var1, String var2) {
      if (this.settings.debugValidationRejections) {
         this.getLogger()
            .info(
               "Stopping RTP search for "
                  + var1.playerId
                  + " in "
                  + var1.worldName
                  + (var1.targetBiome != null ? " targeting biome " + var1.targetBiome.name() : "")
                  + " after "
                  + var1.attempts
                  + "/"
                  + this.settings.maxAttempts
                  + " attempts: "
                  + var2
            );
      }
   }

   private void logRejectedCandidate(Location var1, String var2, String var3) {
      if (this.settings.debugValidationRejections) {
         if (var1 != null && var1.getWorld() != null) {
            this.getLogger()
               .info(
                  "Rejected RTP "
                     + var2
                     + " candidate in "
                     + var1.getWorld().getName()
                     + " at "
                     + var1.getBlockX()
                     + ","
                     + var1.getBlockY()
                     + ","
                     + var1.getBlockZ()
                     + ": "
                     + var3
               );
         } else {
            this.getLogger().info("Rejected RTP " + var2 + " candidate: " + var3);
         }
      }
   }

   private QRTP.ChunkPreparationResult prepareCandidateChunks(RtpRequest var1, World var2, RtpCandidate var3, int var4) {
      List var5 = this.getRequiredChunks(var3, var4);
      ArrayList<CompletableFuture<?>> var6 = new ArrayList();

      for (RtpChunk var8 : (java.lang.Iterable<RtpChunk>) var5) {
         if (this.settings.generatedChunksOnly && !this.isChunkGenerated(var2, var8, var3)) {
            return QRTP.ChunkPreparationResult.FAILED;
         }

         if (!var2.isChunkLoaded(var8.x(), var8.z())) {
            if (this.settings.loadedChunksOnly) {
               this.logRejectedCandidate(
                  new Location(var2, var3.blockX(), 0.0, var3.blockZ()), "chunk", "chunk is not loaded and search.loaded-chunks-only is enabled"
               );
               return QRTP.ChunkPreparationResult.FAILED;
            }

            CompletableFuture var9 = this.requestChunkLoadAsync(var2, var8);
            if (var9 != null) {
               var6.add(var9);
            } else if (!this.loadChunkSynchronously(var2, var8, var3)) {
               return QRTP.ChunkPreparationResult.FAILED;
            }
         }
      }

      if (var6.isEmpty()) {
         return this.areRequiredChunksLoaded(var2, var3, var4) ? QRTP.ChunkPreparationResult.READY : QRTP.ChunkPreparationResult.FAILED;
      }

      var1.loadingChunks = true;
      int var10 = ++var1.chunkLoadId;
      if (this.settings.debugValidationRejections) {
         this.getLogger()
            .info(
               "Waiting for RTP chunk load/generation for "
                  + var1.playerId
                  + " in "
                  + var2.getName()
                  + " near "
                  + var3.blockX()
                  + ","
                  + var3.blockZ()
                  + " ("
                  + var6.size()
                  + " async chunk task(s))."
            );
      }

      CompletableFuture.allOf(var6.toArray(var0 -> new CompletableFuture[var0])).whenComplete((var5x, var6x) -> {
         if (this.isEnabled()) {
            this.getServer().getScheduler().runTask(this, () -> this.completeChunkLoad(var1, var10, var3, var4, var6x));
         }
      });
      return QRTP.ChunkPreparationResult.LOADING;
   }

   private boolean isChunkGenerated(World var1, RtpChunk var2, RtpCandidate var3) {
      try {
         if (var1.isChunkGenerated(var2.x(), var2.z())) {
            return true;
         }
      } catch (RuntimeException var5) {
         this.logRejectedCandidate(
            new Location(var1, var3.blockX(), 0.0, var3.blockZ()),
            "chunk",
            "generated chunk check failed for " + var2.x() + "," + var2.z() + ": " + var5.getMessage()
         );
         return false;
      }

      this.logRejectedCandidate(
         new Location(var1, var3.blockX(), 0.0, var3.blockZ()), "chunk", "chunk is not generated in generated-chunks-only mode: " + var2.x() + "," + var2.z()
      );
      return false;
   }

   private boolean loadChunkSynchronously(World var1, RtpChunk var2, RtpCandidate var3) {
      long var4 = System.currentTimeMillis();

      try {
         boolean var6 = var1.loadChunk(var2.x(), var2.z(), this.settings.generateChunks) && var1.isChunkLoaded(var2.x(), var2.z());
         long var7 = System.currentTimeMillis() - var4;
         if (var7 > 250L && !this.syncChunkLoadWarningLogged) {
            this.syncChunkLoadWarningLogged = true;
            this.getLogger()
               .warning(
                  "Synchronous RTP chunk load took "
                     + var7
                     + "ms for "
                     + var1.getName()
                     + " "
                     + var2.x()
                     + ","
                     + var2.z()
                     + ". Paper async chunk loading is recommended under lag. Further sync chunk warnings are suppressed."
               );
         }

         if (!var6) {
            this.logRejectedCandidate(
               new Location(var1, var3.blockX(), 0.0, var3.blockZ()), "chunk", "sync chunk load returned false for " + var2.x() + "," + var2.z()
            );
         }

         return var6;
      } catch (RuntimeException var9) {
         this.getLogger().fine("Skipping RTP candidate because the chunk could not be loaded: " + var9.getMessage());
         return false;
      }
   }

   private CompletableFuture<?> requestChunkLoadAsync(World var1, RtpChunk var2) {
      Method var3 = this.getAsyncChunkLoadMethod(var1);
      if (var3 == null) {
         return null;
      }

      try {
         Object var5 = var3.getParameterCount() == 4
            ? var3.invoke(var1, var2.x(), var2.z(), this.settings.generateChunks, true)
            : var3.invoke(var1, var2.x(), var2.z(), this.settings.generateChunks);
         CompletableFuture var4;
         return var5 instanceof CompletableFuture ? (var4 = (CompletableFuture)var5) : null;
      } catch (IllegalAccessException | RuntimeException | InvocationTargetException var6) {
         this.getLogger().fine("Paper async chunk load could not be started: " + var6.getMessage());
         return null;
      }
   }

   private Method getAsyncChunkLoadMethod(World var1) {
      if (!this.asyncChunkLoadMethodChecked) {
         this.asyncChunkLoadMethod = this.findAsyncChunkLoadMethod(var1);
         this.asyncChunkLoadMethodChecked = true;
      }

      return this.asyncChunkLoadMethod;
   }

   private void completeChunkLoad(RtpRequest var1, int var2, RtpCandidate var3, int var4, Throwable var5) {
      if (this.activeRequests.get(var1.playerId) == var1 && var1.running && var1.chunkLoadId == var2) {
         var1.loadingChunks = false;
         if (this.isExpired(var1)) {
            this.failSearchLimit(var1, this.noSafeLocationMessageKey(var1, "search-timeout-message"), "timeout while waiting for chunk generation");
         } else {
            World var6 = this.getServer().getWorld(var1.worldName);
            if (var5 != null) {
               this.logRejectedCandidate(
                  new Location(var6, var3.blockX(), 0.0, var3.blockZ()), "chunk", "async chunk load failed: " + this.describeThrowable(var5)
               );
               this.processSearchTick(var1);
            } else if (var6 == null) {
               this.failRequest(var1, "world-not-found-message");
            } else if (!this.areRequiredChunksLoaded(var6, var3, var4)) {
               this.logRejectedCandidate(
                  new Location(var6, var3.blockX(), 0.0, var3.blockZ()), "chunk", "async chunk load completed but required chunks are still not loaded"
               );
               this.processSearchTick(var1);
            } else {
               var1.pendingCandidate = var3;
               this.processSearchTick(var1);
            }
         }
      }
   }

   private boolean areRequiredChunksLoaded(World var1, RtpCandidate var2, int var3) {
      for (RtpChunk var5 : this.getRequiredChunks(var2, var3)) {
         if (!var1.isChunkLoaded(var5.x(), var5.z())) {
            return false;
         }
      }

      return true;
   }

   private List<RtpChunk> getRequiredChunks(RtpCandidate var1, int var2) {
      int var3 = var1.blockX() - var2 >> 4;
      int var4 = var1.blockX() + var2 >> 4;
      int var5 = var1.blockZ() - var2 >> 4;
      int var6 = var1.blockZ() + var2 >> 4;
      ArrayList var7 = new ArrayList();

      for (int var8 = var3; var8 <= var4; var8++) {
         for (int var9 = var5; var9 <= var6; var9++) {
            var7.add(new RtpChunk(var8, var9));
         }
      }

      return var7;
   }

   private int getValidationChunkRadius(boolean var1) {
      int var2 = this.settings.avoidWater ? 1 : 0;
      if (var1 && this.settings.neighborhoodCheckEnabled) {
         var2 = Math.max(var2, this.settings.neighborhoodRadius);
      }

      return var2;
   }

   private String describeThrowable(Throwable var1) {
      Throwable var2 = var1 instanceof CompletionException && var1.getCause() != null ? var1.getCause() : var1;
      return var2.getClass().getSimpleName() + ": " + var2.getMessage();
   }

   private QRTP.TeleportResult teleportPlayer(Player var1, Location var2, boolean var3, boolean var4, Biome var5) {
      if (!this.isPlayerReady(var1)) {
         this.sendToPlayer(var1, this.formatMessage("invalid-state-message"));
         return QRTP.TeleportResult.FAILED;
      }

      if (var2 == null) {
         this.logRejectedCandidate(null, "landing", "final teleport location is null");
         return QRTP.TeleportResult.VALIDATION_FAILED;
      }

      if (!this.matchesTargetBiome(var5, var2.getWorld(), var2.getBlockX(), var2.getBlockY() - 1, var2.getBlockZ(), "final-biome")) {
         return QRTP.TeleportResult.VALIDATION_FAILED;
      }

      ValidationResult var7 = this.safeLocationValidator.validate(var2, var4, var5);
      if (!var7.safe()) {
         this.logRejectedCandidate(var2, "landing", var7.reason());
         return QRTP.TeleportResult.VALIDATION_FAILED;
      }

      var2.setYaw(var1.getLocation().getYaw());
      var2.setPitch(var1.getLocation().getPitch());
      Location var8 = var1.getLocation().clone();

      boolean var6;
      try {
         var6 = var1.teleport(var2);
      } catch (RuntimeException var15) {
         this.getLogger().warning("Teleport failed for " + var1.getName() + ": " + var15.getMessage());
         this.sendToPlayer(var1, this.formatMessage("teleport-failed-message"));
         return QRTP.TeleportResult.FAILED;
      }

      if (!var6) {
         this.sendToPlayer(var1, this.formatMessage("teleport-failed-message"));
         return QRTP.TeleportResult.FAILED;
      }

      String var9 = var1.getUniqueId().toString();
      int var10 = this.playerData.getInt(var9 + ".rtp_count", 0) + 1;
      double var11 = var8.getWorld() != null && var8.getWorld().equals(var2.getWorld()) ? var8.distance(var2) : 0.0;
      double var13 = this.playerData.getDouble(var9 + ".rtp_blocks", 0.0) + var11;
      this.playerData.set(var9 + ".rtp_count", var10);
      this.playerData.set(var9 + ".rtp_blocks", var13);
      this.savePlayerData();
      if (var3 && !this.hasBypass(var1, "qrtp.bypass.cooldown")) {
         this.cooldowns.put(var1.getUniqueId(), System.currentTimeMillis() + this.settings.cooldownSeconds * 1000L);
      }

      this.sendToPlayer(var1, this.formatMessage("teleport-message", var1, var2, var10, var13));
      this.playSoundByName(var1, this.settings.teleportSoundName);
      this.showTitleToPlayer(var1, this.formatVisualMessage("title", var1, var2, var10, var13), this.formatVisualMessage("subtitle", var1, var2, var10, var13));
      return QRTP.TeleportResult.SUCCESS;
   }

   private void processQueue() {
      if (!this.processingQueue) {
         this.processingQueue = true;

         try {
            while (this.runningSearches < this.settings.maxConcurrentSearches && !this.requestQueue.isEmpty()) {
               RtpRequest var1 = this.requestQueue.poll();
               if (this.activeRequests.containsKey(var1.playerId)) {
                  if (this.isExpired(var1)) {
                     this.failSearchLimit(var1, this.noSafeLocationMessageKey(var1, "search-timeout-message"), "timeout in queue");
                  } else {
                     Player var2 = this.getServer().getPlayer(var1.playerId);
                     if (var2 != null && var2.isOnline()) {
                        this.sendToPlayer(var2, this.formatMessage("search-start-message"));
                     }

                     this.startSearch(var1);
                  }
               }
            }
         } finally {
            this.processingQueue = false;
         }
      }
   }

   private void failRequest(RtpRequest var1, String var2) {
      this.finishRequestLifecycle(var1);
      Player var3 = this.getServer().getPlayer(var1.playerId);
      if (var3 != null && var3.isOnline()) {
         this.sendToPlayer(var3, this.formatMessage(var2, this.createRequestPlaceholders(var1)));
      }

      this.notifyFeedback(var1, "admin-rtp-failed-message", Map.of("{player}", var3 != null ? var3.getName() : var1.playerId.toString()));
   }

   private Map<String, String> createRequestPlaceholders(RtpRequest var1) {
      HashMap var2 = new HashMap();
      var2.put("{world}", var1.worldName);
      var2.put("{biome}", var1.targetBiome != null ? var1.targetBiome.name().toLowerCase(Locale.ROOT) : "");
      return var2;
   }

   private void finishRequestLifecycle(RtpRequest var1) {
      if (var1.task != null) {
         var1.task.cancel();
         var1.task = null;
      }

      if (var1.running && this.runningSearches > 0) {
         this.runningSearches--;
      }

      var1.running = false;
      var1.loadingChunks = false;
      var1.pendingCandidate = null;
      var1.chunkLoadId++;
      this.activeRequests.remove(var1.playerId);
      this.requestQueue.remove(var1);
      this.processQueue();
   }

   private boolean isExpired(RtpRequest var1) {
      return System.currentTimeMillis() >= var1.deadlineMillis;
   }

   private boolean isActive(UUID var1) {
      return this.countdowns.containsKey(var1) || this.activeRequests.containsKey(var1);
   }

   private boolean isOnCooldown(Player var1) {
      if (!this.hasBypass(var1, "qrtp.bypass.cooldown") && this.settings.cooldownSeconds > 0) {
         long var2 = System.currentTimeMillis();
         Long var4 = this.cooldowns.get(var1.getUniqueId());
         if (var4 == null) {
            return false;
         } else if (var4 <= var2) {
            this.cooldowns.remove(var1.getUniqueId());
            return false;
         } else {
            long var5 = Math.max(1L, (var4 - var2 + 999L) / 1000L);
            this.sendToPlayer(var1, this.formatMessage("cooldown-message", Map.of("{cooldown}", String.valueOf(var5))));
            return true;
         }
      } else {
         return false;
      }
   }

   private boolean isPlayerReady(Player var1) {
      return var1 != null && var1.isOnline() && var1.isValid() && !var1.isDead() && !var1.isInsideVehicle() && !var1.isGliding();
   }

   private boolean hasMoved(Location var1, Location var2) {
      if (var2 == null || var2.getWorld() == null || var1.getWorld() == null || !var2.getWorld().equals(var1.getWorld())) {
         return true;
      } else {
         return !(this.settings.countdownMovementThreshold <= 0.0)
            ? var2.distanceSquared(var1) > this.settings.countdownMovementThreshold * this.settings.countdownMovementThreshold
            : var2.getBlockX() != var1.getBlockX() || var2.getBlockY() != var1.getBlockY() || var2.getBlockZ() != var1.getBlockZ();
      }
   }

   private void cancelCountdown(UUID var1, boolean var2, String var3) {
      CountdownSession var4 = this.countdowns.remove(var1);
      if (var4 != null) {
         var4.cancel();
         if (var2 && var3 != null) {
            Player var5 = this.getServer().getPlayer(var1);
            if (var5 != null && var5.isOnline()) {
               Component var6 = this.formatMessage(var3);
               this.sendToPlayer(var5, var6);
               this.showTitleToPlayer(var5, this.formatVisualMessage(var3), Component.empty());
            }
         }
      }
   }

   private void cancelActiveRequest(UUID var1, boolean var2, String var3) {
      RtpRequest var4 = this.activeRequests.get(var1);
      if (var4 != null) {
         this.finishRequestLifecycle(var4);
         if (var2 && var3 != null) {
            Player var5 = this.getServer().getPlayer(var1);
            if (var5 != null && var5.isOnline()) {
               this.sendToPlayer(var5, this.formatMessage(var3));
            }
         }
      }
   }

   private void cancelAllRtpWork(boolean var1, String var2) {
      for (UUID var4 : new ArrayList<>(this.countdowns.keySet())) {
         this.cancelCountdown(var4, var1, var2);
      }

      for (RtpRequest var7 : new ArrayList<>(this.activeRequests.values())) {
         if (var7.task != null) {
            var7.task.cancel();
            var7.task = null;
         }

         var7.running = false;
         var7.loadingChunks = false;
         var7.pendingCandidate = null;
         var7.chunkLoadId++;
         Player var5;
         if (var1 && var2 != null && (var5 = this.getServer().getPlayer(var7.playerId)) != null && var5.isOnline()) {
            this.sendToPlayer(var5, this.formatMessage(var2));
         }
      }

      this.activeRequests.clear();
      this.requestQueue.clear();
      this.runningSearches = 0;
      this.processingQueue = false;
   }

   @EventHandler(ignoreCancelled = true)
   public void onPlayerMove(PlayerMoveEvent var1) {
      CountdownSession var2 = this.countdowns.get(var1.getPlayer().getUniqueId());
      if (var2 != null && this.settings.countdownCancelOnMove && var1.getTo() != null) {
         if (this.hasMoved(var2.startLocation, var1.getTo())) {
            this.cancelCountdown(var1.getPlayer().getUniqueId(), true, "countdown-cancel-message");
         }
      }
   }

   @EventHandler(ignoreCancelled = true)
   public void onEntityDamage(EntityDamageEvent var1) {
      if (var1.getEntity() instanceof Player var2 && this.settings.countdownCancelOnDamage) {
         this.cancelCountdown(var2.getUniqueId(), true, "countdown-cancel-message");
      }
   }

   @EventHandler
   public void onPlayerDeath(PlayerDeathEvent var1) {
      UUID var2 = var1.getEntity().getUniqueId();
      this.cancelCountdown(var2, false, null);
      this.cancelActiveRequest(var2, false, null);
   }

   @EventHandler
   public void onPlayerQuit(PlayerQuitEvent var1) {
      UUID var2 = var1.getPlayer().getUniqueId();
      this.cancelCountdown(var2, false, null);
      this.cancelActiveRequest(var2, false, null);
   }

   @EventHandler
   public void onPlayerChangedWorld(PlayerChangedWorldEvent var1) {
      UUID var2 = var1.getPlayer().getUniqueId();
      this.cancelCountdown(var2, true, "countdown-cancel-message");
      this.cancelActiveRequest(var2, true, "countdown-cancel-message");
   }

   @EventHandler(ignoreCancelled = true)
   public void onVehicleEnter(VehicleEnterEvent var1) {
      if (var1.getEntered() instanceof Player var3) {
         UUID var4 = var3.getUniqueId();
         this.cancelCountdown(var4, true, "countdown-cancel-message");
         this.cancelActiveRequest(var4, true, "invalid-state-message");
      }
   }

   @EventHandler
   public void onPlayerJoin(PlayerJoinEvent var1) {
      if (this.getConfig().getBoolean("updates.notify-admins", true)) {
         QRTP.UpdateStatus var2 = this.updateStatus;
         Player var3 = var1.getPlayer();
         if (var2 != null && var3.hasPermission("qrtp.admin.update")) {
            this.sendToPlayer(
               var3, this.formatMessage("update-available-message", Map.of("{current}", this.getDescription().getVersion(), "{latest}", var2.latestVersion()))
            );
         }
      }
   }

   private boolean isWorldAllowed(Player var1, World var2) {
      List var3 = this.settings.worldFilterWorlds == null ? List.of() : this.settings.worldFilterWorlds;
      if ("WHITELIST".equals(this.settings.worldFilterMode)) {
         if (this.containsConfiguredWorld(var3, var2)) {
            return true;
         }

         this.sendToPlayer(var1, this.formatMessage("not-whitelisted-world-message"));
         return false;
      } else if (this.containsConfiguredWorld(var3, var2)) {
         this.sendToPlayer(var1, this.formatMessage("not-allowed-world-message"));
         return false;
      } else {
         return true;
      }
   }

   private boolean containsConfiguredWorld(List<String> var1, World var2) {
      String var3 = null;
      File var4 = var2.getWorldFolder();
      if (var4 != null) {
         var3 = var4.getName();
      }

      for (String var6 : var1) {
         if (var6 != null && !var6.isBlank()) {
            String var7 = var6.trim();
            int var8 = var7.indexOf(58);
            String var9 = var8 >= 0 ? var7.substring(var8 + 1) : var7;
            if (var3 != null && var3.equalsIgnoreCase(var9)) {
               return true;
            }

            String var10 = var2.getKey().toString();
            String var11 = var2.getKey().getKey();
            if (var3 != null && var3.equalsIgnoreCase(var11) && (var10.equalsIgnoreCase(var7) || var11.equalsIgnoreCase(var9))) {
               return true;
            }

            if (var3 == null && var2.getName().equalsIgnoreCase(var7)) {
               return true;
            }
         }
      }

      return false;
   }

   private void logWorldFilterMappings() {
      List var1 = this.settings.worldFilterWorlds == null ? List.of() : this.settings.worldFilterWorlds;

      for (World var3 : this.getServer().getWorlds()) {
         File var4 = var3.getWorldFolder();
         String var5 = var4 == null ? "<unknown>" : var4.getName();
         boolean var6 = this.containsConfiguredWorld(var1, var3);
         boolean var7 = "WHITELIST".equals(this.settings.worldFilterMode) ? var6 : !var6;
         this.getLogger().fine("[随机传送世界识别] name=" + var3.getName() + ", key=" + var3.getKey() + ", storage=" + var5 + ", result=" + (var7 ? "允许" : "禁止"));
      }
   }

   private boolean containsIgnoreCase(List<String> var1, String var2) {
      for (String var4 : var1) {
         if (var4.equalsIgnoreCase(var2)) {
            return true;
         }
      }

      return false;
   }

   private void refreshTabSuggestions() {
      ArrayList var2 = new ArrayList();
      List var1 = this.settings.worldFilterWorlds == null ? List.of() : this.settings.worldFilterWorlds;
      if ("WHITELIST".equals(this.settings.worldFilterMode)) {
         for (String var5 : (java.lang.Iterable<String>) var1) {
            World var6 = this.getServer().getWorld(var5);
            if (var6 != null) {
               var2.add(var6.getName());
            }
         }
      } else {
         for (World var12 : this.getServer().getWorlds()) {
            if (!this.containsIgnoreCase(var1, var12.getName())) {
               var2.add(var12.getName());
            }
         }
      }

      var2.sort(String.CASE_INSENSITIVE_ORDER);
      this.worldTabSuggestions = List.copyOf(var2);
      ArrayList var11 = new ArrayList();

      for (Biome var8 : Biome.values()) {
         if (var8 != Biome.CUSTOM) {
            String var9 = var8.name();
            var11.add(var9.toLowerCase(Locale.ROOT));
         }
      }

      var11.sort(String.CASE_INSENSITIVE_ORDER);
      this.biomeTabSuggestions = List.copyOf(var11);
   }

   private List<String> filterSuggestions(List<String> var1, String var2) {
      String var3 = var2 == null ? "" : var2.toLowerCase(Locale.ROOT);
      if (var3.isEmpty()) {
         return var1;
      }

      ArrayList var5 = new ArrayList();

      for (String var7 : var1) {
         if (var7.toLowerCase(Locale.ROOT).startsWith(var3)) {
            var5.add(var7);
         }
      }

      return var5;
   }

   private Biome parseBiome(String var1) {
      try {
         Biome var2 = Biome.valueOf(var1.toUpperCase(Locale.ROOT));
         return var2 == Biome.CUSTOM ? null : var2;
      } catch (IllegalArgumentException var3) {
         return null;
      }
   }

   private boolean isInsideWorldBorder(World var1, double var2, double var4) {
      WorldBorder var6 = var1.getWorldBorder();
      Location var7 = var6.getCenter();
      double var8 = var6.getSize() / 2.0;
      return var2 >= var7.getX() - var8 && var2 <= var7.getX() + var8 && var4 >= var7.getZ() - var8 && var4 <= var7.getZ() + var8;
   }

   private void loadPlayerData() {
      this.playerDataFile = new File(this.getDataFolder(), "playerdata.yml");
      if (!this.playerDataFile.exists()) {
         try {
            File var1 = this.playerDataFile.getParentFile();
            if (var1 != null && !var1.exists() && !var1.mkdirs()) {
               this.getLogger().warning("Could not create parent directories for playerdata.yml");
            }

            if (!this.playerDataFile.createNewFile()) {
               this.getLogger().warning("playerdata.yml already exists or could not be created");
            }
         } catch (Exception var2) {
            this.getLogger().warning("Could not create playerdata.yml: " + var2.getMessage());
         }
      }

      this.playerData = YamlConfiguration.loadConfiguration(this.playerDataFile);
   }

   private void loadMessages() {
      this.messages = this.loadMessagesConfiguration();
   }

   private FileConfiguration loadMessagesConfiguration() {
      File var1 = new File(this.getDataFolder(), "messages.yml");
      if (!var1.exists()) {
         this.saveResource("messages.yml", false);
      }

      return YamlConfiguration.loadConfiguration(var1);
   }

   private void repairLegacyDefaultMessages() {
      File var1 = new File(this.getDataFolder(), "messages.yml");
      if (var1.isFile()) {
         try {
            String var2 = Files.readString(var1.toPath(), StandardCharsets.UTF_8);
            boolean var3 = var2.contains("You must wait {cooldown} seconds before using RTP again!");
            boolean var4 = var2.contains("搂6[") || var2.contains("闅忔満浼");
            if (var3 || var4) {
               this.saveResource("messages.yml", true);
               this.getLogger().info("[随机传送] 已将旧版默认语言文件升级为 UTF-8 中文。");
            }
         } catch (IOException var5) {
            this.getLogger().warning("[随机传送] 检查旧版语言文件失败，将继续使用原文件：" + var5.getMessage());
         }
      }
   }

   private void savePlayerData() {
      if (this.playerData != null && this.playerDataFile != null) {
         if (this.stopping) {
            this.saveYamlNow(this.playerData, this.playerDataFile);
         } else {
            this.saveYamlAsync(this.playerData, this.playerDataFile, "qrtp-playerdata");
         }
      }
   }

   private String getMessageRaw(String var1) {
      String var2 = this.messages.getString(var1);
      if (var2 != null) {
         return var2;
      }

      return switch (var1) {
         case "already-processing-message" -> "§c你已经有一个随机传送任务正在执行。";
         case "queue-full-message" -> "§c当前使用人数较多，请稍后重试。";
         case "request-queued-message" -> "§7已加入随机传送等待队列。";
         case "search-start-message" -> "§7正在寻找安全落点……";
         case "search-timeout-message" -> "§c寻找安全落点超时，请重试。";
         case "biome-safe-teleport-message" -> "§c在生物群系 {biome} 中没有找到安全陆地。";
         case "teleport-failed-message" -> "§c传送被其他插件或服务器状态阻止。";
         case "invalid-state-message" -> "§c你当前的状态不能随机传送。";
         case "world-not-found-message" -> "§c找不到世界：{world}";
         case "qrtp-usage-message" -> "§e用法：/qrtp reload";
         case "reload-success-message" -> "§a随机传送配置与语言已安全重载。";
         case "reload-failed-message" -> "§c重载失败，请查看后台日志。";
         case "reload-cancelled-message" -> "§c模块重载，本次随机传送已取消。";
         case "rtp-world-usage-message" -> "§c用法：/rtp world <世界>";
         case "rtp-biome-usage-message" -> "§cUsage: /rtp biome <biome>";
         case "invalid-biome-message" -> "§cInvalid biome: {biome}";
         case "rtpas-usage-message" -> "§eUsage: /rtpas <player> <world|biome> <value>";
         case "rtpas-invalid-mode-message" -> "§cMode must be 'world' or 'biome'.";
         case "player-not-online-message" -> "§cPlayer not online: {player}";
         case "admin-queue-full-message" -> "§cRTP queue is full for {player}.";
         case "admin-rtp-success-message" -> "§aTeleported {player} to a safe random location.";
         case "admin-rtp-failed-message" -> "§cRTP failed for {player}.";
         case "update-available-message" -> "§eA newer qRTP version is available: §f{current} §7-> §a{latest}";
         default -> "";
      };
   }

   private String getPrefix() {
      return this.messages.getString("prefix", "");
   }

   public String getMessage(String var1) {
      String var2 = this.messages.getString(var1);
      return var2 != null ? var2 : "§cNachricht nicht gefunden!";
   }

   private Component formatMessage(String var1) {
      return this.formatMessage(var1, Map.of());
   }

   private Component formatMessage(String var1, Map<String, String> var2) {
      return this.formatRawMessage(this.getMessageRaw(var1), var2, var1);
   }

   private Component formatMessage(String var1, Player var2, Location var3, int var4, double var5) {
      return this.formatRawMessage(this.getMessageRaw(var1), this.createTeleportPlaceholders(var2, var3, var4, var5), var1, true, true);
   }

   private Component formatVisualMessage(String var1) {
      return this.formatVisualMessage(var1, Map.of());
   }

   private Component formatVisualMessage(String var1, Map<String, String> var2) {
      return this.formatRawMessage(this.getMessageRaw(var1), var2, var1, false, false);
   }

   private Component formatVisualMessage(String var1, Player var2, Location var3, int var4, double var5) {
      return this.formatRawMessage(this.getMessageRaw(var1), this.createTeleportPlaceholders(var2, var3, var4, var5), var1, false, false);
   }

   private Component formatRawMessage(String var1) {
      return this.formatRawMessage(var1, Map.of());
   }

   private Component formatRawMessage(String var1, Map<String, String> var2) {
      return this.formatRawMessage(var1, var2, null);
   }

   private Component formatRawMessage(String var1, Map<String, String> var2, String var3) {
      return this.formatRawMessage(var1, var2, var3, true, true);
   }

   private Component formatRawMessage(String var1, Map<String, String> var2, String var3, boolean var4, boolean var5) {
      return this.deserializeMessage(this.renderMessageText(var1, var2, var3, var4, var5));
   }

   private String renderMessageText(String var1, Map<String, String> var2, String var3, boolean var4, boolean var5) {
      String var6 = this.applyPlaceholders(this.getPrefix(), var2);
      String var7 = this.applyPlaceholders(var1, var2);
      String var8 = this.getMessageWrapper();
      if (var5 && !var8.isEmpty() && !this.containsWrapperPlaceholder(var7)) {
         return this.applyWrapperPlaceholders(var8, var6, var7, var2);
      } else if (var5 && this.containsWrapperPlaceholder(var7)) {
         String var9 = this.getFallbackMessagePlaceholder(var2, var3);
         return this.applyWrapperPlaceholders(var7, var6, var9, var2);
      } else {
         return var4 ? var6 + var7 : var7;
      }
   }

   private String getMessageWrapper() {
      for (String var2 : List.of("message-format", "message-wrapper", "format")) {
         String var3 = this.messages.getString(var2);
         if (var3 != null && !var3.isBlank()) {
            return var3;
         }
      }

      return "";
   }

   private boolean containsWrapperPlaceholder(String var1) {
      return var1 != null
         && (
            var1.contains("[PREFIX]")
               || var1.contains("[MESSAGE]")
               || var1.contains("{prefix}")
               || var1.contains("{message}")
               || var1.contains("%prefix%")
               || var1.contains("%message%")
         );
   }

   private String applyWrapperPlaceholders(String var1, String var2, String var3, Map<String, String> var4) {
      String var5 = var1.replace("[PREFIX]", var2)
         .replace("[prefix]", var2)
         .replace("{prefix}", var2)
         .replace("%prefix%", var2)
         .replace("[MESSAGE]", var3)
         .replace("[message]", var3)
         .replace("{message}", var3)
         .replace("%message%", var3);
      return this.applyPlaceholders(var5, var4);
   }

   private String getFallbackMessagePlaceholder(Map<String, String> var1, String var2) {
      for (String var5 : List.of("[MESSAGE]", "[message]", "{message}", "%message%")) {
         String var6 = (String)var1.get(var5);
         if (var6 != null) {
            return var6;
         }
      }

      if (var2 != null) {
         for (String var8 : List.of(var2 + "-text", var2 + "-body", var2 + ".text", var2 + ".message")) {
            String var9 = this.messages.getString(var8);
            if (var9 != null) {
               return this.applyPlaceholders(var9, var1);
            }
         }
      }

      String var3;
      return (var3 = this.messages.getString("message")) != null ? this.applyPlaceholders(var3, var1) : "";
   }

   private Component deserializeMessage(String var1) {
      if (var1 == null || var1.isEmpty()) {
         return Component.empty();
      }

      if (!var1.contains("§") && !var1.contains("&")) {
         return this.miniMessage.deserialize(var1);
      }

      String var2 = var1.replace('&', '§');
      return LegacyComponentSerializer.legacySection().deserialize(var2);
   }

   private Map<String, String> createTeleportPlaceholders(Player var1, Location var2, int var3, double var4) {
      String var6 = var1 != null ? var1.getName() : "unknown";
      String var7 = var2 != null && var2.getWorld() != null ? var2.getWorld().getName() : "unknown";
      return Map.of(
         "{player}",
         var6,
         "{world}",
         var7,
         "{x}",
         var2 != null ? String.valueOf(var2.getBlockX()) : "0",
         "{y}",
         var2 != null ? String.valueOf(var2.getBlockY()) : "0",
         "{z}",
         var2 != null ? String.valueOf(var2.getBlockZ()) : "0",
         "{rtp_count}",
         String.valueOf(var3),
         "{rtp_blocks}",
         String.valueOf((int)var4)
      );
   }

   private String applyPlaceholders(String var1, Map<String, String> var2) {
      if (var1 == null) {
         return "";
      }

      String var3 = var1;

      for (Entry var5 : var2.entrySet()) {
         var3 = var3.replace((CharSequence)var5.getKey(), (CharSequence)var5.getValue());
      }

      return var3;
   }

   private void sendToPlayer(@NotNull Player var1, @NotNull Component var2) {
      var1.sendMessage(LegacyComponentSerializer.legacySection().serialize(var2));
   }

   private void sendToSender(@NotNull CommandSender var1, @NotNull Component var2) {
      var1.sendMessage(LegacyComponentSerializer.legacySection().serialize(var2));
   }

   private void showTitleToPlayer(@NotNull Player var1, @NotNull Component var2, @NotNull Component var3) {
      String var4 = LegacyComponentSerializer.legacySection().serialize(var2);
      String var5 = LegacyComponentSerializer.legacySection().serialize(var3);
      var1.sendTitle(var4, var5, 10, 70, 20);
   }

   private void playSoundByName(@NotNull Player var1, String var2) {
      if (var2 != null && !var2.isEmpty()) {
         try {
            Sound var3 = Sound.valueOf(var2);
            var1.playSound(var1.getLocation(), var3, 1.0F, 1.0F);
         } catch (IllegalArgumentException var4) {
            this.sendToPlayer(var1, this.formatMessage("sound-invalid-message"));
         } catch (Exception var5) {
            this.getLogger().warning("Failed to play sound '" + var2 + "': " + var5.getMessage());
         }
      }
   }

   private void notifyFeedback(RtpRequest var1, String var2, Map<String, String> var3) {
      if (var1.feedbackSender != null) {
         this.sendToSender(var1.feedbackSender, this.formatMessage(var2, var3));
      }
   }

   private boolean hasBypass(Player var1, String var2) {
      return var1.hasPermission("qrtp.bypass") || var1.hasPermission(var2);
   }

   private enum CandidateOutcome {
      TELEPORTED,
      REJECTED,
      WAITING,
      FAILED;
   }

   private enum ChunkPreparationResult {
      READY,
      LOADING,
      FAILED;
   }

   private enum TeleportResult {
      SUCCESS,
      VALIDATION_FAILED,
      FAILED;
   }

   private record UpdateStatus(String latestVersion) {
   }
}
