package com.fluxcraft.MiaoMenu.listeners;

import com.fluxcraft.MiaoMenu.managers.MenuClockManager;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

public final class ClockInteractionListener implements Listener {
   private static final long OPEN_COOLDOWN_MILLIS = 1200L;
   private static final long HELD_SLOT_STABLE_MILLIS = 250L;
   private static final long RECENT_BLOCK_PLACE_GUARD_MILLIS = 350L;
   private final MenuClockManager clockManager;
   private final Map<UUID, Long> lastOpenAt = new HashMap<>();
   private final Map<UUID, Long> lastHeldSlotChangeAt = new HashMap<>();
   private final Map<UUID, Long> lastBlockPlaceAt = new HashMap<>();

   public ClockInteractionListener(MenuClockManager var1) {
      this.clockManager = var1;
   }

   @EventHandler
   public void onInteract(PlayerInteractEvent var1) {
      Action var2 = var1.getAction();
      if (var2 == Action.RIGHT_CLICK_AIR || var2 == Action.RIGHT_CLICK_BLOCK) {
         if (var1.getHand() == EquipmentSlot.HAND) {
            ItemStack var3 = var1.getItem();
            if (var3 != null && this.clockManager.isMenuClock(var3)) {
               var1.setCancelled(true);
               UUID var4 = var1.getPlayer().getUniqueId();
               long var5 = System.currentTimeMillis();
               long var7 = this.lastHeldSlotChangeAt.getOrDefault(var4, 0L);
               long var9 = this.lastBlockPlaceAt.getOrDefault(var4, 0L);
               if (var5 - var7 >= 250L && var5 - var9 >= 350L) {
                  if (this.clockManager.isMenuClock(var1.getPlayer().getInventory().getItemInMainHand())) {
                     long var11 = this.lastOpenAt.getOrDefault(var4, 0L);
                     if (var5 - var11 >= 1200L) {
                        this.lastOpenAt.put(var4, var5);
                        this.clockManager.openMenuWithClock(var1.getPlayer());
                     }
                  }
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onHeldSlotChange(PlayerItemHeldEvent var1) {
      if (var1.getPreviousSlot() != var1.getNewSlot()) {
         this.lastHeldSlotChangeAt.put(var1.getPlayer().getUniqueId(), System.currentTimeMillis());
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onBlockPlace(BlockPlaceEvent var1) {
      this.lastBlockPlaceAt.put(var1.getPlayer().getUniqueId(), System.currentTimeMillis());
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      UUID var2 = var1.getPlayer().getUniqueId();
      this.lastOpenAt.remove(var2);
      this.lastHeldSlotChangeAt.remove(var2);
      this.lastBlockPlaceAt.remove(var2);
   }
}
