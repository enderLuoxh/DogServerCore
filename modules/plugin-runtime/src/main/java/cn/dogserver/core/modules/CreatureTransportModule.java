package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.YamlDataFile;
import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.containers.Flags;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntitySnapshot;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;

public final class CreatureTransportModule extends AbstractModule implements Listener {
   private static final String ROOT = "cages";
   private static final String RELEASE_TAG_PREFIX = "dog_cage_";
   private static final String STATUS_ACTIVE = "ACTIVE";
   private static final String STATUS_PENDING = "PENDING_DELIVERY";
   private static final String STATUS_RELEASING = "RELEASING";
   private final Map<UUID, Long> interactionCooldown = new HashMap<>();
   private final Set<String> recoveryChecks = new HashSet<>();
   private long recoveryEpoch;
   private NamespacedKey emptyKey;
   private NamespacedKey cageIdKey;
   private NamespacedKey cageTypeKey;
   private NamespacedKey releasedKey;
   private YamlDataFile state;
   private Economy economy;

   public CreatureTransportModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "creature-transport";
   }

   @Override
   public void enable() {
      this.recoveryEpoch++;
      this.emptyKey = new NamespacedKey(this.plugin, "creature_cage_empty");
      this.cageIdKey = new NamespacedKey(this.plugin, "creature_cage_id");
      this.cageTypeKey = new NamespacedKey(this.plugin, "creature_cage_type");
      this.releasedKey = new NamespacedKey(this.plugin, "creature_cage_released");
      this.state = new YamlDataFile(this.plugin, new File(this.plugin.getDataFolder(), "data/creature-cages.yml"));
      RegisteredServiceProvider var1 = this.plugin.getServer().getServicesManager().getRegistration(Economy.class);
      this.economy = var1 == null ? null : (Economy)var1.getProvider();
      this.ensureNewAllowedEntityTypes();
      this.register(this);
      Bukkit.getScheduler().runTaskLater(this.plugin, this::reconcilePendingDeliveries, 40L);
   }

   @Override
   public void disable() {
      this.unregister(this);
      this.interactionCooldown.clear();
      this.recoveryChecks.clear();
      this.recoveryEpoch++;
      if (this.state != null) {
         this.state.saveNow();
      }

      this.state = null;
      this.economy = null;
   }

   public boolean execute(CommandSender var1, String[] var2) {
      if (var2.length == 0 || var2[0].equalsIgnoreCase("info")) {
         var1.sendMessage("§6§l生物运输笼 §7- 将世界服的允许生物安全带回家园服");
         var1.sendMessage("§f手持空笼右键生物捕获；手持装有生物的笼子右键地面释放。");
         var1.sendMessage("§7支持 Java 1.12+ 与基岩版；村民、怪物、Boss 和插件生物不可捕获。");
         var1.sendMessage("§e购买：/creaturecage buy [数量]");
         return true;
      }

      if (var2[0].equalsIgnoreCase("buy")) {
         if (var1 instanceof Player var9) {
            int var10 = this.parseAmount(var2, 1, 1, 1, this.config().getInt("creature-transport.max-buy-amount", 16));
            if (var10 < 1) {
               var9.sendMessage("§c数量无效。");
               return true;
            }

            double var11 = Math.max(0.0, this.config().getDouble("creature-transport.price", 200.0));
            double var7 = var11 * var10;
            if (this.economy == null) {
               var9.sendMessage("§c经济服务暂不可用，请联系管理员。");
            } else if (!this.economy.has(var9, var7)) {
               var9.sendMessage("§c狗头币不足，需要 §e" + this.money(var7) + " §c狗头币。");
            } else if (!this.canFit(var9.getInventory(), this.createEmptyCage(var10))) {
               var9.sendMessage("§c背包空间不足，请先空出一个格子。");
            } else if (!this.economy.withdrawPlayer(var9, var7).transactionSuccess()) {
               var9.sendMessage("§c扣款失败，本次没有发放运输笼。");
            } else {
               var9.getInventory().addItem(this.createEmptyCage(var10));
               var9.sendMessage("§a已购买 §f" + var10 + " §a个生物运输笼，花费 §e" + this.money(var7) + " §a狗头币。");
               this.play(var9, Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
            }

            return true;
         } else {
            var1.sendMessage("§c该命令只能由玩家使用。");
            return true;
         }
      } else if (!var2[0].equalsIgnoreCase("give")) {
         var1.sendMessage("§c用法：/creaturecage [info|buy [数量]|give <玩家> [数量]]");
         return true;
      } else if (!var1.hasPermission("dogcreaturecage.admin")) {
         var1.sendMessage("§c你没有权限。");
         return true;
      } else if (var2.length < 2) {
         var1.sendMessage("§c用法：/creaturecage give <玩家> [数量]");
         return true;
      } else {
         Player var3 = Bukkit.getPlayerExact(var2[1]);
         int var4 = this.parseAmount(var2, 2, 1, 1, 64);
         if (var3 != null && var4 >= 1) {
            HashMap<Integer, ItemStack> var5 = var3.getInventory().addItem(this.createEmptyCage(var4));
            var5.values().forEach(var1x -> var3.getWorld().dropItemNaturally(var3.getLocation(), var1x));
            var1.sendMessage("§a已给予 " + var3.getName() + " " + var4 + " 个生物运输笼。");
            var3.sendMessage("§a管理员给予了你 §f" + var4 + " §a个生物运输笼。");
            return true;
         } else {
            var1.sendMessage("§c玩家不在线或数量无效。");
            return true;
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onCapture(PlayerInteractEntityEvent var1) {
      if (var1.getHand() == EquipmentSlot.HAND) {
         Player var2 = var1.getPlayer();
         ItemStack var3 = var2.getInventory().getItemInMainHand();
         if (this.isEmptyCage(var3)) {
            var1.setCancelled(true);
            if (this.cooldownReady(var2)) {
               Entity var4 = var1.getRightClicked();
               if (!this.captureWorlds().contains(var4.getWorld().getName())) {
                  var2.sendMessage("§c运输笼只能在指定的世界服地图捕获生物。");
               } else if (!this.allowedTypes().contains(var4.getType())) {
                  var2.sendMessage("§c这种生物不能装入运输笼。");
               } else if (var4.getPassengers().isEmpty() && var4.getVehicle() == null) {
                  if (!this.mayModify(var2, var4.getLocation(), false)) {
                     var2.sendMessage("§c你不能捕获别人领地内的生物。");
                  } else if (!CreatureTransportOwnership.allows(var2.getUniqueId(), var4)) {
                     var2.sendMessage("§c只能运输属于你自己的已驯服宠物。");
                  } else {
                     PersistentDataContainer var5 = var4.getPersistentDataContainer();
                     if (this.config().getBoolean("creature-transport.reject-plugin-entities", true) && CreatureTransportDataPolicy.isManaged(var4)) {
                        var2.sendMessage("§c这是由其他插件管理的生物，不能使用运输笼。");
                     } else if (var3.getAmount() > 1 && var2.getInventory().firstEmpty() < 0) {
                        var2.sendMessage("§c背包已满，请先空出一格存放装有生物的运输笼。");
                     } else {
                        String var7;
                        try {
                           EntitySnapshot var6 = var4.createSnapshot();
                           var7 = var6 == null ? null : var6.getAsString();
                        } catch (Throwable var14) {
                           var7 = null;
                        }

                        int var8 = Math.max(8192, this.config().getInt("creature-transport.max-snapshot-characters", 98304));
                        if (var7 != null && var7.length() <= var8) {
                           byte[] var9;
                           try {
                              var9 = var5.isEmpty() ? null : var5.serializeToBytes();
                           } catch (IOException var13) {
                              var2.sendMessage("§c无法完整读取该生物的自定义数据，未进行捕获。");
                              return;
                           }

                           String var10 = UUID.randomUUID().toString();
                           String var11 = "cages." + var10;
                           YamlConfiguration var12 = this.state.data();
                           var12.set(var11 + ".status", "PENDING_DELIVERY");
                           var12.set(var11 + ".owner", var2.getUniqueId().toString());
                           var12.set(var11 + ".source-entity", var4.getUniqueId().toString());
                           var12.set(var11 + ".source-world", var4.getWorld().getName());
                           var12.set(var11 + ".source-chunk-x", var4.getLocation().getBlockX() >> 4);
                           var12.set(var11 + ".source-chunk-z", var4.getLocation().getBlockZ() >> 4);
                           var12.set(var11 + ".type", var4.getType().name());
                           var12.set(var11 + ".snapshot", var7);
                           if (var9 != null) {
                              var12.set(var11 + ".pdc", Base64.getEncoder().encodeToString(var9));
                           }

                           var12.set(var11 + ".created-at", System.currentTimeMillis());
                           this.state.saveNow();
                           var4.remove();
                           this.removeOneFromMainHand(var2);
                           this.giveOrDrop(var2, this.createFilledCage(var10, var4.getType()));
                           var12.set(var11 + ".status", "ACTIVE");
                           this.state.saveNow();
                           var2.sendMessage("§a已将 §f" + this.displayType(var4.getType()) + " §a装入运输笼。");
                           this.play(var2, Sound.ITEM_BUNDLE_INSERT);
                        } else {
                           var2.sendMessage("§c该生物的数据异常或过大，不能安全运输。");
                        }
                     }
                  }
               } else {
                  var2.sendMessage("§c请先让生物与乘客、载具分离。");
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onCagePlace(BlockPlaceEvent var1) {
      ItemStack var2 = var1.getItemInHand();
      if (this.isEmptyCage(var2) || this.cageId(var2) != null) {
         var1.setCancelled(true);
         var1.getPlayer().sendMessage("§c生物运输笼不能直接放置，请右键生物捕获或右键方块释放。 ");
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onRelease(PlayerInteractEvent var1) {
      if (var1.getHand() == EquipmentSlot.HAND && var1.getAction() == Action.RIGHT_CLICK_BLOCK && var1.getClickedBlock() != null && var1.getBlockFace() != null
         )
       {
         Player var2 = var1.getPlayer();
         ItemStack var3 = var2.getInventory().getItemInMainHand();
         String var4 = this.cageId(var3);
         if (var4 != null) {
            var1.setCancelled(true);
            if (this.cooldownReady(var2)) {
               if (this.isWarzoneWorld(var2.getWorld())) {
                  var2.sendMessage("§c战域大厅与所有战域玩法地图禁止释放生物。");
               } else {
                  Location var5 = var1.getClickedBlock().getRelative(var1.getBlockFace()).getLocation().add(0.5, 0.0, 0.5);
                  if (!this.isSafeReleaseLocation(var5)) {
                     var2.sendMessage("§c这里空间不足或超出世界边界，请换一个开阔位置。");
                  } else if (!this.mayModify(var2, var5, true)) {
                     var2.sendMessage("§c不能在其他玩家的领地内释放生物。");
                  } else {
                     String var6 = "cages." + var4;
                     YamlConfiguration var7 = this.state.data();
                     if (!"ACTIVE".equals(var7.getString(var6 + ".status"))) {
                        var2.sendMessage("§c这个运输笼已经失效或正在恢复，请联系管理员检查。");
                     } else {
                        String var8 = var7.getString(var6 + ".owner", "");
                        if (this.config().getBoolean("creature-transport.owner-only-release", true)
                           && !var8.equals(var2.getUniqueId().toString())
                           && !var2.hasPermission("dogcreaturecage.admin")) {
                           var2.sendMessage("§c这个装有生物的运输笼不属于你。");
                        } else {
                           String var9 = var7.getString(var6 + ".snapshot");
                           if (var9 != null && !var9.isBlank()) {
                              var7.set(var6 + ".status", "RELEASING");
                              var7.set(var6 + ".release-world", var5.getWorld().getName());
                              var7.set(var6 + ".release-chunk-x", var5.getBlockX() >> 4);
                              var7.set(var6 + ".release-chunk-z", var5.getBlockZ() >> 4);
                              this.state.saveNow();
                              Entity var10 = null;

                              try {
                                 EntitySnapshot var11 = Bukkit.getEntityFactory().createEntitySnapshot(var9);
                                 var10 = var11.createEntity(var5);
                                 if (var10 == null || !var10.isValid()) {
                                    throw new IllegalStateException("实体创建失败");
                                 }

                                 String var12 = var7.getString(var6 + ".pdc");
                                 if (var12 != null
                                    && !var12.isBlank()
                                    && !Arrays.equals(Base64.getDecoder().decode(var12), var10.getPersistentDataContainer().serializeToBytes())) {
                                    throw new IllegalStateException("生物自定义数据未完整恢复");
                                 }

                                 for (String var14 : new HashSet<>(var10.getScoreboardTags())) {
                                    if (var14.startsWith("dog_cage_")) {
                                       var10.removeScoreboardTag(var14);
                                    }
                                 }

                                 var10.addScoreboardTag(this.releaseTag(var4));
                                 var10.getPersistentDataContainer().set(this.releasedKey, PersistentDataType.BYTE, (byte)1);
                              } catch (Throwable var15) {
                                 if (var10 != null) {
                                    var10.remove();
                                 }

                                 var7.set(var6 + ".status", "ACTIVE");
                                 this.state.saveNow();
                                 var2.sendMessage("§c释放失败，生物仍安全保存在运输笼内，请换一个位置重试。");
                                 this.plugin.getLogger().warning("释放生物运输笼 " + var4 + " 失败：" + var15.getMessage());
                                 return;
                              }

                              this.removeOneFromMainHand(var2);
                              this.giveOrDrop(var2, this.createEmptyCage(1));
                              var7.set(var6, null);
                              this.state.saveNow();
                              var2.sendMessage("§a生物已安全释放，运输笼已恢复为空笼。");
                              this.play(var2, Sound.ENTITY_ITEM_PICKUP);
                           } else {
                              var2.sendMessage("§c运输笼数据损坏，请联系管理员处理。");
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent var1) {
      Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.deliverPending(var1.getPlayer()), 20L);
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      this.interactionCooldown.remove(var1.getPlayer().getUniqueId());
   }

   private void reconcilePendingDeliveries() {
      ConfigurationSection var1 = this.state.data().getConfigurationSection("cages");
      if (var1 != null) {
         for (String var3 : new HashSet<>(var1.getKeys(false))) {
            String var4 = "cages." + var3;
            String var5 = this.state.data().getString(var4 + ".status");
            if ("PENDING_DELIVERY".equals(var5)) {
               if (!this.hasSourceCoordinates(var4)) {
                  this.plugin.getLogger().warning("运输笼 " + var3 + " 缺少来源区块，已保持待恢复状态以避免复制实体。");
               } else {
                  UUID var6 = this.uuid(this.state.data().getString(var4 + ".owner"));
                  this.scheduleSourceRecovery(var3, var4, var6);
               }
            } else if ("RELEASING".equals(var5)) {
               this.scheduleReleasedRecovery(var3, var4);
            }
         }
      }
   }

   private void deliverPending(Player var1) {
      ConfigurationSection var2 = this.state.data().getConfigurationSection("cages");
      if (var2 != null) {
         for (String var4 : new HashSet<>(var2.getKeys(false))) {
            String var5 = "cages." + var4;
            if ("PENDING_DELIVERY".equals(this.state.data().getString(var5 + ".status"))
               && var1.getUniqueId().toString().equals(this.state.data().getString(var5 + ".owner"))) {
               if (!this.hasSourceCoordinates(var5)) {
                  this.plugin.getLogger().warning("玩家 " + var1.getName() + " 的运输笼 " + var4 + " 缺少来源区块，暂不自动归还以避免复制实体。");
               } else {
                  this.scheduleSourceRecovery(var4, var5, var1.getUniqueId());
               }
            }
         }
      }
   }

   private void deliverRecord(Player var1, String var2, String var3) {
      EntityType var4;
      try {
         var4 = EntityType.valueOf(this.state.data().getString(var3 + ".type", "PIG"));
      } catch (IllegalArgumentException var6) {
         var4 = EntityType.PIG;
      }

      this.giveOrDrop(var1, this.createFilledCage(var2, var4));
      this.state.data().set(var3 + ".status", "ACTIVE");
      var1.sendMessage("§e检测到一次未完成的捕获，装有生物的运输笼已自动归还。");
   }

   private boolean hasSourceCoordinates(String var1) {
      return this.state.data().isString(var1 + ".source-world")
         && this.state.data().isInt(var1 + ".source-chunk-x")
         && this.state.data().isInt(var1 + ".source-chunk-z");
   }

   private void scheduleSourceRecovery(String var1, String var2, UUID var3) {
      UUID var4 = this.uuid(this.state.data().getString(var2 + ".source-entity"));
      if (var4 != null) {
         Entity var5 = Bukkit.getEntity(var4);
         if (var5 != null) {
            this.state.data().set(var2, null);
            this.state.saveNow();
         } else if (this.hasSourceCoordinates(var2)) {
            World var6 = Bukkit.getWorld(this.state.data().getString(var2 + ".source-world", ""));
            if (var6 != null) {
               String var7 = "source:" + var1;
               if (this.recoveryChecks.add(var7)) {
                  int var8 = this.state.data().getInt(var2 + ".source-chunk-x");
                  int var9 = this.state.data().getInt(var2 + ".source-chunk-z");
                  long var10 = this.recoveryEpoch;
                  var6.getChunkAtAsync(var8, var9, true).whenComplete((var8x, var9x) -> {
                     if (this.plugin.isEnabled()) {
                        Bukkit.getScheduler().runTask(this.plugin, () -> {
                           this.recoveryChecks.remove(var7);
                           if (var10 == this.recoveryEpoch && this.state != null && "PENDING_DELIVERY".equals(this.state.data().getString(var2 + ".status"))) {
                              if (var9x != null) {
                                 this.plugin.getLogger().warning("异步检查运输笼来源区块失败，记录将保留：" + var9x.getMessage());
                              } else {
                                 if (Bukkit.getEntity(var4) != null) {
                                    this.state.data().set(var2, null);
                                 } else {
                                    Player var9xx = var3 == null ? null : Bukkit.getPlayer(var3);
                                    if (var9xx == null || !var9xx.isOnline()) {
                                       return;
                                    }

                                    this.deliverRecord(var9xx, var1, var2);
                                 }

                                 this.state.saveNow();
                              }
                           }
                        });
                     }
                  });
               }
            }
         }
      }
   }

   private void scheduleReleasedRecovery(String var1, String var2) {
      String var3 = this.state.data().getString(var2 + ".release-world", "");
      World var4 = Bukkit.getWorld(var3);
      if (var4 != null && this.state.data().isInt(var2 + ".release-chunk-x") && this.state.data().isInt(var2 + ".release-chunk-z")) {
         String var5 = "release:" + var1;
         if (this.recoveryChecks.add(var5)) {
            int var6 = this.state.data().getInt(var2 + ".release-chunk-x");
            int var7 = this.state.data().getInt(var2 + ".release-chunk-z");
            long var8 = this.recoveryEpoch;
            var4.getChunkAtAsync(var6, var7, true).whenComplete((var6x, var7x) -> {
               if (this.plugin.isEnabled()) {
                  Bukkit.getScheduler().runTask(this.plugin, () -> {
                     this.recoveryChecks.remove(var5);
                     if (var8 == this.recoveryEpoch && this.state != null && "RELEASING".equals(this.state.data().getString(var2 + ".status"))) {
                        if (var7x != null) {
                           this.plugin.getLogger().warning("异步检查运输笼释放区块失败，记录将保留：" + var7x.getMessage());
                        } else {
                           boolean var8x = false;
                           String var9 = this.releaseTag(var1);

                           for (Entity var13 : var6x.getEntities()) {
                              if (var13.getScoreboardTags().contains(var9)) {
                                 var8x = true;
                                 break;
                              }
                           }

                           if (var8x) {
                              this.state.data().set(var2, null);
                           } else {
                              this.state.data().set(var2 + ".status", "ACTIVE");
                           }

                           this.state.saveNow();
                        }
                     }
                  });
               }
            });
         }
      }
   }

   private String releaseTag(String var1) {
      return "dog_cage_" + var1.replace("-", "");
   }

   private boolean wasReleasedFromCage(Entity var1) {
      for (String var3 : var1.getScoreboardTags()) {
         if (var3.startsWith("dog_cage_")) {
            return true;
         }
      }

      return false;
   }

   private boolean mayModify(Player var1, Location var2, boolean var3) {
      if (var1.hasPermission("dogcreaturecage.bypass")) {
         return true;
      }

      if (Bukkit.getPluginManager().getPlugin("Residence") == null) {
         return !var3;
      }

      try {
         ClaimedResidence var4 = Residence.getInstance().getResidenceManager().getByLoc(var2);
         return var4 != null
            ? var4.getPermissions().playerHas(var1, Flags.build, true)
            : !var3 || !this.config().getBoolean("creature-transport.require-residence-on-release", false);
      } catch (Throwable var5) {
         return false;
      }
   }

   private boolean isSafeReleaseLocation(Location var1) {
      if (var1.getWorld() == null) {
         return false;
      }

      WorldBorder var2 = var1.getWorld().getWorldBorder();
      return !var2.isInside(var1) ? false : var1.getBlock().isPassable() && var1.clone().add(0.0, 1.0, 0.0).getBlock().isPassable();
   }

   private Set<String> captureWorlds() {
      return new HashSet<>(this.config().getStringList("creature-transport.capture-worlds"));
   }

   private boolean isWarzoneWorld(World var1) {
      if (var1 == null) {
         return true;
      }

      try {
         for (Class var3 : Bukkit.getServicesManager().getKnownServices()) {
            if (var3.getName().equals("cn.dogserver.warzone.api.WarzonePlatform")) {
               RegisteredServiceProvider var4 = Bukkit.getServicesManager().getRegistration(var3);
               if (var4 == null || var4.getProvider() == null) {
                  break;
               }

               if (var3.getMethod("isWarzoneWorld", World.class).invoke(var4.getProvider(), var1) instanceof Boolean var6) {
                  return var6;
               }
            }
         }
      } catch (ReflectiveOperationException | LinkageError var7) {
      }

      String var8 = var1.getName().toLowerCase(Locale.ROOT);
      return var8.equals("warzone_lobby") || var8.startsWith("warzone_") || var8.startsWith("arena_") || var8.startsWith("bedwars_");
   }

   private Set<EntityType> allowedTypes() {
      HashSet var1 = new HashSet();

      for (String var3 : this.config().getStringList("creature-transport.allowed-entity-types")) {
         try {
            EntityType var4 = EntityType.valueOf(var3.toUpperCase(Locale.ROOT));
            if (var4.isAlive() && var4 != EntityType.PLAYER) {
               var1.add(var4);
            }
         } catch (IllegalArgumentException var5) {
         }
      }

      return var1;
   }

   private void ensureNewAllowedEntityTypes() {
      YamlConfiguration var1 = this.config();
      String var2 = "creature-transport.allowed-entity-types";
      ArrayList<String> var3 = new ArrayList<>(var1.getStringList(var2));
      HashSet var4 = new HashSet();
      var3.forEach(var1x -> var4.add(var1x.toUpperCase(Locale.ROOT)));
      boolean var5 = false;

      for (String var7 : List.of("NAUTILUS", "DOLPHIN", "POLAR_BEAR")) {
         if (var4.add(var7)) {
            var3.add(var7);
            var5 = true;
         }
      }

      if (var5) {
         var1.set(var2, var3);

         try {
            this.plugin.configFiles().save("gameplay");
            this.plugin.getLogger().info("[生物运输笼] 已加入可捕获生物：鹦鹉螺、海豚、北极熊。");
         } catch (IOException var8) {
            this.plugin.getLogger().warning("[生物运输笼] 无法保存新增生物白名单：" + var8.getMessage());
         }
      }
   }

   private YamlConfiguration config() {
      return this.plugin.configFiles().module("gameplay");
   }

   private ItemStack createEmptyCage(int var1) {
      ItemStack var2 = new ItemStack(Material.IRON_BARS, Math.max(1, var1));
      ItemMeta var3 = var2.getItemMeta();
      var3.setDisplayName("§6§l生物运输笼 §7（空）");
      var3.setLore(List.of("§7手持右键允许的生物进行捕获", "§7带回家园服后右键地面释放", "§bJava 1.12+ / 基岩版通用", "§8村民、怪物、Boss 与插件生物不可捕获"));
      var3.getPersistentDataContainer().set(this.emptyKey, PersistentDataType.BYTE, (byte)1);
      var2.setItemMeta(var3);
      return var2;
   }

   private ItemStack createFilledCage(String var1, EntityType var2) {
      ItemStack var3 = new ItemStack(Material.IRON_BARS, 1);
      ItemMeta var4 = var3.getItemMeta();
      var4.setDisplayName("§6§l生物运输笼 §f- " + this.displayType(var2));
      var4.setLore(List.of("§7已装入：§f" + this.displayType(var2), "§7家园空地或有权限的领地内右键地面释放", "§c一次性实体凭证，请勿交给不可信玩家", "§8编号：" + var1.substring(0, 8)));
      var4.getPersistentDataContainer().set(this.cageIdKey, PersistentDataType.STRING, var1);
      var4.getPersistentDataContainer().set(this.cageTypeKey, PersistentDataType.STRING, var2.name());
      var3.setItemMeta(var4);
      return var3;
   }

   private boolean isEmptyCage(ItemStack var1) {
      return var1 != null
         && var1.getType() == Material.IRON_BARS
         && var1.hasItemMeta()
         && var1.getItemMeta().getPersistentDataContainer().has(this.emptyKey, PersistentDataType.BYTE);
   }

   private String cageId(ItemStack var1) {
      return var1 != null && var1.getType() == Material.IRON_BARS && var1.hasItemMeta()
         ? var1.getItemMeta().getPersistentDataContainer().get(this.cageIdKey, PersistentDataType.STRING)
         : null;
   }

   private void removeOneFromMainHand(Player var1) {
      ItemStack var2 = var1.getInventory().getItemInMainHand();
      if (var2.getAmount() <= 1) {
         var1.getInventory().setItemInMainHand(null);
      } else {
         var2.setAmount(var2.getAmount() - 1);
      }
   }

   private void giveOrDrop(Player var1, ItemStack var2) {
      HashMap<Integer, ItemStack> var3 = var1.getInventory().addItem(var2);
      var3.values().forEach(var1x -> var1.getWorld().dropItemNaturally(var1.getLocation(), var1x));
   }

   private boolean canFit(PlayerInventory var1, ItemStack var2) {
      if (var1.firstEmpty() >= 0) {
         return true;
      }

      for (ItemStack var6 : var1.getStorageContents()) {
         if (var6 != null && var6.isSimilar(var2) && var6.getAmount() + var2.getAmount() <= var6.getMaxStackSize()) {
            return true;
         }
      }

      return false;
   }

   private boolean cooldownReady(Player var1) {
      long var2 = System.currentTimeMillis();
      long var4 = this.interactionCooldown.getOrDefault(var1.getUniqueId(), 0L);
      if (var2 - var4 < 500L) {
         return false;
      }

      this.interactionCooldown.put(var1.getUniqueId(), var2);
      return true;
   }

   private int parseAmount(String[] var1, int var2, int var3, int var4, int var5) {
      if (var1.length <= var2) {
         return var3;
      }

      try {
         int var6 = Integer.parseInt(var1[var2]);
         return var6 >= var4 && var6 <= var5 ? var6 : -1;
      } catch (NumberFormatException var7) {
         return -1;
      }
   }

   private String displayType(EntityType var1) {
      return switch (var1.name()) {
         case "ALLAY" -> "悦灵";
         case "ARMADILLO" -> "犰狳";
         case "AXOLOTL" -> "美西螈";
         case "BEE" -> "蜜蜂";
         case "CAMEL" -> "骆驼";
         case "CAT" -> "猫";
         case "CHICKEN" -> "鸡";
         case "COD" -> "鳕鱼";
         case "COW" -> "牛";
         case "DONKEY" -> "驴";
         case "FOX" -> "狐狸";
         case "FROG" -> "青蛙";
         case "GOAT" -> "山羊";
         case "HAPPY_GHAST" -> "快乐恶魂";
         case "HORSE" -> "马";
         case "LLAMA" -> "羊驼";
         case "MOOSHROOM" -> "哞菇";
         case "MULE" -> "骡";
         case "OCELOT" -> "豹猫";
         case "PANDA" -> "熊猫";
         case "PARROT" -> "鹦鹉";
         case "PIG" -> "猪";
         case "PUFFERFISH" -> "河豚";
         case "RABBIT" -> "兔子";
         case "SALMON" -> "鲑鱼";
         case "SHEEP" -> "绵羊";
         case "SNIFFER" -> "嗅探兽";
         case "SNOW_GOLEM" -> "雪傀儡";
         case "SQUID" -> "鱿鱼";
         case "GLOW_SQUID" -> "发光鱿鱼";
         case "STRIDER" -> "炽足兽";
         case "TADPOLE" -> "蝌蚪";
         case "TROPICAL_FISH" -> "热带鱼";
         case "TURTLE" -> "海龟";
         case "WOLF" -> "狼";
         case "NAUTILUS" -> "鹦鹉螺";
         case "DOLPHIN" -> "海豚";
         case "POLAR_BEAR" -> "北极熊";
         default -> var1.getKey().getKey().replace('_', ' ');
      };
   }

   private UUID uuid(String var1) {
      try {
         return var1 == null ? null : UUID.fromString(var1);
      } catch (IllegalArgumentException var3) {
         return null;
      }
   }

   private String money(double var1) {
      return Math.rint(var1) == var1 ? Long.toString((long)var1) : String.format(Locale.ROOT, "%.2f", var1);
   }

   private void play(Player var1, Sound var2) {
      try {
         var1.playSound(var1.getLocation(), var2, 0.8F, 1.15F);
      } catch (Throwable var4) {
      }
   }
}
