package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.YamlDataFile;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.World.Environment;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

public final class WorldTravelModule extends AbstractModule implements Listener {
   private final Map<UUID, Map<String, WorldTravelModule.SavedLocation>> locations = new HashMap<>();
   private final Set<UUID> transfersInProgress = ConcurrentHashMap.newKeySet();
   private YamlDataFile data;
   private String homeWorld;
   private String survivalWorld;

   public WorldTravelModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "world-travel";
   }

   @Override
   public void enable() {
      this.loadSettings();
      this.data = new YamlDataFile(this.plugin, new File(this.plugin.getDataFolder(), "data/world-travel.yml"));
      this.loadData();
      this.register(this);
   }

   @Override
   public void disable() {
      this.unregister(this);
      if (this.data != null) {
         this.data.saveNow();
      }

      this.locations.clear();
      this.transfersInProgress.clear();
      this.data = null;
   }

   private void loadSettings() {
      this.homeWorld = cleanWorldName(this.plugin.getConfig().getString("world-travel.home-world", "home_world"), "home_world");
      this.survivalWorld = cleanWorldName(this.plugin.getConfig().getString("world-travel.survival-world", "survival_world"), "survival_world");
   }

   private void loadData() {
      this.locations.clear();
      ConfigurationSection var1 = this.data.data().getConfigurationSection("players");
      if (var1 != null) {
         for (String var3 : var1.getKeys(false)) {
            UUID var4;
            try {
               var4 = UUID.fromString(var3);
            } catch (IllegalArgumentException var11) {
               continue;
            }

            ConfigurationSection var5 = var1.getConfigurationSection(var3);
            if (var5 != null) {
               HashMap var6 = new HashMap();

               for (String var8 : var5.getKeys(false)) {
                  ConfigurationSection var9 = var5.getConfigurationSection(var8);
                  if (var9 != null) {
                     WorldTravelModule.SavedLocation var10 = new WorldTravelModule.SavedLocation(
                        var8, var9.getDouble("x"), var9.getDouble("y"), var9.getDouble("z"), (float)var9.getDouble("yaw"), (float)var9.getDouble("pitch")
                     );
                     if (var10.isFinite()) {
                        var6.put(var8, var10);
                     }
                  }
               }

               if (!var6.isEmpty()) {
                  this.locations.put(var4, var6);
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onCrossWorldTeleport(PlayerTeleportEvent var1) {
      Location var2 = var1.getFrom();
      Location var3 = var1.getTo();
      if (var3 != null && var2.getWorld() != null && var3.getWorld() != null && !var2.getWorld().equals(var3.getWorld())) {
         if (this.isManaged(var2.getWorld().getName()) && this.isManaged(var3.getWorld().getName())) {
            this.remember(var1.getPlayer(), var2);
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onQuit(PlayerQuitEvent var1) {
      this.remember(var1.getPlayer(), var1.getPlayer().getLocation());
   }

   public boolean execute(CommandSender var1, String[] var2) {
      if (!(var1 instanceof Player var3)) {
         var1.sendMessage("§c该命令只能由玩家使用。");
         return true;
      } else {
         if (var2.length == 0) {
            var3.sendMessage("§e用法：/worldtravel <home|world|spawn>");
            return true;
         }

         if (var2[0].equalsIgnoreCase("spawn")) {
            if (!this.isManaged(var3.getWorld().getName())) {
               var3.sendMessage("§c当前世界不支持返回世界出生点。");
               return true;
            } else if (!this.transfersInProgress.add(var3.getUniqueId())) {
               var3.sendMessage("§e上一次传送仍在准备，请稍候。");
               return true;
            } else {
               Location var11 = var3.getLocation().clone();
               var3.sendMessage("§e正在传送到当前世界的出生点……");
               this.prepareSafeDestination(var3, var11, var3.getWorld().getSpawnLocation().clone(), false);
               return true;
            }
         } else {
            String var4 = this.normalizeTarget(var2[0]);
            if (var4 == null) {
               var3.sendMessage("§c目标只能是 home、world 或 spawn。");
               return true;
            }

            if (var4.equals("home") && this.plugin.warzone().isWarzoneWorld(var3.getWorld())) {
               Bukkit.dispatchCommand(var3, "warzone home");
               return true;
            }

            String var5 = this.roleOf(var3.getWorld().getName());
            if (var5 == null) {
               var3.sendMessage("§c只有家园服和世界服之间可以使用此传送。");
               return true;
            }

            String var6 = this.baseWorldFor(var4);
            if (var3.getWorld().getName().equals(var6)) {
               var3.sendMessage("§e你已经在目标世界。");
               return true;
            }

            World var7 = Bukkit.getWorld(var6);
            if (var7 == null) {
               var3.sendMessage("§c目标世界尚未加载：" + var6);
               return true;
            }

            if (!this.transfersInProgress.add(var3.getUniqueId())) {
               var3.sendMessage("§e上一次跨世界传送仍在准备，请稍候。");
               return true;
            }

            Location var8 = var3.getLocation().clone();
            Location var9 = this.restore(var3.getUniqueId(), var7);
            boolean var10 = var9 != null && this.isPlausible(var9);
            if (!var10) {
               var9 = var7.getSpawnLocation().clone();
            }

            var3.sendMessage(var10 ? "§a正在返回你上次在该世界的位置……" : "§e该世界暂无历史位置，正在传送到出生点……");
            this.prepareSafeDestination(var3, var8, var9, var10);
            return true;
         }
      }
   }

   public List<String> complete(String[] var1) {
      return var1.length != 1 ? List.of() : Stream.of("home", "world", "spawn").filter(var1x -> var1x.startsWith(var1[0].toLowerCase(Locale.ROOT))).toList();
   }

   private void remember(Player var1, Location var2) {
      if (this.data != null && var2 != null && var2.getWorld() != null && this.isBaseWorld(var2.getWorld().getName())) {
         WorldTravelModule.SavedLocation var3 = new WorldTravelModule.SavedLocation(
            var2.getWorld().getName(), var2.getX(), var2.getY(), var2.getZ(), var2.getYaw(), var2.getPitch()
         );
         if (var3.isFinite()) {
            this.locations.computeIfAbsent(var1.getUniqueId(), var0 -> new HashMap<>()).put(var3.world(), var3);
            String var4 = "players." + var1.getUniqueId() + "." + var3.world();
            this.data.data().set(var4 + ".x", var3.x());
            this.data.data().set(var4 + ".y", var3.y());
            this.data.data().set(var4 + ".z", var3.z());
            this.data.data().set(var4 + ".yaw", var3.yaw());
            this.data.data().set(var4 + ".pitch", var3.pitch());
            this.data.saveAsync("跨世界位置保存");
         }
      }
   }

   private Location restore(UUID var1, World var2) {
      WorldTravelModule.SavedLocation var3 = this.locations.getOrDefault(var1, Map.of()).get(var2.getName());
      if (var3 != null && var3.isFinite()) {
         return !(var3.y() < var2.getMinHeight()) && !(var3.y() > var2.getMaxHeight() - 1)
            ? new Location(var2, var3.x(), var3.y(), var3.z(), var3.yaw(), var3.pitch())
            : null;
      } else {
         return null;
      }
   }

   private String roleOf(String var1) {
      if (var1 == null) {
         return null;
      } else if (this.isCompanionWorld(this.homeWorld, var1)) {
         return "home";
      } else {
         return this.isCompanionWorld(this.survivalWorld, var1) ? "world" : null;
      }
   }

   private boolean isCompanionWorld(String var1, String var2) {
      return var1.equals(var2)
         || (var1 + "_nether").equals(var2)
         || (var1 + "_the_nether").equals(var2)
         || (var1 + "_end").equals(var2)
         || (var1 + "_the_end").equals(var2);
   }

   private boolean isManaged(String var1) {
      return this.roleOf(var1) != null;
   }

   private String normalizeTarget(String var1) {
      if (var1 == null) {
         return null;
      } else {
         String var2 = var1.toLowerCase(Locale.ROOT);
         if (var2.equals("home") || var2.equals(this.homeWorld.toLowerCase(Locale.ROOT))) {
            return "home";
         } else {
            return !var2.equals("world") && !var2.equals(this.survivalWorld.toLowerCase(Locale.ROOT)) ? null : "world";
         }
      }
   }

   private String baseWorldFor(String var1) {
      return "home".equals(var1) ? this.homeWorld : this.survivalWorld;
   }

   private boolean isBaseWorld(String var1) {
      return this.homeWorld.equals(var1) || this.survivalWorld.equals(var1);
   }

   private void prepareSafeDestination(Player var1, Location var2, Location var3, boolean var4) {
      if (!this.isPlausible(var3)) {
         this.failTransfer(var1, "§c目标位置无效，已取消传送以保护背包和位置数据。");
      } else {
         World var5 = var3.getWorld();
         int var6 = var4 ? 0 : 6;
         ArrayList<CompletableFuture<?>> var7 = new ArrayList();

         for (int var8 = var3.getBlockX() - var6 >> 4; var8 <= var3.getBlockX() + var6 >> 4; var8++) {
            for (int var9 = var3.getBlockZ() - var6 >> 4; var9 <= var3.getBlockZ() + var6 >> 4; var9++) {
               var7.add(var5.getChunkAtAsync(var8, var9, true));
            }
         }

         CompletableFuture.allOf(var7.toArray(CompletableFuture[]::new)).whenComplete((var5x, var6x) -> Bukkit.getScheduler().runTask(this.plugin, () -> {
            if (this.plugin.isEnabled() && var1.isOnline()) {
               if (var6x == null && var1.getWorld().equals(var2.getWorld())) {
                  Location var6xx = this.findNearbySafe(var3);
                  if (var6xx == null && var4) {
                     this.prepareSafeDestination(var1, var2, var3.getWorld().getSpawnLocation().clone(), false);
                  } else if (var6xx == null) {
                     this.failTransfer(var1, "§c目标世界没有可确认的安全落脚点，已取消传送；你的物品未被切换。");
                  } else {
                     this.remember(var1, var2);
                     Location var7x = var6xx;
                     BagTravelHint hint = BagTravelHint.before(var1, var7x);
                     var1.teleportAsync(var7x).whenComplete((var2xxx, var3xxx) -> {
                        boolean bagBlocked = var3xxx == null && BagTravelHint.confirmed(hint, var2xxx);
                        Bukkit.getScheduler().runTask(this.plugin, () -> {
                           this.transfersInProgress.remove(var1.getUniqueId());
                           if (var1.isOnline() && (var3xxx != null || !Boolean.TRUE.equals(var2xxx))) {
                              var1.sendMessage(BagTravelHint.message("§c传送失败，原位置和物品状态保持不变。", bagBlocked));
                           }
                        });
                     });
                  }
               } else {
                  this.failTransfer(var1, var6x != null ? "§c目标区块加载失败，传送已安全取消。" : "§e你的位置已改变，本次跨世界传送已取消。");
               }
            } else {
               this.transfersInProgress.remove(var1.getUniqueId());
            }
         }));
      }
   }

   private void failTransfer(Player var1, String var2) {
      this.transfersInProgress.remove(var1.getUniqueId());
      if (var1.isOnline()) {
         var1.sendMessage(var2);
      }
   }

   private boolean isPlausible(Location var1) {
      if (var1 != null
         && var1.getWorld() != null
         && this.isManaged(var1.getWorld().getName())
         && Double.isFinite(var1.getX())
         && Double.isFinite(var1.getY())
         && Double.isFinite(var1.getZ())) {
         World var2 = var1.getWorld();
         return !(var1.getY() < var2.getMinHeight() + 1) && !(var1.getY() >= var2.getMaxHeight() - 1) ? var2.getWorldBorder().isInside(var1) : false;
      } else {
         return false;
      }
   }

   private Location findNearbySafe(Location var1) {
      World var2 = var1.getWorld();
      if (var2 == null) {
         return null;
      }

      int var3 = var1.getBlockX();
      int var4 = var1.getBlockY();
      int var5 = var1.getBlockZ();

      for (int var6 = 0; var6 <= 6; var6++) {
         for (int var7 = var3 - var6; var7 <= var3 + var6; var7++) {
            for (int var8 = var5 - var6; var8 <= var5 + var6; var8++) {
               if ((var6 <= 0 || Math.abs(var7 - var3) >= var6 || Math.abs(var8 - var5) >= var6) && var2.isChunkLoaded(var7 >> 4, var8 >> 4)) {
                  for (int var9 = 0; var9 <= 12; var9++) {
                     int[] var10 = var9 == 0 ? new int[]{var4} : new int[]{var4 + var9, var4 - var9};

                     for (int var14 : var10) {
                        if (var14 > var2.getMinHeight() && var14 < var2.getMaxHeight() - 1) {
                           Location var15 = new Location(var2, var7 + 0.5, var14, var8 + 0.5, var1.getYaw(), var1.getPitch());
                           if (this.isSafeStandingLocation(var15)) {
                              return var15;
                           }
                        }
                     }
                  }

                  if (var2.getEnvironment() == Environment.NORMAL) {
                     int var16 = var2.getHighestBlockYAt(var7, var8) + 1;
                     if (Math.abs(var16 - var4) > 12 && var16 > var2.getMinHeight() && var16 < var2.getMaxHeight() - 1) {
                        Location var17 = new Location(var2, var7 + 0.5, var16, var8 + 0.5, var1.getYaw(), var1.getPitch());
                        if (this.isSafeStandingLocation(var17)) {
                           return var17;
                        }
                     }
                  }
               }
            }
         }
      }

      return null;
   }

   private boolean isSafeStandingLocation(Location var1) {
      if (!this.isPlausible(var1)) {
         return false;
      }

      Block var2 = var1.getBlock();
      Block var3 = var2.getRelative(0, 1, 0);
      Block var4 = var2.getRelative(0, -1, 0);
      return !var2.isLiquid() && !var3.isLiquid() && var2.isPassable() && var3.isPassable() && var4.getType().isSolid()
         ? !this.isDangerous(var2.getType()) && !this.isDangerous(var3.getType()) && !this.isDangerous(var4.getType())
         : false;
   }

   private boolean isDangerous(Material var1) {
      return var1 == Material.LAVA
         || var1 == Material.FIRE
         || var1 == Material.SOUL_FIRE
         || var1 == Material.CACTUS
         || var1 == Material.MAGMA_BLOCK
         || var1 == Material.CAMPFIRE
         || var1 == Material.SOUL_CAMPFIRE
         || var1 == Material.POWDER_SNOW
         || var1 == Material.SWEET_BERRY_BUSH
         || var1 == Material.WITHER_ROSE;
   }

   private static String cleanWorldName(String var0, String var1) {
      return var0 != null && !var0.isBlank() && var0.length() <= 64 && var0.indexOf(46) < 0 && var0.indexOf(47) < 0 && var0.indexOf(92) < 0
         ? var0.trim()
         : var1;
   }

   private record SavedLocation(String world, double x, double y, double z, float yaw, float pitch) {
      boolean isFinite() {
         return Double.isFinite(this.x) && Double.isFinite(this.y) && Double.isFinite(this.z) && Float.isFinite(this.yaw) && Float.isFinite(this.pitch);
      }
   }
}
