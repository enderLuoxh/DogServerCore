package cn.dogserver.playershop;

import com.ghostchu.quickshop.api.event.general.ShopSignUpdateEvent;
import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import io.papermc.paper.event.packet.PlayerChunkUnloadEvent;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataType;

final class JavaShopSignRenderOptimizer implements Listener {
   private static final int ENTER_DISTANCE = 5;
   private static final int EXIT_DISTANCE = 6;
   private final DogPlayerShopBridge owner;
   private final NamespacedKey fullRenderingKey;
   private final Set<String> excludedWorlds = new HashSet<>();
   private final Map<JavaShopSignRenderOptimizer.ChunkKey, Set<JavaShopSignRenderOptimizer.SignKey>> signIndex = new HashMap<>();
   private final Map<UUID, Set<JavaShopSignRenderOptimizer.SignKey>> visible = new HashMap<>();
   private final Map<UUID, Player> pending = new HashMap<>();
   private boolean enabled;
   private boolean active;
   private int generation;

   JavaShopSignRenderOptimizer(DogPlayerShopBridge var1) {
      this.owner = var1;
      this.fullRenderingKey = new NamespacedKey(var1, "signs_full_rendering");
   }

   void enable() {
      this.active = true;
      this.loadSettings();
      this.owner.getServer().getPluginManager().registerEvents(this, this.owner);
      this.refreshPlayers();
   }

   void reload() {
      this.generation++;
      this.restorePlayers();
      this.loadSettings();
      this.refreshPlayers();
   }

   void disable() {
      this.active = false;
      this.generation++;
      HandlerList.unregisterAll(this);
      this.restorePlayers();
      this.enabled = false;
   }

   boolean isFullRendering(Player var1) {
      return Byte.valueOf((byte)1).equals(var1.getPersistentDataContainer().get(this.fullRenderingKey, PersistentDataType.BYTE));
   }

   boolean setFullRendering(Player var1, boolean var2) {
      if (var2) {
         var1.getPersistentDataContainer().set(this.fullRenderingKey, PersistentDataType.BYTE, (byte)1);
      } else {
         var1.getPersistentDataContainer().remove(this.fullRenderingKey);
      }

      this.visible.remove(var1.getUniqueId());
      if (this.shouldOptimize(var1.getWorld())) {
         this.refreshPlayer(var1, var2);
      }

      return true;
   }

   boolean toggleRenderingMode(Player var1) {
      boolean var2 = !this.isFullRendering(var1);
      this.setFullRendering(var1, var2);
      return var2;
   }

   private void loadSettings() {
      String var1 = "java-sign-rendering";
      FileConfiguration var2 = this.owner.getConfig();
      this.enabled = var2.getBoolean(var1 + ".enabled", true);
      this.excludedWorlds.clear();
      var2.getStringList(var1 + ".excluded-worlds").forEach(var1x -> this.excludedWorlds.add(var1x.toLowerCase(Locale.ROOT)));
   }

   private boolean shouldOptimize(World var1) {
      return this.enabled && !this.excludedWorlds.contains(var1.getName().toLowerCase(Locale.ROOT));
   }

   private boolean nearbyMode(Player var1) {
      return this.shouldOptimize(var1.getWorld()) && !this.isFullRendering(var1);
   }

   private void later(long var1, Runnable var3) {
      int var4 = this.generation;
      Bukkit.getScheduler().runTaskLater(this.owner, () -> {
         if (this.active && var4 == this.generation) {
            var3.run();
         }
      }, var1);
   }

   @EventHandler
   public void onChunkSent(PlayerChunkLoadEvent var1) {
      Player var2 = var1.getPlayer();
      Chunk var3 = var1.getChunk();
      if (this.nearbyMode(var2)) {
         this.later(1L, () -> {
            if (var2.isOnline() && var2.getWorld().equals(var3.getWorld()) && this.nearbyMode(var2) && var3.isLoaded() && var2.isChunkSent(var3)) {
               this.refreshChunk(var2, var3, false);
            }
         });
      }
   }

   @EventHandler
   public void onPlayerChunkUnload(PlayerChunkUnloadEvent var1) {
      var var2 = this.visible.get(var1.getPlayer().getUniqueId());
      if (var2 != null) {
         JavaShopSignRenderOptimizer.ChunkKey var3 = JavaShopSignRenderOptimizer.ChunkKey.of(var1.getChunk());
         var2.removeIf(var1x -> var1x.chunk().equals(var3));
      }
   }

   @EventHandler
   public void onChunkUnload(ChunkUnloadEvent var1) {
      JavaShopSignRenderOptimizer.ChunkKey var2 = JavaShopSignRenderOptimizer.ChunkKey.of(var1.getChunk());
      this.signIndex.remove(var2);
      this.visible.values().forEach(var1x -> var1x.removeIf(var1xx -> var1xx.chunk().equals(var2)));
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent var1) {
      Player var2 = var1.getPlayer();
      this.reset(var2);
      this.refreshLater(var2, 20L);
      this.later(40L, () -> {
         if (var2.isOnline() && this.nearbyMode(var2)) {
            var2.sendMessage("§6[告示牌] §a默认低性能模式，5格内显示告示牌文字。\n§7可在个人设置切换高性能模式，高性能模式进服不再提示。");
         }
      });
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      this.reset(var1.getPlayer());
   }

   @EventHandler
   public void onWorldChange(PlayerChangedWorldEvent var1) {
      this.reset(var1.getPlayer());
      this.refreshLater(var1.getPlayer(), 5L);
   }

   private void reset(Player var1) {
      this.visible.remove(var1.getUniqueId());
      this.pending.remove(var1.getUniqueId());
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onMove(PlayerMoveEvent var1) {
      if (var1.hasChangedPosition()) {
         this.queueReconcile(var1.getPlayer());
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onTeleport(PlayerTeleportEvent var1) {
      this.queueReconcile(var1.getPlayer());
   }

   private void queueReconcile(Player var1) {
      if (this.nearbyMode(var1) && this.pending.putIfAbsent(var1.getUniqueId(), var1) == null) {
         this.later(3L, () -> {
            if (this.pending.remove(var1.getUniqueId(), var1) && var1.isOnline() && this.nearbyMode(var1)) {
               this.reconcile(var1);
            }
         });
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onSignPlaced(BlockPlaceEvent var1) {
      Block var2 = var1.getBlockPlaced();
      if (Tag.ALL_SIGNS.isTagged(var2.getType()) || Tag.ALL_HANGING_SIGNS.isTagged(var2.getType())) {
         this.refreshSignLater(var2.getLocation());
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onSignChanged(SignChangeEvent var1) {
      this.refreshSignLater(var1.getBlock().getLocation());
   }

   @EventHandler(priority = EventPriority.MONITOR)
   public void onQuickShopSignUpdated(ShopSignUpdateEvent var1) {
      this.refreshSignLater(var1.getSign().getLocation());
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onSignBroken(BlockBreakEvent var1) {
      if (var1.getBlock().getState() instanceof Sign var2) {
         JavaShopSignRenderOptimizer.SignKey var5 = JavaShopSignRenderOptimizer.SignKey.of(var2.getLocation());
         Set var4 = this.signIndex.get(var5.chunk());
         if (var4 != null) {
            var4.remove(var5);
         }

         this.visible.values().forEach(var1x -> var1x.remove(var5));
      }
   }

   private void refreshSignLater(Location var1) {
      World var2 = var1.getWorld();
      if (this.shouldOptimize(var2)) {
         JavaShopSignRenderOptimizer.SignKey var3 = JavaShopSignRenderOptimizer.SignKey.of(var1);
         this.later(1L, () -> {
            if (this.readSign(var2, var3) instanceof Sign var3x) {
               Set var7 = this.signIndex.get(var3.chunk());
               if (var7 != null) {
                  var7.add(var3);
               }

               for (Player var6 : var2.getPlayers()) {
                  if (var6.isChunkSent(var3.chunk().packed()) && this.nearbyMode(var6)) {
                     this.send(var6, var3x, this.evaluate(var6.getUniqueId(), var6.getLocation(), var3));
                  }
               }
            }
         });
      }
   }

   private void refreshLater(Player var1, long var2) {
      this.later(var2, () -> {
         if (var1.isOnline() && this.nearbyMode(var1)) {
            this.refreshPlayer(var1, false);
         }
      });
   }

   private void refreshPlayers() {
      for (Player var2 : Bukkit.getOnlinePlayers()) {
         this.refreshLater(var2, 1L);
      }
   }

   private void restorePlayers() {
      if (this.enabled) {
         for (Player var2 : Bukkit.getOnlinePlayers()) {
            if (this.nearbyMode(var2)) {
               this.refreshPlayer(var2, true);
            }
         }
      }

      this.pending.clear();
      this.visible.clear();
      this.signIndex.clear();
   }

   private void refreshPlayer(Player var1, boolean var2) {
      World var3 = var1.getWorld();

      for (Chunk var5 : var1.getSentChunks()) {
         if (var3.equals(var5.getWorld()) && var5.isLoaded()) {
            this.refreshChunk(var1, var5, var2);
         }
      }
   }

   private Set<JavaShopSignRenderOptimizer.SignKey> index(Chunk var1) {
      return this.signIndex
         .computeIfAbsent(
            JavaShopSignRenderOptimizer.ChunkKey.of(var1),
            var1x -> {
               HashSet var2 = new HashSet();

               for (BlockState var4 : var1.getTileEntities(
                  var0x -> Tag.ALL_SIGNS.isTagged(var0x.getType()) || Tag.ALL_HANGING_SIGNS.isTagged(var0x.getType()), true
               )) {
                  if (var4 instanceof Sign) {
                     var2.add(JavaShopSignRenderOptimizer.SignKey.of(var4.getLocation()));
                  }
               }

               return var2;
            }
         );
   }

   private void refreshChunk(Player var1, Chunk var2, boolean var3) {
      Location var4 = var1.getLocation();

      for (JavaShopSignRenderOptimizer.SignKey var6 : this.index(var2)) {
         if (this.readSign(var2.getWorld(), var6) instanceof Sign var7) {
            this.send(var1, var7, var3 || this.evaluate(var1.getUniqueId(), var4, var6));
         }
      }
   }

   private boolean evaluate(UUID var1, Location var2, JavaShopSignRenderOptimizer.SignKey var3) {
      Set var4 = this.visible.get(var1);
      boolean var5 = shouldShow(var2.getX(), var2.getY(), var2.getZ(), var3.x(), var3.y(), var3.z(), var4 != null && var4.contains(var3));
      if (var5) {
         this.visible.computeIfAbsent(var1, var0 -> new HashSet<>()).add(var3);
      } else if (var4 != null) {
         var4.remove(var3);
         if (var4.isEmpty()) {
            this.visible.remove(var1);
         }
      }

      return var5;
   }

   static boolean shouldShow(double var0, double var2, double var4, int var6, int var7, int var8, boolean var9) {
      double var10 = var0 - (var6 + 0.5);
      double var12 = var2 - (var7 + 0.5);
      double var14 = var4 - (var8 + 0.5);
      int var16 = var9 ? EXIT_DISTANCE : ENTER_DISTANCE;
      return var10 * var10 + var12 * var12 + var14 * var14 <= var16 * var16;
   }

   private void reconcile(Player var1) {
      UUID var2 = var1.getUniqueId();
      World var3 = var1.getWorld();
      UUID var4 = var3.getUID();
      Location var5 = var1.getLocation();
      Set var6 = this.visible.computeIfAbsent(var2, var0 -> new HashSet<>());
      HashSet var7 = new HashSet();
      int var8 = var5.getBlockX() - EXIT_DISTANCE >> 4;
      int var9 = var5.getBlockX() + EXIT_DISTANCE >> 4;
      int var10 = var5.getBlockZ() - EXIT_DISTANCE >> 4;
      int var11 = var5.getBlockZ() + EXIT_DISTANCE >> 4;

      for (int var12 = var8; var12 <= var9; var12++) {
         for (int var13 = var10; var13 <= var11; var13++) {
            JavaShopSignRenderOptimizer.ChunkKey var14 = new JavaShopSignRenderOptimizer.ChunkKey(var4, var12, var13);
            if (var1.isChunkSent(var14.packed()) && var3.isChunkLoaded(var12, var13)) {
               Set var15 = this.signIndex.get(var14);
               if (var15 != null) {
                  for (JavaShopSignRenderOptimizer.SignKey var17 : (java.lang.Iterable<JavaShopSignRenderOptimizer.SignKey>) var15) {
                     boolean var18 = var6.contains(var17);
                     if (shouldShow(var5.getX(), var5.getY(), var5.getZ(), var17.x(), var17.y(), var17.z(), var18)) {
                        if (var18) {
                           var7.add(var17);
                        } else if (this.readSign(var3, var17) instanceof Sign var19) {
                           this.send(var1, var19, true);
                           var7.add(var17);
                        }
                     }
                  }
               }
            }
         }
      }

      for (JavaShopSignRenderOptimizer.SignKey var22 : (java.lang.Iterable<JavaShopSignRenderOptimizer.SignKey>) var6) {
         if (!var7.contains(var22)
            && var22.chunk().world().equals(var4)
            && var1.isChunkSent(var22.chunk().packed())
            && this.readSign(var3, var22) instanceof Sign var23) {
            this.send(var1, var23, false);
         }
      }

      if (var7.isEmpty()) {
         this.visible.remove(var2);
      } else {
         this.visible.put(var2, var7);
      }
   }

   private BlockState readSign(World var1, JavaShopSignRenderOptimizer.SignKey var2) {
      return !var1.isChunkLoaded(var2.chunk().x(), var2.chunk().z()) ? null : var1.getBlockAt(var2.x(), var2.y(), var2.z()).getState();
   }

   private void send(Player var1, Sign var2, boolean var3) {
      if (var3) {
         var1.sendBlockUpdate(var2.getLocation(), var2);
      } else {
         SignRenderSnapshots.blank(var1, var2);
      }
   }

   private record ChunkKey(UUID world, int x, int z) {
      static JavaShopSignRenderOptimizer.ChunkKey of(Chunk var0) {
         return new JavaShopSignRenderOptimizer.ChunkKey(var0.getWorld().getUID(), var0.getX(), var0.getZ());
      }

      long packed() {
         return Chunk.getChunkKey(this.x, this.z);
      }
   }

   private record SignKey(JavaShopSignRenderOptimizer.ChunkKey chunk, int x, int y, int z) {
      static JavaShopSignRenderOptimizer.SignKey of(Location var0) {
         return new JavaShopSignRenderOptimizer.SignKey(
            new JavaShopSignRenderOptimizer.ChunkKey(var0.getWorld().getUID(), var0.getBlockX() >> 4, var0.getBlockZ() >> 4),
            var0.getBlockX(),
            var0.getBlockY(),
            var0.getBlockZ()
         );
      }
   }
}
