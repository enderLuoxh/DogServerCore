package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.performance.HopperPositions;
import cn.dogserver.core.ui.BedrockButtonIcons;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Hopper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.floodgate.api.FloodgateApi;

public final class ChunkHopperModule extends AbstractModule implements Listener {
   private final Map<ChunkHopperModule.Key, Chunk> active = new LinkedHashMap<>();
   private final ArrayDeque<ChunkHopperModule.Key> rotation = new ArrayDeque<>();
   private final Map<ChunkHopperModule.Key, Integer> cursors = new HashMap<>();
   private NamespacedKey position;
   private NamespacedKey target;
   private NamespacedKey owner;
   private NamespacedKey identity;
   private Map<String, String> names = Map.of();
   private final Map<ChunkHopperModule.Key, Integer> turns = new HashMap<>();
   private final Map<UUID, String> sessionBlocks = new HashMap<>();
   private final ConcurrentLinkedQueue<Runnable> uiJobs = new ConcurrentLinkedQueue<>();
   private final Map<UUID, UUID> sessions = new HashMap<>();
   private boolean live;

   public ChunkHopperModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "chunk-hopper";
   }

   @Override
   public void enable() {
      this.position = new NamespacedKey(this.plugin, "chunk_hopper_position");
      this.target = new NamespacedKey(this.plugin, "chunk_hopper_target");
      this.owner = new NamespacedKey(this.plugin, "chunk_hopper_owner");
      this.identity = new NamespacedKey(this.plugin, "chunk_hopper_identity");

      try (InputStream var1 = this.plugin.getResource("chunk-hopper-zh_cn.json")) {
         if (var1 != null) {
            this.names = new Gson().fromJson(new InputStreamReader(var1, StandardCharsets.UTF_8), (new TypeToken<Map<String, String>>() {}).getType());
         }
      } catch (Exception var9) {
      }

      this.live = true;
      this.register(this);

      for (World var2 : Bukkit.getWorlds()) {
         for (Chunk var6 : var2.getLoadedChunks()) {
            this.track(var6);
         }
      }

      this.plugin.kernel().onSecondGrid(this.id(), this.id(), 20L, this::pulse);
   }

   @Override
   public void disable() {
      this.live = false;
      this.uiJobs.clear();
      this.sessions.clear();
      this.sessionBlocks.clear();
      this.turns.clear();
      this.plugin.kernel().cancel(this.id(), this.id());
      this.active.clear();
      this.rotation.clear();
      this.cursors.clear();
   }

   private ChunkHopperModule.Key key(Chunk var1) {
      return new ChunkHopperModule.Key(var1.getWorld().getUID(), var1.getX(), var1.getZ());
   }

   private void track(Chunk var1) {
      if (var1.getPersistentDataContainer().has(this.position, PersistentDataType.INTEGER_ARRAY)) {
         ChunkHopperModule.Key var2 = this.key(var1);
         if (this.active.put(var2, var1) == null) {
            this.rotation.add(var2);
         }
      }
   }

   private static boolean named(Hopper var0) {
      return "区块漏斗".equals(ChatColor.stripColor(var0.getCustomName()));
   }

   private List<Hopper> hoppers(Chunk var1) {
      int[] var2 = var1.getPersistentDataContainer().get(this.position, PersistentDataType.INTEGER_ARRAY);
      ArrayList<org.bukkit.block.Hopper> var3 = new ArrayList();
      if (var2 == null) {
         return var3;
      }

      for (byte var4 = 0; var4 + 2 < var2.length && var3.size() < 8; var4 += 3) {
         int var5 = var2[var4];
         int var6 = var2[var4 + 1];
         int var7 = var2[var4 + 2];
         if (var5 >> 4 == var1.getX() && var7 >> 4 == var1.getZ() && var6 >= var1.getWorld().getMinHeight() && var6 < var1.getWorld().getMaxHeight()) {
            Block var8 = var1.getWorld().getBlockAt(var5, var6, var7);
            if (var8.getType() == Material.HOPPER
               && var8.getState(false) instanceof Hopper var9
               && named(var9)
               && var3.stream().noneMatch(var1x -> var1x.getLocation().equals(var9.getLocation()))) {
               var3.add(var9);
            }
         }
      }

      return var3;
   }

   private void savePositions(Chunk var1, List<Hopper> var2) {
      HopperPositions.save(var1, var2, this.position);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void place(BlockPlaceEvent var1) {
      if (var1.getBlockPlaced().getType() == Material.HOPPER
         && var1.getItemInHand().hasItemMeta()
         && "区块漏斗".equals(ChatColor.stripColor(var1.getItemInHand().getItemMeta().getDisplayName()))) {
         Chunk var2 = var1.getBlockPlaced().getChunk();
         if (this.hoppers(var2).stream().filter(var1x -> !var1x.getLocation().equals(var1.getBlockPlaced().getLocation())).count() >= 8L) {
            var1.setCancelled(true);
            var1.getPlayer().sendMessage("§c每个区块最多放置8个区块漏斗。");
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void placed(BlockPlaceEvent var1) {
      if (var1.getBlockPlaced().getType() == Material.HOPPER) {
         if (var1.getBlockPlaced().getState(false) instanceof Hopper var2 && named(var2)) {
            Chunk var7 = var2.getChunk();
            List<org.bukkit.block.Hopper> var4 = this.hoppers(var7);
            if (var4.stream().noneMatch(var1x -> var1x.getLocation().equals(var2.getLocation()))) {
               var4.add(var2);
            }

            this.savePositions(var7, var4);
            var2.getPersistentDataContainer().set(this.identity, PersistentDataType.STRING, UUID.randomUUID().toString());
            var2.getPersistentDataContainer().set(this.target, PersistentDataType.STRING, "NONE");
            var2.getPersistentDataContainer().set(this.owner, PersistentDataType.STRING, var1.getPlayer().getUniqueId().toString());
            var2.update();
            this.track(var7);
            Player var5 = var1.getPlayer();
            Location var6 = var2.getLocation();
            if (this.uiJobs.size() < 256) {
               this.uiJobs.add(() -> this.open(var5, var6));
            }
         }
      }
   }

   @EventHandler
   public void load(ChunkLoadEvent var1) {
      this.track(var1.getChunk());
   }

   @EventHandler
   public void unload(ChunkUnloadEvent var1) {
      ChunkHopperModule.Key var2 = this.key(var1.getChunk());
      this.active.remove(var2);
      this.rotation.remove(var2);
      this.cursors.remove(var2);
      this.turns.remove(var2);
   }

   @EventHandler
   public void worldUnload(WorldUnloadEvent var1) {
      this.active.keySet().removeIf(var1x -> var1x.world.equals(var1.getWorld().getUID()));
      this.rotation.removeIf(var1x -> var1x.world.equals(var1.getWorld().getUID()));
      this.cursors.keySet().removeIf(var1x -> var1x.world.equals(var1.getWorld().getUID()));
      this.turns.keySet().removeIf(var1x -> var1x.world.equals(var1.getWorld().getUID()));
   }

   Entity[] collectibleEntities(Chunk chunk, List<Hopper> hoppers, long deadline) {
      if (!chunk.isEntitiesLoaded() || !hasCollector(hoppers) || System.nanoTime() >= deadline) return null;
      return chunk.getEntities();
   }

   private boolean hasCollector(List<Hopper> hoppers) {
      for (Hopper hopper : hoppers) {
         if (!"NONE".equals(hopper.getPersistentDataContainer().getOrDefault(this.target, PersistentDataType.STRING, "ALL"))
            && hopper.getBlockData() instanceof org.bukkit.block.data.type.Hopper state && state.isEnabled()) return true;
      }
      return false;
   }

   private void pulse() {
      for (int var1 = 0; var1 < 32; var1++) {
         Runnable var2 = this.uiJobs.poll();
         if (var2 == null) {
            break;
         }

         var2.run();
      }

      long var24 = System.nanoTime() + 2000000L;
      int var3 = Math.min(this.rotation.size(), 32);
      int var4 = 0;

      while (var3-- > 0 && var4 < 256 && System.nanoTime() < var24) {
         ChunkHopperModule.Key var5 = this.rotation.poll();
         if (var5 == null) {
            break;
         }

         Chunk var6 = this.active.get(var5);
         if (var6 != null) {
            if (!var6.isLoaded()) {
               this.active.remove(var5);
               this.cursors.remove(var5);
               this.turns.remove(var5);
            } else {
               List<Hopper> var7 = this.hoppers(var6);
               if (var7.isEmpty()) {
                  this.savePositions(var6, var7);
                  this.active.remove(var5);
                  this.cursors.remove(var5);
                  this.turns.remove(var5);
               } else {
                  this.savePositions(var6, var7);
                  this.rotation.add(var5);
                  // getEntities materializes the entire chunk. Avoid it when collection is impossible.
                  Entity[] var8 = collectibleEntities(var6, var7, var24);
                  if (var8 == null) continue;
                  int var9 = this.cursors.getOrDefault(var5, 0);

                  int var10;
                  for (var10 = 0; var10 < var8.length; var10++) {
                     var4++;
                     if (var4 > 256 || var10 > 0 && System.nanoTime() >= var24) {
                        break;
                     }

                     if (var8[(int)(((long)var9 + var10) % var8.length)] instanceof Item var12
                        && var12.isValid()
                        && !var12.isDead()
                        && var12.getWorld().equals(var6.getWorld())
                        && var12.getLocation().getBlockX() >> 4 == var6.getX()
                        && var12.getLocation().getBlockZ() >> 4 == var6.getZ()) {
                        int var13 = Math.floorMod(this.turns.getOrDefault(var5, 0), var7.size());

                        for (int var14 = 0; var14 < var7.size(); var14++) {
                           Hopper var15 = (Hopper)var7.get((var13 + var14) % var7.size());
                           String var16 = var15.getPersistentDataContainer().getOrDefault(this.target, PersistentDataType.STRING, "ALL");
                           if (!var16.equals("NONE")
                              && (var16.equals("ALL") || var16.equals(var12.getItemStack().getType().name()))
                              && var15.getBlockData() instanceof org.bukkit.block.data.type.Hopper var17
                              && var17.isEnabled()) {
                              Inventory var25 = var15.getInventory();
                              InventoryPickupItemEvent var19 = new InventoryPickupItemEvent(var25, var12);
                              Bukkit.getPluginManager().callEvent(var19);
                              if (!var19.isCancelled() && var12.isValid() && var15.getBlock().getType() == Material.HOPPER) {
                                 ItemStack var20 = var12.getItemStack().clone();
                                 int var21 = var20.getAmount();
                                 HashMap<Integer, ItemStack> var22 = var25.addItem(var20.clone());
                                 int var23 = var22.values().stream().mapToInt(ItemStack::getAmount).sum();
                                 if (var23 < var21) {
                                    this.turns.put(var5, (var13 + var14 + 1) % var7.size());
                                 }

                                 if (var23 == 0) {
                                    var12.remove();
                                    break;
                                 }

                                 if (var23 < var21) {
                                    var20.setAmount(var23);
                                    var12.setItemStack(var20);
                                    break;
                                 }
                              }
                           }
                        }
                     }
                  }

                  this.cursors.put(var5, var8.length == 0 ? 0 : (int)(((long)var9 + var10) % var8.length));
               }
            }
         }
      }
   }

   private Hopper editable(Player var1, Location var2) {
      if (this.live
         && var1.isOnline()
         && var1.getWorld().equals(var2.getWorld())
         && !(var1.getLocation().distanceSquared(var2) > 64.0)
         && var2.getWorld().isChunkLoaded(var2.getBlockX() >> 4, var2.getBlockZ() >> 4)
         && var2.getBlock().getType() == Material.HOPPER) {
         Hopper var3 = (Hopper)var2.getBlock().getState(false);
         String var4 = var3.getPersistentDataContainer().get(this.owner, PersistentDataType.STRING);
         return !named(var3) || var4 != null && !var4.equals(var1.getUniqueId().toString()) && !var1.isOp() ? null : var3;
      } else {
         return null;
      }
   }

   private void open(Player var1, Location var2) {
      Hopper var3 = this.editable(var1, var2);
      if (var3 != null) {
         String var4 = var3.getPersistentDataContainer().get(this.identity, PersistentDataType.STRING);
         if (var4 == null) {
            var4 = UUID.randomUUID().toString();
            var3.getPersistentDataContainer().set(this.identity, PersistentDataType.STRING, var4);
            var3.update();
         }

         this.sessionBlocks.put(var1.getUniqueId(), var4);
         LinkedHashMap<Material, Integer> var5 = new LinkedHashMap();

         for (ItemStack var9 : var1.getInventory().getStorageContents()) {
            if (var9 != null && !var9.getType().isAir()) {
               var5.merge(var9.getType(), var9.getAmount(), Integer::sum);
            }
         }

         List var10 = (List) (var5.entrySet().stream().map(var0 -> new ChunkHopperModule.Choice((Material)var0.getKey(), (Integer)var0.getValue())).toList());
         UUID var11 = UUID.randomUUID();
         this.sessions.put(var1.getUniqueId(), var11);
         this.show(var1, var2, var10, 0, var11);
      }
   }

   private String label(Material var1) {
      return this.names.getOrDefault(var1.translationKey(), var1.name());
   }

   private void choose(Player var1, Location var2, UUID var3, String var4) {
      if (var3.equals(this.sessions.get(var1.getUniqueId()))) {
         Hopper var5 = this.editable(var1, var2);
         if (var5 != null
            && Objects.equals(this.sessionBlocks.get(var1.getUniqueId()), var5.getPersistentDataContainer().get(this.identity, PersistentDataType.STRING))) {
            var5.getPersistentDataContainer().set(this.target, PersistentDataType.STRING, var4);
            var5.update();
            this.sessions.remove(var1.getUniqueId());
            var1.sendMessage("§a区块漏斗已设置：" + (var4.equals("ALL") ? "收集全部" : (var4.equals("NONE") ? "暂停收集" : this.label(Material.valueOf(var4)))));
         }
      }
   }

   private void show(Player var1, Location var2, List<ChunkHopperModule.Choice> var3, int var4, UUID var5) {
      if (this.live && var5.equals(this.sessions.get(var1.getUniqueId())) && this.editable(var1, var2) != null) {
         int var6 = Math.max(1, (var3.size() + 35) / 36);
         var4 = Math.max(0, Math.min(var4, var6 - 1));
         int var7 = var4;
         int var8 = var4 * 36;
         int var9 = Math.min(var8 + 36, var3.size());

         try {
            if (FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId())) {
               Builder var10 = SimpleForm.builder()
                  .title("区块漏斗 · 选择目标 " + (var4 + 1) + "/" + var6)
                  .content("选择背包中的物品种类，不消耗物品。关闭界面保留现有设置；新漏斗未设置时暂停。\n空手蹲下点击可重新设置。");

               for (int var11 = var8; var11 < var9; var11++) {
                  ChunkHopperModule.Choice var12 = (ChunkHopperModule.Choice)var3.get(var11);
                  BedrockButtonIcons.button(var10, this.label(var12.material) + " ×" + var12.count);
               }

               int var18 = var9 - var8;
               BedrockButtonIcons.button(BedrockButtonIcons.button(var10, "收集全部"), "暂停收集");
               if (var4 > 0) {
                  BedrockButtonIcons.button(var10, "上一页");
               }

               if (var4 + 1 < var6) {
                  BedrockButtonIcons.button(var10, "下一页");
               }

               var10.validResultHandler(var9x -> {
                  int var10x = var9x.clickedButtonId();
                  if (var10x >= 0 && var10x < var18 + 2 + (var7 > 0 ? 1 : 0) + (var7 + 1 < var6 ? 1 : 0)) {
                     if (this.uiJobs.size() < 256) {
                        this.uiJobs.add(() -> {
                           if (var10x < var18) {
                              this.choose(var1, var2, var5, ((ChunkHopperModule.Choice)var3.get(var8 + var10x)).material.name());
                           } else if (var10x == var18) {
                              this.choose(var1, var2, var5, "ALL");
                           } else if (var10x == var18 + 1) {
                              this.choose(var1, var2, var5, "NONE");
                           } else if (var10x == var18 + 2 && var7 > 0) {
                              this.show(var1, var2, var3, var7 - 1, var5);
                           } else {
                              this.show(var1, var2, var3, var7 + 1, var5);
                           }
                        });
                     }
                  }
               });
               if (FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var10)) {
                  return;
               }
            }
         } catch (NoClassDefFoundError | IllegalStateException var15) {
         }

         ChunkHopperModule.Menu var17 = new ChunkHopperModule.Menu(var1, var2, var3, var4, var5);
         var17.inventory = Bukkit.createInventory(var17, 54, "区块漏斗 · 选择目标 " + (var4 + 1) + "/" + var6);

         for (int var19 = var8; var19 < var9; var19++) {
            ChunkHopperModule.Choice var20 = (ChunkHopperModule.Choice)var3.get(var19);
            ItemStack var13 = new ItemStack(var20.material);
            ItemMeta var14 = var13.getItemMeta();
            var14.setLore(List.of("§7背包数量：" + var20.count, "§a点击选择，不消耗物品"));
            var13.setItemMeta(var14);
            var17.inventory.setItem(var19 - var8, var13);
         }

         this.button(var17, 45, Material.HOPPER, "§a收集全部");
         this.button(var17, 49, Material.BARRIER, "§c暂停收集");
         if (var4 > 0) {
            this.button(var17, 48, Material.ARROW, "§e上一页");
         }

         if (var4 + 1 < var6) {
            this.button(var17, 50, Material.ARROW, "§e下一页");
         }

         var1.openInventory(var17.inventory);
      }
   }

   private void button(ChunkHopperModule.Menu var1, int var2, Material var3, String var4) {
      ItemStack var5 = new ItemStack(var3);
      ItemMeta var6 = var5.getItemMeta();
      var6.setDisplayName(var4);
      var5.setItemMeta(var6);
      var1.inventory.setItem(var2, var5);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void interact(PlayerInteractEvent var1) {
      if (var1.getHand() == EquipmentSlot.HAND
         && var1.getAction() == Action.RIGHT_CLICK_BLOCK
         && var1.getPlayer().isSneaking()
         && var1.getPlayer().getInventory().getItemInMainHand().getType().isAir()
         && var1.getClickedBlock() != null
         && var1.getClickedBlock().getType() == Material.HOPPER) {
         Location var2 = var1.getClickedBlock().getLocation();
         if (this.editable(var1.getPlayer(), var2) != null) {
            var1.setCancelled(true);
            if (this.uiJobs.size() < 256) {
               this.uiJobs.add(() -> this.open(var1.getPlayer(), var2));
            }
         }
      }
   }

   @EventHandler
   public void click(InventoryClickEvent var1) {
      if (var1.getView().getTopInventory().getHolder(false) instanceof ChunkHopperModule.Menu var2) {
         var1.setCancelled(true);
         if (var1.getWhoClicked() instanceof Player var6 && var2.player.equals(var6.getUniqueId())) {
            int var7 = var1.getRawSlot();
            int var5 = var2.page * 36 + var7;
            if (var7 >= 0 && var7 < 36 && var5 < var2.choices.size()) {
               this.choose(var6, var2.location, var2.session, var2.choices.get(var5).material.name());
               var6.closeInventory();
            } else if (var7 == 45 || var7 == 49) {
               this.choose(var6, var2.location, var2.session, var7 == 45 ? "ALL" : "NONE");
               var6.closeInventory();
            } else if (var7 == 48 && var2.page > 0) {
               this.show(var6, var2.location, var2.choices, var2.page - 1, var2.session);
            } else if (var7 == 50 && (var2.page + 1) * 36 < var2.choices.size()) {
               this.show(var6, var2.location, var2.choices, var2.page + 1, var2.session);
            }
         }
      }
   }

   @EventHandler
   public void drag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder(false) instanceof ChunkHopperModule.Menu) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void nativePickup(InventoryPickupItemEvent var1) {
      if (var1.getInventory().getHolder(false) instanceof Hopper var2 && named(var2)) {
         String var4 = var2.getPersistentDataContainer().getOrDefault(this.target, PersistentDataType.STRING, "ALL");
         if (var4.equals("NONE") || !var4.equals("ALL") && !var4.equals(var1.getItem().getItemStack().getType().name())) {
            var1.setCancelled(true);
         }
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      this.sessions.remove(var1.getPlayer().getUniqueId());
      this.sessionBlocks.remove(var1.getPlayer().getUniqueId());
   }

   private record Choice(Material material, int count) {
   }

   private record Key(UUID world, int x, int z) {
   }

   private final class Menu implements InventoryHolder {
      final UUID player;
      final UUID session;
      final Location location;
      final List<ChunkHopperModule.Choice> choices;
      final int page;
      Inventory inventory;

      Menu(Player nullx, Location nullxx, List<ChunkHopperModule.Choice> nullxxx, int nullxxxx, UUID nullxxxxx) {
         this.player = nullx.getUniqueId();
         this.location = nullxx;
         this.choices = nullxxx;
         this.page = nullxxxx;
         this.session = nullxxxxx;
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }
}
