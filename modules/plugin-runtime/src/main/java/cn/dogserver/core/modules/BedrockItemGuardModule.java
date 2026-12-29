package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.CoreKernel.Slot;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

public final class BedrockItemGuardModule extends AbstractModule implements Listener {
   private static final String PULSE_JOB_ID = "bedrock-item-guard:audit";
   private final Map<UUID, Long> lastNoticeAt = new HashMap<>();
   private String bypassPermission;
   private boolean notifyPlayer;
   private boolean logRemovals;
   private long noticeCooldownMillis;

   public BedrockItemGuardModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "bedrock-item-guard";
   }

   @Override
   public void enable() {
      YamlConfiguration var1 = this.plugin.configFiles().module("protection");
      String var2 = "bedrock-item-guard.";
      this.bypassPermission = var1.getString(var2 + "bypass-permission", "dogservercore.bedrock-item.bypass");
      this.notifyPlayer = var1.getBoolean(var2 + "notify-player", true);
      this.logRemovals = var1.getBoolean(var2 + "log-removals", true);
      this.noticeCooldownMillis = Math.max(1L, var1.getLong(var2 + "notice-cooldown-seconds", 10L)) * 1000L;
      long var3 = Math.max(20L, var1.getLong(var2 + "audit-interval-ticks", 100L));
      this.register(this);
      this.plugin
         .kernel()
         .onSecondGrid(this.id(), "bedrock-item-guard:audit", Slot.T0, var3, () -> this.plugin.getServer().getOnlinePlayers().forEach(var1x -> this.sanitize(var1x, "周期检查")));
      this.plugin.getServer().getOnlinePlayers().forEach(var1x -> this.sanitize(var1x, "模块启用"));
   }

   @Override
   public void disable() {
      this.unregister(this);
      this.plugin.kernel().cancel(this.id(), "bedrock-item-guard:audit");
      this.lastNoticeAt.clear();
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onPickup(EntityPickupItemEvent var1) {
      if (var1.getEntity() instanceof Player var2 && !this.bypasses(var2) && isBedrock(var1.getItem().getItemStack())) {
         var1.setCancelled(true);
         var1.getItem().remove();
         this.notifyRemoval(var2, var1.getItem().getItemStack().getAmount(), "拾取拦截");
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onClick(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2 && !this.bypasses(var2)) {
         boolean var4 = isBedrock(var1.getCurrentItem())
            || isBedrock(var1.getCursor())
            || var1.getHotbarButton() >= 0 && isBedrock(var2.getInventory().getItem(var1.getHotbarButton()));
         if (var4) {
            var1.setCancelled(true);
            this.sanitizeNextTick(var2, "背包操作");
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onDrag(InventoryDragEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2 && !this.bypasses(var2)) {
         if (isBedrock(var1.getOldCursor())) {
            var1.setCancelled(true);
            this.sanitizeNextTick(var2, "背包拖动");
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onDrop(PlayerDropItemEvent var1) {
      if (!this.bypasses(var1.getPlayer()) && isBedrock(var1.getItemDrop().getItemStack())) {
         int var2 = var1.getItemDrop().getItemStack().getAmount();
         var1.getItemDrop().remove();
         this.notifyRemoval(var1.getPlayer(), var2, "丢弃拦截");
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onPlace(BlockPlaceEvent var1) {
      if (!this.bypasses(var1.getPlayer()) && isBedrock(var1.getItemInHand())) {
         var1.setCancelled(true);
         this.sanitize(var1.getPlayer(), "放置拦截");
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onSwap(PlayerSwapHandItemsEvent var1) {
      if (!this.bypasses(var1.getPlayer()) && (isBedrock(var1.getMainHandItem()) || isBedrock(var1.getOffHandItem()))) {
         var1.setCancelled(true);
         this.sanitize(var1.getPlayer(), "副手交换");
      }
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent var1) {
      this.sanitizeNextTick(var1.getPlayer(), "进入服务器");
   }

   @EventHandler
   public void onRespawn(PlayerRespawnEvent var1) {
      this.sanitizeNextTick(var1.getPlayer(), "玩家复活");
   }

   @EventHandler
   public void onWorldChange(PlayerChangedWorldEvent var1) {
      this.sanitizeNextTick(var1.getPlayer(), "切换世界");
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      this.lastNoticeAt.remove(var1.getPlayer().getUniqueId());
   }

   @EventHandler
   public void onClose(InventoryCloseEvent var1) {
      if (var1.getPlayer() instanceof Player var2) {
         this.sanitize(var2, "关闭背包");
      }
   }

   private void sanitizeNextTick(Player var1, String var2) {
      this.plugin.getServer().getScheduler().runTask(this.plugin, () -> {
         if (var1.isOnline()) {
            this.sanitize(var1, var2);
         }
      });
   }

   private void sanitize(Player var1, String var2) {
      if (!this.bypasses(var1)) {
         int var3 = 0;
         PlayerInventory var4 = var1.getInventory();

         for (int var5 = 0; var5 < var4.getSize(); var5++) {
            ItemStack var6 = var4.getItem(var5);
            if (isBedrock(var6)) {
               var3 += var6.getAmount();
               var4.setItem(var5, null);
            }
         }

         ItemStack var7 = var1.getItemOnCursor();
         if (isBedrock(var7)) {
            var3 += var7.getAmount();
            var1.setItemOnCursor(null);
         }

         if (var3 > 0) {
            this.notifyRemoval(var1, var3, var2);
         }
      }
   }

   private void notifyRemoval(Player var1, int var2, String var3) {
      long var4 = System.currentTimeMillis();
      if (this.notifyPlayer && var4 - this.lastNoticeAt.getOrDefault(var1.getUniqueId(), 0L) >= this.noticeCooldownMillis) {
         this.lastNoticeAt.put(var1.getUniqueId(), var4);
         var1.sendMessage("§c普通玩家不能持有基岩，已从背包中清除。");
      }

      if (this.logRemovals) {
         this.plugin.getLogger().warning("[基岩物品保护] 已清除玩家 " + var1.getName() + " 的基岩 x" + var2 + "，来源=" + var3);
      }
   }

   private boolean bypasses(Player var1) {
      return this.bypassPermission != null && !this.bypassPermission.isBlank() && var1.hasPermission(this.bypassPermission);
   }

   private static boolean isBedrock(ItemStack var0) {
      return var0 != null && var0.getType() == Material.BEDROCK && var0.getAmount() > 0;
   }
}
