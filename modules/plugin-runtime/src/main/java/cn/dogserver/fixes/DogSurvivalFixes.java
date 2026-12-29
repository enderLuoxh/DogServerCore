package cn.dogserver.fixes;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.ModuleRegistry;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import cn.dogserver.core.modules.ResidencePaidCreation;
import cn.dogserver.core.modules.ResidenceSubzoneModule;
import cn.dogserver.experience.ResidenceMenuRepair;
import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.containers.Flags;
import com.bekvon.bukkit.residence.containers.ResidencePlayer;
import com.bekvon.bukkit.residence.event.ResidenceFlagChangeEvent;
import com.bekvon.bukkit.residence.event.ResidenceFlagEvent.FlagType;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import com.bekvon.bukkit.residence.protection.FlagPermissions.FlagState;
import com.bekvon.bukkit.residence.selection.SelectionManager;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.Cancellable;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class DogSurvivalFixes extends LegacyPluginAdapter implements Listener, CommandExecutor {
   private Economy economy;
   private final Set<UUID> breaking = ConcurrentHashMap.newKeySet();
   private final Map<UUID, VeinDropBatch> dropBatches = new HashMap<>();
   private boolean craftEngineRegistered;
   private final Map<UUID, String> chatInput = new ConcurrentHashMap<>();
   private final Map<UUID, String> selectedResidence = new ConcurrentHashMap<>();
   private final String[] flags = new String[]{
      "build", "place", "destroy", "container", "use", "tp", "trade", "itempickup", "itemdrop", "pvp", "button", "lever", "note", "diode", "pressure"
   };
   private final String[] flagCn = new String[]{
      "建造", "放置方块", "破坏方块", "容器", "使用设施", "领地传送", "村民交易", "拾取物品", "丢弃物品", "玩家对战", "按钮", "拉杆", "音符盒", "中继器与比较器", "压力板"
   };
   private static final List<String> ADMIN_MEMBER_FLAGS = List.of(
      "animalkilling",
      "beacon",
      "build",
      "place",
      "chat",
      "container",
      "destroy",
      "harvest",
      "hook",
      "itemdrop",
      "itempickup",
      "leash",
      "mobkilling",
      "move",
      "riding",
      "shear",
      "tp",
      "trade",
      "use",
      "vehicledestroy",
      "vehicleplacing",
      "note",
      "diode",
      "pressure",
      "button",
      "lever"
   );
   private static final int[][] DIRS = new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

   public DogSurvivalFixes(DogServerCore var1) {
      super(var1, "DogServerFeatures", "features.survival", "data/survival", Map.of("players", "state.yml"));
   }

   @SuppressWarnings("unchecked")
   private void registerCraftEngineBreak() {
      if (this.craftEngineRegistered) {
         return;
      }
      try {
         Class<?> type = CraftEngineCrops.eventClass();
         if (type == null || !org.bukkit.event.Event.class.isAssignableFrom(type)) {
            return;
         }
         Bukkit.getPluginManager().registerEvent(
            (Class<? extends org.bukkit.event.Event>)type,
            this,
            EventPriority.MONITOR,
            (listener, event) -> this.onCraftEngineBreak(event),
            this,
            true
         );
         this.craftEngineRegistered = true;
      } catch (LinkageError expected) {
         // CraftEngine is optional; vanilla and other server features stay untouched.
      } catch (RuntimeException expected) {
         // An incompatible optional API must not disable DogCore.
      }
   }

   @EventHandler
   public void onPluginEnable(PluginEnableEvent event) {
      if (!this.craftEngineRegistered && "CraftEngine".equals(event.getPlugin().getName())) {
         this.registerCraftEngineBreak();
      }
   }

   private void onCraftEngineBreak(org.bukkit.event.Event event) {
      try {
         Object serverPlayer = event.getClass().getMethod("player").invoke(event);
         Player var2 = (Player)serverPlayer.getClass().getMethod("platformPlayer").invoke(serverPlayer);
         Block var3 = (Block)event.getClass().getMethod("bukkitBlock").invoke(event);
         Object state = event.getClass().getMethod("blockState").invoke(event);
         if (var2 == null || var3 == null || this.breaking.contains(var2.getUniqueId())) {
            return;
         }
         if (!this.subscribed(var2) || !this.veinEnabled(var2)) {
            return;
         }
         if (this.getConfig().getBoolean("vein-mining.require-sneaking", false) && !var2.isSneaking()) {
            return;
         }
         String var4 = CraftEngineCrops.idOfState(state);
         if (!CraftEngineCrops.isCropId(var4) || !CraftEngineCrops.matureOfState(state)) {
            return;
         }
         Block harvestRoot = CraftEngineCrops.harvestBlock(var3, state);
         if (harvestRoot == null) return;
         this.startVein(var2, var3, event instanceof Cancellable cancellable ? cancellable : null,
            breaker -> CraftEngineCrops.breakConnected(harvestRoot, var4, breaker, this.maxBlocks() - 1), false);
      } catch (ReflectiveOperationException | RuntimeException expected) {
         // A malformed or unavailable optional event must never break the main listener.
      }
   }

   @Override
   public void onEnable() {
      this.importLegacyFolderIfEmpty("DogServerFeatures");
      this.saveDefaultConfig();
      RegisteredServiceProvider var1 = this.getServer().getServicesManager().getRegistration(Economy.class);
      if (var1 == null) {
         throw new IllegalStateException("Vault 未提供可用经济服务");
      }

      this.economy = (Economy)var1.getProvider();
      this.getServer().getPluginManager().registerEvents(this, this);
      this.registerCraftEngineBreak();
      Bukkit.getScheduler().runTaskLater(this, this::repairExistingResidenceAdmins, 40L);
      this.getLogger().info("[生存功能] 已启用：连锁挖矿、双端领地菜单、菜单物品保护、基岩交易同步。");
      ResidenceMenuRepair.install();
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (var1 instanceof Player var5) {
         if (var2.getName().equalsIgnoreCase("vein")) {
            this.openVein(var5);
            return true;
         } else if (var2.getName().equalsIgnoreCase("resui")) {
            this.openResidenceMain(var5);
            return true;
         } else if (var2.getName().equalsIgnoreCase("restpui")) {
            this.openResidenceTeleportList(var5);
            return true;
         } else {
            return true;
         }
      } else {
         var1.sendMessage("该命令只能由玩家使用。");
         return true;
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onBedrockResidenceSet(PlayerCommandPreprocessEvent var1) {
      Player var2 = var1.getPlayer();
      if (this.bedrock(var2) && ModuleRegistry.hasCumulus(getClass().getClassLoader())) {
         String var3 = var1.getMessage().substring(1).trim();
         if (!var3.isEmpty()) {
            String[] var4 = var3.split("\\s+");
            if (var4.length >= 2 && (var4[0].equalsIgnoreCase("res") || var4[0].equalsIgnoreCase("residence")) && var4[1].equalsIgnoreCase("set")) {
               if (var4.length == 2) {
                  var1.setCancelled(true);
                  Bukkit.getScheduler().runTask(this, () -> {
                     ClaimedResidence var2x = ClaimedResidence.getByLoc(var2.getLocation());
                     if (this.canManage(var2, var2x)) {
                        this.openFlags(var2, var2x);
                     } else {
                        this.openResidenceList(var2);
                     }
                  });
               } else {
                  if (var4.length == 3) {
                     ClaimedResidence var5 = Residence.getInstance().getResidenceManager().getByName(var4[2]);
                     if (this.canManage(var2, var5)) {
                        var1.setCancelled(true);
                        Bukkit.getScheduler().runTask(this, () -> this.openFlags(var2, var5));
                     }
                  }
               }
            }
         }
      }
   }

   private boolean bedrock(Player var1) {
      try {
         return FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (Throwable var3) {
         return false;
      }
   }

   private long expiry(Player var1) {
      return this.getConfig().getLong("players." + var1.getUniqueId() + ".expires", 0L);
   }

   private boolean subscribed(Player var1) {
      return this.expiry(var1) > System.currentTimeMillis();
   }

   private boolean veinEnabled(Player var1) {
      return this.getConfig()
         .getBoolean("players." + var1.getUniqueId() + ".enabled", this.getConfig().getBoolean("vein-mining.default-enabled-after-purchase", true));
   }

   private String remaining(Player var1) {
      long var2 = Math.max(0L, this.expiry(var1) - System.currentTimeMillis());
      long var4 = Duration.ofMillis(var2).toDays();
      long var6 = Duration.ofMillis(var2).toHours() % 24L;
      return var4 + "天" + var6 + "小时";
   }

   private void openVein(Player var1) {
      if (this.bedrock(var1) && ModuleRegistry.hasCumulus(getClass().getClassLoader())) {
         new BedrockForms(this).openVein(var1);
      } else {
         Inventory var3 = Bukkit.createInventory(new DogSurvivalFixes.MenuHolder("vein"), 27, "§6§l连锁挖矿");
         this.fill(var3);
         var3.setItem(
            11,
            this.item(
               Material.DIAMOND_PICKAXE,
               this.subscribed(var1) ? "§a开启 / 关闭连锁挖矿" : "§e购买30天",
               "§7价格：§e" + this.price() + " 狗头币 / 30天",
               "§7状态：" + (this.subscribed(var1) ? (this.veinEnabled(var1) ? "§a已开启，剩余 " : "§c已关闭，剩余 ") + this.remaining(var1) : "§c未购买")
            )
         );
         var3.setItem(
            15, this.item(Material.BOOK, "§f使用方法", "§7购买后打开开关", "§7开关：/vein", "§7不想使用时关闭开关", "§7单次最多连锁 " + this.maxBlocks() + " 个方块", "§7每个方块都会经过领地权限检查")
         );
         var3.setItem(22, this.item(Material.BARRIER, "§7返回上一页"));
         var1.openInventory(var3);
      }
   }

   private double price() {
      return this.getConfig().getDouble("vein-mining.monthly-price", 200.0);
   }

   private int maxBlocks() {
      return Math.max(1, Math.min(256, this.getConfig().getInt("vein-mining.max-blocks", 64)));
   }

   private void veinAction(Player var1) {
      if (!this.subscribed(var1)) {
         if (!this.economy.has(var1, this.price())) {
            var1.sendMessage("§c狗头币不足，需要 " + this.price() + " 狗头币。");
            return;
         }

         this.economy.withdrawPlayer(var1, this.price());
         long var2 = Math.max(System.currentTimeMillis(), this.expiry(var1));
         long var4 = this.getConfig().getLong("vein-mining.duration-days", 30L);
         this.getConfig().set("players." + var1.getUniqueId() + ".expires", var2 + Duration.ofDays(var4).toMillis());
         this.getConfig().set("players." + var1.getUniqueId() + ".enabled", true);
         this.saveConfig();
         var1.sendMessage("§a连锁采集已开启，输入/vein可关闭/开启");
      } else {
         boolean var6 = !this.veinEnabled(var1);
         this.getConfig().set("players." + var1.getUniqueId() + ".enabled", var6);
         this.saveConfig();
         var1.sendMessage(var6 ? "§a连锁采集已开启，输入/vein可关闭/开启" : "§c连锁采集已经关闭");
      }

      Bukkit.getScheduler().runTaskLater(this, () -> this.openVein(var1), 2L);
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onBreak(BlockBreakEvent var1) {
      if (CraftEngineCrops.state(var1.getBlock()) != null) return;
      Player var2 = var1.getPlayer();
      if (!this.breaking.contains(var2.getUniqueId()) && this.subscribed(var2) && this.veinEnabled(var2)) {
         if (!this.getConfig().getBoolean("vein-mining.require-sneaking", false) || var2.isSneaking()) {
            Material var3 = var1.getBlock().getType();
            if (CropVein.starts(this.veinType(var3), var1.getBlock(), var3)) {
               Block var4 = var1.getBlock();
               this.startVein(var2, var4, var1, breaker -> this.breakConnected(var4, var3, breaker), true);
            }
         }
      }
   }

   private boolean veinType(Material var1) {
      String var2 = var1.name();
      return var2.endsWith("_ORE") || var2.equals("ANCIENT_DEBRIS") || var2.endsWith("_LOG") || var2.endsWith("_STEM") || var2.endsWith("_HYPHAE") || var2.endsWith("_LEAVES");
   }

   private void startVein(Player player, Block trigger, Cancellable original,
                          ToIntFunction<Predicate<Block>> chain, boolean reportCount) {
      UUID id = player.getUniqueId();
      if (!this.breaking.add(id)) return;
      VeinDropBatch batch = this.getConfig().getBoolean("vein-mining.collect-drops-at-feet", true)
         ? new VeinDropBatch(id, trigger) : null;
      if (batch != null) this.dropBatches.put(id, batch);
      try {
         Bukkit.getScheduler().runTask(this, () -> {
            int count = 0;
            try {
               if (!player.isOnline() || !trigger.getWorld().equals(player.getWorld())
                  || (original != null && original.isCancelled())) return;
               if (batch != null) batch.expect(null);
               count = chain.applyAsInt(block -> {
                  if (batch != null) batch.expect(block);
                  try {
                     return player.breakBlock(block);
                  } finally {
                     if (batch != null) batch.expect(null);
                  }
               });
               if (reportCount) this.sendVeinCount(player, count);
            } finally {
               this.dropBatches.remove(id);
               this.breaking.remove(id);
               if (batch != null) batch.finish(player.isOnline() ? player.getLocation() : null, count);
            }
         });
      } catch (RuntimeException schedulingFailure) {
         this.dropBatches.remove(id);
         this.breaking.remove(id);
         throw schedulingFailure;
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onVeinDrops(BlockDropItemEvent event) {
      VeinDropBatch batch = this.dropBatches.get(event.getPlayer().getUniqueId());
      if (batch != null) batch.take(event);
   }

   private int breakConnected(Block root, Material blockType, Predicate<Block> breaker) {
      ArrayDeque<Block> queue = new ArrayDeque<>();
      Set<Block> seen = new HashSet<>();
      seen.add(root);
      for (int[] d : DIRS) queue.add(root.getRelative(d[0], d[1], d[2]));
      int count = 0;
      int limit = this.maxBlocks() - 1;
      while (!queue.isEmpty() && count < limit) {
         Block candidate = CropVein.candidate(queue.poll(), blockType);
         if (!seen.add(candidate) || CraftEngineCrops.state(candidate) != null
            || !CropVein.matches(candidate, blockType) || !breaker.test(candidate)) continue;
         count++;
         for (int[] d : DIRS) queue.add(candidate.getRelative(d[0], d[1], d[2]));
      }
      return count;
   }


   private void openResidenceMainLegacy(Player var1) {
      if (this.bedrock(var1) && ModuleRegistry.hasCumulus(getClass().getClassLoader())) {
         new BedrockForms(this).openResidenceMain(var1);
      } else {
         Inventory var3 = Bukkit.createInventory(new DogSurvivalFixes.MenuHolder("resmain"), 54, "§6§l领地管理");
         this.fill(var3);
         var3.setItem(10, this.item(Material.GOLDEN_SHOVEL, "§a设置 A 点", "§7使用脚下位置"));
         var3.setItem(12, this.item(Material.IRON_SHOVEL, "§b设置 B 点", "§7使用脚下位置"));
         var3.setItem(14, this.item(Material.EMERALD_BLOCK, "§e创建2D领地", "§7点击后在聊天输入领地名称"));
         var3.setItem(28, this.item(Material.PISTON, "§6扩建当前领地", "§7可选择方向和距离"));
         var3.setItem(30, this.item(Material.REPEATER, "§d管理我的领地", "§7权限、拾取、PVP等"));
         var3.setItem(32, this.item(Material.BOOK, "§fResidence高级菜单", "§7打开插件原生管理功能"));
         var3.setItem(34, this.item(Material.ENDER_PEARL, "§b领地快捷传送", "§7查看并传送到你可管理的领地"));
         var3.setItem(49, this.item(Material.BARRIER, "§7返回上一页"));
         var1.openInventory(var3);
      }
   }

   private void residenceAction(Player var1, int var2) {
      if (var2 == 0) {
         this.setPoint(var1, true);
      } else if (var2 == 1) {
         this.setPoint(var1, false);
      } else if (var2 == 2) {
         this.askCreate(var1);
      } else if (var2 == 3) {
         this.openExpand(var1);
      } else if (var2 == 4) {
         this.openResidenceList(var1);
      } else if (var2 == 5) {
         this.openResidenceTeleportList(var1);
      } else if (var2 == 6) {
         var1.performCommand("res");
      } else {
         var1.performCommand("dgeysermenu open main");
      }
   }

   private void setPoint(Player var1, boolean var2) {
      SelectionManager var3 = Residence.getInstance().getSelectionManager();
      if (var2) {
         var3.placeLoc1(var1, var1.getLocation(), true);
      } else {
         var3.placeLoc2(var1, var1.getLocation(), true);
      }

      var1.sendMessage("§a已设置 " + (var2 ? "A" : "B") + " 点：§f" + var1.getLocation().getBlockX() + ", " + var1.getLocation().getBlockZ());
      Bukkit.getScheduler().runTaskLater(this, () -> this.openResidenceMain(var1), 2L);
   }

   private void verticalize(Player var1) {
      SelectionManager var2 = Residence.getInstance().getSelectionManager();
      if (var2.hasPlacedBoth(var1)) {
         Location var3 = var2.getPlayerLoc1(var1);
         Location var4 = var2.getPlayerLoc2(var1);
         if (var3 != null && var4 != null && var3.getWorld() == var4.getWorld()) {
            var3 = var3.clone();
            var4 = var4.clone();
            var3.setY(var3.getWorld().getMinHeight());
            var4.setY(var4.getWorld().getMaxHeight() - 1);
            var2.updateLocations(var1, var3, var4, true);
         }
      }
   }

   private void askCreate(Player var1) {
      this.verticalize(var1);
      if (this.bedrock(var1) && ModuleRegistry.hasCumulus(getClass().getClassLoader())) {
         new BedrockForms(this).askCreate(var1);
      } else {
         var1.closeInventory();
         this.chatInput.put(var1.getUniqueId(), "create");
         var1.sendMessage("§e请直接在聊天栏输入领地名称，输入 cancel 取消。");
      }
   }

   private void createResidence(Player var1, String var2) {
      String var3 = var2 == null ? "" : var2.trim();
      if (!var3.matches("[\\p{L}\\p{N}_-]{1,24}")) {
         var1.sendMessage("§c名称只能包含中文、字母、数字、下划线或短横线，长度1-24。");
      } else {
         this.verticalize(var1);
         ResidencePaidCreation.execute(var1, "res create " + var3);
      }
   }

   private void openExpand(Player var1) {
      ClaimedResidence var2 = ClaimedResidence.getByLoc(var1.getLocation());
      if (var2 != null && var2.isOwner(var1)) {
         if (this.bedrock(var1) && ModuleRegistry.hasCumulus(getClass().getClassLoader())) {
            new BedrockForms(this).openExpand(var1, var2);
         } else {
            this.openJavaExpand(var1);
         }
      } else {
         var1.sendMessage("§c请站在你自己的领地内再操作。");
      }
   }

   private void openJavaExpand(Player var1) {
      Inventory var2 = Bukkit.createInventory(new DogSurvivalFixes.MenuHolder("expand"), 27, "§6§l选择扩建方向（16格）");
      this.fill(var2);
      var2.setItem(4, this.item(Material.ARROW, "§e向北扩建16格"));
      var2.setItem(22, this.item(Material.ARROW, "§e向南扩建16格"));
      var2.setItem(10, this.item(Material.ARROW, "§e向西扩建16格"));
      var2.setItem(16, this.item(Material.ARROW, "§e向东扩建16格"));
      var2.setItem(13, this.item(Material.BARRIER, "§7返回上一页"));
      var1.openInventory(var2);
   }

   private void expand(Player var1, int var2, String var3) {
      ClaimedResidence var4 = ClaimedResidence.getByLoc(var1.getLocation());
      if (var4 != null && var4.isOwner(var1)) {
         int var5;
         try {
            var5 = Integer.parseInt(var3.trim());
         } catch (Exception var9) {
            var1.sendMessage("§c扩建格数必须是整数。");
            return;
         }

         if (var5 >= 1 && var5 <= 256) {
            float[] var6 = new float[]{180.0F, 0.0F, -90.0F, 90.0F};
            Location var7 = var1.getLocation().clone();
            Location var8 = var7.clone();
            var8.setYaw(var6[Math.max(0, Math.min(3, var2))]);
            var1.teleport(var8);
            var1.performCommand("res expand " + var4.getName() + " " + var5);
            Bukkit.getScheduler().runTaskLater(this, () -> {
               if (var1.isOnline()) {
                  Location var2x = var1.getLocation();
                  var2x.setYaw(var7.getYaw());
                  var2x.setPitch(var7.getPitch());
                  var1.teleport(var2x);
               }
            }, 2L);
         } else {
            var1.sendMessage("§c单次扩建范围是1-256格。");
         }
      } else {
         var1.sendMessage("§c请站在你自己的领地内再操作。");
      }
   }

   private boolean canManage(Player var1, ClaimedResidence var2) {
      return var2 != null && Residence.getInstance().getPermissionManager().isResidenceAdmin(var1)
         ? true
         : var2 != null && (var1.isOp() || var2.isOwner(var1) || var2.getPermissions().playerHas(var1, Flags.admin, false));
   }

   private List<ClaimedResidence> manageable(Player var1) {
      ArrayList var2 = new ArrayList();

      for (ClaimedResidence var4 : Residence.getInstance().getResidenceManager().getResidences().values()) {
         if (this.canManage(var1, var4)) {
            var2.add(var4);
         }
      }

      var2.sort(Comparator.comparing(ClaimedResidence::getName));
      return var2;
   }

   private void openResidenceTeleportList(Player var1) {
      ResidenceMenuRepair.teleports(this, var1);
   }

   private void openResidenceList(Player var1) {
      ResidenceMenuRepair.manage(this, var1);
   }

   private void openFlags(Player var1, ClaimedResidence var2) {
      ClaimedResidence var3 = var2 == null ? null : Residence.getInstance().getResidenceManager().getByName(var2.getName());
      if (!this.canManage(var1, var3)) {
         var1.sendMessage("§c你已不再拥有该领地的管理权限。");
      } else {
         String var4 = var3.getName();
         this.selectedResidence.put(var1.getUniqueId(), var4);
         if (this.bedrock(var1) && ModuleRegistry.hasCumulus(getClass().getClassLoader())) {
            new BedrockForms(this).openFlags(var1, var3, var4);
         } else {
            Inventory var8 = Bukkit.createInventory(new DogSurvivalFixes.MenuHolder("flags"), 54, "§d§l权限管理：" + var4);
            this.fill(var8);

            for (int var9 = 0; var9 < this.flags.length; var9++) {
               boolean var10 = var3.getPermissions().has(this.flags[var9], false);
               var8.setItem(
                  10 + var9 / 7 * 9 + var9 % 7,
                  this.item(var10 ? Material.LIME_DYE : Material.RED_DYE, (var10 ? "§a" : "§c") + this.flagCn[var9] + "：" + (var10 ? "开启" : "关闭"), "§7点击切换")
               );
            }

            var8.setItem(47, this.item(Material.PLAYER_HEAD, "§6成员权限管理", "§7按真实 UUID 授权，兼容 Java 与基岩版"));
            var8.setItem(49, this.item(Material.BARRIER, "§7返回上一页"));
            var1.openInventory(var8);
         }
      }
   }

   private void teleportResidence(Player var1, ClaimedResidence var2) {
      ClaimedResidence var3 = Residence.getInstance().getResidenceManager().getByName(var2.getName());
      if (!this.canManage(var1, var3)) {
         var1.sendMessage("§c你已不再拥有该领地的管理权限。");
      } else {
         Location var4 = var3.getTeleportLocation(var1, true);
         if (var4 != null && var4.getWorld() != null) {
            var1.closeInventory();
            var1.teleportAsync(var4)
               .thenAccept(
                  var3x -> Bukkit.getScheduler().runTask(this, () -> var1.sendMessage(var3x ? "§a已传送到领地 §f" + var3.getName() + "§a。" : "§c领地传送失败，请稍后重试。"))
               );
         } else {
            var1.sendMessage("§c该领地暂时没有可用的传送位置。");
            this.openFlags(var1, var3);
         }
      }
   }


   private void toggleFlag(Player var1, ClaimedResidence var2, String var3) {
      this.toggleFlag(var1, var2 == null ? null : var2.getName(), var3);
   }

   private void toggleFlag(Player var1, String var2, String var3) {
      ClaimedResidence var4 = var2 == null ? null : Residence.getInstance().getResidenceManager().getByName(var2);
      if (!this.canManage(var1, var4)) {
         var1.sendMessage("§c你没有该领地的管理权限。");
      } else {
         boolean var5 = !var4.getPermissions().has(var3, false);
         boolean var6 = var4.getPermissions().setFlag(var1, var3, var5 ? FlagState.TRUE : FlagState.FALSE, true);
         ClaimedResidence var7 = Residence.getInstance().getResidenceManager().getByName(var2);
         boolean var8 = var7 != null && var7.getPermissions().has(var3, false) == var5;
         if (!var6 || !var8) {
            var1.sendMessage("§c权限修改未生效，可能被 Residence 规则或其他插件拦截。");
            this.getLogger()
               .warning("领地权限切换失败: player=" + var1.getName() + ", residence=" + var2 + ", flag=" + var3 + ", target=" + var5 + ", apiResult=" + var6);
         }

         if (var7 != null) {
            Bukkit.getScheduler().runTaskLater(this, () -> this.openFlags(var1, var7), 2L);
         }
      }
   }


   private void askJavaMemberTarget(Player var1, ClaimedResidence var2) {
      if (!this.canManage(var1, var2)) {
         var1.sendMessage("§c你没有该领地的管理权限。");
      } else {
         var1.closeInventory();
         this.chatInput.put(var1.getUniqueId(), "member|" + var2.getName());
         var1.sendMessage("§e请在聊天栏输入要管理的完整玩家名；基岩版名称通常以点开头。输入 cancel 取消。");
      }
   }

   private void openJavaMemberActions(Player var1, ClaimedResidence var2, DogSurvivalFixes.ResolvedPlayer var3) {
      if (!this.canManage(var1, var2)) {
         var1.sendMessage("§c你没有该领地的管理权限。");
      } else {
         List var4 = List.of(var2.getName(), var3.uuid().toString(), var3.name());
         Inventory var5 = Bukkit.createInventory(new DogSurvivalFixes.MenuHolder("memberactions", var4), 27, "§6§l成员：" + var3.name());
         this.fill(var5);
         var5.setItem(10, this.item(Material.LIME_DYE, "§a授予常用权限", "§7包含建造、破坏、容器、使用等"));
         var5.setItem(12, this.item(Material.GRAY_DYE, "§7撤销常用权限", "§7清除该成员的常用权限设置"));
         if (var2.isOwner(var1) || var1.isOp()) {
            var5.setItem(14, this.item(Material.GOLDEN_HELMET, "§6设为领地管理员", "§7同时授予完整常用成员权限"));
            var5.setItem(16, this.item(Material.IRON_HELMET, "§c取消领地管理员", "§7保留已有普通成员权限"));
         }

         var5.setItem(22, this.item(Material.BARRIER, "§7返回上一页"));
         var1.openInventory(var5);
      }
   }

   private void applyMemberAction(Player var1, ClaimedResidence var2, DogSurvivalFixes.ResolvedPlayer var3, int var4) {
      ClaimedResidence var5 = Residence.getInstance().getResidenceManager().getByName(var2.getName());
      if (!this.canManage(var1, var5)) {
         var1.sendMessage("§c你已没有该领地的管理权限。");
      } else if (var4 >= 2 && !var5.isOwner(var1) && !var1.isOp()) {
         var1.sendMessage("§c只有领地主人可以任命或取消管理员。");
      } else {
         UUID var6 = var3.uuid();
         boolean var7 = true;
         if (var4 == 0 || var4 == 2) {
            var7 = this.grantMemberFlags(var5, var6);
         } else if (var4 == 1) {
            var7 = this.clearMemberFlags(var5, var6);
         }

         if (var4 == 2) {
            var7 = var5.getPermissions().setPlayerFlag(var6, "admin", FlagState.TRUE) && var7;
         } else if (var4 == 3) {
            var7 = var5.getPermissions().setPlayerFlag(var6, "admin", FlagState.NEITHER) && var7;
         }

         Map var8 = var5.getPermissions().getPlayerFlags(var6);
         boolean var9 = var4 != 1 && var4 != 3
            ? var5.getPermissions().playerHas(var6, var5.getWorldName(), var4 == 2 ? Flags.admin : Flags.build, false)
            : (
               var4 == 3
                  ? var8 == null || !var8.containsKey("admin")
                  : var8 != null && ADMIN_MEMBER_FLAGS.stream().allMatch(var1x -> Boolean.FALSE.equals(var8.get(var1x)))
            );
         if (var7 && var9) {
            var1.sendMessage("§a已按 UUID 更新 §f" + var3.name() + " §7(" + var6 + ") §a在领地 §f" + var5.getName() + " §a中的权限。");
         } else {
            var1.sendMessage("§c权限写入后校验失败，未显示虚假的成功提示；请将后台日志发给管理员。");
         }
      }
   }

   private boolean grantMemberFlags(ClaimedResidence var1, UUID var2) {
      boolean var3 = true;

      for (String var5 : ADMIN_MEMBER_FLAGS) {
         var3 = var1.getPermissions().setPlayerFlag(var2, var5, FlagState.TRUE) && var3;
      }

      return var3;
   }

   private boolean clearMemberFlags(ClaimedResidence var1, UUID var2) {
      boolean var3 = true;

      for (String var5 : ADMIN_MEMBER_FLAGS) {
         var3 = var1.getPermissions().setPlayerFlag(var2, var5, FlagState.FALSE) && var3;
      }

      return var3;
   }

   private DogSurvivalFixes.ResolvedPlayer resolveResidencePlayer(String var1) {
      String var2 = var1 == null ? "" : var1.trim();
      if (var2.isEmpty()) {
         return null;
      }

      try {
         UUID var7 = UUID.fromString(var2);
         String var9 = ResidencePlayer.getName(var7);
         return var9 == null ? null : new DogSurvivalFixes.ResolvedPlayer(var7, var9);
      } catch (IllegalArgumentException var5) {
         for (Player var4 : Bukkit.getOnlinePlayers()) {
            if (var4.getName().equalsIgnoreCase(var2)) {
               return new DogSurvivalFixes.ResolvedPlayer(var4.getUniqueId(), var4.getName());
            }
         }

         UUID var6 = ResidencePlayer.getUUID(var2);
         if (var6 == null && !var2.startsWith(".")) {
            var6 = ResidencePlayer.getUUID("." + var2);
         }

         if (var6 == null) {
            return null;
         }

         String var8 = ResidencePlayer.getName(var6);
         return new DogSurvivalFixes.ResolvedPlayer(var6, var8 == null ? var2 : var8);
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onResidenceAdminFlagChanged(ResidenceFlagChangeEvent var1) {
      if (var1.getFlagType() == FlagType.PLAYER && var1.getFlag().equalsIgnoreCase("admin") && var1.getNewState() == FlagState.TRUE) {
         Bukkit.getScheduler().runTask(this, () -> {
            HashSet var2 = new HashSet();

            for (ClaimedResidence var3 = var1.getResidence(); var3 != null; var3 = var3.getParent()) {
               var2.addAll(Objects.requireNonNullElse(var3.getPermissions().getPlayerFlags(), Collections.emptyMap()).keySet());
            }

            this.repairResidenceTree(var1.getResidence(), var2);
         });
      }
   }

   private void repairExistingResidenceAdmins() {
      int var1 = 0;

      for (ClaimedResidence var3 : Residence.getInstance().getResidenceManager().getResidences().values()) {
         var1 += this.repairResidenceTree(var3, new HashSet<>());
      }

      if (var1 > 0) {
         this.getLogger().info("[领地权限兼容] 已为 " + var1 + " 个历史管理员/子领地权限记录补齐实际使用权。");
      }
   }

   private int repairResidenceTree(ClaimedResidence var1, Set<UUID> var2) {
      HashSet var3 = new HashSet(var2);
      var3.addAll(Objects.requireNonNullElse(var1.getPermissions().getPlayerFlags(), Collections.emptyMap()).keySet());
      int var4 = this.repairResidenceAdmins(var1, var3);

      for (ClaimedResidence var6 : var1.getSubzones()) {
         var4 += this.repairResidenceTree(var6, var3);
      }

      return var4;
   }

   private int repairResidenceAdmins(ClaimedResidence var1) {
      HashSet var2 = new HashSet();

      for (ClaimedResidence var3 = var1; var3 != null; var3 = var3.getParent()) {
         var2.addAll(Objects.requireNonNullElse(var3.getPermissions().getPlayerFlags(), Collections.emptyMap()).keySet());
      }

      return this.repairResidenceAdmins(var1, var2);
   }

   private int repairResidenceAdmins(ClaimedResidence var1, Set<UUID> var2) {
      int var3 = 0;

      for (UUID var5 : var2) {
         if (var1.getPermissions().playerHas(var5, var1.getWorldName(), Flags.admin, false)) {
            Map var6 = Objects.requireNonNullElse(var1.getPermissions().getPlayerFlags(var5), Collections.emptyMap());
            boolean var7 = ADMIN_MEMBER_FLAGS.stream().anyMatch(var1x -> !Boolean.TRUE.equals(var6.get(var1x)));
            if (var7 && this.grantMemberFlags(var1, var5)) {
               var3++;
            }
         }
      }

      return var3;
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
   public void protectMiao(InventoryClickEvent var1) {
      Inventory var2 = var1.getView().getTopInventory();
      if (this.isMiao(var2) && !var1.isCancelled()) {
         boolean var3 = var1.getRawSlot() >= 0 && var1.getRawSlot() < var2.getSize();
         ItemStack var4 = var1.getCursor();
         boolean var5 = var4 == null || var4.getType().isAir();
         boolean var6 = var3
            && var5
            && (var1.getClick() == ClickType.LEFT || var1.getClick() == ClickType.RIGHT)
            && (
               var1.getAction() == InventoryAction.PICKUP_ALL || var1.getAction() == InventoryAction.PICKUP_HALF || var1.getAction() == InventoryAction.NOTHING
            );
         if (!var6) {
            var1.setCancelled(true);
            if (var1.getWhoClicked() instanceof Player var7) {
               Bukkit.getScheduler().runTask(this, var7::updateInventory);
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
   public void protectMiaoDrag(InventoryDragEvent var1) {
      if (this.isMiao(var1.getView().getTopInventory())) {
         var1.setCancelled(true);
      }
   }

   private boolean isMiao(Inventory var1) {
      InventoryHolder var2 = var1.getHolder();
      return var2 != null && var2.getClass().getName().startsWith("com.fluxcraft.MiaoMenu");
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
   public void syncMerchant(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2 && this.bedrock(var2) && var1.getView().getTopInventory() instanceof MerchantInventory) {
         Bukkit.getScheduler().runTaskLater(this, var2::updateInventory, 1L);
         Bukkit.getScheduler().runTaskLater(this, var2::updateInventory, 5L);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onChat(AsyncPlayerChatEvent var1) {
      String var2 = this.chatInput.remove(var1.getPlayer().getUniqueId());
      if (var2 != null) {
         var1.setCancelled(true);
         String var3 = var1.getMessage().trim();
         Bukkit.getScheduler().runTask(this, () -> {
            if (var3.equalsIgnoreCase("cancel")) {
               var1.getPlayer().sendMessage("§7已取消输入。");
            } else if (var2.equals("create")) {
               this.createResidence(var1.getPlayer(), var3);
            } else {
               if (var2.startsWith("member|")) {
                  ClaimedResidence var4 = Residence.getInstance().getResidenceManager().getByName(var2.substring("member|".length()));
                  if (!this.canManage(var1.getPlayer(), var4)) {
                     var1.getPlayer().sendMessage("§c领地不存在或你已没有管理权限。");
                     return;
                  }

                  DogSurvivalFixes.ResolvedPlayer var5 = this.resolveResidencePlayer(var3);
                  if (var5 == null) {
                     var1.getPlayer().sendMessage("§c找不到该玩家的真实 UUID。请让玩家至少进服一次，并填写完整名称；基岩版名称通常以点开头。");
                     this.askJavaMemberTarget(var1.getPlayer(), var4);
                     return;
                  }

                  this.openJavaMemberActions(var1.getPlayer(), var4, var5);
               }
            }
         });
      }
   }

   @EventHandler
   public void onMenuClick(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2 && var1.getView().getTopInventory().getHolder() instanceof DogSurvivalFixes.MenuHolder var3) {
         var1.setCancelled(true);
         if (var1.getClickedInventory() == var1.getView().getTopInventory()) {
            int var8 = var1.getRawSlot();
            if (var3.id.equals("vein")) {
               if (var8 == 11) {
                  this.veinAction(var2);
               } else if (var8 == 22) {
                  var2.performCommand("dogpersonal");
               }
            } else if (var3.id.equals("resmain")) {
               if (var8 == 10) {
                  this.setPoint(var2, true);
               } else if (var8 == 12) {
                  this.setPoint(var2, false);
               } else if (var8 == 14) {
                  this.askCreate(var2);
               } else if (var8 == 28) {
                  this.openExpand(var2);
               } else if (var8 == 30) {
                  this.openResidenceList(var2);
               } else if (var8 == 32) {
                  var2.closeInventory();
                  var2.performCommand("res");
               } else if (var8 == 34) {
                  this.openResidenceTeleportList(var2);
               } else if (var8 == 49) {
                  var2.closeInventory();
                  var2.performCommand("dgeysermenu open main");
               }
            } else if (var3.id.equals("expand")) {
               if (var8 == 4) {
                  this.expand(var2, 0, "16");
               } else if (var8 == 22) {
                  this.expand(var2, 1, "16");
               } else if (var8 == 16) {
                  this.expand(var2, 2, "16");
               } else if (var8 == 10) {
                  this.expand(var2, 3, "16");
               } else if (var8 == 13) {
                  this.openResidenceMain(var2);
               }
            } else if (var3.id.equals("reslist")) {
               List var5 = this.manageable(var2);
               if (var8 == 49) {
                  this.openResidenceMain(var2);
               } else if (var8 >= 0 && var8 < Math.min(45, var5.size())) {
                  this.openFlags(var2, (ClaimedResidence)var5.get(var8));
               }
            } else if (var3.id.equals("restplist")) {
               if (var8 == 49) {
                  this.openResidenceMain(var2);
                  return;
               }

               if (var8 >= 0 && var8 < var3.values.size()) {
                  ClaimedResidence var9 = Residence.getInstance().getResidenceManager().getByName(var3.values.get(var8));
                  if (var9 == null) {
                     var2.sendMessage("§c该领地已经不存在，请重新打开菜单。");
                     return;
                  }

                  this.teleportResidence(var2, var9);
               }
            } else if (var3.id.equals("flags")) {
               ClaimedResidence var10 = Residence.getInstance().getResidenceManager().getByName(this.selectedResidence.get(var2.getUniqueId()));
               if (var10 == null) {
                  return;
               }

               if (var8 == 47) {
                  this.askJavaMemberTarget(var2, var10);
                  return;
               }

               if (var8 == 49) {
                  this.openResidenceList(var2);
                  return;
               }

               for (int var6 = 0; var6 < this.flags.length; var6++) {
                  if (var8 == 10 + var6 / 7 * 9 + var6 % 7) {
                     this.toggleFlag(var2, var10, this.flags[var6]);
                     break;
                  }
               }
            } else if (var3.id.equals("memberactions")) {
               ClaimedResidence var11 = Residence.getInstance().getResidenceManager().getByName(var3.values.get(0));
               if (var11 == null || !this.canManage(var2, var11)) {
                  var2.sendMessage("§c领地不存在或你已没有管理权限。");
                  return;
               }

               if (var8 == 22) {
                  this.openFlags(var2, var11);
                  return;
               }

               int var12 = var8 == 10 ? 0 : (var8 == 12 ? 1 : (var8 == 14 ? 2 : (var8 == 16 ? 3 : -1)));
               if (var12 >= 0) {
                  this.applyMemberAction(var2, var11, new DogSurvivalFixes.ResolvedPlayer(UUID.fromString(var3.values.get(1)), var3.values.get(2)), var12);
                  Bukkit.getScheduler().runTaskLater(this, () -> this.openFlags(var2, var11), 2L);
               }
            }
         }
      }
   }

   @EventHandler
   public void onOurDrag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof DogSurvivalFixes.MenuHolder) {
         var1.setCancelled(true);
      }
   }

   private void fill(Inventory var1) {
      ItemStack var2 = this.item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, " ");

      for (int var3 = 0; var3 < var1.getSize(); var3++) {
         var1.setItem(var3, var2);
      }
   }

   private ItemStack item(Material var1, String var2, String... var3) {
      ItemStack var4 = new ItemStack(var1);
      ItemMeta var5 = var4.getItemMeta();
      var5.setDisplayName(var2);
      if (var3.length > 0) {
         var5.setLore(Arrays.asList(var3));
      }

      var4.setItemMeta(var5);
      return var4;
   }

   private void openResidenceMain(Player var1) {
      ResidenceSubzoneModule.openEntry(this, var1);
   }

   private static void sendVeinCount(Player var0, int var1) {
      if (var1 > 0) {
         var0.sendMessage("§a连锁采集：额外采集了 §e".concat(Integer.toString(var1)).concat(" §a个方块"));
      }
   }

   private static final class MenuHolder implements InventoryHolder {
      final String id;
      final List<String> values;

      MenuHolder(String var1) {
         this(var1, List.of());
      }

      MenuHolder(String var1, List<String> var2) {
         this.id = var1;
         this.values = List.copyOf(var2);
      }

      @Override
      public Inventory getInventory() {
         return null;
      }
   }

   // Bukkit reflects this listener's declared methods even with no Bedrock provider.
   private static final class BedrockForms {
      private final DogSurvivalFixes owner;

      private BedrockForms(DogSurvivalFixes owner) {
         this.owner = owner;
      }

      private void openVein(Player var1) {
         Builder var2 = SimpleForm.builder()
            .title("§6§l连锁挖矿")
            .content(
               "§7设置：/vein\n§f价格：§e"
                  + owner.price()
                  + " 狗头币 / 30天\n§f单次上限：§e"
                  + owner.maxBlocks()
                  + " 个方块\n§f状态："
                  + (owner.subscribed(var1) ? (owner.veinEnabled(var1) ? "§a已开启，剩余 " : "§c已关闭，剩余 ") + owner.remaining(var1) : "§c未购买")
            )
            .button(owner.subscribed(var1) ? (owner.veinEnabled(var1) ? "§c关闭连锁挖矿" : "§a开启连锁挖矿") : "§e购买30天", Type.PATH, "textures/items/diamond_pickaxe")
            .button("§7返回上一页", Type.PATH, "textures/blocks/barrier");
         var2.validResultHandler(var2x -> Bukkit.getScheduler().runTask(owner, () -> {
            if (var2x.clickedButtonId() == 0) {
               owner.veinAction(var1);
            } else {
               var1.performCommand("dgeysermenu open personal_tools");
            }
         }));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var2.build());
      }

      private void openResidenceMain(Player var1) {
         Builder var2 = SimpleForm.builder()
            .title("§6§l领地管理")
            .content("§7所有新建领地自动贯穿世界高度（2D领地）。")
            .button("§a设置 A 点", Type.PATH, "textures/items/gold_shovel")
            .button("§b设置 B 点", Type.PATH, "textures/items/iron_shovel")
            .button("§e创建领地", Type.PATH, "textures/items/emerald")
            .button("§6扩建当前领地", Type.PATH, "textures/blocks/piston_side")
            .button("§d管理我的领地", Type.PATH, "textures/items/book_normal")
            .button("§b领地快捷传送", Type.PATH, "textures/items/ender_pearl")
            .button("§7打开高级领地菜单", Type.PATH, "textures/items/book_enchanted")
            .button("§7返回上一页", Type.PATH, "textures/blocks/barrier");
         var2.validResultHandler(var2x -> Bukkit.getScheduler().runTask(owner, () -> owner.residenceAction(var1, var2x.clickedButtonId())));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var2.build());
      }

      private void askCreate(Player var1) {
         org.geysermc.cumulus.form.CustomForm.Builder var2 = CustomForm.builder().title("§e创建2D领地").input("领地名称", "支持中文、字母、数字、下划线", "");
         var2.validResultHandler(var2x -> Bukkit.getScheduler().runTask(owner, () -> owner.createResidence(var1, var2x.asInput(0))));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var2.build());
      }

      private void openExpand(Player var1, ClaimedResidence var2) {
         org.geysermc.cumulus.form.CustomForm.Builder var3 = CustomForm.builder()
            .title("§6扩建 " + var2.getName())
            .dropdown("扩建方向", 0, "北", "南", "东", "西")
            .input("扩建格数", "请输入1-256", "16");
         var3.validResultHandler(var2x -> Bukkit.getScheduler().runTask(owner, () -> owner.expand(var1, var2x.asDropdown(0), var2x.asInput(1))));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var3.build());
      }

      private void openFlags(Player var1, ClaimedResidence var3, String var4) {
         Builder var5 = SimpleForm.builder().title("§d权限管理：" + var4).content("§7点击即可切换默认权限；也可单独管理某位玩家。");

         for (int var6 = 0; var6 < owner.flags.length; var6++) {
            boolean var7 = var3.getPermissions().has(owner.flags[var6], false);
            var5.button(
               (var7 ? "§a" : "§c") + owner.flagCn[var6] + "：" + (var7 ? "开启" : "关闭"),
               Type.PATH,
               var7 ? "textures/items/emerald" : "textures/items/redstone_dust"
            );
         }

         var5.button("§6成员权限管理", Type.PATH, "textures/items/name_tag");
         var5.button("§b传送到领地", Type.PATH, "textures/items/ender_pearl");
         var5.button("§c删除领地", Type.PATH, "textures/items/redstone_dust");
         var5.button("§7返回上一页", Type.PATH, "textures/blocks/barrier");
         var5.validResultHandler(var3x -> Bukkit.getScheduler().runTask(owner, () -> {
            ClaimedResidence var4x = Residence.getInstance().getResidenceManager().getByName(var4);
            int var5x = var3x.clickedButtonId();
            if (var5x >= 0 && var5x < owner.flags.length) {
               owner.toggleFlag(var1, var4, owner.flags[var5x]);
            } else if (var5x >= owner.flags.length && var5x <= owner.flags.length + 2 && var4x == null) {
               var1.sendMessage("§c该领地已经不存在，请重新选择。");
               owner.openResidenceList(var1);
            } else if (var5x == owner.flags.length) {
               this.openMemberPermissions(var1, var4x);
            } else if (var5x == owner.flags.length + 1) {
               owner.teleportResidence(var1, var4x);
            } else if (var5x == owner.flags.length + 2) {
               this.confirmDeleteResidence(var1, var4x);
            } else {
               owner.openResidenceList(var1);
            }
         }));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var5.build());
      }

      private void confirmDeleteResidence(Player var1, ClaimedResidence var2) {
         ClaimedResidence var3 = Residence.getInstance().getResidenceManager().getByName(var2.getName());
         if (var3 == null) {
            var1.sendMessage("§c该领地已经不存在。");
            owner.openResidenceList(var1);
         } else if (!var1.isOp() && !var1.hasPermission("residence.admin") && !var3.isOwner(var1)) {
            var1.sendMessage("§c只有领地主人或服务器管理员可以删除该领地。");
            owner.openFlags(var1, var3);
         } else {
            org.geysermc.cumulus.form.ModalForm.Builder var4 = ModalForm.builder()
               .title("§c§l删除领地")
               .content("§f确定永久删除领地 §e" + var3.getName() + "§f 吗？\n§7世界：" + var3.getWorldName() + "\n§c此操作无法撤销。")
               .button1("§c确认删除")
               .button2("§a取消");
            var4.validResultHandler(var3x -> Bukkit.getScheduler().runTask(owner, () -> {
               ClaimedResidence var4x = Residence.getInstance().getResidenceManager().getByName(var3.getName());
               if (!var3x.clickedFirst()) {
                  if (var4x != null) {
                     owner.openFlags(var1, var4x);
                  } else {
                     owner.openResidenceList(var1);
                  }
               } else if (var4x == null) {
                  var1.sendMessage("§c该领地已经不存在。");
                  owner.openResidenceList(var1);
               } else if (!var1.isOp() && !var1.hasPermission("residence.admin") && !var4x.isOwner(var1)) {
                  var1.sendMessage("§c你已不再拥有删除该领地的权限。");
                  owner.openFlags(var1, var4x);
               } else {
                  Residence.getInstance().getResidenceManager().removeResidence(var1, var4x, true);
                  if (Residence.getInstance().getResidenceManager().getByName(var4x.getName()) == null) {
                     owner.selectedResidence.remove(var1.getUniqueId());
                     var1.sendMessage("§a已删除领地 §f" + var4x.getName() + "§a。");
                  } else {
                     var1.sendMessage("§c领地删除失败，请查看后台提示。");
                  }

                  if (owner.manageable(var1).isEmpty()) {
                     owner.openResidenceMain(var1);
                  } else {
                     owner.openResidenceList(var1);
                  }
               }
            }));
            var4.closedResultHandler(() -> Bukkit.getScheduler().runTask(owner, () -> {
               ClaimedResidence var3x = Residence.getInstance().getResidenceManager().getByName(var3.getName());
               if (var3x != null) {
                  owner.openFlags(var1, var3x);
               }
            }));
            FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var4.build());
         }
      }

      private void openMemberPermissions(Player var1, ClaimedResidence var2) {
         if (!owner.canManage(var1, var2)) {
            var1.sendMessage("§c你没有该领地的管理权限。");
         } else {
            boolean var3 = var2.isOwner(var1) || var1.isOp();
            ArrayList var4 = new ArrayList<>(List.of("授予常用权限", "撤销常用权限"));
            if (var3) {
               var4.add("设为领地管理员");
               var4.add("取消领地管理员");
            }

            org.geysermc.cumulus.form.CustomForm.Builder var5 = CustomForm.builder()
               .title("§6成员权限：" + var2.getName())
               .label("§7请输入玩家完整游戏名。基岩版玩家名称包含前缀点时也要填写，例如 .Steve")
               .input("玩家名", "完整游戏名")
               .dropdown("操作", var4);
            var5.validResultHandler(var4x -> Bukkit.getScheduler().runTask(owner, () -> {
               String var5x = var4x.asInput(1) == null ? "" : var4x.asInput(1).trim();
               int var6 = var4x.asDropdown(2);
               if (var5x.isBlank() || var5x.contains(" ")) {
                  var1.sendMessage("§c玩家名不能为空或包含空格。");
                  this.openMemberPermissions(var1, var2);
               } else if (var6 >= 2 && !var3) {
                  var1.sendMessage("§c只有领地主人可以任命其他管理员。");
               } else {
                  DogSurvivalFixes.ResolvedPlayer var7 = owner.resolveResidencePlayer(var5x);
                  if (var7 == null) {
                     var1.sendMessage("§c找不到该玩家的真实 UUID。请让玩家至少进服一次，并填写完整名称；基岩版名称通常以点开头。");
                     this.openMemberPermissions(var1, var2);
                  } else {
                     owner.applyMemberAction(var1, var2, var7, var6);
                     Bukkit.getScheduler().runTaskLater(owner, () -> owner.openFlags(var1, var2), 2L);
                  }
               }
            }));
            var5.closedResultHandler(() -> Bukkit.getScheduler().runTask(owner, () -> owner.openFlags(var1, var2)));
            FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var5.build());
         }
      }
   }

   private record ResolvedPlayer(UUID uuid, String name) {
   }
}
