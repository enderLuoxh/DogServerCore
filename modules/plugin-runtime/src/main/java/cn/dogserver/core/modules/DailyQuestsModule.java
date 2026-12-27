package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.EditableMessages;
import cn.dogserver.daily.Daily;
import cn.dogserver.fixes.CraftEngineCrops;
import com.google.gson.Gson;
import java.lang.reflect.Method;
import org.bukkit.block.Block;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.event.server.PluginEnableEvent;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.logging.Logger;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.data.Ageable;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Item;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.inventory.FurnaceExtractEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerFishEvent.State;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class DailyQuestsModule extends AbstractModule implements Listener {
   private static final Gson JSON = new Gson();
   private static final int CACHE_LIMIT = 256;
   private final Map<UUID, DailyQuestsModule.Session> sessions = new LinkedHashMap<>(64, 0.75F, true);
   private final Set<UUID> loading = new HashSet<>();
   private final Map<UUID, UUID> forms = new HashMap<>();
   private final Random random = new SecureRandom();
   private Economy economy;
   private Path folder;
   private boolean closed;
   private boolean craftCropListenerRegistered;
   private boolean craftCropFlushQueued;
   private final Map<Block, CraftCropBreak> craftCropBreaks = new LinkedHashMap<>();

   private record CraftCropBreak(Player player, Cancellable event, Block broken, String before) {}
   private Set<String> survivalWorlds = Set.of();
   private List<Daily.Definition> configuredPool = Daily.POOL;

   public DailyQuestsModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "daily-tasks";
   }

   @Override
   public void enable() {
      if (!this.sessions.values().stream().anyMatch(var0 -> var0.writing) && this.loading.isEmpty()) {
         this.sessions.clear();
         this.forms.clear();
         this.closed = false;
         RegisteredServiceProvider var1 = Bukkit.getServicesManager().getRegistration(Economy.class);
         if (var1 == null) {
            throw new IllegalStateException(EditableMessages.text("每日任务需要经济服务", "daily-tasks.enable-9ee179d86260"));
         }

         this.economy = (Economy)var1.getProvider();
         this.survivalWorlds = new HashSet<>(this.plugin.getConfig().getStringList("daily-tasks.survival-worlds"));
         if (this.survivalWorlds.isEmpty()) {
            this.survivalWorlds = Set.of("home_world", "survival_world", "survival_world_nether", "survival_world_the_end");
         }

         ArrayList var2 = new ArrayList();

         for (Daily.Definition var4 : Daily.POOL) {
            String var5 = "daily-tasks.tasks." + var4.id() + ".";
            if (this.plugin.getConfig().getBoolean(var5 + "enabled", true)) {
               int var6 = Math.max(1, Math.min(100000, this.plugin.getConfig().getInt(var5 + "target", var4.target())));
               double var7 = this.plugin.getConfig().getDouble(var5 + "reward", var4.reward() / 100.0);
               if (!Double.isFinite(var7) || var7 < 0.0 || var7 > 500.0) {
                  String var12 = var4.id();
                  throw new IllegalStateException(EditableMessages.format("daily-tasks.enable-961af41e8f44", "每日任务奖励须在0至500狗头币之间：{0}", new Object[]{var12}));
               }

               long var9 = Math.round(var7 * 100.0);
               String var11 = this.plugin.getConfig().getString(var5 + "name", var4.name().replaceFirst("\\d+", Integer.toString(var6)));
               var2.add(new Daily.Definition(var4.id(), var11, var4.event(), var6, var9, var4.icon(), var4.plugin()));
            }
         }

         this.configuredPool = List.copyOf(var2);
         if (this.pool().size() < 5) {
            throw new IllegalStateException(EditableMessages.text("当前可用任务至少需要5种，以便替换一个任务", "daily-tasks.enable-67c7032fd861"));
         }

         this.folder = this.plugin.getDataFolder().toPath().resolve("data/daily-tasks");
         this.register(this);
         this.registerCraftCropListener();
         this.tasks().repeating(() -> {
            for (DailyQuestsModule.Session var2x : new ArrayList<>(this.sessions.values())) {
               if (!var2x.writing && !var2x.blocked) {
                  if (var2x.revision != var2x.saved) {
                     this.flush(var2x, () -> this.pump(var2x));
                  } else {
                     this.pump(var2x);
                  }
               }
            }

            this.trim();
         }, 20L, 100L);

         for (Player var14 : Bukkit.getOnlinePlayers()) {
            this.load(var14, null);
         }
      } else {
         throw new IllegalStateException(EditableMessages.text("每日任务仍在保存，请稍后重载", "daily-tasks.enable-7bed33a502fb"));
      }
   }

   @Override
   public void disable() {
      this.closed = true;
      this.craftCropListenerRegistered = false;
      this.craftCropFlushQueued = false;
      this.craftCropBreaks.clear();
      this.forms.clear();

      for (DailyQuestsModule.Session var2 : this.sessions.values()) {
         if (!var2.writing && var2.revision != var2.saved) {
            this.flush(var2, () -> {});
         }
      }
   }

   public static boolean route(DogServerCore var0, CommandSender var1, String[] var2) {
      if (var0.module("daily-tasks") instanceof DailyQuestsModule var3 && var3.isEnabled()) {
         return var3.execute(var1, var2);
      } else {
         var1.sendMessage(EditableMessages.text("每日任务暂不可用，其他功能不受影响", "daily-tasks.route-e602c1d6df54"));
         return true;
      }
   }

   private List<Daily.Definition> pool() {
      return this.configuredPool.stream().filter(var0 -> var0.plugin().isEmpty() || Bukkit.getPluginManager().isPluginEnabled(var0.plugin())).toList();
   }

   private static Daily.Data copy(Daily.Data var0) {
      return JSON.fromJson(JSON.toJson(var0), Daily.Data.class);
   }

   private static void write(Path var0, String var1) {
      try {
         Files.createDirectories(var0.getParent());
         Path var2 = var0.resolveSibling(var0.getFileName() + ".tmp");

         try (FileChannel var3 = FileChannel.open(var2, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer var4 = StandardCharsets.UTF_8.encode(var1);

            while (var4.hasRemaining()) {
               var3.write(var4);
            }

            var3.force(true);
         }

         Files.move(var2, var0, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } catch (Exception var8) {
         throw new IllegalStateException(EditableMessages.text("每日任务写盘失败", "daily-tasks.write-9047189a304f"), var8);
      }
   }

   private void flush(DailyQuestsModule.Session var1, Runnable var2) {
      if (!var1.writing) {
         Daily.validate(var1.data);
         var1.writing = true;
         long var3 = var1.revision;
         String var5 = JSON.toJson(var1.data);
         this.plugin
            .asyncTasks()
            .supplyIo(
               EditableMessages.text("每日任务存档", "daily-tasks.flush-2e8c8fc28ca6"),
               () -> {
                  write(this.folder.resolve(var1.id + ".json"), var5);
                  return true;
               },
               var5x -> {
                  var1.saved = var3;
                  var1.writing = false;
                  if (!this.closed) {
                     var2.run();
                  }
               },
               var2x -> {
                  var1.writing = false;
                  var1.blocked = true;
                  Logger var10000 = this.plugin.getLogger();
                  String var10001 = String.valueOf(var1.id);
                  String var4 = String.valueOf(var2x);
                  String var3x = var10001;
                  var10000.severe(
                     EditableMessages.format("daily-tasks.lambda_flush_2-0e0d0005d5de", "[每日任务] 存档失败，冻结该玩家的任务结算，未重试资金操作：{0} {1}", new Object[]{var3x, var4})
                  );
               }
            );
      }
   }

   private void load(Player var1, Runnable var2) {
      if (!this.closed && var1.isOnline()) {
         DailyQuestsModule.Session var3 = this.sessions.get(var1.getUniqueId());
         if (var3 != null) {
            this.roll(var3);
            if (var2 != null) {
               var2.run();
            }
         } else if (this.loading.add(var1.getUniqueId())) {
            UUID var4 = var1.getUniqueId();
            Path var5 = this.folder.resolve(var4 + ".json");
            this.plugin
               .asyncTasks()
               .supplyIo(
                  EditableMessages.text("读取每日任务", "daily-tasks.load-08ed6abf4c70"),
                  () -> {
                     if (!Files.exists(var5)) {
                        return null;
                     }

                     try {
                        Daily.Data var1x = JSON.fromJson(Files.readString(var5), Daily.Data.class);
                        Daily.validate(var1x);
                        return var1x;
                     } catch (Exception var2x) {
                        throw new IllegalStateException(EditableMessages.text("存档异常，未覆盖原文件", "daily-tasks.lambda_load_0-e5d9154b7865"), var2x);
                     }
                  },
                  var4x -> {
                     this.loading.remove(var4);
                     if (!this.closed) {
                        DailyQuestsModule.Session var5x = new DailyQuestsModule.Session(
                           var4, var4x == null ? Daily.create(System.currentTimeMillis(), this.pool(), this.random) : var4x
                        );
                        if (var4x == null) {
                           var5x.revision = 1L;
                        }

                        this.sessions.put(var4, var5x);
                        this.roll(var5x);
                        this.pump(var5x);
                        if (var5x.blocked) {
                           var1.sendMessage(EditableMessages.text("§e每日任务有一笔结算待管理员核对，暂不重复扣费或发奖", "daily-tasks.lambda_load_1-eaa74d3269e3"));
                        }

                        if (var2 != null && var1.isOnline()) {
                           var2.run();
                        }

                        this.trim();
                     }
                  },
                  var3x -> {
                     this.loading.remove(var4);
                     Logger var10000 = this.plugin.getLogger();
                     String var10001 = String.valueOf(var4);
                     String var5x = String.valueOf(var3x);
                     String var4x = var10001;
                     var10000.severe(EditableMessages.format("daily-tasks.lambda_load_2-3e7917251f3d", "[每日任务] {0} {1}", new Object[]{var4x, var5x}));
                     var1.sendMessage(EditableMessages.text("§c每日任务存档读取失败，原文件已保留", "daily-tasks.lambda_load_2-afba2e88d094"));
                  }
               );
         }
      }
   }

   private void trim() {
      if (this.sessions.size() > 256) {
         Iterator var1 = this.sessions.entrySet().iterator();

         while (this.sessions.size() > 256 && var1.hasNext()) {
            DailyQuestsModule.Session var2 = (DailyQuestsModule.Session)((Entry)var1.next()).getValue();
            if (!var2.writing && !var2.blocked && !var2.transaction && var2.revision == var2.saved && Bukkit.getPlayer(var2.id) == null) {
               var1.remove();
            }
         }
      }
   }

   private void roll(DailyQuestsModule.Session var1) {
      if (!var1.blocked && !var1.writing && !var1.transaction && !var1.data.day.equals(Daily.day(System.currentTimeMillis()))) {
         if (var1.data.tasks.stream().anyMatch(var0 -> var0.status.equals("DUE"))) {
            this.pump(var1);
         } else {
            var1.data = Daily.create(System.currentTimeMillis(), this.pool(), this.random);
            var1.backlog.clear();
            var1.revision++;
         }
      }
   }

   private boolean bedrock(Player var1) {
      try {
         return Bukkit.getPluginManager().isPluginEnabled("floodgate") && FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (LinkageError | RuntimeException var3) {
         return false;
      }
   }

   private boolean allowed(Player var1) {
      if (!this.closed && var1.isOnline() && var1.hasPermission("dogdaily.use")) {
         if (!this.bedrock(var1) && Bukkit.getPluginManager().isPluginEnabled("AuthMe")) {
            try {
               Class var2 = Class.forName("fr.xephi.authme.api.v3.AuthMeApi");
               return Boolean.TRUE.equals(var2.getMethod("isAuthenticated", Player.class).invoke(var2.getMethod("getInstance").invoke(null), var1));
            } catch (Exception var3) {
               return false;
            }
         } else {
            return true;
         }
      } else {
         return false;
      }
   }

   private void tell(DailyQuestsModule.Session var1, String var2) {
      Player var3 = Bukkit.getPlayer(var1.id);
      if (var3 != null) {
         var3.sendMessage(var2);
      }
   }

   private void progress(Player var1, Daily.Progress var2) {
      if (this.allowed(var1)) {
         DailyQuestsModule.Session var3 = this.sessions.get(var1.getUniqueId());
         if (var3 == null) {
            this.load(var1, null);
         } else {
            this.roll(var3);
            if (!var3.blocked) {
               if (var3.transaction) {
                  if (var3.backlog.size() < 128) {
                     var3.backlog.add(var2);
                  }
               } else {
                  int var4 = var3.data.tasks.stream().mapToInt(var0 -> var0.progress).sum();
                  Daily.progress(var3.data, var2);
                  if (var4 != var3.data.tasks.stream().mapToInt(var0 -> var0.progress).sum()) {
                     var3.revision++;
                  }

                  this.pump(var3);
               }
            }
         }
      }
   }

   public void report(Plugin var1, Player var2, String var3, String var4, int var5, long var6) {
      if (Bukkit.isPrimaryThread()
         && var1 != null
         && var2 != null
         && var3 != null
         && var4 != null
         && !var4.isEmpty()
         && var4.length() <= 180
         && var1.isEnabled()) {
         String var8 = var3.startsWith("RAID_")
            ? "DogWarzone"
            : (var3.startsWith("BED_") ? "DogBedwars" : (!var3.equals("BOT_WIN") && !var3.startsWith("PVP_") ? "" : "DogArena"));
         long var9 = System.currentTimeMillis();
         if (!var8.isEmpty() && Bukkit.getPluginManager().getPlugin(var8) == var1 && var5 >= 1 && var6 <= var9 + 1000L) {
            this.progress(var2, new Daily.Progress(var3, var4, Math.min(var5, 64), var6, var9));
         }
      }
   }

   private void pump(DailyQuestsModule.Session var1) {
      if (!this.closed && !var1.blocked && !var1.writing && !var1.transaction && var1.retryAt <= System.currentTimeMillis()) {
         for (int var2 = 0; var2 < 4; var2++) {
            if (var1.data.tasks.get(var2).status.equals("DUE")) {
               var1.data.pending = Daily.prepareReward(var1.data, var2);
               var1.transaction = true;
               var1.revision++;
               this.flush(var1, () -> this.applyMoney(var1));
               return;
            }
         }

         this.roll(var1);
      }
   }

   private void applyMoney(DailyQuestsModule.Session var1) {
      if (!this.closed) {
         Daily.Pending var2 = var1.data.pending;
         if (var2 != null) {
            if (var2.cents == 0L) {
               this.finish(var1, true);
            } else {
               EconomyResponse var3;
               try {
                  OfflinePlayer var4 = Bukkit.getOfflinePlayer(var1.id);
                  var3 = var2.kind.equals("REWARD")
                     ? this.economy.depositPlayer(var4, var2.cents / 100.0)
                     : this.economy.withdrawPlayer(var4, var2.cents / 100.0);
                  if (var3 == null) {
                     throw new IllegalStateException(EditableMessages.text("经济接口未返回结果", "daily-tasks.applyMoney-9925f43b0dd2"));
                  }
               } catch (RuntimeException var9) {
                  var1.blocked = true;
                  var1.transaction = false;
                  Logger var10000 = this.plugin.getLogger();
                  String var10001 = String.valueOf(var1.id);
                  String var10002 = var2.id;
                  String var7 = String.valueOf(var9);
                  String var6 = var10002;
                  String var5 = var10001;
                  var10000.severe(
                     EditableMessages.format("daily-tasks.applyMoney-0e1c5a13adb3", "[每日任务] 经济结果不确定，不自动重试：{0} {1} {2}", new Object[]{var5, var6, var7})
                  );
                  String var8 = var2.id;
                  this.tell(var1, EditableMessages.format("daily-tasks.applyMoney-162ce0e63a93", "§c任务结算待管理员核对，流水 {0}", new Object[]{var8}));
                  return;
               }

               this.finish(var1, var3.transactionSuccess());
            }
         }
      }
   }

   private void finish(DailyQuestsModule.Session var1, boolean var2) {
      Daily.Pending var3 = var1.data.pending;
      String var4 = var1.data.tasks.get(var3.slot).name;
      if (var2) {
         Daily.applied(var1.data);
      } else {
         var1.data.pending = null;
         var1.retryAt = System.currentTimeMillis() + 60000L;
      }

      var1.revision++;
      this.flush(
         var1,
         () -> {
            var1.transaction = false;
            if (var2) {
               String var10002;
               if (var3.kind.equals("REWARD")) {
                  long var7 = var3.cents / 100L;
                  String var6 = var4;
                  var10002 = EditableMessages.format("daily-tasks.lambda_finish_0-c27949926e63", "§a每日任务完成，{0}，已到账 {1} 狗头币", new Object[]{var6, var7});
               } else {
                  int var9 = var3.slot + 1;
                  var10002 = EditableMessages.format("daily-tasks.lambda_finish_0-e0e81ad45bfc", "§a已刷新第 {0} 个任务，其他任务进度保留", new Object[]{var9});
               }

               this.tell(var1, var10002);
            } else {
               this.tell(
                  var1,
                  var3.kind.equals("REWARD")
                     ? EditableMessages.text("§e奖励暂未到账，任务已完成，系统稍后自动重试", "daily-tasks.lambda_finish_0-7c14b8f1d5f3")
                     : EditableMessages.text("§e余额不足或经济服务拒绝扣费，任务和刷新次数未改变", "daily-tasks.lambda_finish_0-7aafc6f773f9")
               );
            }

            while (!var1.backlog.isEmpty()) {
               Daily.progress(var1.data, var1.backlog.removeFirst());
               var1.revision++;
            }

            this.pump(var1);
            Player var5 = Bukkit.getPlayer(var1.id);
            if (var5 != null && var2 && var3.kind.equals("REFRESH")) {
               this.home(var5);
            }
         }
      );
   }

   public boolean execute(CommandSender var1, String[] var2) {
      try {
         if (var2.length > 0 && var2[0].equalsIgnoreCase("admin")) {
            this.admin(var1, var2);
            return true;
         }

         if (!(var1 instanceof Player var3)) {
            var1.sendMessage(EditableMessages.text("玩家使用 /daily，管理员 /daily admin pending 玩家UUID", "daily-tasks.execute-82f6173a2954"));
            return true;
         }

         if (!this.allowed(var3)) {
            var3.sendMessage(EditableMessages.text("§e请先登录，并确认拥有每日任务权限", "daily-tasks.execute-558ee63230d5"));
            return true;
         }

         this.load(var3, () -> {
            if (var2.length == 2 && var2[0].equalsIgnoreCase("refresh")) {
               try {
                  this.confirmRefresh(var3, Integer.parseInt(var2[1]) - 1);
               } catch (IllegalArgumentException var4x) {
                  var3.sendMessage("§e" + var4x.getMessage());
               }
            } else {
               this.home(var3);
            }
         });
      } catch (IllegalArgumentException | IndexOutOfBoundsException var4) {
         var1.sendMessage("§e" + (var4.getMessage() == null ? EditableMessages.text("参数不正确", "daily-tasks.execute-738d47b13545") : var4.getMessage()));
      }

      return true;
   }

   private void admin(CommandSender var1, String[] var2) {
      if (!var1.hasPermission("dogdaily.admin")) {
         var1.sendMessage(EditableMessages.text("没有每日任务管理权限", "daily-tasks.admin-50229bfe1170"));
      } else {
         UUID var3 = UUID.fromString(var2[2]);
         DailyQuestsModule.Session var4 = this.sessions.get(var3);
         if (var4 == null) {
            throw new IllegalArgumentException(EditableMessages.text("请让该玩家先打开 /daily 加载存档", "daily-tasks.admin-bcf8393b24e2"));
         }

         if (var2[1].equals("pending")) {
            String var10001;
            if (var4.data.pending == null) {
               var10001 = EditableMessages.text("没有待核对流水", "daily-tasks.admin-4eeac8f03fa6");
            } else {
               String var5 = JSON.toJson(var4.data.pending);
               var10001 = EditableMessages.format("daily-tasks.admin-cff29d68118a", "待核对 {0}", new Object[]{var5});
            }

            var1.sendMessage(var10001);
         } else if (!var2[1].equals("resolve") || var2.length != 6 || !var2[5].equals("confirm")) {
            var1.sendMessage(
               EditableMessages.text("/daily admin pending 玩家UUID，或 resolve 玩家UUID 流水ID applied|cancel confirm", "daily-tasks.admin-8a9ba7369f99")
            );
         } else if (!var4.writing && !var4.transaction && var4.data.pending != null && var4.data.pending.id.equals(var2[3])) {
            if (var2[4].equals("applied")) {
               Daily.applied(var4.data);
            } else {
               if (!var2[4].equals("cancel")) {
                  throw new IllegalArgumentException(EditableMessages.text("只支持 applied 或 cancel", "daily-tasks.admin-dc3b97430bbf"));
               }

               var4.data.pending = null;
            }

            var4.blocked = false;
            var4.revision++;
            this.flush(var4, () -> {
               var1.sendMessage(EditableMessages.text("已记录人工核对结果，没有再次调用经济接口", "daily-tasks.lambda_admin_0-9d0ac87959bb"));
               this.pump(var4);
            });
         } else {
            throw new IllegalArgumentException(EditableMessages.text("流水不存在或仍在保存", "daily-tasks.admin-95b8740457c2"));
         }
      }
   }

   private void refresh(Player var1, int var2, String var3, String var4, long var5) {
      DailyQuestsModule.Session var7 = this.sessions.get(var1.getUniqueId());
      if (this.allowed(var1) && var7 != null && !var7.blocked && !var7.writing && !var7.transaction) {
         if (var7.data.day.equals(var3) && var7.data.tasks.get(var2).id.equals(var4) && Daily.refreshPrice(var7.data) == var5) {
            try {
               var7.data.pending = Daily.prepareRefresh(var7.data, var2, System.currentTimeMillis(), this.pool(), this.random);
               var7.transaction = true;
               var7.revision++;
               this.flush(var7, () -> this.applyMoney(var7));
            } catch (IllegalArgumentException var9) {
               var1.sendMessage("§e" + var9.getMessage());
            }
         } else {
            var1.sendMessage(EditableMessages.text("§e任务或日期已改变，请重新打开", "daily-tasks.refresh-2357003a1b28"));
         }
      } else {
         var1.sendMessage(EditableMessages.text("§e正在保存或有结算待核对，请稍后重试", "daily-tasks.refresh-ab41ccf4545b"));
      }
   }

   private void form(Player var1, String var2, String var3, List<String> var4, List<String> var5, List<Runnable> var6) {
      UUID var7 = UUID.randomUUID();
      this.forms.put(var1.getUniqueId(), var7);
      Builder var8 = SimpleForm.builder().title(var2).content(var3);

      for (int var9 = 0; var9 < var4.size(); var9++) {
         var8.button((String)var4.get(var9), Type.PATH, (String)var5.get(var9));
      }

      var8.validResultHandler(var4x -> this.tasks().next(() -> {
         if (this.allowed(var1) && this.forms.remove(var1.getUniqueId(), var7)) {
            int var5x = var4x.clickedButtonId();
            if (var5x >= 0 && var5x < var6.size()) {
               ((Runnable)var6.get(var5x)).run();
            }
         }
      }));
      FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var8);
   }

   private void home(Player var1) {
      DailyQuestsModule.Session var2 = this.sessions.get(var1.getUniqueId());
      if (var2 != null) {
         this.roll(var2);
         int var10000 = var2.data.refreshes;
         int var10001 = Math.max(0, 2 - var2.data.refreshes);
         String var15 = var2.blocked ? EditableMessages.text("\n有结算待管理员核对", "daily-tasks.home-9dccb3c50206") : "";
         int var14 = var10001;
         int var13 = var10000;
         String var3 = EditableMessages.format(
            "daily-tasks.home-55540ce94eb2", "每天4个任务\n每日前2次免费刷新，之后每次50狗头币\n今天已刷新 {0} 次，剩余免费 {1} 次{2}", new Object[]{var13, var14, var15}
         );
         ArrayList var4 = new ArrayList();
         ArrayList var5 = new ArrayList();
         ArrayList<Runnable> var6 = new ArrayList();
         DailyQuestsModule.Page var7 = new DailyQuestsModule.Page(var1);
         if (!this.bedrock(var1)) {
            var7.inventory = Bukkit.createInventory(var7, 27, EditableMessages.text("每日任务", "daily-tasks.home-e5ef21ae155d"));
         }

         for (int var8 = 0; var8 < 4; var8++) {
            int var9 = var8;
            Daily.Task var10 = var2.data.tasks.get(var8);
            String var11 = var10.status.equals("PAID")
               ? EditableMessages.text("已完成，奖励已到账", "daily-tasks.home-2e49f91602d9")
               : (var10.status.equals("DUE") ? EditableMessages.text("已完成，奖励结算中", "daily-tasks.home-cacb326229c2") : var10.progress + "/" + var10.goal);
            long var18 = var10.reward / 100L;
            String var17 = var11;
            String var16 = var10.name;
            var4.add(EditableMessages.format("daily-tasks.home-2df3f8612cbe", "{0}\n{1}，奖励 {2} 狗头币", new Object[]{var16, var17, var18}));
            var5.add(var10.icon);
            var6.add(() -> {
               if (var10.status.equals("OPEN")) {
                  this.confirmRefresh(var1, var9);
               } else {
                  var1.sendMessage(EditableMessages.text("§a该任务已完成，不可刷新", "daily-tasks.lambda_home_0-86115e4dec1a"));
               }
            });
            if (var7.inventory != null) {
               int var12 = 10 + var8 * 2;
               Inventory var24 = var7.inventory;
               Material var10002 = material(var10.icon);
               String var10004 = "§7" + var11;
               long var20 = var10.reward / 100L;
               var24.setItem(
                  var12,
                  item(
                     var10002,
                     var10.name,
                     List.of(
                        var10004,
                        EditableMessages.format("daily-tasks.home-1ea58d1ebb90", "§7奖励 {0} 狗头币", new Object[]{var20}),
                        var10.status.equals("OPEN")
                           ? EditableMessages.text("§e点击可刷新该任务", "daily-tasks.home-f22dc279aa78")
                           : EditableMessages.text("§a已完成", "daily-tasks.home-a1853a5b446e")
                     )
                  )
               );
               var7.actions.put(var12, (Runnable)var6.getLast());
            }
         }

         if (this.bedrock(var1)) {
            this.form(var1, EditableMessages.text("每日任务", "daily-tasks.home-e5ef21ae155d"), var3, var4, var5, var6);
         } else {
            Inventory var25 = var7.inventory;
            Material var26 = Material.CLOCK;
            int var22 = var2.data.refreshes;
            String var27 = EditableMessages.format("daily-tasks.home-a5b17349906a", "今日刷新 {0} 次", new Object[]{var22});
            int var23 = Math.max(0, 2 - var2.data.refreshes);
            var25.setItem(
               22,
               item(
                  var26,
                  var27,
                  List.of(
                     EditableMessages.format("daily-tasks.home-7c9c1acbe17d", "§7剩余免费 {0} 次", new Object[]{var23}),
                     EditableMessages.text("§7之后每次50狗头币，其他进度保留", "daily-tasks.home-4028b2274618")
                  )
               )
            );
            var1.openInventory(var7.inventory);
         }
      }
   }

   private void confirmRefresh(Player var1, int var2) {
      DailyQuestsModule.Session var3 = this.sessions.get(var1.getUniqueId());
      if (var3 != null && var2 >= 0 && var2 < 4 && var3.data.tasks.get(var2).status.equals("OPEN")) {
         Daily.Task var4 = var3.data.tasks.get(var2);
         String var5 = var3.data.day;
         String var6 = var4.id;
         long var7 = Daily.refreshPrice(var3.data);
         long var9 = System.currentTimeMillis() + 60000L;
         int var10000 = var2 + 1;
         String var10001 = var4.name;
         String var16 = var7 == 0L
            ? EditableMessages.text("免费", "daily-tasks.confirmRefresh-649a0fc7237e")
            : EditableMessages.text("花费50狗头币", "daily-tasks.confirmRefresh-3d9dc5c58aa7");
         String var15 = var10001;
         int var14 = var10000;
         String var11 = EditableMessages.format(
            "daily-tasks.confirmRefresh-8164a4835891", "替换第 {0} 个任务，{1}\n该任务进度重置，其他三个任务不变\n本次{2}", new Object[]{var14, var15, var16}
         );
         Runnable var12 = () -> {
            if (System.currentTimeMillis() > var9) {
               var1.sendMessage(EditableMessages.text("§e确认已过期，请重新打开", "daily-tasks.lambda_confirmRefresh_0-fcf72f2aad0c"));
            } else {
               this.refresh(var1, var2, var5, var6, var7);
            }
         };
         if (this.bedrock(var1)) {
            this.form(
               var1,
               EditableMessages.text("确认刷新一个任务", "daily-tasks.confirmRefresh-1c00d4f77b04"),
               var11,
               List.of(
                  EditableMessages.text("确认刷新", "daily-tasks.confirmRefresh-1d6d4cf86844"),
                  EditableMessages.text("返回任务", "daily-tasks.confirmRefresh-7bfd448976ba")
               ),
               List.of("textures/items/emerald", "textures/items/arrow"),
               List.of(var12, () -> this.home(var1))
            );
         } else {
            DailyQuestsModule.Page var13 = new DailyQuestsModule.Page(var1);
            int var17 = var2 + 1;
            var13.inventory = Bukkit.createInventory(
               var13, 27, EditableMessages.format("daily-tasks.confirmRefresh-77f62e621af0", "确认刷新第 {0} 个任务", new Object[]{var17})
            );
            var13.inventory
               .setItem(
                  11,
                  item(
                     Material.EMERALD,
                     var7 == 0L
                        ? EditableMessages.text("免费刷新", "daily-tasks.confirmRefresh-39b2755b73fc")
                        : EditableMessages.text("支付50狗头币刷新", "daily-tasks.confirmRefresh-4af228dca53e"),
                     Arrays.asList(var11.split("\n"))
                  )
               );
            var13.actions.put(11, var12);
            var13.inventory.setItem(15, item(Material.ARROW, EditableMessages.text("取消", "daily-tasks.confirmRefresh-2cd0f3be8738"), List.of()));
            var13.actions.put(15, () -> this.home(var1));
            var1.openInventory(var13.inventory);
         }
      } else {
         var1.sendMessage(EditableMessages.text("§e只能刷新未完成任务", "daily-tasks.confirmRefresh-78b6c5bdac2d"));
      }
   }

   private static Material material(String var0) {
      if (var0.contains("sword")) {
         return Material.IRON_SWORD;
      } else if (var0.contains("pearl")) {
         return Material.ENDER_PEARL;
      } else if (var0.contains("fishing")) {
         return Material.FISHING_ROD;
      } else if (var0.contains("furnace")) {
         return Material.FURNACE;
      } else if (var0.contains("bow")) {
         return Material.BOW;
      } else if (var0.contains("helmet")) {
         return Material.IRON_HELMET;
      } else if (var0.contains("chest")) {
         return Material.CHEST;
      } else {
         return var0.contains("bed") ? Material.RED_BED : Material.WHEAT;
      }
   }

   private static ItemStack item(Material var0, String var1, List<String> var2) {
      ItemStack var3 = new ItemStack(var0);
      var3.editMeta(var2x -> {
         var2x.setDisplayName("§e" + var1);
         var2x.setLore(var2);
      });
      return var3;
   }

   @SuppressWarnings("unchecked")
   private void registerCraftCropListener() {
      if (this.craftCropListenerRegistered) return;
      Class<?> eventType = CraftEngineCrops.eventClass();
      if (eventType == null || !PlayerEvent.class.isAssignableFrom(eventType) || !Cancellable.class.isAssignableFrom(eventType)) return;
      try {
         Method block = eventType.getMethod("bukkitBlock");
         Method snapshot = eventType.getMethod("blockState");
         Bukkit.getPluginManager().registerEvent((Class<? extends Event>)eventType, this, EventPriority.MONITOR,
            (listener, event) -> {
               if (eventType.isInstance(event)) this.craftCrop((PlayerEvent)event, block, snapshot);
            }, this.plugin, true);
         this.craftCropListenerRegistered = true;
      } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
         // Optional API: leave the vanilla quest listener active.
      }
   }

   @EventHandler
   public void craftEngineEnabled(PluginEnableEvent event) {
      if ("CraftEngine".equals(event.getPlugin().getName())) this.registerCraftCropListener();
   }

   private void craftCrop(PlayerEvent event, Method block, Method snapshot) {
      Player player = event.getPlayer();
      if (this.closed || player.getGameMode() != GameMode.SURVIVAL
          || !this.survivalWorlds.contains(player.getWorld().getName())) return;
      try {
         Block broken = (Block)block.invoke(event);
         if (broken == null) return;
         Block anchor = CraftEngineCrops.questHarvestAnchor(broken, snapshot.invoke(event));
         if (anchor == null) return;
         this.craftCropBreaks.putIfAbsent(anchor, new CraftCropBreak(player, (Cancellable)event, broken, broken.getBlockData().getAsString()));
         if (!this.craftCropFlushQueued) {
            this.craftCropFlushQueued = true;
            this.tasks().later(this::flushCraftCropBreaks, 1L);
         }
      } catch (ReflectiveOperationException ignored) {
         // No verifiable crop snapshot means nothing is credited.
      }
   }

   private void flushCraftCropBreaks() {
      this.craftCropFlushQueued = false;
      try {
         if (this.closed) return;
         for (CraftCropBreak harvest : this.craftCropBreaks.values()) {
            if (confirmedCraftHarvest(harvest.event().isCancelled(), harvest.before(), harvest.broken().getBlockData().getAsString())) {
               this.natural(harvest.player(), "CROP", 1);
            }
         }
      } finally {
         this.craftCropBreaks.clear();
      }
   }

   static boolean confirmedCraftHarvest(boolean cancelled, String before, String after) {
      return !cancelled && before != null && !before.equals(after);
   }

   private void natural(Player var1, String var2, int var3) {
      if (var1 != null && var1.getGameMode() == GameMode.SURVIVAL && this.survivalWorlds.contains(var1.getWorld().getName())) {
         long var4 = System.currentTimeMillis();
         this.progress(var1, new Daily.Progress(var2, "", var3, var4, var4));
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void crop(BlockBreakEvent var1) {
      if (var1.getBlock().getBlockData() instanceof Ageable var2
         && var2.getAge() == var2.getMaximumAge()
         && Set.of(Material.WHEAT, Material.CARROTS, Material.POTATOES, Material.BEETROOTS, Material.NETHER_WART, Material.COCOA)
            .contains(var1.getBlock().getType()) && CraftEngineCrops.state(var1.getBlock()) == null) {
         this.natural(var1.getPlayer(), "CROP", 1);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void fish(PlayerFishEvent var1) {
      if (var1.getState() == State.CAUGHT_FISH
         && var1.getCaught() instanceof Item var2
         && Set.of(Material.COD, Material.SALMON, Material.PUFFERFISH, Material.TROPICAL_FISH).contains(var2.getItemStack().getType())) {
         this.natural(var1.getPlayer(), "FISH", 1);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void hunt(EntityDeathEvent var1) {
      if (var1.getEntity() instanceof Monster && var1.getEntity().getEntitySpawnReason() == SpawnReason.NATURAL) {
         this.natural(var1.getEntity().getKiller(), "HUNT", 1);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void breed(EntityBreedEvent var1) {
      if (var1.getBreeder() instanceof Player var2) {
         this.natural(var2, "BREED", 1);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void smelt(FurnaceExtractEvent var1) {
      this.natural(var1.getPlayer(), "SMELT", var1.getItemAmount());
   }

   @EventHandler
   public void join(PlayerJoinEvent var1) {
      this.tasks().later(() -> this.load(var1.getPlayer(), null), 40L);
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      this.forms.remove(var1.getPlayer().getUniqueId());
      DailyQuestsModule.Session var2 = this.sessions.get(var1.getPlayer().getUniqueId());
      if (var2 != null && !var2.writing && !var2.transaction && var2.revision != var2.saved) {
         this.flush(var2, () -> {});
      }
   }

   @EventHandler(priority = EventPriority.LOWEST)
   public void click(InventoryClickEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof DailyQuestsModule.Page var2) {
         var1.setCancelled(true);
         if (var1.getWhoClicked() instanceof Player var5 && var2.owner.equals(var5.getUniqueId())) {
            Runnable var6 = var2.actions.get(var1.getRawSlot());
            if (var6 != null) {
               this.tasks().next(() -> {
                  if (this.allowed(var5)) {
                     var6.run();
                  }
               });
            }
         }
      }
   }

   @EventHandler
   public void drag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof DailyQuestsModule.Page) {
         var1.setCancelled(true);
      }
   }

   private static final class Page implements InventoryHolder {
      final UUID owner;
      final Map<Integer, Runnable> actions = new HashMap<>();
      Inventory inventory;

      Page(Player var1) {
         this.owner = var1.getUniqueId();
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }

   private static final class Session {
      final UUID id;
      Daily.Data data;
      long revision;
      long saved;
      long retryAt;
      boolean writing;
      boolean blocked;
      boolean transaction;
      final Deque<Daily.Progress> backlog = new ArrayDeque<>();

      Session(UUID var1, Daily.Data var2) {
         this.id = var1;
         this.data = var2;
         this.blocked = var2.pending != null;
      }
   }
}
