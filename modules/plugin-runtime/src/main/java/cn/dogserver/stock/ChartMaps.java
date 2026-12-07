package cn.dogserver.stock;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.EditableMessages;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.ItemFrame;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapPalette;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

public final class ChartMaps implements Listener, AutoCloseable {
   private final DogServerCore core;
   private final Supplier<Market.State> state;
   private final long interval;
   private final NamespacedKey key;
   private final Map<UUID, String> selections = new HashMap<>();
   private final Map<UUID, Long> issued = new HashMap<>();
   private MapView view;
   private final ChartMaps.Renderer renderer = new ChartMaps.Renderer();
   private long cachedVersion = -1L;
   private long lastWarning;
   private final Map<String, byte[]> images = new HashMap<>();
   private final Map<Integer, Byte> palette = new HashMap<>();
   private boolean closed;
   private CuttingBoardBridge cuttingBoard;

   public ChartMaps(DogServerCore var1, Supplier<Market.State> var2, long var3) {
      this.core = var1;
      this.state = var2;
      this.interval = var3;
      this.key = new NamespacedKey(var1, "stock_chart_tool");
      this.installCuttingBoardGuard();
   }

   private boolean chart(ItemStack var1) {
      return isChart(var1, this.key);
   }

   static boolean isChart(ItemStack item, NamespacedKey key) {
      return item != null && item.getType() == Material.FILLED_MAP && item.hasItemMeta()
         && item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
   }

   private MapView map() {
      if (this.view != null) {
         return this.view;
      }

      Path var1 = this.core.getDataFolder().toPath().resolve("data/stock-market/chart-map.json");

      try {
         if (Files.exists(var1)) {
            JsonObject var2 = JsonParser.parseString(Files.readString(var1)).getAsJsonObject();
            MapView var3 = Bukkit.getMap(var2.get("id").getAsInt());
            if (var3 != null && var3.getWorld() != null && var3.getWorld().getUID().toString().equals(var2.get("world").getAsString())) {
               this.view = var3;
            }
         }

         if (this.view == null) {
            this.view = Bukkit.createMap(Bukkit.getWorlds().getFirst());
            JsonObject var5 = new JsonObject();
            var5.addProperty("id", this.view.getId());
            var5.addProperty("world", this.view.getWorld().getUID().toString());
            Files.createDirectories(var1.getParent());
            Path var7 = var1.resolveSibling("chart-map.json.tmp");
            Files.writeString(var7, var5.toString());
            Files.move(var7, var1, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
         }

         for (MapRenderer var8 : new ArrayList<>(this.view.getRenderers())) {
            this.view.removeRenderer(var8);
         }

         this.view.addRenderer(this.renderer);
         this.view.setTrackingPosition(false);
         this.view.setUnlimitedTracking(false);
         this.view.setLocked(true);
         return this.view;
      } catch (Exception var4) {
         this.view = null;
         throw new IllegalStateException(EditableMessages.text("走势图初始化失败，背包未改变", "stock-market.map-9591d595b5e1"), var4);
      }
   }

   public boolean show(Player var1, String var2, int var3) {
      if (!this.closed && var1.isOnline()) {
         Market.Company var4 = Market.company(this.state.get(), var2);
         var3 = var3 == 6 ? 6 : (var3 == 36 ? 36 : 96);
         int var5 = -1;
         ItemStack[] var6 = var1.getInventory().getStorageContents();

         for (int var7 = 0; var7 < Math.min(36, var6.length); var7++) {
            if (this.chart(var6[var7])) {
               var5 = var7;
               break;
            }
         }

         boolean var16 = var5 < 0;
         if (var16) {
            for (int var8 = 0; var8 < Math.min(36, var6.length); var8++) {
               if (var6[var8] == null || var6[var8].getType().isAir()) {
                  var5 = var8;
                  break;
               }
            }

            if (var5 < 0) {
               var1.sendMessage(EditableMessages.text("§e背包需要一个空位放行情图，现有物品未改变", "stock-market.show-efe923ccddb9"));
               return false;
            }

            if (System.currentTimeMillis() - this.issued.getOrDefault(var1.getUniqueId(), 0L) < 1000L) {
               return false;
            }
         }

         MapView var17;
         try {
            var17 = this.map();
         } catch (RuntimeException var14) {
            var1.sendMessage(EditableMessages.text("§e走势图暂不可用，股市交易不受影响", "stock-market.show-eb949f166321"));
            if (System.currentTimeMillis() - this.lastWarning > 300000L) {
               this.lastWarning = System.currentTimeMillis();
               Logger var10000 = this.core.getLogger();
               String var12 = var14.getMessage();
               var10000.warning(EditableMessages.format("stock-market.show-e6e23b37f55f", "[股市图表] {0}", new Object[]{var12}));
            }

            return false;
         }

         ItemStack var9 = new ItemStack(Material.FILLED_MAP);
         MapMeta var10 = (MapMeta)var9.getItemMeta();
         var10.setMapView(var17);
         String var13 = var4.name;
         var10.setDisplayName(EditableMessages.format("stock-market.show-dbc65bb401fd", "§6{0}，行情走势图", new Object[]{var13}));
         var10.setLore(List.of(EditableMessages.text("§7切换快捷栏收起，/stock 返回", "stock-market.show-f43beef3e4dd")));
         var10.getPersistentDataContainer().set(this.key, PersistentDataType.BYTE, (byte)1);
         var9.setItemMeta(var10);
         var1.closeInventory();
         ItemStack var11 = var1.getInventory().getItem(var5);
         if (var16 ? var11 == null || var11.getType().isAir() : this.chart(var11)) {
            this.selections.put(var1.getUniqueId(), var2 + ":" + var3);
            var1.getInventory().setItem(var5, var9);
            this.issued.put(var1.getUniqueId(), System.currentTimeMillis());
            this.renderer.drawn.remove(var1.getUniqueId());
            if (var5 < 9) {
               var1.getInventory().setHeldItemSlot(var5);
            }

            var1.sendMap(var17);
            if (var5 >= 9) {
               var1.sendMessage(EditableMessages.text("§e行情图已放入背包，请移到快捷栏查看", "stock-market.show-558adae0da65"));
            }

            return true;
         } else {
            var1.sendMessage(EditableMessages.text("§e背包已改变，请重新打开走势图", "stock-market.show-bfb35ec8bb6e"));
            return false;
         }
      } else {
         return false;
      }
   }

   public void clear(Player var1) {
      this.selections.remove(var1.getUniqueId());
      this.issued.remove(var1.getUniqueId());
      ItemStack[] var2 = var1.getInventory().getStorageContents();

      for (int var3 = 0; var3 < Math.min(36, var2.length); var3++) {
         if (this.chart(var2[var3])) {
            var1.getInventory().setItem(var3, null);
         }
      }

      if (this.chart(var1.getInventory().getItemInOffHand())) {
         var1.getInventory().setItemInOffHand(null);
      }

      if (this.chart(var1.getItemOnCursor())) {
         var1.setItemOnCursor(null);
      }
   }

   private byte[] pixels(String var1) {
      Market.State var2 = this.state.get();
      if (var2.bar != this.cachedVersion) {
         this.images.clear();
         this.cachedVersion = var2.bar;
      }

      return this.images.computeIfAbsent(var1, var2x -> {
         String[] var3 = var2x.split(":");
         Market.Company var4 = Market.company(var2, var3[0]);
         Chart.Image var5 = Chart.draw(var4.id, var4.history, var4.price, var4.dayOpen, this.interval, Integer.parseInt(var3[1]));
         byte[] var6 = new byte[16384];

         for (int var7 = 0; var7 < var6.length; var7++) {
            int var8 = var5.pixels()[var7];
            var6[var7] = this.palette.computeIfAbsent(var8, var0 -> MapPalette.matchColor(var0 >> 16 & 0xFF, var0 >> 8 & 0xFF, var0 & 0xFF));
         }

         return var6;
      });
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      this.clear(var1.getPlayer());
      this.renderer.drawn.remove(var1.getPlayer().getUniqueId());
   }

   @EventHandler
   public void join(PlayerJoinEvent var1) {
      this.clear(var1.getPlayer());
      this.renderer.drawn.remove(var1.getPlayer().getUniqueId());
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void held(PlayerItemHeldEvent var1) {
      if (!var1.isCancelled() && var1.getPreviousSlot() != var1.getNewSlot() && this.chart(var1.getPlayer().getInventory().getItem(var1.getPreviousSlot()))) {
         this.clear(var1.getPlayer());
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void swap(PlayerSwapHandItemsEvent var1) {
      if (this.chart(var1.getMainHandItem()) || this.chart(var1.getOffHandItem())) {
         var1.setCancelled(true);
         this.clear(var1.getPlayer());
      }
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void teleport(PlayerTeleportEvent var1) {
      if (var1.getTo() != null && !var1.getFrom().getWorld().equals(var1.getTo().getWorld())) {
         this.clear(var1.getPlayer());
      }
   }

   // PapersDelight can consume a held item either from Bukkit's block event or directly
   // from CraftEngine's custom block behavior. Guard both before either path can move it.
   @EventHandler(priority = EventPriority.LOWEST)
   public void useOnCuttingBoard(PlayerInteractEvent event) {
      CuttingBoardBridge bridge = this.cuttingBoard;
      if (bridge == null || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null
         || !this.chartInHand(event.getPlayer(), event.getItem())) return;
      try {
         Object state = bridge.blockState().invoke(null, event.getClickedBlock());
         if (state != null && bridge.board(bridge.value().invoke(bridge.owner().invoke(state)))) {
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(Event.Result.DENY);
         }
      } catch (ReflectiveOperationException error) {
         throw new IllegalStateException("Cannot identify the PapersDelight cutting board", error);
      }
   }

   private boolean chartInHand(Player player, ItemStack item) {
      // PapersDelight reads the main hand even when an off-hand interaction reaches the board.
      return isCuttingBoardChartInput(item, player.getInventory().getItemInMainHand(), this.key);
   }

   static boolean isCuttingBoardChartInput(ItemStack clicked, ItemStack mainHand, NamespacedKey key) {
      return isChart(clicked, key) || isChart(mainHand, key);
   }

   @EventHandler
   public void craftEngineEnabled(PluginEnableEvent event) {
      if ("CraftEngine".equals(event.getPlugin().getName())) this.installCuttingBoardGuard();
   }

   @EventHandler
   public void craftEngineDisabled(PluginDisableEvent event) {
      if ("CraftEngine".equals(event.getPlugin().getName())) this.removeCuttingBoardGuard();
   }

   private void installCuttingBoardGuard() {
      if (this.closed || this.cuttingBoard != null) return;
      Plugin engine = Bukkit.getPluginManager().getPlugin("CraftEngine");
      if (engine == null || !engine.isEnabled()) return;
      try {
         ClassLoader loader = engine.getClass().getClassLoader();
         String base = "net.momirealms.craftengine.";
         Class<? extends Event> eventType = Class.forName(base + "bukkit.api.event.CustomBlockInteractEvent", false, loader).asSubclass(Event.class);
         Class<?> api = Class.forName(base + "bukkit.api.CraftEngineBlocks", false, loader);
         Class<?> state = Class.forName(base + "core.block.ImmutableBlockState", false, loader);
         Class<?> holder = Class.forName(base + "core.registry.Holder", false, loader);
         Class<?> definition = Class.forName(base + "core.block.BlockDefinition", false, loader);
         Class<?> key = Class.forName(base + "core.util.Key", false, loader);
         CuttingBoardBridge bridge = new CuttingBoardBridge(new Listener() {},
            api.getMethod("getCustomBlockState", Block.class), state.getMethod("owner"),
            holder.getMethod("value"), definition.getMethod("id"), key.getMethod("namespace"), key.getMethod("value"));
         Method action = eventType.getMethod("action");
         Method item = eventType.getMethod("item"), block = eventType.getMethod("customBlock");
         Bukkit.getPluginManager().registerEvent(eventType, bridge.listener(), EventPriority.LOWEST, (listener, event) -> {
            if (this.closed || !(event instanceof PlayerEvent player) || !(event instanceof Cancellable cancellable)
               || cancellable.isCancelled()) return;
            try {
               if (!"RIGHT_CLICK".equals(String.valueOf(action.invoke(event)))) return;
               if (this.chartInHand(player.getPlayer(), (ItemStack)item.invoke(event)) && bridge.board(block.invoke(event))) {
                  cancellable.setCancelled(true);
               }
            } catch (ReflectiveOperationException error) {
               throw new org.bukkit.event.EventException(error);
            }
         }, this.core, true);
         this.cuttingBoard = bridge;
      } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
         this.core.getLogger().log(java.util.logging.Level.WARNING, "股市行情图的砧板保护未挂接", error);
      }
   }

   private void removeCuttingBoardGuard() {
      if (this.cuttingBoard != null) {
         HandlerList.unregisterAll(this.cuttingBoard.listener());
         this.cuttingBoard = null;
      }
   }

   private record CuttingBoardBridge(Listener listener, Method blockState, Method owner, Method value,
      Method id, Method namespace, Method path) {
      boolean board(Object definition) throws ReflectiveOperationException {
         if (definition == null) return false;
         Object key = this.id.invoke(definition);
         return key != null && "farmersdelight".equals(this.namespace.invoke(key))
            && "cutting_board".equals(this.path.invoke(key));
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void useOnItemFrame(PlayerInteractEntityEvent event) {
      this.guardItemFrame(event);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void useAtItemFrame(PlayerInteractAtEntityEvent event) {
      this.guardItemFrame(event);
   }

   private void guardItemFrame(PlayerInteractEntityEvent event) {
      // GlowItemFrame extends ItemFrame. Inspect only the event's hand, keeping an
      // ordinary map in the other hand usable. Neither event consumes the chart.
      if (event.getRightClicked() instanceof ItemFrame
         && this.chart(event.getPlayer().getInventory().getItem(event.getHand()))) {
         event.setCancelled(true);
      }
   }

   @EventHandler(ignoreCancelled = true)
   public void drop(PlayerDropItemEvent var1) {
      if (this.chart(var1.getItemDrop().getItemStack())) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(ignoreCancelled = true)
   public void click(InventoryClickEvent var1) {
      if (var1.getView().getTopInventory().getType() != InventoryType.CRAFTING) {
         boolean var2 = this.chart(var1.getCurrentItem())
            || this.chart(var1.getCursor())
            || var1.getHotbarButton() >= 0 && this.chart(var1.getWhoClicked().getInventory().getItem(var1.getHotbarButton()));
         if (var2) {
            var1.setCancelled(true);
         }
      }
   }

   @EventHandler(ignoreCancelled = true)
   public void drag(InventoryDragEvent var1) {
      if (this.chart(var1.getOldCursor())) {
         var1.setCancelled(true);
      }
   }

   @EventHandler
   public void death(PlayerDeathEvent var1) {
      var1.getDrops().removeIf(this::chart);
      this.clear(var1.getEntity());
      this.renderer.drawn.remove(var1.getEntity().getUniqueId());
   }

   @Override
   public void close() {
      this.closed = true;
      this.removeCuttingBoardGuard();

      for (Player var2 : Bukkit.getOnlinePlayers()) {
         this.clear(var2);
      }

      if (this.view != null) {
         this.view.removeRenderer(this.renderer);
      }

      this.images.clear();
      this.selections.clear();
      this.issued.clear();
      this.renderer.drawn.clear();
      HandlerList.unregisterAll(this);
   }

   private final class Renderer extends MapRenderer {
      final Map<UUID, String> drawn = new HashMap<>();

      Renderer() {
         super(true);
      }

      @Override
      public void render(MapView var1, MapCanvas var2, Player var3) {
         if (!ChartMaps.this.closed) {
            String var4 = ChartMaps.this.selections.getOrDefault(var3.getUniqueId(), "farm:96");
            String var5 = ChartMaps.this.state.get().bar + ":" + var4;
            if (!var5.equals(this.drawn.get(var3.getUniqueId()))) {
               byte[] var6 = ChartMaps.this.pixels(var4);

               for (int var7 = 0; var7 < 128; var7++) {
                  for (int var8 = 0; var8 < 128; var8++) {
                     var2.setPixel(var8, var7, var6[var7 * 128 + var8]);
                  }
               }

               this.drawn.put(var3.getUniqueId(), var5);
            }
         }
      }
   }
}
