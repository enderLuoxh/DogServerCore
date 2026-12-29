package cn.dogserver.skins;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.xephi.authme.events.LoginEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpClient.Builder;
import java.net.http.HttpClient.Redirect;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap.KeySetView;
import java.util.concurrent.ThreadPoolExecutor.AbortPolicy;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerLoginEvent.Result;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.inventory.view.AnvilView;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.geyser.api.GeyserApi;
import org.geysermc.geyser.api.connection.GeyserConnection;
import org.geysermc.geyser.api.skin.Cape;
import org.geysermc.geyser.api.skin.Skin;
import org.geysermc.geyser.api.skin.SkinData;
import org.geysermc.geyser.api.skin.SkinGeometry;

public final class DogSkinSync extends LegacyPluginAdapter implements Listener, TabCompleter {
   private static final String TEXTURES = "textures";
   private static final String SAVE_JOB_ID = "skin-state-save";
   private static final String JAVA_BRIDGE_JOB_ID = "skin-java-viewers";
   private static final long ERROR_LOG_INTERVAL = TimeUnit.MINUTES.toMillis(5L);
   private static final long MANUAL_FETCH_COOLDOWN = TimeUnit.MINUTES.toMillis(2L);
   private final Map<String, DogSkinSync.SkinRecord> signedCache = new ConcurrentHashMap<>();
   private final Map<String, String> assignments = new ConcurrentHashMap<>();
   private final Map<String, String> playerCacheKeys = new ConcurrentHashMap<>();
   private final Map<UUID, DogSkinSync.RawSkin> rawSkins = new ConcurrentHashMap<>();
   private final Map<UUID, Long> uploadTicketTimes = new ConcurrentHashMap<>();
   private final Map<UUID, Long> manualFetchTimes = new ConcurrentHashMap<>();
   private final Set<UUID> manualBedrockFetches = ConcurrentHashMap.newKeySet();
   private final Map<UUID, String> appliedHashes = new ConcurrentHashMap<>();
   private final Map<UUID, DogSkinSync.SkinRecord> deferredProfiles = new ConcurrentHashMap<>();
   private final Set<UUID> forcedRefreshes = ConcurrentHashMap.newKeySet();
   private final Set<UUID> refreshInProgress = ConcurrentHashMap.newKeySet();
   private final Set<UUID> openingMenu = ConcurrentHashMap.newKeySet();
   private final Map<UUID, Inventory> skinInputMenus = new ConcurrentHashMap<>();
   private final Set<UUID> bedrockFetchInProgress = ConcurrentHashMap.newKeySet();
   private final Set<UUID> bedrockRefreshedThisSession = ConcurrentHashMap.newKeySet();
   private final AtomicBoolean cacheDirty = new AtomicBoolean();
   private final AtomicBoolean playerCacheDirty = new AtomicBoolean();
   private final AtomicLong lastSuccess = new AtomicLong();
   private final AtomicLong lastErrorLog = new AtomicLong();
   private final AtomicReference<String> lastError = new AtomicReference<>("");
   private File cacheFile;
   private File assignmentFile;
   private File playerCacheFile;
   private ExecutorService ioPool;
   private Semaphore networkSlots;
   private HttpClient http;
   private SkinUploadServer uploadServer;
   private volatile boolean stopping;
   private BedrockJavaSkinBridge javaSkinBridge;
   private final Map<UUID, String> desiredJavaSkins = new ConcurrentHashMap<>();
   private final Map<UUID, Long> javaSkinRetryAt = new ConcurrentHashMap<>();
   private final Map<UUID, Integer> javaSkinAttempts = new ConcurrentHashMap<>();
   private final Set<String> javaSkinsInFlight = ConcurrentHashMap.newKeySet();

   public DogSkinSync(DogServerCore var1) {
      super(var1, "DogSkinSync", "features.skins", "data/skins");
   }

   @Override
   protected boolean persistConfigOnDisable() {
      return false;
   }

   @Override
   public void onEnable() {
      this.importLegacyFolderIfEmpty("DogSkinSync");
      this.saveDefaultConfig();
      this.cacheFile = new File(this.getDataFolder(), "skin-cache.yml");
      this.assignmentFile = new File(this.getDataFolder(), "assignments.yml");
      this.playerCacheFile = new File(this.getDataFolder(), "player-skin-cache.yml");
      this.loadCache();
      this.loadAssignments();
      this.loadPlayerCacheKeys();

      try {
         if (BedrockSkinMenuMigration.apply(new File(this.core().getDataFolder(), "data/menu/bedrock_menus/personal_appearance.yml").toPath())
            && this.core().menuModule() != null
            && this.core().menuModule().isEnabled()) {
            Method var1 = this.core().menuModule().getClass().getDeclaredMethod("loadMenuPages");
            var1.setAccessible(true);
            var1.invoke(this.core().menuModule());
            if (this.core().menuModule().getBedrockMenuManager() != null) {
               this.core().menuModule().getBedrockMenuManager().loadAllMenus();
            }
         }
      } catch (IOException | ReflectiveOperationException var3) {
         this.getLogger().warning("基岩皮肤菜单入口整理失败；命令层仍会阻止服务端换肤：" + shortMessage(var3));
      }

      this.createNetworkRuntime();
      this.getLogger().info("Java 正版皮肤获取、缓存与 Paper 自身刷新已内置 Core，无需 SkinsRestorer 插件。");
      this.startUploadServer();
      if (this.getConfig().getBoolean("bedrock.java-viewer-bridge", true) && Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
         try {
            this.javaSkinBridge = new BedrockJavaSkinBridge();
            this.javaSkinBridge.start();
            this.getLogger().info("Java 观看基岩皮肤桥接已启用：原始皮肤内容缓存 / PacketEvents 定向下发 / MineSkin 签名。");
            Bukkit.getOnlinePlayers().stream().filter(this::looksBedrock).forEach(var1x -> this.javaSkinBridge.markBedrock(var1x.getUniqueId()));
            this.core().kernel().onSecondGrid("skin-sync", "skin-java-viewers", 200L, () -> {
               for (Player var2x : Bukkit.getOnlinePlayers()) {
                  GeyserConnection var3x = this.geyserConnection(var2x.getUniqueId());
                  if (var3x != null) {
                     this.queueBedrockJavaSkin(var2x, var3x);
                  }
               }
            });
         } catch (Throwable var2) {
            this.javaSkinBridge = null;
            this.recordFailure("Java 观看基岩皮肤桥接初始化失败：" + shortMessage(var2));
         }
      }

      Bukkit.getPluginManager().registerEvents(this, this);
      if (Bukkit.getPluginManager().isPluginEnabled("AuthMe")) {
         Bukkit.getPluginManager().registerEvents(new DogSkinSync.AuthMeHook(), this);
      }

      this.core().kernel().onSecondGrid("skin-sync", "skin-state-save", 600L, this::saveStateIfDirty);
      Bukkit.getScheduler().runTaskLater(this, () -> Bukkit.getOnlinePlayers().forEach(this::handlePlayer), 40L);
      this.getLogger().info("Java 皮肤获取/上传与 Java 观看基岩皮肤桥接已启用；基岩自身换肤由客户端和 Geyser 管理。");
      this.getLogger().info("请移除独立 GeyserSkinManager 与 SkinsRestorer，避免多个插件重复修改玩家档案。");
   }

   @Override
   public void onDisable() {
      this.stopping = true;
      this.skinInputMenus.clear();
      this.deferredProfiles.clear();
      this.forcedRefreshes.clear();
      this.manualBedrockFetches.clear();
      this.core().kernel().cancel("skin-sync", "skin-state-save");
      this.core().kernel().cancel("skin-sync", "skin-java-viewers");
      if (this.javaSkinBridge != null) {
         this.javaSkinBridge.close();
         this.javaSkinBridge = null;
      }

      this.desiredJavaSkins.clear();
      this.javaSkinRetryAt.clear();
      this.javaSkinAttempts.clear();
      this.cancelOwnTasks();
      this.saveCache(true);
      this.saveAssignments(true);
      this.savePlayerCacheKeys(true);
      this.rawSkins.clear();
      if (this.uploadServer != null) {
         this.uploadServer.close();
         this.uploadServer = null;
      }

      if (this.ioPool != null) {
         this.ioPool.shutdownNow();

         try {
            this.ioPool.awaitTermination(2L, TimeUnit.SECONDS);
         } catch (InterruptedException var2) {
            Thread.currentThread().interrupt();
         }
      }
   }

   private void createNetworkRuntime() {
      int var1 = clamp(this.getConfig().getInt("network.io-threads", 2), 1, 4);
      int var2 = clamp(this.getConfig().getInt("network.max-concurrent-requests", 2), 1, 4);
      int var3 = clamp(this.getConfig().getInt("network.queue-capacity", 64), 16, 256);
      ThreadPoolExecutor var4 = new ThreadPoolExecutor(var1, var1, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(var3), var1x -> {
         Thread var2x = new Thread(var1x, "DogSkinSync-IO");
         var2x.setDaemon(true);
         var2x.setUncaughtExceptionHandler((var1xx, var2xx) -> this.recordFailure("后台皮肤任务异常：" + shortMessage(var2xx)));
         return var2x;
      }, new AbortPolicy());
      var4.allowCoreThreadTimeOut(true);
      this.ioPool = var4;
      this.networkSlots = new Semaphore(var2);
      Builder var5 = HttpClient.newBuilder()
         .connectTimeout(Duration.ofSeconds(clamp(this.getConfig().getInt("network.connect-timeout-seconds", 5), 2, 15)))
         .followRedirects(Redirect.NORMAL);
      String var6 = this.getConfig().getString("network.proxy.host", "").trim();
      int var7 = this.getConfig().getInt("network.proxy.port", 0);
      if (!var6.isBlank() && var7 > 0 && var7 <= 65535) {
         var5.proxy(ProxySelector.of(new InetSocketAddress(var6, var7)));
      }

      this.http = var5.build();
   }

   private void startUploadServer() {
      if (!this.getConfig().getBoolean("upload.enabled", true)) {
         this.getLogger().info("网页皮肤上传未启用；正版 Java 自动皮肤与基岩客户端皮肤仍正常工作。");
      } else {
         if (!this.mineSkinConfigured()) {
            this.getLogger().warning("网页皮肤上传尚未配置 MineSkin API Key；网页会启动，但不会向玩家签发上传代码。");
         }

         try (InputStream var1 = this.getResource("upload.html")) {
            if (var1 == null) {
               throw new IOException("缺少 upload.html");
            }

            String var2 = new String(var1.readAllBytes(), StandardCharsets.UTF_8);
            String var3 = this.getConfig().getString("upload.bind-address", "0.0.0.0").trim();
            int var4 = clamp(this.getConfig().getInt("upload.port", 8765), 1024, 65535);
            int var5 = clamp(this.getConfig().getInt("upload.ticket-minutes", 10), 1, 30);
            int var6 = clamp(this.getConfig().getInt("upload.max-file-kb", 128), 16, 1024) * 1024;
            String var7 = this.getConfig().getString("upload.public-url", "").trim();
            String var8 = this.getConfig().getString("upload.player-url", "").trim();
            String var9 = var8.isBlank() ? var7 : var8;
            this.uploadServer = new SkinUploadServer(this.getLogger(), var3, var4, var7, var9, var5, var6, var2, this::acceptWebUpload);
            this.uploadServer.start();
            this.discardLegacyLocalAssignments();
            this.getLogger().info("皮肤上传网页已监听 " + var3 + ":" + var4 + "；本机/NAT 地址：" + this.uploadServer.localUrl() + "；玩家访问地址：" + this.uploadServer.publicUrl());
         } catch (Throwable var12) {
            this.uploadServer = null;
            this.getLogger().severe("启动皮肤上传网页失败，已仅停用网页上传：" + shortMessage(var12));
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGH)
   public void onPlayerLogin(PlayerLoginEvent var1) {
      if (var1.getResult() == Result.ALLOWED) {
         if (this.javaSkinBridge != null && this.looksBedrock(var1.getPlayer())) {
            this.javaSkinBridge.markBedrock(var1.getPlayer().getUniqueId());
         }

         if (!this.useNativeBedrockSkin(var1.getPlayer())) {
            DogSkinSync.SkinRecord var2 = this.rememberedRecord(var1.getPlayer());
            if (var2 == null) {
               String var3 = this.sourceName(var1.getPlayer());
               var2 = this.signedCache.get(javaKey(var3));
            }

            if (var2 != null && this.javaSkinBridge != null && !var2.signature().isBlank()) {
               this.javaSkinBridge.put(var1.getPlayer().getUniqueId(), var2.value(), var2.signature());
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onJoin(PlayerJoinEvent var1) {
      UUID var2 = var1.getPlayer().getUniqueId();
      List var3 = this.getConfig().getIntegerList("refresh.restore-delay-ticks");
      if (var3.isEmpty()) {
         var3 = List.of(1, 20, 80);
      }

      for (int var5 : (java.lang.Iterable<Integer>) var3) {
         long var6 = Math.max(1L, Math.min(400L, var5));
         Bukkit.getScheduler().runTaskLater(this, () -> this.restoreJoinSkin(var2), var6);
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      UUID var2 = var1.getPlayer().getUniqueId();
      if (this.javaSkinBridge != null) {
         this.javaSkinBridge.forget(var2);
      }

      this.desiredJavaSkins.remove(var2);
      this.javaSkinRetryAt.remove(var2);
      this.javaSkinAttempts.remove(var2);
      this.rawSkins.remove(var2);
      this.appliedHashes.remove(var2);
      this.deferredProfiles.remove(var2);
      this.forcedRefreshes.remove(var2);
      this.refreshInProgress.remove(var2);
      this.bedrockFetchInProgress.remove(var2);
      this.bedrockRefreshedThisSession.remove(var2);
      this.manualBedrockFetches.remove(var2);
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onChangedWorld(PlayerChangedWorldEvent var1) {
      this.scheduleRestoreAfterStateRefresh(var1.getPlayer().getUniqueId());
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onRespawn(PlayerRespawnEvent var1) {
      this.scheduleRestoreAfterStateRefresh(var1.getPlayer().getUniqueId());
   }

   private void scheduleRestoreAfterStateRefresh(UUID var1) {
      for (long var3 : List.of(2L, 20L, 80L)) {
         Bukkit.getScheduler().runTaskLater(this, () -> this.restoreJoinSkin(var1), var3);
      }
   }

   private void restoreJoinSkin(UUID var1) {
      Player var2 = Bukkit.getPlayer(var1);
      if (!this.stopping && var2 != null && var2.isOnline()) {
         DogSkinSync.SkinRecord var3 = this.useNativeBedrockSkin(var2) ? null : this.rememberedRecord(var2);
         if (var3 != null) {
            this.applyProfile(var2, var3, true);
            if ("JAVA".equalsIgnoreCase(var3.type())) {
               this.ensureRawJava(var1, var3);
            }
         }

         this.handlePlayer(var2);
      }
   }

   private void handlePlayer(Player var1) {
      if (!this.stopping && var1.isOnline()) {
         if (this.looksBedrock(var1)) {
            GeyserConnection var5 = this.geyserConnection(var1.getUniqueId());
            if (var5 != null) {
               this.queueBedrockJavaSkin(var1, var5);
               this.sendAllRawTo(var5);
            }
         } else {
            String var2 = this.assignmentValue(var1);
            if (this.isCustomAssignment(var2)) {
               DogSkinSync.SkinRecord var6 = this.signedCache.get(var2);
               if (var6 != null) {
                  this.applyProfile(var1, var6, true);
                  this.rememberPlayerRecord(var1, var2);
                  this.ensureRawJava(var1.getUniqueId(), var6);
               } else {
                  this.getLogger().warning("玩家 " + var1.getName() + " 的网页皮肤缓存缺失，已保留当前皮肤。");
               }
            } else if (this.hasExplicitAssignment(var1)) {
               this.handleJava(var1, true);
            } else {
               GeyserConnection var3 = this.geyserConnection(var1.getUniqueId());
               if (var3 != null) {
                  this.handleBedrock(var1, var3);
               } else if (this.looksBedrock(var1)) {
                  if (this.useNativeBedrockSkin(var1)) {
                     return;
                  }

                  DogSkinSync.SkinRecord var4 = this.rememberedRecord(var1);
                  if (var4 != null) {
                     this.applyProfile(var1, var4, true);
                  }
               } else {
                  this.handleJava(var1, true);
               }
            }
         }
      }
   }

   private void handleJava(Player var1, boolean var2) {
      if (this.getConfig().getBoolean("java.enabled", true)) {
         String var3 = this.sourceName(var1);
         String var4 = javaKey(var3);
         DogSkinSync.SkinRecord var5 = this.signedCache.get(var4);
         if (var5 != null) {
            this.applyProfile(var1, var5, var2);
            this.rememberPlayerRecord(var1, var4);
            this.ensureRawJava(var1.getUniqueId(), var5);
         }

         if (var5 == null || !this.isFresh(var5)) {
            this.dispatchIo(() -> {
               DogSkinSync.SkinRecord var4x = this.withNetworkPermit(() -> this.fetchJavaSkin(var3));
               if (var4x != null) {
                  this.storeSkinRecord(var4, var4x);
                  DogSkinSync.RawSkin var5x = this.withNetworkPermit(() -> this.rawFromSigned(var4x));
                  if (var5x != null) {
                     this.rawSkins.put(var1.getUniqueId(), var5x);
                  }

                  Bukkit.getScheduler().runTask(this, () -> {
                     Player var5xx = Bukkit.getPlayer(var1.getUniqueId());
                     if (var5xx != null) {
                        this.rememberPlayerRecord(var5xx, var4);
                        this.applyProfile(var5xx, var4x, true);
                        if (var5x != null) {
                           this.broadcastRawSkin(var5xx.getUniqueId(), var5x);
                        }
                     }
                  });
               }
            });
         }
      }
   }

   private void handleBedrock(Player var1, GeyserConnection var2) {
      if (this.getConfig().getBoolean("bedrock.enabled", true)) {
         if (this.useNativeBedrockSkin(var1)) {
            this.captureBedrockRaw(var1.getUniqueId(), var2);
            this.sendAllRawTo(var2);
            this.queueBedrockJavaSkin(var1, var2);
         } else {
            String var3 = safe(var2.xuid());
            if (var3.isBlank()) {
               this.captureBedrockRaw(var1.getUniqueId(), var2);
               this.sendAllRawTo(var2);
               this.getLogger().warning("无法读取基岩玩家 " + var1.getName() + " 的 XUID，本次仅执行基岩端原始皮肤同步。");
            } else {
               String var4 = bedrockKey(var3);
               DogSkinSync.SkinRecord var5 = this.signedCache.get(var4);
               if (var5 != null && var5.signature().isBlank()) {
                  var5 = null;
               }

               if (var5 != null) {
                  this.rememberPlayerRecord(var1, var4);
                  this.applyProfile(var1, var5, true);
               }

               this.captureBedrockRaw(var1.getUniqueId(), var2);
               this.sendAllRawTo(var2);
               boolean var6 = this.bedrockRefreshedThisSession.add(var1.getUniqueId());
               if ((var5 == null || !this.isFresh(var5) || var6) && this.bedrockFetchInProgress.add(var1.getUniqueId())) {
                  this.scheduleBedrockFetch(var1.getUniqueId(), var3, 0);
               }
            }
         }
      }
   }

   private void scheduleBedrockFetch(UUID var1, String var2, int var3) {
      List var4 = this.getConfig().getIntegerList("bedrock.retry-seconds");
      if (var4.isEmpty()) {
         var4 = List.of(3, 15, 45, 120);
      }

      int var5 = var4.size();
      long var6 = var3 == 0 ? 1L : ((Integer)var4.get(Math.min(var3 - 1, var5 - 1))).intValue();
      Bukkit.getScheduler().runTaskLaterAsynchronously(this, () -> {
         if (!this.stopping) {
            DogSkinSync.SkinRecord var5x = this.withNetworkPermit(() -> this.fetchBedrockSkin(var2));
            if (var5x != null) {
               this.storeSkinRecord(bedrockKey(var2), var5x);
               Bukkit.getScheduler().runTask(this, () -> {
                  this.bedrockFetchInProgress.remove(var1);
                  Player var4xx = Bukkit.getPlayer(var1);
                  if (var4xx != null) {
                     this.rememberPlayerRecord(var4xx, bedrockKey(var2));
                     this.applyProfile(var4xx, var5x, true);
                     DogSkinSync.RawSkin var5xx = this.rawSkins.get(var1);
                     if (var5xx != null) {
                        this.broadcastRawSkin(var1, var5xx);
                     }

                     if (this.manualBedrockFetches.remove(var1)) {
                        var4xx.sendMessage(color("&a基岩皮肤获取成功，已尝试应用最新皮肤。"));
                     }
                  } else {
                     this.manualBedrockFetches.remove(var1);
                  }
               });
            } else if (var3 < var5) {
               this.scheduleBedrockFetch(var1, var2, var3 + 1);
            } else {
               this.bedrockFetchInProgress.remove(var1);
               if (this.manualBedrockFetches.remove(var1)) {
                  Bukkit.getScheduler().runTask(this, () -> {
                     Player var1xx = Bukkit.getPlayer(var1);
                     if (var1xx != null) {
                        var1xx.sendMessage(color("&c基岩皮肤获取失败；已保留当前或缓存皮肤，请稍后重试。"));
                     }
                  });
               }
            }
         }
      }, var6 * 20L);
   }

   private void captureBedrockRaw(UUID var1, GeyserConnection var2) {
      if (this.getConfig().getBoolean("bedrock.direct-bedrock-sync", true)) {
         try {
            Object var3 = this.invoke(var2, "getClientData");
            if (var3 == null) {
               return;
            }

            byte[] var4 = safeBytes(this.invoke(var3, "getSkinData"));
            if (!this.validRawSkin(var4)) {
               this.debug("忽略无效基岩皮肤数据：" + var1 + "，长度 " + var4.length);
               return;
            }

            String var5 = safe((String)this.invoke(var3, "getSkinId"));
            String var6 = safe((String)this.invoke(var3, "getArmSize"));
            byte[] var7 = safeBytes(this.invoke(var3, "getCapeData"));
            String var8 = safe((String)this.invoke(var3, "getCapeId"));
            byte[] var9 = safeBytes(this.invoke(var3, "getGeometryName"));
            byte[] var10 = safeBytes(this.invoke(var3, "getGeometryData"));
            SkinGeometry var11;
            if (var9.length > 0 && var9.length < 65536 && var10.length > 0 && var10.length < 1048576) {
               var11 = new SkinGeometry(new String(var9, StandardCharsets.UTF_8), new String(var10, StandardCharsets.UTF_8));
            } else {
               var11 = "slim".equalsIgnoreCase(var6) ? SkinGeometry.SLIM : SkinGeometry.WIDE;
            }

            SkinData var12 = new SkinData(new Skin(var5, var4, false), new Cape("", var8, var7, var7.length == 0), var11);
            DogSkinSync.RawSkin var13 = new DogSkinSync.RawSkin(var12, sha256(var4));
            this.rawSkins.put(var1, var13);
            this.broadcastRawSkin(var1, var13);
         } catch (Throwable var14) {
            this.debug("读取基岩原始皮肤失败，已安全降级：" + shortMessage(var14));
         }
      }
   }

   private void queueBedrockJavaSkin(Player var1, GeyserConnection var2) {
      if (!this.stopping && this.javaSkinBridge != null && this.getConfig().getBoolean("bedrock.enabled", true)) {
         UUID var3 = var1.getUniqueId();
         this.javaSkinBridge.markBedrock(var3);

         try {
            Object var4 = this.invoke(var2, "getClientData");
            if (var4 == null) {
               return;
            }

            byte[] var5 = safeBytes(this.invoke(var4, "getSkinData"));
            int var6 = ((Number)this.invoke(var4, "getSkinImageWidth")).intValue();
            int var7 = ((Number)this.invoke(var4, "getSkinImageHeight")).intValue();
            if (Boolean.TRUE.equals(this.invoke(var4, "isPersonaSkin")) || !BedrockJavaSkinBridge.supported(var5, var6, var7)) {
               this.javaSkinBridge.clearTexture(var3);
               this.desiredJavaSkins.remove(var3);
               return;
            }

            boolean var8 = "slim".equalsIgnoreCase(safe((String)this.invoke(var4, "getArmSize")));
            String var9 = "bedrock-java:" + var6 + "x" + var7 + ":" + var8 + ":" + sha256(var5);
            String var10 = this.desiredJavaSkins.put(var3, var9);
            if (!var9.equals(var10)) {
               this.javaSkinRetryAt.remove(var3);
               this.javaSkinAttempts.remove(var3);
            }

            DogSkinSync.SkinRecord var11 = this.signedCache.get(var9);
            if (var11 != null && !var11.signature().isBlank()) {
               if (this.javaSkinBridge.put(var3, var11.value(), var11.signature())) {
                  for (Player var13 : Bukkit.getOnlinePlayers()) {
                     if (!var13.getUniqueId().equals(var3) && !this.looksBedrock(var13) && var13.canSee(var1)) {
                        var13.hidePlayer(this, var1);
                        var13.showPlayer(this, var1);
                     }
                  }
               }

               return;
            }

            long var12 = System.currentTimeMillis();
            if (this.javaSkinAttempts.getOrDefault(var3, 0) >= 3
               || this.javaSkinRetryAt.getOrDefault(var3, 0L) > var12
               || this.javaSkinsInFlight.contains(var9)) {
               return;
            }

            if (!this.mineSkinConfigured()) {
               this.javaSkinRetryAt.put(var3, var12 + TimeUnit.MINUTES.toMillis(5L));
               this.recordTransientFailure("Java 观看基岩皮肤需要签名纹理，但 MineSkin API Key 未配置。");
               return;
            }

            byte[] var14 = (byte[])var5.clone();
            String var15 = var1.getName();
            this.javaSkinAttempts.merge(var3, 1, Integer::sum);
            this.javaSkinRetryAt.put(var3, var12 + TimeUnit.MINUTES.toMillis(2L));
            if (!this.javaSkinsInFlight.add(var9)) {
               return;
            }

            if (!this.dispatchIo(() -> {
               try {
                  byte[] var7x = BedrockJavaSkinBridge.png(var14, var6, var7);
                  DogSkinSync.SkinRecord var8x = this.generateMineSkin(var15, var7x, var8);
                  if (var8x == null || this.stopping) {
                     return;
                  }

                  DogSkinSync.SkinRecord var9x = this.createRecord("BEDROCK_JAVA", var9, var8x.value(), var8x.signature());
                  if (var9x != null) {
                     this.storeSkinRecord(var9, var9x);
                     Bukkit.getScheduler().runTask(this, () -> {
                        if (!this.stopping && this.javaSkinBridge != null) {
                           for (Player var3xx : Bukkit.getOnlinePlayers()) {
                              if (var9.equals(this.desiredJavaSkins.get(var3xx.getUniqueId()))) {
                                 GeyserConnection var4xx = this.geyserConnection(var3xx.getUniqueId());
                                 if (var4xx != null) {
                                    this.queueBedrockJavaSkin(var3xx, var4xx);
                                 }
                              }
                           }
                        }
                     });
                     return;
                  }
               } catch (Throwable var13x) {
                  this.recordTransientFailure("Java 观看基岩皮肤签名失败：" + shortMessage(var13x));
                  return;
               } finally {
                  this.javaSkinsInFlight.remove(var9);
               }
            })) {
               this.javaSkinsInFlight.remove(var9);
            }
         } catch (Throwable var16) {
            this.recordTransientFailure("Java 观看基岩皮肤读取失败：" + shortMessage(var16));
         }
      }
   }

   private void ensureRawJava(UUID var1, DogSkinSync.SkinRecord var2) {
      DogSkinSync.RawSkin var3 = this.rawSkins.get(var1);
      if (var3 == null || !var3.hash().equals(var2.hash())) {
         this.dispatchIo(() -> {
            DogSkinSync.RawSkin var3x = this.withNetworkPermit(() -> this.rawFromSigned(var2));
            if (var3x != null) {
               this.rawSkins.put(var1, var3x);
               Bukkit.getScheduler().runTask(this, () -> {
                  if (Bukkit.getPlayer(var1) != null) {
                     this.broadcastRawSkin(var1, var3x);
                  }
               });
            }
         });
      }
   }

   private DogSkinSync.RawSkin rawFromSigned(DogSkinSync.SkinRecord var1) {
      if (var1.textureUrl().isBlank()) {
         return null;
      }

      try {
         String var2 = secureTextureUrl(var1.textureUrl());
         byte[] var3 = this.getBytes(var2, 1048576);
         if (var3 == null) {
            return null;
         } else {
            BufferedImage var4 = ImageIO.read(new ByteArrayInputStream(var3));
            if (var4 != null
               && (var4.getWidth() == 64 || var4.getWidth() == 128)
               && (var4.getHeight() == 32 || var4.getHeight() == 64 || var4.getHeight() == 128)) {
               byte[] var5 = rgbaBytes(var4);
               SkinData var6 = new SkinData(
                  new Skin("java-" + var1.hash(), var5, false), new Cape("", "", new byte[0], true), var1.slim() ? SkinGeometry.SLIM : SkinGeometry.WIDE
               );
               return new DogSkinSync.RawSkin(var6, var1.hash());
            } else {
               this.recordFailure("皮肤图片尺寸无效：" + var1.textureUrl());
               return null;
            }
         }
      } catch (Throwable var7) {
         this.recordFailure("Java 皮肤图片转换失败：" + shortMessage(var7));
         return null;
      }
   }

   static byte[] rgbaBytes(BufferedImage var0) {
      ByteBuffer var1 = ByteBuffer.allocate(var0.getWidth() * var0.getHeight() * 4);

      for (int var2 = 0; var2 < var0.getHeight(); var2++) {
         for (int var3 = 0; var3 < var0.getWidth(); var3++) {
            int var4 = var0.getRGB(var3, var2);
            var1.put((byte)(var4 >> 16 & 0xFF));
            var1.put((byte)(var4 >> 8 & 0xFF));
            var1.put((byte)(var4 & 0xFF));
            var1.put((byte)(var4 >> 24 & 0xFF));
         }
      }

      return var1.array();
   }

   private void broadcastRawSkin(UUID var1, DogSkinSync.RawSkin var2) {
      Player var3 = Bukkit.getPlayer(var1);
      if (var3 != null && !this.looksBedrock(var3)) {
         try {
            for (GeyserConnection var5 : GeyserApi.api().onlineConnections()) {
               try {
                  var5.sendSkin(var1, var2.data());
               } catch (Throwable var7) {
                  this.debug("向单个基岩客户端同步皮肤失败，已跳过：" + shortMessage(var7));
               }
            }
         } catch (Throwable var8) {
            this.debug("Geyser 皮肤发送接口不可用，已安全降级：" + shortMessage(var8));
         }
      }
   }

   private void sendAllRawTo(GeyserConnection var1) {
      try {
         for (Entry var3 : this.rawSkins.entrySet()) {
            Player var4 = Bukkit.getPlayer((UUID)var3.getKey());
            if (var4 != null && !this.looksBedrock(var4)) {
               var1.sendSkin((UUID)var3.getKey(), ((DogSkinSync.RawSkin)var3.getValue()).data());
            }
         }
      } catch (Throwable var5) {
         this.debug("向新加入的基岩客户端补发皮肤失败，已跳过：" + shortMessage(var5));
      }
   }

   private DogSkinSync.SkinRecord fetchJavaSkin(String var1) {
      try {
         String var2 = this.getConfig().getString("java.profile-lookup-url", "https://api.mojang.com/users/profiles/minecraft/%s");
         JsonObject var3 = this.getJson(String.format(Locale.ROOT, var2, URLEncoder.encode(var1, StandardCharsets.UTF_8)));
         if (var3 != null && var3.has("id")) {
            String var4 = var3.get("id").getAsString();
            if (!var4.matches("[0-9a-fA-F]{32}")) {
               return null;
            }

            String var5 = this.getConfig()
               .getString("java.session-profile-url", "https://sessionserver.mojang.com/session/minecraft/profile/%s?unsigned=false");
            JsonObject var6 = this.getJson(String.format(Locale.ROOT, var5, var4));
            if (var6 != null && var6.has("properties")) {
               for (JsonElement var9 : var6.getAsJsonArray("properties")) {
                  JsonObject var10 = var9.getAsJsonObject();
                  if ("textures".equals(string(var10, "name"))) {
                     String var11 = string(var10, "signature");
                     if (var11.isBlank()) {
                        this.recordTransientFailure("Mojang 返回的正版皮肤缺少签名，保留原皮肤。");
                        return null;
                     }

                     return this.createRecord("JAVA", var1, string(var10, "value"), var11);
                  }
               }

               return null;
            } else {
               return null;
            }
         } else {
            return null;
         }
      } catch (Throwable var12) {
         this.recordTransientFailure("Mojang 皮肤接口失败：" + shortMessage(var12));
         return null;
      }
   }

   private DogSkinSync.SkinRecord fetchBedrockSkin(String var1) {
      try {
         String var2 = this.getConfig().getString("bedrock.geyser-skin-url", "https://api.geysermc.org/v2/skin/%s");
         JsonObject var3 = this.getJson(String.format(Locale.ROOT, var2, var1));
         if (var3 == null) {
            return null;
         }

         DogSkinSync.SkinRecord var4 = this.createRecord("BEDROCK", var1, string(var3, "value"), string(var3, "signature"));
         return var4 != null && !var4.signature().isBlank() ? var4 : null;
      } catch (Throwable var5) {
         this.recordTransientFailure("Geyser 基岩皮肤接口失败：" + shortMessage(var5));
         return null;
      }
   }

   private DogSkinSync.SkinRecord createRecord(String var1, String var2, String var3, String var4) {
      if (var3 != null && !var3.isBlank() && var3.length() <= 65536) {
         try {
            DogSkinSync.DecodedTexture var5 = decodeTexture(var3);
            if (var5 == null) {
               return null;
            }

            this.lastSuccess.set(System.currentTimeMillis());
            return new DogSkinSync.SkinRecord(
               var1, var2, var3, safe(var4), var5.url(), var5.slim(), System.currentTimeMillis(), sha256(var3.getBytes(StandardCharsets.UTF_8))
            );
         } catch (Throwable var6) {
            return null;
         }
      } else {
         return null;
      }
   }

   static DogSkinSync.DecodedTexture decodeTexture(String var0) {
      if (var0 != null && !var0.isBlank() && var0.length() <= 65536) {
         try {
            byte[] var1 = Base64.getDecoder().decode(var0);
            if (var1.length != 0 && var1.length <= 65536) {
               JsonObject var2 = JsonParser.parseString(new String(var1, StandardCharsets.UTF_8)).getAsJsonObject();
               JsonObject var3 = var2.getAsJsonObject("textures");
               JsonObject var4 = var3 == null ? null : var3.getAsJsonObject("SKIN");
               String var5 = var4 == null ? "" : string(var4, "url");
               if (!var5.startsWith("https://textures.minecraft.net/texture/") && !var5.startsWith("http://textures.minecraft.net/texture/")) {
                  return null;
               }

               var5 = secureTextureUrl(var5);
               boolean var6 = var4.has("metadata")
                  && var4.get("metadata").isJsonObject()
                  && "slim".equalsIgnoreCase(string(var4.getAsJsonObject("metadata"), "model"));
               return new DogSkinSync.DecodedTexture(var5, var6);
            } else {
               return null;
            }
         } catch (Throwable var7) {
            return null;
         }
      } else {
         return null;
      }
   }

   private JsonObject getJson(String var1) throws IOException, InterruptedException {
      byte[] var2 = this.request(var1, 262144);
      if (var2 == null) {
         return null;
      }

      JsonElement var3 = JsonParser.parseString(new String(var2, StandardCharsets.UTF_8));
      return var3.isJsonObject() ? var3.getAsJsonObject() : null;
   }

   private byte[] getBytes(String var1, int var2) throws IOException, InterruptedException {
      return this.request(var1, var2);
   }

   private byte[] request(String var1, int var2) throws IOException, InterruptedException {
      URI var3 = URI.create(var1);
      if ("https".equalsIgnoreCase(var3.getScheme()) || "http".equalsIgnoreCase(var3.getScheme()) && this.isLocalTestHost(var3.getHost())) {
         HttpRequest var4 = HttpRequest.newBuilder(var3)
            .timeout(Duration.ofSeconds(clamp(this.getConfig().getInt("network.request-timeout-seconds", 8), 3, 20)))
            .header("User-Agent", "DogSkinSync/1.0")
            .header("Accept", "application/json,image/png,*/*;q=0.5")
            .GET()
            .build();
         HttpResponse var5 = this.http.send(var4, BodyHandlers.ofByteArray());
         if (var5.statusCode() == 204 || var5.statusCode() == 404) {
            return null;
         }

         if (var5.statusCode() >= 200 && var5.statusCode() < 300) {
            byte[] var6 = (byte[])var5.body();
            if (var6 != null && var6.length != 0 && var6.length <= var2) {
               this.lastSuccess.set(System.currentTimeMillis());
               return var6;
            } else {
               throw new IOException("响应大小异常");
            }
         } else {
            throw new IOException("HTTP " + var5.statusCode());
         }
      } else {
         throw new IOException("拒绝非 HTTPS 外部地址");
      }
   }

   private boolean isLocalTestHost(String var1) {
      return "127.0.0.1".equals(var1) || "localhost".equalsIgnoreCase(var1);
   }

   private void applyProfile(Player var1, DogSkinSync.SkinRecord var2, boolean var3) {
      this.applyProfile(var1, var2, var3, false);
   }

   private void applyProfile(Player var1, DogSkinSync.SkinRecord var2, boolean var3, boolean var4) {
      if (!Bukkit.isPrimaryThread()) {
         Bukkit.getScheduler().runTask(this, () -> this.applyProfile(var1, var2, var3, var4));
      } else if (var1.isOnline()
         && !this.looksBedrock(var1)
         && var2 != null
         && !var2.value().isBlank()
         && (!"BEDROCK".equalsIgnoreCase(var2.type()) || !var2.signature().isBlank())) {
         try {
            boolean var5 = var4 || this.forcedRefreshes.contains(var1.getUniqueId());
            boolean var6 = JavaPremiumSkinApplier.accepts(var2.type(), this.looksBedrock(var1), var2.signature());
            if (this.javaSkinBridge != null && !var2.signature().isBlank()) {
               this.javaSkinBridge.put(var1.getUniqueId(), var2.value(), var2.signature());
            }

            PlayerProfile var7 = var1.getPlayerProfile();
            boolean var8 = var7.getProperties()
               .stream()
               .anyMatch(
                  var1x -> "textures".equals(var1x.getName())
                     && var2.value().equals(var1x.getValue())
                     && var2.signature().equals(var1x.getSignature() == null ? "" : var1x.getSignature())
               );
            if (var8 && !var5) {
               this.appliedHashes.put(var1.getUniqueId(), var2.hash());
               this.deferredProfiles.remove(var1.getUniqueId());
               return;
            }

            if (var3) {
               InventoryType var9 = var1.getOpenInventory().getTopInventory().getType();
               if (var9 != InventoryType.CRAFTING && var9 != InventoryType.CREATIVE) {
                  this.deferredProfiles.put(var1.getUniqueId(), var2);
                  if (var5) {
                     this.forcedRefreshes.add(var1.getUniqueId());
                  }

                  return;
               }
            }

            this.deferredProfiles.remove(var1.getUniqueId());
            if (var6) {
               if (JavaPremiumSkinApplier.apply(var1, var2.value(), var2.signature())) {
                  this.forcedRefreshes.remove(var1.getUniqueId());
                  this.appliedHashes.put(var1.getUniqueId(), var2.hash());
               } else {
                  this.getLogger().warning("Java 正版皮肤写入校验失败：" + var1.getName());
               }

               return;
            }

            var7.removeProperty("textures");
            if (var2.signature().isBlank()) {
               var7.setProperty(new ProfileProperty("textures", var2.value()));
            } else {
               var7.setProperty(new ProfileProperty("textures", var2.value(), var2.signature()));
            }

            var1.setPlayerProfile(var7);
            this.forcedRefreshes.remove(var1.getUniqueId());
            this.appliedHashes.put(var1.getUniqueId(), var2.hash());
            if (var3) {
               this.refreshViewers(var1);
            }
         } catch (Throwable var10) {
            this.getLogger().warning("应用 " + var1.getName() + " 的皮肤失败，已保留当前皮肤：" + shortMessage(var10));
         }
      }
   }

   private void refreshViewers(Player var1) {
      if (this.refreshInProgress.add(var1.getUniqueId())) {
         var var2 = Bukkit.getOnlinePlayers()
            .stream()
            .filter(var1x -> !var1x.getUniqueId().equals(var1.getUniqueId()))
            .map(OfflinePlayer::getUniqueId)
            .toList();
         var2.forEach(var2x -> {
            Player var3x = (Player) (Bukkit.getPlayer(var2x));
            if (var3x != null) {
               var3x.hidePlayer(this, var1);
            }
         });
         long var3 = Math.max(2L, this.getConfig().getLong("refresh.hide-show-delay-ticks", 3L));
         Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
               Player var3x = Bukkit.getPlayer(var1.getUniqueId());
               if (var3x != null) {
                  var2.forEach(var2xx -> {
                     Player var3xx = (Player) (Bukkit.getPlayer(var2xx));
                     if (var3xx != null) {
                        var3xx.showPlayer(this, var3x);
                     }
                  });
                  if (this.looksBedrock(var3x)) {
                     DogSkinSync.RawSkin var4 = this.rawSkins.get(var3x.getUniqueId());
                     if (var4 != null) {
                        this.broadcastRawSkin(var3x.getUniqueId(), var4);
                     }
                  }
               }
            } finally {
               this.refreshInProgress.remove(var1.getUniqueId());
            }
         }, var3);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onSkinWindowClosed(InventoryCloseEvent var1) {
      UUID var2 = var1.getPlayer().getUniqueId();
      if (this.deferredProfiles.containsKey(var2)) {
         Bukkit.getScheduler().runTask(this, () -> {
            Player var2x = Bukkit.getPlayer(var2);
            DogSkinSync.SkinRecord var3 = this.deferredProfiles.get(var2);
            if (!this.stopping && var2x != null && var3 != null) {
               this.applyProfile(var2x, var3, true);
            }
         });
      }
   }

   private GeyserConnection geyserConnection(UUID var1) {
      try {
         return !Bukkit.getPluginManager().isPluginEnabled("Geyser-Spigot") ? null : GeyserApi.api().connectionByUuid(var1);
      } catch (Throwable var3) {
         this.debug("读取 Geyser 连接失败，按 Java 玩家处理：" + shortMessage(var3));
         return null;
      }
   }

   private boolean looksBedrock(Player var1) {
      UUID var2 = var1.getUniqueId();
      if (this.geyserConnection(var2) != null) {
         return true;
      }

      if (Bukkit.getPluginManager().isPluginEnabled("floodgate")) {
         try {
            if (FloodgateApi.getInstance().isFloodgatePlayer(var2)) {
               return true;
            }
         } catch (Throwable var4) {
            this.debug("Floodgate 玩家识别暂不可用：" + shortMessage(var4));
         }
      }

      if (!var2.toString().startsWith("00000000-0000-0009-") && !var2.toString().startsWith("00000000-0000-0000-")) {
         String var3 = this.getConfig().getString("bedrock.username-prefix", ".");
         return !var3.isEmpty() && var1.getName().startsWith(var3);
      } else {
         return true;
      }
   }

   private boolean useNativeBedrockSkin(Player var1) {
      return this.looksBedrock(var1);
   }

   private String sourceName(Player var1) {
      String var2 = this.assignmentValue(var1);
      return this.isCustomAssignment(var2) ? var1.getName() : var2;
   }

   private boolean dispatchIo(Runnable var1) {
      if (!this.stopping && this.ioPool != null && !this.ioPool.isShutdown()) {
         try {
            this.ioPool.execute(() -> {
               try {
                  var1.run();
               } catch (Throwable var3x) {
                  this.recordFailure("异步皮肤任务失败：" + shortMessage(var3x));
               }
            });
            return true;
         } catch (Throwable var3) {
            this.debug("皮肤任务提交失败：" + shortMessage(var3));
            return false;
         }
      } else {
         return false;
      }
   }

   private <T> T withNetworkPermit(DogSkinSync.Fetch<T> var1) {
      boolean var2 = false;

      try {
         var2 = this.networkSlots.tryAcquire(1L, TimeUnit.SECONDS);
         return (T)(var2 ? var1.run() : null);
      } catch (InterruptedException var9) {
         Thread.currentThread().interrupt();
         return null;
      } catch (Throwable var10) {
         this.recordFailure("网络皮肤任务失败：" + shortMessage(var10));
         return null;
      } finally {
         if (var2) {
            this.networkSlots.release();
         }
      }
   }

   private boolean isFresh(DogSkinSync.SkinRecord var1) {
      long var2 = Math.max(1L, this.getConfig().getLong("cache-days", 30L));
      return System.currentTimeMillis() - var1.updatedAt() < TimeUnit.DAYS.toMillis(var2);
   }

   private void loadCache() {
      this.signedCache.clear();
      YamlConfiguration var1 = YamlConfiguration.loadConfiguration(this.cacheFile);
      ConfigurationSection var2 = var1.getConfigurationSection("skins");
      if (var2 != null) {
         for (String var4 : var2.getKeys(false)) {
            String var5 = "skins." + var4 + ".";

            try {
               String var6 = var1.getString(var5 + "key", "");
               String var7 = var1.getString(var5 + "value", "");
               if (!var6.isBlank() && !var7.isBlank()) {
                  this.signedCache
                     .put(
                        var6,
                        new DogSkinSync.SkinRecord(
                           var1.getString(var5 + "type", ""),
                           var1.getString(var5 + "source", ""),
                           var7,
                           var1.getString(var5 + "signature", ""),
                           secureTextureUrl(var1.getString(var5 + "texture-url", "")),
                           var1.getBoolean(var5 + "slim", false),
                           var1.getLong(var5 + "updated-at", 0L),
                           var1.getString(var5 + "hash", sha256(var7.getBytes(StandardCharsets.UTF_8)))
                        )
                     );
               }
            } catch (Throwable var8) {
               this.getLogger().warning("忽略损坏的皮肤缓存条目：" + var4);
            }
         }
      }
   }

   private synchronized void saveCacheIfDirty() {
      if (this.cacheDirty.compareAndSet(true, false)) {
         this.saveCache(false);
      }
   }

   private void storeSkinRecord(String var1, DogSkinSync.SkinRecord var2) {
      if (var1 != null && !var1.isBlank() && var2 != null) {
         this.signedCache.put(var1, var2);
         this.cacheDirty.set(true);
         this.saveCache(true);
         this.cacheDirty.set(false);
      }
   }

   private void saveStateIfDirty() {
      this.saveCacheIfDirty();
      if (this.playerCacheDirty.compareAndSet(true, false)) {
         this.savePlayerCacheKeys(false);
      }
   }

   private synchronized void saveCache() {
      this.saveCache(false);
   }

   private synchronized void saveCache(boolean var1) {
      if (this.cacheFile != null) {
         YamlConfiguration var2 = new YamlConfiguration();
         int var3 = 0;

         for (Entry var5 : this.signedCache.entrySet()) {
            DogSkinSync.SkinRecord var6 = (DogSkinSync.SkinRecord)var5.getValue();
            String var7 = "skins.s" + ++var3 + ".";
            var2.set(var7 + "key", var5.getKey());
            var2.set(var7 + "type", var6.type());
            var2.set(var7 + "source", var6.source());
            var2.set(var7 + "value", var6.value());
            var2.set(var7 + "signature", var6.signature());
            var2.set(var7 + "texture-url", var6.textureUrl());
            var2.set(var7 + "slim", var6.slim());
            var2.set(var7 + "updated-at", var6.updatedAt());
            var2.set(var7 + "hash", var6.hash());
         }

         if (var1) {
            this.saveYamlNow(var2, this.cacheFile);
         } else {
            this.saveYamlAsync(var2, this.cacheFile, "skin-cache");
         }
      }
   }

   private void loadAssignments() {
      this.assignments.clear();
      YamlConfiguration var1 = YamlConfiguration.loadConfiguration(this.assignmentFile);
      ConfigurationSection var2 = var1.getConfigurationSection("players");
      if (var2 != null) {
         for (String var4 : var2.getKeys(false)) {
            String var5 = var2.getString(var4, "").trim();
            if (!var5.isEmpty()) {
               this.assignments.put(var4.toLowerCase(Locale.ROOT), var5);
            }
         }
      }
   }

   private synchronized void saveAssignments() {
      this.saveAssignments(false);
   }

   private synchronized void saveAssignments(boolean var1) {
      if (this.assignmentFile != null) {
         YamlConfiguration var2 = new YamlConfiguration();
         this.assignments.forEach((var1x, var2x) -> var2.set("players." + var1x, var2x));
         if (var1) {
            this.saveYamlNow(var2, this.assignmentFile);
         } else {
            this.saveYamlAsync(var2, this.assignmentFile, "skin-assignments");
         }
      }
   }

   private void loadPlayerCacheKeys() {
      this.playerCacheKeys.clear();
      YamlConfiguration var1 = YamlConfiguration.loadConfiguration(this.playerCacheFile);
      ConfigurationSection var2 = var1.getConfigurationSection("identities");
      if (var2 != null) {
         for (String var4 : var2.getKeys(false)) {
            String var5 = "identities." + var4 + ".";
            String var6 = var1.getString(var5 + "identity", "").trim();
            String var7 = var1.getString(var5 + "cache-key", "").trim();
            if (!var6.isEmpty() && this.signedCache.containsKey(var7)) {
               this.playerCacheKeys.put(var6, var7);
            }
         }
      }
   }

   private synchronized void savePlayerCacheKeys(boolean var1) {
      if (this.playerCacheFile != null) {
         YamlConfiguration var2 = new YamlConfiguration();
         int var3 = 0;

         for (Entry var5 : this.playerCacheKeys.entrySet()) {
            if (this.signedCache.containsKey(var5.getValue())) {
               String var6 = "identities.i" + ++var3 + ".";
               var2.set(var6 + "identity", var5.getKey());
               var2.set(var6 + "cache-key", var5.getValue());
            }
         }

         if (var1) {
            this.saveYamlNow(var2, this.playerCacheFile);
         } else {
            this.saveYamlAsync(var2, this.playerCacheFile, "player-skin-cache");
         }
      }
   }

   private DogSkinSync.SkinRecord rememberedRecord(Player var1) {
      String var2 = this.playerCacheKeys.get(uuidIdentity(var1.getUniqueId()));
      if (var2 == null) {
         var2 = this.playerCacheKeys.get(nameIdentity(var1.getName()));
      }

      return var2 == null ? null : this.signedCache.get(var2);
   }

   private void rememberPlayerRecord(Player var1, String var2) {
      if (var1 != null && var2 != null && this.signedCache.containsKey(var2)) {
         String var3 = this.playerCacheKeys.put(uuidIdentity(var1.getUniqueId()), var2);
         String var4 = this.playerCacheKeys.put(nameIdentity(var1.getName()), var2);
         if (!var2.equals(var3) || !var2.equals(var4)) {
            this.playerCacheDirty.set(true);
            this.savePlayerCacheKeys(true);
            this.playerCacheDirty.set(false);
         }
      }
   }

   private void openSkinMenu(Player var1) {
      if (this.looksBedrock(var1)) {
         this.showNativeSkinHelp(var1);
      } else if (this.openingMenu.add(var1.getUniqueId())) {
         Bukkit.getScheduler().runTaskLater(this, () -> this.openingMenu.remove(var1.getUniqueId()), 8L);
         if (this.isBedrock(var1)) {
            this.openBedrockSkinMenu(var1);
         } else {
            this.openJavaSkinMenu(var1);
         }
      }
   }

   private void openBedrockSkinMenu(Player var1) {
      this.showNativeSkinHelp(var1);
   }

   private void showNativeSkinHelp(Player var1) {
      var1.sendMessage(color("&e基岩版请在客户端更衣室更换皮肤，服务器不接管你的外观。Java 玩家观看基岩皮肤的同步会继续保留。"));
   }

   private void legacyBedrockSkinMenu(Player var1) {
      String var2 = this.assignmentFor(var1);
      SimpleForm var3 = SimpleForm.builder()
         .title("§d§l皮肤中心")
         .content("§7当前来源：§f" + var2 + "\n§8沿用基岩客户端皮肤，由 Floodgate/Geyser 同步。")
         .button("§a刷新客户端皮肤\n§7重新读取当前基岩外观", Type.PATH, "textures/items/compass_item")
         .button("§e恢复客户端皮肤\n§7清除网页自定义皮肤", Type.PATH, "textures/items/name_tag")
         .button("§f查看同步状态\n§7查看缓存与接口状态", Type.PATH, "textures/items/book_normal")
         .button("§7返回上一页", Type.PATH, "textures/blocks/barrier")
         .validResultHandler(var2x -> Bukkit.getScheduler().runTask(this, () -> {
            if (var1.isOnline()) {
               switch (var2x.clickedButtonId()) {
                  case 0:
                     this.refreshSkin(var1);
                     break;
                  case 1:
                     this.clearAssignment(var1);
                     break;
                  case 2:
                     this.openBedrockStatus(var1);
                     break;
                  case 3:
                     Bukkit.dispatchCommand(var1, "dgeysermenu open personal_appearance");
               }
            }
         }))
         .build();
      this.sendBedrockForm(var1, var3);
   }

   private void openBedrockStatus(Player var1) {
      SimpleForm var2 = SimpleForm.builder()
         .title("§6§l皮肤同步状态")
         .content(this.statusText(var1))
         .button("§7返回皮肤中心", Type.PATH, "textures/blocks/barrier")
         .validResultHandler(var2x -> Bukkit.getScheduler().runTask(this, () -> {
            if (var1.isOnline()) {
               this.openBedrockSkinMenu(var1);
            }
         }))
         .build();
      this.sendBedrockForm(var1, var2);
   }

   private void openJavaSkinMenu(Player var1) {
      DogSkinSync.SkinMenuHolder var2 = new DogSkinSync.SkinMenuHolder();
      Inventory var3 = Bukkit.createInventory(var2, 27, color("&0皮肤中心"));
      var2.inventory = var3;
      ItemStack var4 = this.menuItem(Material.LIGHT_GRAY_STAINED_GLASS_PANE, " ", List.of());

      for (int var5 = 0; var5 < var3.getSize(); var5++) {
         var3.setItem(var5, var4);
      }

      ItemStack var7 = new ItemStack(Material.PLAYER_HEAD);
      SkullMeta var6 = (SkullMeta)var7.getItemMeta();
      var6.setOwningPlayer(var1);
      var6.setDisplayName(color("&a&l刷新当前皮肤"));
      var6.setLore(this.colorLines(List.of("&7重新同步并展示当前皮肤", "&8网络获取在后台异步进行")));
      var7.setItemMeta(var6);
      var3.setItem(10, var7);
      var3.setItem(12, this.menuItem(Material.PAINTING, "&d&l上传自定义皮肤", List.of("&7生成与账号绑定的一次性网页代码", "&7支持 64×64 PNG，成功后自动应用")));
      var3.setItem(14, this.menuItem(Material.NAME_TAG, "&b&l借用正版皮肤", List.of("&7在安全输入框填写 Java 正版玩家名", "&7当前来源：&f" + this.assignmentFor(var1))));
      var3.setItem(16, this.menuItem(Material.MILK_BUCKET, "&e&l恢复自动皮肤", List.of("&7清除网页或借用皮肤", "&7正版账号会自动读取自己的正版皮肤")));
      var3.setItem(22, this.menuItem(Material.WRITABLE_BOOK, "&f&l查看同步状态", List.of("&7查看缓存、正版接口及上传网页状态")));
      var1.openInventory(var3);
   }

   private void openJavaSkinInput(Player var1) {
      AnvilView var2 = MenuType.ANVIL.create(var1, Component.text("输入正版玩家名"));
      AnvilInventory var3 = var2.getTopInventory();
      this.skinInputMenus.put(var1.getUniqueId(), var3);
      String var4 = this.assignmentValue(var1);
      if (this.isCustomAssignment(var4) || !var4.matches("[A-Za-z0-9_]{1,16}")) {
         var4 = var1.getName();
      }

      ItemStack var5 = this.menuItem(Material.NAME_TAG, var4, List.of("&7修改上方名称后点击右侧结果确认"));
      var1.openInventory(var2);
      var3.setItem(0, var5);
      var2.setRepairCost(0);
   }

   @EventHandler(ignoreCancelled = true)
   public void onSkinMenuClick(InventoryClickEvent var1) {
      InventoryHolder var2 = var1.getView().getTopInventory().getHolder();
      boolean var3 = var1.getView().getTopInventory() == this.skinInputMenus.get(var1.getWhoClicked().getUniqueId());
      if (var1.getWhoClicked() instanceof Player var4 && (var2 instanceof DogSkinSync.SkinMenuHolder || var3)) {
         var1.setCancelled(true);
         if (!(var2 instanceof DogSkinSync.SkinMenuHolder)) {
            if (var3 && var1.getRawSlot() == 2 && var1.getView() instanceof AnvilView var8) {
               ItemStack var9 = var1.getCurrentItem();
               if (var9 == null || var9.getType() != Material.NAME_TAG) {
                  return;
               }

               String var7 = var8.getRenameText();
               if (var7 == null || var7.isBlank()) {
                  var4.sendMessage(color("&c请输入正版玩家名。"));
                  return;
               }

               var1.getView().getTopInventory().clear();
               this.skinInputMenus.remove(var4.getUniqueId());
               Bukkit.getScheduler().runTask(this, () -> {
                  if (var4.isOnline()) {
                     var4.closeInventory();
                     this.assignSkin(var4, var7);
                  }
               });
            }
         } else if (var1.getClickedInventory() == var1.getView().getTopInventory()) {
            switch (var1.getRawSlot()) {
               case 10:
                  var4.closeInventory();
                  this.refreshSkin(var4);
               case 11:
               case 13:
               case 15:
               case 17:
               case 18:
               case 19:
               case 20:
               case 21:
               default:
                  break;
               case 12:
                  var4.closeInventory();
                  this.beginWebUpload(var4);
                  break;
               case 14:
                  Bukkit.getScheduler().runTask(this, () -> {
                     if (var4.isOnline()) {
                        this.openJavaSkinInput(var4);
                     }
                  });
                  break;
               case 16:
                  var4.closeInventory();
                  this.clearAssignment(var4);
                  break;
               case 22:
                  var4.closeInventory();
                  this.sendStatus(var4);
            }
         }
      }
   }

   @EventHandler(ignoreCancelled = true)
   public void onSkinMenuDrag(InventoryDragEvent var1) {
      InventoryHolder var2 = var1.getView().getTopInventory().getHolder();
      if (var2 instanceof DogSkinSync.SkinMenuHolder || var1.getView().getTopInventory() == this.skinInputMenus.get(var1.getWhoClicked().getUniqueId())) {
         var1.setCancelled(true);
      }
   }

   @EventHandler
   public void onSkinInputClosed(InventoryCloseEvent var1) {
      if (this.skinInputMenus.remove(var1.getPlayer().getUniqueId(), var1.getView().getTopInventory())) {
         var1.getView().getTopInventory().clear();
      }
   }

   @EventHandler
   public void onSkinNamePrepare(PrepareAnvilEvent var1) {
      if (var1.getView().getTopInventory() == this.skinInputMenus.get(var1.getView().getPlayer().getUniqueId())) {
         if (var1.getView() instanceof AnvilView var2) {
            String var4 = var2.getRenameText();
            if (var4 != null && !var4.isBlank()) {
               var2.setRepairCost(0);
               var1.setResult(this.menuItem(Material.NAME_TAG, var4.trim(), List.of("&a点击确认此皮肤来源")));
            } else {
               var1.setResult(null);
            }
         }
      }
   }

   private ItemStack menuItem(Material var1, String var2, List<String> var3) {
      ItemStack var4 = new ItemStack(var1);
      ItemMeta var5 = var4.getItemMeta();
      var5.setDisplayName(color(var2));
      if (!var3.isEmpty()) {
         var5.setLore(this.colorLines(var3));
      }

      var4.setItemMeta(var5);
      return var4;
   }

   private List<String> colorLines(List<String> var1) {
      return var1.stream().map(DogSkinSync::color).toList();
   }

   private void beginWebUpload(Player var1) {
      if (this.looksBedrock(var1)) {
         var1.sendMessage(color("&e基岩版继续使用客户端皮肤，由 Floodgate/Geyser 自动同步，无需网页上传。"));
      } else if (this.uploadServer == null) {
         var1.sendMessage(color("&c皮肤上传网页当前未启动，请联系管理员检查端口配置。"));
      } else if (!this.refreshUploadPlayerUrl()) {
         var1.sendMessage(color("&c皮肤配置读取失败，未生成上传链接；请联系管理员检查配置文件。"));
      } else if (!this.mineSkinConfigured()) {
         var1.sendMessage(color("&cMineSkin API Key 尚未配置，暂时不能生成上传代码。"));
      } else {
         long var2 = System.currentTimeMillis();
         long var4 = TimeUnit.SECONDS.toMillis(clamp(this.getConfig().getInt("upload.ticket-cooldown-seconds", 60), 10, 3600));
         long var6 = this.uploadTicketTimes.getOrDefault(var1.getUniqueId(), 0L);
         if (var2 - var6 < var4) {
            long var10 = Math.max(1L, TimeUnit.MILLISECONDS.toSeconds(var4 - (var2 - var6)) + 1L);
            var1.sendMessage(color("&e请等待 " + var10 + " 秒后再生成新的上传代码。"));
         } else {
            SkinUploadServer.UploadTicket var8 = this.uploadServer.createTicket(var1.getUniqueId(), var1.getName());
            this.uploadTicketTimes.put(var1.getUniqueId(), var2);
            var1.sendMessage(color("&d&l[皮肤上传] &f一次性代码：&e" + var8.code()));
            Component var9 = ((TextComponent)((TextComponent)Component.text("请在 10 分钟内", NamedTextColor.GRAY)
                     .append(
                        ((TextComponent)((TextComponent)Component.text("【点击打开皮肤上传网页】", NamedTextColor.AQUA).decorate(TextDecoration.BOLD))
                              .clickEvent(ClickEvent.openUrl(var8.url())))
                           .hoverEvent(HoverEvent.showText(Component.text("使用系统默认浏览器打开", NamedTextColor.YELLOW)))
                     ))
                  .append(Component.newline()))
               .append(
                  ((TextComponent)Component.text(var8.url(), NamedTextColor.DARK_AQUA).clickEvent(ClickEvent.openUrl(var8.url())))
                     .hoverEvent(HoverEvent.showText(Component.text("点击打开链接", NamedTextColor.YELLOW)))
               );
            var1.sendMessage(var9);
            var1.sendMessage(color("&8代码已绑定你的账号且只能使用一次，请勿转发。"));
         }
      }
   }

   private void acceptWebUpload(SkinUploadServer.UploadSession var1, byte[] var2, boolean var3) {
      String var4 = this.getConfig().getString("bedrock.username-prefix", ".");
      if (!var1.playerId().toString().startsWith("00000000-0000-0000-")
         && !var1.playerId().toString().startsWith("00000000-0000-0009-")
         && (var4.isEmpty() || !var1.playerName().startsWith(var4))) {
         if (!this.mineSkinConfigured()) {
            var1.fail("服务器尚未配置 MineSkin API Key，当前皮肤没有被覆盖");
         } else {
            this.dispatchIo(
               () -> {
                  BufferedImage var4x;
                  try {
                     var4x = ImageIO.read(new ByteArrayInputStream(var2));
                  } catch (IOException var8) {
                     var4x = null;
                  }

                  if (!this.validUploadedImage(var4x)) {
                     var1.fail("PNG 内容或尺寸无效，当前皮肤没有被覆盖");
                  } else {
                     DogSkinSync.SkinRecord var5 = this.generateMineSkin(var1.playerName(), var2, var3);
                     if (var5 != null && !var5.signature().isBlank()) {
                        String var6 = this.customKey(var5.hash());
                        this.storeSkinRecord(var6, var5);
                        this.assignments.put(var1.playerName().toLowerCase(Locale.ROOT), var6);
                        this.saveAssignments(true);
                        DogSkinSync.RawSkin var7 = this.withNetworkPermit(() -> this.rawFromSigned(var5));
                        if (var7 != null) {
                           this.rawSkins.put(var1.playerId(), var7);
                        }

                        var1.complete("MineSkin 签名成功，皮肤已绑定；回到游戏即可看到效果");
                        this.getLogger()
                           .info("MineSkin 自定义皮肤已签名并绑定：" + var1.playerName() + "（纹理 " + var5.hash().substring(0, Math.min(12, var5.hash().length())) + "）");
                        Bukkit.getScheduler().runTask(this, () -> {
                           Player var5x = Bukkit.getPlayer(var1.playerId());
                           if (var5x != null && var5x.getName().equalsIgnoreCase(var1.playerName())) {
                              this.rememberPlayerRecord(var5x, var6);
                              this.appliedHashes.remove(var5x.getUniqueId());
                              this.applyProfile(var5x, var5, true);
                              if (var7 != null) {
                                 this.broadcastRawSkin(var5x.getUniqueId(), var7);
                              }

                              var5x.sendMessage(color("&aMineSkin 签名成功，自定义皮肤已经自动应用。"));
                           }
                        });
                     } else {
                        var1.fail("MineSkin 签名生成失败，当前皮肤没有被覆盖；请稍后重新生成代码");
                     }
                  }
               }
            );
         }
      } else {
         var1.fail("基岩版请在客户端更衣室换肤，服务器不会覆盖你的皮肤");
      }
   }

   private boolean mineSkinConfigured() {
      return !this.getConfig().getString("upload.mineskin.api-key", "").trim().isBlank();
   }

   private boolean refreshUploadPlayerUrl() {
      try {
         this.reloadConfig();
         if (this.uploadServer != null) {
            String var1 = this.getConfig().getString("upload.player-url", "").trim();
            String var2 = this.getConfig().getString("upload.public-url", "").trim();
            this.uploadServer.updatePlayerUrl(var1.isBlank() ? var2 : var1);
         }

         return true;
      } catch (Throwable var3) {
         this.getLogger().warning("读取皮肤上传地址失败，已保留上次地址：" + shortMessage(var3));
         return false;
      }
   }

   private DogSkinSync.SkinRecord generateMineSkin(String var1, byte[] var2, boolean var3) {
      try {
         String var4 = this.getConfig().getString("upload.mineskin.queue-url", "https://api.mineskin.org/v2/queue").trim();
         SkinUploadPayload var5 = SkinUploadPayload.image(
            var2, this.safeMineSkinName(var1), var3, this.getConfig().getString("upload.mineskin.visibility", "unlisted")
         );
         JsonObject var6 = this.mineSkinRequest(var4, var5);
         DogSkinSync.SkinRecord var7 = this.mineSkinRecord(var6, var1);
         if (var7 != null) {
            return var7;
         }

         JsonObject var8 = var6 == null ? null : var6.getAsJsonObject("job");
         String var9 = var8 == null ? "" : string(var8, "id");
         if (var9.isBlank()) {
            this.recordFailure("MineSkin 未返回任务编号：" + this.mineSkinMessage(var6));
            return null;
         }

         int var10 = clamp(this.getConfig().getInt("upload.mineskin.poll-seconds", 2), 1, 10);
         int var11 = clamp(this.getConfig().getInt("upload.mineskin.max-wait-seconds", 90), 10, 180);
         long var12 = System.nanoTime() + TimeUnit.SECONDS.toNanos(var11);

         while (!this.stopping && System.nanoTime() < var12) {
            TimeUnit.SECONDS.sleep(var10);
            JsonObject var14 = this.mineSkinRequest(var4 + "/" + URLEncoder.encode(var9, StandardCharsets.UTF_8), null);
            var7 = this.mineSkinRecord(var14, var1);
            if (var7 != null) {
               return var7;
            }

            JsonObject var15 = var14 == null ? null : var14.getAsJsonObject("job");
            if (var15 != null && "failed".equalsIgnoreCase(string(var15, "status"))) {
               this.recordFailure("MineSkin 任务失败：" + this.mineSkinMessage(var14));
               return null;
            }
         }

         this.recordFailure("MineSkin 任务等待超时");
         return null;
      } catch (InterruptedException var16) {
         Thread.currentThread().interrupt();
         return null;
      } catch (Throwable var17) {
         this.recordFailure("MineSkin 自定义皮肤生成失败：" + shortMessage(var17));
         return null;
      }
   }

   private JsonObject mineSkinRequest(String var1, SkinUploadPayload var2) throws IOException, InterruptedException {
      URI var3 = URI.create(var1);
      if (!"https".equalsIgnoreCase(var3.getScheme())) {
         throw new IOException("MineSkin 地址必须使用 HTTPS");
      }

      java.net.http.HttpRequest.Builder var4 = HttpRequest.newBuilder(var3)
         .timeout(Duration.ofSeconds(clamp(this.getConfig().getInt("network.request-timeout-seconds", 8), 3, 30)))
         .header("User-Agent", this.getConfig().getString("upload.mineskin.user-agent", "DogServerCore-SkinUpload/1.0"))
         .header("Accept", "application/json")
         .header("Authorization", "Bearer " + this.getConfig().getString("upload.mineskin.api-key", "").trim());
      if (var2 != null) {
         var4.header("Content-Type", var2.contentType()).POST(BodyPublishers.ofByteArray(var2.bytes()));
      } else {
         var4.GET();
      }

      boolean var5 = this.networkSlots.tryAcquire(2L, TimeUnit.SECONDS);
      if (!var5) {
         throw new IOException("皮肤网络队列繁忙");
      }

      HttpResponse var6;
      try {
         var6 = this.http.send(var4.build(), BodyHandlers.ofByteArray());
      } finally {
         this.networkSlots.release();
      }

      byte[] var7 = (byte[])var6.body();
      if (var7 != null && var7.length != 0 && var7.length <= 524288) {
         JsonElement var8 = JsonParser.parseString(new String(var7, StandardCharsets.UTF_8));
         JsonObject var9 = var8.isJsonObject() ? var8.getAsJsonObject() : null;
         if (var6.statusCode() >= 200 && var6.statusCode() < 300) {
            this.lastSuccess.set(System.currentTimeMillis());
            return var9;
         } else {
            String var10 = var6.headers().firstValue("Retry-After").orElse("");
            throw new IOException("MineSkin HTTP " + var6.statusCode() + "：" + this.mineSkinMessage(var9) + (var10.isBlank() ? "" : "，" + var10 + " 秒后可重试"));
         }
      } else {
         throw new IOException("MineSkin 响应大小异常");
      }
   }

   private boolean validUploadedImage(BufferedImage var1) {
      return var1 != null && var1.getWidth() == 64 && (var1.getHeight() == 32 || var1.getHeight() == 64);
   }

   private DogSkinSync.SkinRecord mineSkinRecord(JsonObject var1, String var2) {
      if (var1 == null) {
         return null;
      }

      JsonObject var3 = var1.getAsJsonObject("skin");
      JsonObject var4 = var3 == null ? null : var3.getAsJsonObject("texture");
      JsonObject var5 = var4 == null ? null : var4.getAsJsonObject("data");
      if (var5 == null) {
         return null;
      }

      String var6 = string(var5, "value");
      String var7 = string(var5, "signature");
      return !var6.isBlank() && !var7.isBlank() ? this.createRecord("CUSTOM_MINESKIN", var2, var6, var7) : null;
   }

   private String mineSkinMessage(JsonObject var1) {
      if (var1 == null) {
         return "空响应";
      }

      JsonArray var2 = var1.has("errors") && var1.get("errors").isJsonArray() ? var1.getAsJsonArray("errors") : null;
      if (var2 != null && !var2.isEmpty() && var2.get(0).isJsonObject()) {
         String var3 = string(var2.get(0).getAsJsonObject(), "message");
         if (!var3.isBlank()) {
            return var3;
         }
      }

      return "未知错误";
   }

   private String safeMineSkinName(String var1) {
      String var2 = var1 == null ? "DogServer Skin" : var1.replaceAll("[^A-Za-z0-9_ .-]", "");
      String var3 = "DogServer " + var2;
      return var3.substring(0, Math.min(20, var3.length()));
   }

   private void discardLegacyLocalAssignments() {
      KeySetView var1 = ConcurrentHashMap.newKeySet();
      this.signedCache.forEach((var1x, var2x) -> {
         if (var1x.startsWith("local:") || var2x != null && var2x.type().startsWith("CUSTOM_LOCAL:")) {
            var1.add(var1x);
         }
      });
      if (!var1.isEmpty()) {
         var1.forEach(this.signedCache::remove);
         boolean var2 = this.assignments.entrySet().removeIf(var1x -> var1.contains(var1x.getValue()) || var1x.getValue().startsWith("local:"));
         boolean var3 = this.playerCacheKeys.entrySet().removeIf(var1x -> var1.contains(var1x.getValue()) || var1x.getValue().startsWith("local:"));
         this.saveCache(true);
         if (var2) {
            this.saveAssignments(true);
         }

         if (var3) {
            this.savePlayerCacheKeys(true);
         }

         this.getLogger().warning("已清除 " + var1.size() + " 条无法被原版 Java 客户端使用的旧本地皮肤绑定；玩家可重新上传并取得 MineSkin 签名。");
      }
   }

   private boolean assignSkin(Player var1, String var2) {
      if (this.looksBedrock(var1)) {
         this.showNativeSkinHelp(var1);
         return false;
      }

      if (!var1.hasPermission("dogskins.set")) {
         var1.sendMessage(color("&c你没有选择皮肤的权限。"));
         return false;
      }

      var2 = var2 == null ? "" : ChatColor.stripColor(var2).trim();
      if (!var2.matches("[A-Za-z0-9_]{1,16}")) {
         var1.sendMessage(color("&c正版玩家名格式无效，只能使用 1—16 位字母、数字和下划线。"));
         return false;
      }

      if (!this.beginManualFetch(var1)) {
         return false;
      }

      this.assignments.put(var1.getName().toLowerCase(Locale.ROOT), var2);
      this.saveAssignments(true);
      this.appliedHashes.remove(var1.getUniqueId());
      String var3 = javaKey(var2);
      DogSkinSync.SkinRecord var4 = this.signedCache.get(var3);
      if (var4 != null) {
         this.applyProfile(var1, var4, true);
         this.rememberPlayerRecord(var1, var3);
         this.ensureRawJava(var1.getUniqueId(), var4);
      }

      if (!this.forceRefreshJava(var1)) {
         this.manualFetchTimes.remove(var1.getUniqueId());
         var1.sendMessage(color("&c皮肤获取任务暂时无法启动，请稍后重试。"));
         return false;
      } else {
         var1.sendMessage(color("&a已选择皮肤来源：" + var2 + "，正在后台获取；结果会在聊天栏通知。"));
         return true;
      }
   }

   private boolean beginManualFetch(Player var1) {
      UUID var2 = var1.getUniqueId();
      long var3 = System.currentTimeMillis();
      Long var5 = this.manualFetchTimes.get(var2);
      if (var5 != null && var3 - var5 < MANUAL_FETCH_COOLDOWN) {
         long var6 = Math.max(1L, (MANUAL_FETCH_COOLDOWN - (var3 - var5) + 999L) / 1000L);
         var1.sendMessage(color("&e皮肤手动获取每 2 分钟只能进行一次，请等待 " + var6 + " 秒。"));
         return false;
      }

      if (this.manualFetchTimes.size() > 512) {
         this.manualFetchTimes.entrySet().removeIf(var2x -> var3 - var2x.getValue() >= MANUAL_FETCH_COOLDOWN);
      }

      this.manualFetchTimes.put(var2, var3);
      return true;
   }

   private void refreshSkin(Player var1) {
      if (this.looksBedrock(var1)) {
         this.showNativeSkinHelp(var1);
      } else {
         this.appliedHashes.remove(var1.getUniqueId());
         String var2 = this.assignmentValue(var1);
         if (this.isCustomAssignment(var2)) {
            DogSkinSync.SkinRecord var5 = this.signedCache.get(var2);
            if (var5 == null) {
               var1.sendMessage(color("&c网页自定义皮肤缓存缺失，当前皮肤未被覆盖，请重新上传。"));
            } else {
               this.applyProfile(var1, var5, true);
               this.rememberPlayerRecord(var1, var2);
               this.ensureRawJava(var1.getUniqueId(), var5);
               var1.sendMessage(color("&a已重新显示你的网页自定义皮肤。"));
            }
         } else if (this.hasExplicitAssignment(var1)) {
            if (this.beginManualFetch(var1)) {
               if (this.forceRefreshJava(var1)) {
                  var1.sendMessage(color("&a正在获取你选择的正版皮肤；结果会在聊天栏通知。"));
               } else {
                  this.manualFetchTimes.remove(var1.getUniqueId());
                  var1.sendMessage(color("&c皮肤获取任务暂时无法启动，请稍后重试。"));
               }
            }
         } else {
            GeyserConnection var3 = this.geyserConnection(var1.getUniqueId());
            if (var3 == null && !this.looksBedrock(var1)) {
               if (this.beginManualFetch(var1)) {
                  if (this.forceRefreshJava(var1)) {
                     var1.sendMessage(color("&a正在获取最新 Java 皮肤；结果会在聊天栏通知。"));
                  } else {
                     this.manualFetchTimes.remove(var1.getUniqueId());
                     var1.sendMessage(color("&c皮肤获取任务暂时无法启动，请稍后重试。"));
                  }
               }
            } else if (var3 == null) {
               DogSkinSync.SkinRecord var6 = this.rememberedRecord(var1);
               if (var6 != null) {
                  this.applyProfile(var1, var6, true);
               }

               var1.sendMessage(color("&eGeyser 连接尚未就绪，已保留缓存皮肤，请稍后再刷新。"));
            } else {
               this.captureBedrockRaw(var1.getUniqueId(), var3);
               this.sendAllRawTo(var3);
               if (this.useNativeBedrockSkin(var1)) {
                  if (this.javaSkinBridge != null) {
                     if (!this.beginManualFetch(var1)) {
                        return;
                     }

                     this.javaSkinAttempts.remove(var1.getUniqueId());
                     this.javaSkinRetryAt.remove(var1.getUniqueId());
                  }

                  this.queueBedrockJavaSkin(var1, var3);
                  var1.sendMessage(color("&a已同步本次连接的基岩皮肤，并检查 Java 端签名转换；游戏外换装后请重新进服发送新皮肤。"));
               } else {
                  String var4 = safe(var3.xuid());
                  if (var4.isBlank()) {
                     var1.sendMessage(color("&e无法读取当前 XUID，已刷新基岩端原始皮肤。"));
                  } else if (this.bedrockFetchInProgress.contains(var1.getUniqueId())) {
                     var1.sendMessage(color("&e你的皮肤刷新任务正在进行，请稍后查看。"));
                  } else if (this.beginManualFetch(var1)) {
                     this.bedrockRefreshedThisSession.add(var1.getUniqueId());
                     if (this.bedrockFetchInProgress.add(var1.getUniqueId())) {
                        this.manualBedrockFetches.add(var1.getUniqueId());
                        this.scheduleBedrockFetch(var1.getUniqueId(), var4, 0);
                        var1.sendMessage(color("&a正在获取最新基岩皮肤；结果会在聊天栏通知。"));
                     } else {
                        this.manualFetchTimes.remove(var1.getUniqueId());
                        var1.sendMessage(color("&e你的皮肤刷新任务正在进行，请稍后查看。"));
                     }
                  }
               }
            }
         }
      }
   }

   private boolean forceRefreshJava(Player var1) {
      if (!this.getConfig().getBoolean("java.enabled", true)) {
         return false;
      }

      UUID var2 = var1.getUniqueId();
      String var3 = this.sourceName(var1);
      String var4 = javaKey(var3);
      boolean var5 = this.signedCache.containsKey(var4);
      return this.dispatchIo(() -> {
         DogSkinSync.SkinRecord var5x = this.withNetworkPermit(() -> this.fetchJavaSkin(var3));
         if (var5x == null) {
            Bukkit.getScheduler().runTask(this, () -> {
               Player var4xx = Bukkit.getPlayer(var2);
               if (var4xx != null && var3.equalsIgnoreCase(this.sourceName(var4xx))) {
                  var4xx.sendMessage(color(var5 ? "&c" + var3 + " 的最新皮肤获取失败；已保留缓存皮肤，请 2 分钟后重试。" : "&c" + var3 + " 的皮肤获取失败：玩家名不存在或接口暂不可用；已保留当前皮肤，请 2 分钟后重试。"));
               }
            });
         } else {
            this.storeSkinRecord(var4, var5x);
            DogSkinSync.RawSkin var6 = this.withNetworkPermit(() -> this.rawFromSigned(var5x));
            if (var6 != null) {
               this.rawSkins.put(var2, var6);
            }

            Bukkit.getScheduler().runTask(this, () -> {
               Player var6x = Bukkit.getPlayer(var2);
               if (var6x != null) {
                  if (var3.equalsIgnoreCase(this.sourceName(var6x))) {
                     this.rememberPlayerRecord(var6x, var4);
                     this.appliedHashes.remove(var2);
                     this.applyProfile(var6x, var5x, true, true);
                     if (var6 != null) {
                        this.broadcastRawSkin(var2, var6);
                     }

                     if (var5x.hash().equals(this.appliedHashes.get(var2))) {
                        var6x.sendMessage(color("&a" + var3 + " 的正版皮肤已获取，并提交客户端刷新。"));
                     } else if (this.deferredProfiles.containsKey(var2)) {
                        var6x.sendMessage(color("&a" + var3 + " 的正版皮肤获取成功，关闭当前界面后会应用。"));
                     } else {
                        var6x.sendMessage(color("&e" + var3 + " 的正版皮肤已获取，但应用失败；当前皮肤未被覆盖。"));
                     }
                  }
               }
            });
         }
      });
   }

   private void clearAssignment(Player var1) {
      if (this.looksBedrock(var1)) {
         this.showNativeSkinHelp(var1);
      } else {
         this.assignments.remove(var1.getName().toLowerCase(Locale.ROOT));
         this.saveAssignments(true);
         this.appliedHashes.remove(var1.getUniqueId());
         if (!this.looksBedrock(var1)) {
            this.forcedRefreshes.add(var1.getUniqueId());
         }

         this.handlePlayer(var1);
         var1.sendMessage(color(this.isBedrock(var1) ? "&a已清除自定义来源，恢复沿用基岩客户端皮肤。" : "&a已恢复自动皮肤；正版账号会按当前游戏名自动获取。"));
      }
   }

   private boolean hasExplicitAssignment(Player var1) {
      return var1 != null && this.assignments.containsKey(var1.getName().toLowerCase(Locale.ROOT));
   }

   private String assignmentValue(Player var1) {
      return this.assignments.getOrDefault(var1.getName().toLowerCase(Locale.ROOT), var1.getName());
   }

   private boolean isCustomAssignment(String var1) {
      return var1 != null && (var1.startsWith("custom:") || var1.startsWith("local:"));
   }

   private String customKey(String var1) {
      return "custom:" + var1;
   }

   private String assignmentFor(Player var1) {
      if (this.looksBedrock(var1)) {
         return "基岩客户端皮肤（服务器不接管）";
      } else {
         String var2 = this.assignmentValue(var1);
         if (this.isCustomAssignment(var2)) {
            return "网页自定义皮肤";
         } else if (!this.hasExplicitAssignment(var1) && this.isBedrock(var1)) {
            return "基岩客户端皮肤";
         } else {
            return !this.hasExplicitAssignment(var1) ? "自动正版皮肤（" + var1.getName() + "）" : "正版玩家 " + var2;
         }
      }
   }

   private String statusText(Player var1) {
      long var2 = this.lastSuccess.get();
      return "§f当前来源：§a"
         + this.assignmentFor(var1)
         + "\n§fGeyser：§a"
         + (Bukkit.getPluginManager().isPluginEnabled("Geyser-Spigot") ? "已连接" : "未启用")
         + "\n§fFloodgate：§a"
         + (Bukkit.getPluginManager().isPluginEnabled("floodgate") ? "已连接" : "未启用")
         + "\n§f当前基岩原始皮肤：§a"
         + (this.rawSkins.containsKey(var1.getUniqueId()) ? "已读取" : "未读取")
         + "\n§f签名皮肤缓存：§a"
         + this.signedCache.size()
         + "\n§f本机/NAT 地址：§a"
         + (this.uploadServer == null ? "未启动" : this.uploadServer.localUrl())
         + "\n§f玩家访问地址：§a"
         + (this.uploadServer == null ? "未启动" : this.uploadServer.publicUrl())
         + "\n§fMineSkin 签名：§a"
         + (this.mineSkinConfigured() ? "已配置" : "缺少 API Key")
         + "\n§f最近接口成功：§a"
         + (var2 == 0L ? "本次启动尚无" : secondsAgo(var2) + " 秒前")
         + (this.lastError.get().isBlank() ? "" : "\n§f最近错误：§e" + this.lastError.get());
   }

   private boolean isBedrock(Player var1) {
      try {
         return Bukkit.getPluginManager().isPluginEnabled("floodgate") && FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (Throwable var3) {
         return false;
      }
   }

   private void sendBedrockForm(Player var1, Form var2) {
      try {
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var2);
      } catch (Throwable var4) {
         this.getLogger().warning("无法向 " + var1.getName() + " 发送皮肤表单：" + shortMessage(var4));
         var1.sendMessage(color("&c皮肤表单暂时无法打开，请稍后再试。"));
      }
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (var4.length != 0 && !"menu".equalsIgnoreCase(var4[0])) {
         String var8 = var4[0].toLowerCase(Locale.ROOT);
         if ("status".equals(var8)) {
            this.sendStatus(var1);
            return true;
         }

         if ("diagnose".equals(var8)) {
            if (!var1.hasPermission("dogskins.admin")) {
               var1.sendMessage(color("&c你没有权限。"));
               return true;
            } else {
               Player var12 = var4.length > 1 ? Bukkit.getPlayerExact(var4[1]) : null;
               if (var12 == null) {
                  var1.sendMessage(color("&c用法：/dogskin diagnose <在线基岩玩家>"));
                  return true;
               } else {
                  this.diagnoseBedrockSkin(var1, var12);
                  return true;
               }
            }
         } else if ("reload".equals(var8)) {
            if (!var1.hasPermission("dogskins.admin")) {
               var1.sendMessage(color("&c你没有权限。"));
               return true;
            }

            if (this.refreshUploadPlayerUrl()) {
               var1.sendMessage(color("&a皮肤配置已重载；新生成的上传链接立即使用新地址。监听端口和代理配置仍需重启服务器。"));
            } else {
               var1.sendMessage(color("&c皮肤配置重载失败；请检查配置文件和控制台。"));
            }

            return true;
         } else if ("refresh".equals(var8)) {
            Player var11 = var4.length >= 2 && var1.hasPermission("dogskins.admin")
               ? Bukkit.getPlayerExact(var4[1])
               : (var1 instanceof Player var7 ? var7 : null);
            if (var11 == null) {
               var1.sendMessage(color("&c玩家不在线，或控制台缺少玩家名。"));
               return true;
            } else {
               this.refreshSkin(var11);
               return true;
            }
         } else if ("upload".equals(var8)) {
            if (var1 instanceof Player var10) {
               this.beginWebUpload(var10);
               return true;
            } else {
               var1.sendMessage(color("&c网页上传代码需要玩家在游戏内生成。"));
               return true;
            }
         } else if ("set".equals(var8)) {
            if (var1 instanceof Player var9) {
               if (var1.hasPermission("dogskins.set") && var4.length >= 2) {
                  this.assignSkin(var9, var4[1]);
                  return true;
               } else {
                  var1.sendMessage(color("&c用法：/dogskin set <正版玩家名>"));
                  return true;
               }
            } else {
               var1.sendMessage(color("&c该用法需要玩家执行。"));
               return true;
            }
         } else if (!"clear".equals(var8)) {
            var1.sendMessage(color("&c未知子命令。"));
            return true;
         } else if (var1 instanceof Player var6) {
            this.clearAssignment(var6);
            return true;
         } else {
            var1.sendMessage(color("&c该用法需要玩家执行。"));
            return true;
         }
      } else if (var1 instanceof Player var5) {
         this.openSkinMenu(var5);
         return true;
      } else {
         var1.sendMessage(color("&c皮肤菜单需要玩家执行。"));
         return true;
      }
   }

   private void sendStatus(CommandSender var1) {
      boolean var2 = Bukkit.getPluginManager().isPluginEnabled("Geyser-Spigot");
      boolean var3 = Bukkit.getPluginManager().isPluginEnabled("floodgate");
      long var4 = this.lastSuccess.get();
      var1.sendMessage(color("&6[全端皮肤同步状态]"));
      var1.sendMessage(color("&fGeyser: " + yesNo(var2) + " &7| &fFloodgate: " + yesNo(var3)));
      var1.sendMessage(color("&f签名缓存: &a" + this.signedCache.size() + " &7| &f在线原始皮肤: &a" + this.rawSkins.size()));
      var1.sendMessage(color("&f本机/NAT 地址: &a" + (this.uploadServer == null ? "未启动" : this.uploadServer.localUrl())));
      var1.sendMessage(
         color(
            "&f玩家访问地址: &a"
               + (this.uploadServer == null ? "未启动" : this.uploadServer.publicUrl())
               + " &7| &fMineSkin: &a"
               + (this.mineSkinConfigured() ? "已配置" : "缺少 API Key")
         )
      );
      var1.sendMessage(color("&f最近接口成功: &a" + (var4 == 0L ? "本次启动尚无" : secondsAgo(var4) + "秒前")));
      var1.sendMessage(
         color(
            "&fJava 观看基岩桥接: " + (this.javaSkinBridge == null ? "&e未启用" : "&a已启用，在线签名 " + this.javaSkinBridge.size() + "，转换中 " + this.javaSkinsInFlight.size())
         )
      );
      if (!this.lastError.get().isBlank()) {
         var1.sendMessage(color("&f最近接口错误: &e" + this.lastError.get()));
      }
   }

   private void diagnoseBedrockSkin(CommandSender var1, Player var2) {
      GeyserConnection var3 = this.geyserConnection(var2.getUniqueId());
      if (var3 == null) {
         var1.sendMessage(color("&e" + var2.getName() + " 当前没有 Geyser 连接；Floodgate 识别=" + yesNo(this.isBedrock(var2))));
      } else {
         try {
            Object var4 = this.invoke(var3, "getClientData");
            byte[] var5 = safeBytes(this.invoke(var4, "getSkinData"));
            int var6 = (Integer)this.invoke(var4, "getSkinImageWidth");
            int var7 = (Integer)this.invoke(var4, "getSkinImageHeight");
            boolean var8 = (Boolean)this.invoke(var4, "isPersonaSkin");
            var1.sendMessage(
               color(
                  "&6[基岩皮肤诊断] &f"
                     + var2.getName()
                     + " &7| &f客户端皮肤: &a"
                     + var6
                     + "x"
                     + var7
                     + " / "
                     + var5.length
                     + " 字节 &7| &f角色创建器: "
                     + (var8 ? "&e是" : "&a否")
               )
            );
            var1.sendMessage(
               color(
                  "&f原始皮肤缓存: "
                     + (this.rawSkins.containsKey(var2.getUniqueId()) ? "&a已读取" : "&c未读取")
                     + " &7| &fJava 端皮肤: "
                     + (
                        this.hasExplicitAssignment(var2)
                           ? "&e玩家指定"
                           : (
                              this.javaSkinBridge != null
                                 ? (this.javaSkinBridge.has(var2.getUniqueId()) ? "&aJava 专用签名已下发" : "&eJava 专用签名尚未就绪")
                                 : (this.useNativeBedrockSkin(var2) ? "&eFloodgate 原生" : "&aCore 签名兜底")
                           )
                     )
               )
            );
            if (this.javaSkinBridge != null) {
               var1.sendMessage(
                  color(
                     "&f自动转换尝试: &e"
                        + this.javaSkinAttempts.getOrDefault(var2.getUniqueId(), 0)
                        + "/3 &7| &f签名服务: "
                        + (this.mineSkinConfigured() ? "&a已配置" : "&c缺少 API Key")
                  )
               );
               if (var8) {
                  var1.sendMessage(color("&e角色创建器的特殊模型无法直接转换为原版 Java 模型；请使用经典皮肤或通过皮肤菜单指定皮肤。"));
               }
            }
         } catch (Throwable var9) {
            var1.sendMessage(color("&c读取 Geyser 皮肤数据失败：" + shortMessage(var9)));
         }
      }
   }

   @Override
   public List<String> onTabComplete(CommandSender var1, Command var2, String var3, String[] var4) {
      if (var4.length == 1) {
         ArrayList<String> var7 = new ArrayList<>(List.of("menu", "refresh", "upload", "set", "clear", "status"));
         if (var1.hasPermission("dogskins.admin")) {
            var7.add("reload");
            var7.add("diagnose");
         }

         String prefix = var4[0].toLowerCase(Locale.ROOT);
         return var7.stream().filter(var1x -> var1x.startsWith(prefix)).toList();
      } else if (var4.length == 2 && ("refresh".equalsIgnoreCase(var4[0]) || "diagnose".equalsIgnoreCase(var4[0])) && var1.hasPermission("dogskins.admin")) {
         String var5 = var4[1].toLowerCase(Locale.ROOT);
         return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(var1x -> var1x.toLowerCase(Locale.ROOT).startsWith(var5)).toList();
      } else {
         return Collections.emptyList();
      }
   }

   private void recordFailure(String var1) {
      this.lastError.set(var1);
      long var2 = System.currentTimeMillis();
      long var4 = this.lastErrorLog.get();
      if (var2 - var4 >= ERROR_LOG_INTERVAL && this.lastErrorLog.compareAndSet(var4, var2)) {
         this.getLogger().warning(var1 + "（后续同类错误 5 分钟内不重复刷屏，已有缓存仍可使用）");
      }
   }

   private void recordTransientFailure(String var1) {
      this.lastError.set(var1);
      this.debug(var1 + "（已使用缓存或保留当前皮肤）");
   }

   private void debug(String var1) {
      if (this.getConfig().getBoolean("debug", false)) {
         this.getLogger().info("[调试] " + var1);
      }
   }

   private Object invoke(Object var1, String var2) throws ReflectiveOperationException {
      Method var3 = var1.getClass().getMethod(var2);
      return var3.invoke(var1);
   }

   private boolean validRawSkin(byte[] var1) {
      return var1 != null && var1.length >= 8192 && var1.length <= 1048576 ? var1.length % 4 == 0 : false;
   }

   private static byte[] safeBytes(Object var0) {
      return var0 instanceof byte[] var1 ? var1 : new byte[0];
   }

   private static String string(JsonObject var0, String var1) {
      if (var0 != null && var0.has(var1) && !var0.get(var1).isJsonNull()) {
         try {
            return var0.get(var1).getAsString();
         } catch (Throwable var3) {
            return "";
         }
      } else {
         return "";
      }
   }

   private static String safe(String var0) {
      return var0 == null ? "" : var0;
   }

   private static String javaKey(String var0) {
      return "java:" + var0.toLowerCase(Locale.ROOT);
   }

   private static String bedrockKey(String var0) {
      return "bedrock:" + var0;
   }

   static String secureTextureUrl(String var0) {
      if (var0 != null && var0.startsWith("http://textures.minecraft.net/texture/")) {
         return "https://" + var0.substring("http://".length());
      } else {
         return var0 == null ? "" : var0;
      }
   }

   private static String uuidIdentity(UUID var0) {
      return "uuid:" + var0.toString().toLowerCase(Locale.ROOT);
   }

   private static String nameIdentity(String var0) {
      return "name:" + var0.toLowerCase(Locale.ROOT);
   }

   private static String sha256(byte[] var0) {
      try {
         byte[] var1 = MessageDigest.getInstance("SHA-256").digest(var0);
         StringBuilder var2 = new StringBuilder(var1.length * 2);

         for (byte var6 : var1) {
            var2.append(String.format(Locale.ROOT, "%02x", var6 & 255));
         }

         return var2.toString();
      } catch (Throwable var7) {
         return Base64.getEncoder().encodeToString(var0);
      }
   }

   private static String shortMessage(Throwable var0) {
      Throwable var1 = var0;

      while (var1.getCause() != null && var1.getCause() != var1) {
         var1 = var1.getCause();
      }

      String var2 = var1.getMessage();
      if (var2 == null || var2.isBlank()) {
         var2 = var1.getClass().getSimpleName();
      }

      var2 = var2.replaceAll("[\\r\\n]+", " ");
      return var2.length() > 240 ? var2.substring(0, 240) + "..." : var2;
   }

   private static String color(String var0) {
      return ChatColor.translateAlternateColorCodes('&', var0);
   }

   private static String yesNo(boolean var0) {
      return var0 ? "&a正常" : "&c未加载";
   }

   private static int clamp(int var0, int var1, int var2) {
      return Math.max(var1, Math.min(var2, var0));
   }

   private static long secondsAgo(long var0) {
      return Math.max(0L, TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis() - var0));
   }

   private final class AuthMeHook implements Listener {
      @EventHandler(priority = EventPriority.MONITOR)
      public void onAuthMeLogin(LoginEvent var1) {
         if (var1.isLogin()) {
            Bukkit.getScheduler().runTaskLater(DogSkinSync.this, () -> {
               Player var2 = var1.getPlayer();
               if (var2 != null && var2.isOnline()) {
                  DogSkinSync.this.handlePlayer(var2);
               }
            }, 10L);
         }
      }
   }

   record DecodedTexture(String url, boolean slim) {
   }

   @FunctionalInterface
   private interface Fetch<T> {
      T run();
   }

   private record RawSkin(SkinData data, String hash) {
   }

   private static final class SkinMenuHolder implements InventoryHolder {
      private Inventory inventory;

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }

   private record SkinRecord(String type, String source, String value, String signature, String textureUrl, boolean slim, long updatedAt, String hash) {
   }
}
