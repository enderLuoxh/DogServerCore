package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.CoreKernel.Slot;
import cn.dogserver.core.compat.MenuClockUseGuard;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

public final class MenuClockModule extends AbstractModule implements Listener {
   private NamespacedKey clockKey;
   private NamespacedKey legacyClockKey;
   private NamespacedKey warzoneClockKey;
   private final Map<UUID, Map<Integer, ItemStack>> hiddenClocks = new HashMap<>();
   private final Map<UUID, Long> inventoryFullWarningAt = new HashMap<>();
   private final Map<UUID, Long> worldChangeSuppressedUntil = new HashMap<>();
   private final Map<UUID, Long> clockGivenNoticeAt = new HashMap<>();
   private static final String PULSE_JOB_ID = "menu-clock:audit";

   public MenuClockModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "menu-clock";
   }

   @Override
   public void enable() {
      MenuClockUseGuard.start(super.plugin);
      this.clockKey = new NamespacedKey("miaomenu", "menu_clock");
      this.legacyClockKey = new NamespacedKey("quickmenu", "menu_clock");
      this.warzoneClockKey = new NamespacedKey("dogwarzone", "menu_clock");
      this.register(this);

      for (Player var2 : this.plugin.getServer().getOnlinePlayers()) {
         this.plugin.getServer().getScheduler().runTaskLater(this.plugin, () -> this.ensureClock(var2), 20L);
      }

      long var3 = Math.max(40L, this.plugin.getConfig().getLong("menu-clock.audit-interval-ticks", 100L));
      this.plugin.kernel().onSecondGrid(this.id(), "menu-clock:audit", Slot.T5, var3, () -> {
         for (Player var2x : this.plugin.getServer().getOnlinePlayers()) {
            this.ensureClock(var2x);
         }
      });
   }

   @Override
   public void disable() {
      MenuClockUseGuard.stop(super.plugin);
      this.unregister(this);
      this.plugin.kernel().cancel(this.id(), "menu-clock:audit");

      for (Player var2 : this.plugin.getServer().getOnlinePlayers()) {
         this.restoreHiddenClocks(var2);
      }

      this.hiddenClocks.clear();
      this.inventoryFullWarningAt.clear();
      this.worldChangeSuppressedUntil.clear();
      this.clockGivenNoticeAt.clear();
   }

   public boolean execute(CommandSender var1) {
      var1.sendMessage("出售物品请打开服务器商店，使用出售物品功能。");
      return true;
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent var1) {
      this.plugin.getServer().getScheduler().runTaskLater(this.plugin, () -> this.ensureClock(var1.getPlayer()), 20L);
   }

   @EventHandler
   public void onRespawn(PlayerRespawnEvent var1) {
      this.plugin.getServer().getScheduler().runTaskLater(this.plugin, () -> this.ensureClock(var1.getPlayer()), 5L);
   }

   @EventHandler
   public void onWorldChanged(PlayerChangedWorldEvent var1) {
      Player var2 = var1.getPlayer();
      World destination = var2.getWorld();
      boolean enteringActivity = isActivityWorld(destination);
      boolean var3 = this.excludedWorld(var1.getFrom()) || this.excludedWorld(destination);
      if (enteringActivity) {
         this.removeActivityMenuClocks(var2);
         // Run once again after inventory/world transition hooks have restored the destination inventory.
         this.plugin.getServer().getScheduler().runTask(this.plugin, () -> this.ensureClock(var2));
      }
      if (var3) {
         this.worldChangeSuppressedUntil.put(var2.getUniqueId(), System.currentTimeMillis() + 4000L);
      }

      this.plugin.getServer().getScheduler().runTaskLater(this.plugin, () -> this.ensureClock(var2), var3 ? 80L : 5L);
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      UUID var2 = var1.getPlayer().getUniqueId();
      this.hiddenClocks.remove(var2);
      this.inventoryFullWarningAt.remove(var2);
      this.worldChangeSuppressedUntil.remove(var2);
      this.clockGivenNoticeAt.remove(var2);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onDrop(PlayerDropItemEvent var1) {
      if (this.isMenuClock(var1.getItemDrop().getItemStack())) {
         var1.setCancelled(true);
         this.plugin.language().send(var1.getPlayer(), "menu-clock.no-drop");
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onDeath(PlayerDeathEvent var1) {
      var1.getDrops().removeIf(this::isMenuClock);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onClick(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var3) {
         int var4 = var1.getView().getTopInventory().getSize();
         boolean var5 = var1.getRawSlot() >= 0 && var1.getRawSlot() < var4;
         boolean var6 = var1.getView().getTopInventory().getType() != InventoryType.CRAFTING;
         if (var5 && this.isMenuClock(var1.getCursor())) {
            this.deny(var1, var3);
         } else if (var6 && var1.isShiftClick() && var1.getClickedInventory() instanceof PlayerInventory && this.isMenuClock(var1.getCurrentItem())) {
            this.deny(var1, var3);
         } else if (var5 && var1.getHotbarButton() >= 0 && this.isMenuClock(var3.getInventory().getItem(var1.getHotbarButton()))) {
            this.deny(var1, var3);
         } else if (var5 && this.isMenuClock(var1.getCurrentItem())) {
            this.deny(var1, var3);
         }
      }
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void protectShopGui(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2) {
         String var4 = ChatColor.stripColor(var1.getView().getTitle());
         if (var4 != null && (var4.contains("出售物品") || var4.toLowerCase(Locale.ROOT).contains("sell"))) {
            this.temporarilyHideClocks(var2);
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onDrag(InventoryDragEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2 && this.isMenuClock(var1.getOldCursor())) {
         int var4 = var1.getView().getTopInventory().getSize();
         if (var1.getRawSlots().stream().anyMatch(var1x -> var1x < var4)) {
            var1.setCancelled(true);
            this.plugin.language().send(var2, "menu-clock.no-container");
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onHopper(InventoryMoveItemEvent var1) {
      if (this.isMenuClock(var1.getItem())) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onEntityInteract(PlayerInteractEntityEvent var1) {
      if (this.isMenuClock(var1.getPlayer().getInventory().getItem(var1.getHand()))) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onSell(PlayerCommandPreprocessEvent var1) {
      String var2 = var1.getMessage().substring(1).toLowerCase(Locale.ROOT);
      boolean var3 = var2.equals("sell")
         || var2.startsWith("sell ")
         || var2.equals("economyshop:sell")
         || var2.startsWith("economyshop:sell ")
         || var2.equals("essentials:sell hand")
         || var2.startsWith("essentials:sell hand ");
      if (var3 && !var2.contains(" all") && this.isMenuClock(var1.getPlayer().getInventory().getItemInMainHand())) {
         var1.setCancelled(true);
         this.plugin.language().send(var1.getPlayer(), "menu-clock.no-sell");
      } else if (var2.equals("sell all") || var2.startsWith("sell all ") || var2.equals("economyshop:sell all") || var2.startsWith("economyshop:sell all ")) {
         this.temporarilyHideClocks(var1.getPlayer());
      }
   }

   private void temporarilyHideClocks(Player var1) {
      if (!this.hiddenClocks.containsKey(var1.getUniqueId())) {
         HashMap var2 = new HashMap();
         ItemStack[] var3 = var1.getInventory().getContents();

         for (int var4 = 0; var4 < var3.length; var4++) {
            if (this.isMenuClock(var3[var4])) {
               var2.put(var4, var3[var4].clone());
               var1.getInventory().setItem(var4, null);
            }
         }

         if (!var2.isEmpty()) {
            this.hiddenClocks.put(var1.getUniqueId(), var2);
            this.plugin.getServer().getScheduler().runTask(this.plugin, () -> this.restoreHiddenClocks(var1));
         }
      }
   }

   private void restoreHiddenClocks(Player var1) {
      Map<Integer, ItemStack> var2 = this.hiddenClocks.remove(var1.getUniqueId());
      if (var2 != null && var1.isOnline()) {
         if (!this.excludedWorld(var1.getWorld()) && !this.plugin.warzone().hasActiveSession(var1)) {
            var2.forEach((var1x, var2x) -> {
               ItemStack var3 = (ItemStack) (var1.getInventory().getItem(var1x));
               if (var3 != null && !var3.getType().isAir()) {
                  var1.getInventory().addItem(var2x).values().forEach(var1xx -> var1.getWorld().dropItemNaturally(var1.getLocation(), var1xx));
               } else {
                  var1.getInventory().setItem(var1x, var2x);
               }
            });
         }
      }
   }

   private void deny(InventoryClickEvent var1, Player var2) {
      var1.setCancelled(true);
      this.plugin.language().send(var2, "menu-clock.no-container");
   }

   private void ensureClock(Player var1) {
      if (var1.isOnline() && isActivityWorld(var1.getWorld())) {
         this.removeActivityMenuClocks(var1);
         return;
      }
      if (var1.isOnline() && !this.hiddenClocks.containsKey(var1.getUniqueId())) {
         if (!this.excludedWorld(var1.getWorld()) && !this.plugin.warzone().hasActiveSession(var1) && !this.hasWarzoneClock(var1)) {
            if (System.currentTimeMillis() >= this.worldChangeSuppressedUntil.getOrDefault(var1.getUniqueId(), 0L)) {
               this.removeLegacyClock(var1);
               if (this.excludedWorld(var1.getWorld())) {
                  this.removeCoreClocks(var1);
               } else if (!this.deduplicateAndHasClock(var1)) {
                  ItemStack var2 = new ItemStack(Material.CLOCK);
                  ItemMeta var3 = var2.getItemMeta();
                  var3.setDisplayName(this.color("&6大黑狗菜单 &7(右键打开)"));
                  var3.addEnchant(Enchantment.UNBREAKING, 1, true);
                  var3.addItemFlags(ItemFlag.HIDE_ENCHANTS);
                  var3.getPersistentDataContainer().set(this.clockKey, PersistentDataType.BYTE, (byte)1);
                  var2.setItemMeta(var3);
                  if (var1.getInventory().firstEmpty() < 0) {
                     long var4 = System.currentTimeMillis();
                     if (var4 - this.inventoryFullWarningAt.getOrDefault(var1.getUniqueId(), 0L) >= 60000L) {
                        this.inventoryFullWarningAt.put(var1.getUniqueId(), var4);
                        this.plugin.language().send(var1, "menu-clock.inventory-full");
                     }
                  } else {
                     var1.getInventory().addItem(var2);
                     this.inventoryFullWarningAt.remove(var1.getUniqueId());
                     if (!this.clockGivenNoticeAt.containsKey(var1.getUniqueId())) {
                        this.clockGivenNoticeAt.put(var1.getUniqueId(), System.currentTimeMillis());
                        this.plugin.language().send(var1, "menu-clock.given");
                     }
                  }
               }
            }
         } else {
            this.removeLegacyClock(var1);
            this.removeCoreClocks(var1);
         }
      }
   }

   private boolean excludedWorld(World world) {
      return isActivityWorld(world)
         || this.plugin.warzone().isWarzoneWorld(world)
         || this.plugin.getConfig().getStringList("menu-clock.excluded-worlds").stream()
            .anyMatch(name -> name.equalsIgnoreCase(world.getName()));
   }

   private static boolean isActivityWorld(World world) {
      return isActivityWorldId(world.getName()) || isActivityWorldId(world.getKey().getKey());
   }

   static boolean isActivityWorldId(String id) {
      if (id == null) return false;
      String path = id.toLowerCase(Locale.ROOT);
      int namespace = path.indexOf(':');
      if (namespace >= 0) path = path.substring(namespace + 1);
      return path.startsWith("dog_saturday_") || path.startsWith("dogarena_room_") || path.startsWith("dogbedwars_room_");
   }

   private void removeActivityMenuClocks(Player player) {
      this.removeLegacyClock(player);
      this.removeCoreClocks(player);
      ItemStack cursor = player.getItemOnCursor();
      if (this.isMenuClock(cursor) || this.isLegacyClock(cursor)) {
         player.setItemOnCursor(null);
      }
   }

   private boolean hasWarzoneClock(Player var1) {
      for (ItemStack var5 : var1.getInventory().getContents()) {
         if (var5 != null
            && var5.getType() == Material.CLOCK
            && var5.hasItemMeta()
            && var5.getItemMeta().getPersistentDataContainer().has(this.warzoneClockKey, PersistentDataType.BYTE)) {
            return true;
         }
      }

      return false;
   }

   private boolean deduplicateAndHasClock(Player var1) {
      ItemStack var2 = var1.getItemOnCursor();
      boolean var3 = this.isMenuClock(var2);
      if (var3 && var2.getAmount() != 1) {
         ItemStack var4 = var2.clone();
         var4.setAmount(1);
         var1.setItemOnCursor(var4);
      }

      ItemStack[] var7 = var1.getInventory().getContents();

      for (int var5 = 0; var5 < var7.length; var5++) {
         if (this.isMenuClock(var7[var5])) {
            if (var3) {
               var1.getInventory().setItem(var5, null);
            } else {
               var3 = true;
               if (var7[var5].getAmount() != 1) {
                  ItemStack var6 = var7[var5].clone();
                  var6.setAmount(1);
                  var1.getInventory().setItem(var5, var6);
               }
            }
         }
      }

      return var3;
   }

   private void removeCoreClocks(Player var1) {
      ItemStack[] var2 = var1.getInventory().getContents();

      for (int var3 = 0; var3 < var2.length; var3++) {
         if (this.isMenuClock(var2[var3])) {
            var1.getInventory().setItem(var3, null);
         }
      }
   }

   private void removeLegacyClock(Player var1) {
      ItemStack[] var2 = var1.getInventory().getContents();

      for (int var3 = 0; var3 < var2.length; var3++) {
         if (this.isLegacyClock(var2[var3])) {
            var1.getInventory().setItem(var3, null);
         }
      }
   }

   private boolean isLegacyClock(ItemStack item) {
      return item != null && item.getType() == Material.CLOCK && item.hasItemMeta()
         && item.getItemMeta().getPersistentDataContainer().has(this.legacyClockKey, PersistentDataType.BYTE);
   }

   private boolean isMenuClock(ItemStack var1) {
      return var1 != null
         && var1.getType() == Material.CLOCK
         && var1.hasItemMeta()
         && var1.getItemMeta().getPersistentDataContainer().has(this.clockKey, PersistentDataType.BYTE);
   }

   private String color(String var1) {
      return ChatColor.translateAlternateColorCodes('&', var1);
   }
}
