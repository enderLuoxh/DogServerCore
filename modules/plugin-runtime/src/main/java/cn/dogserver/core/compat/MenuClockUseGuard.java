package cn.dogserver.core.compat;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.ModuleTaskScope;
import com.fluxcraft.MiaoMenu.listeners.ClockInteractionListener;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.server.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import java.lang.reflect.Method;
import java.util.*;

/** Protect bound menu items before external block behaviours can consume them. */
public final class MenuClockUseGuard implements Listener, AutoCloseable {
    private static final Map<DogServerCore,MenuClockUseGuard> ACTIVE=new IdentityHashMap<>();
    private static final List<NamespacedKey> KEYS=List.of(
        new NamespacedKey("miaomenu","menu_clock"),
        new NamespacedKey("quickmenu","menu_clock"),
        new NamespacedKey("dogwarzone","menu_clock"));
    private final DogServerCore core;
    private final ModuleTaskScope tasks;
    private final Set<UUID> pending=new HashSet<>();
    private Listener customListener;
    private boolean closed;
    public static void start(DogServerCore core) {
        stop(core);MenuClockUseGuard guard=new MenuClockUseGuard(core);
        ACTIVE.put(core,guard);
    }
    public static void stop(DogServerCore core) {
        MenuClockUseGuard guard=ACTIVE.remove(core);if(guard!=null)guard.close();
    }
    public MenuClockUseGuard(DogServerCore core) {
        this.core=core;this.tasks=new ModuleTaskScope(core);
        Bukkit.getPluginManager().registerEvents(this,core);
        installCustom();
    }
    public static boolean bound(ItemStack item) {
        if(item==null || item.getType()!=Material.CLOCK || !item.hasItemMeta())return false;
        var data=item.getItemMeta().getPersistentDataContainer();
        for(NamespacedKey key:KEYS)if(data.has(key,PersistentDataType.BYTE))return true;
        return false;
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void use(PlayerInteractEvent event) {
        if(closed || event.getAction()!=Action.RIGHT_CLICK_BLOCK)return;
        boolean held=event.getHand()!=null && bound(event.getPlayer().getInventory().getItem(event.getHand()));
        if(!bound(event.getItem()) && !held)return;
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
        // Our existing menu listener receives cancelled events and retains its cooldown.
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void entity(PlayerInteractEntityEvent event) {
        if(!closed && bound(event.getPlayer().getInventory().getItem(event.getHand())))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void entityAt(PlayerInteractAtEntityEvent event){entity(event);}
    @EventHandler(priority=EventPriority.LOWEST)
    public void spawn(ItemSpawnEvent event){if(!closed && bound(event.getEntity().getItemStack()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST)
    public void pickup(InventoryPickupItemEvent event){if(!closed && bound(event.getItem().getItemStack()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST)
    public void move(InventoryMoveItemEvent event){if(!closed && bound(event.getItem()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST)
    public void click(InventoryClickEvent event) {
        if(closed || !(event.getWhoClicked() instanceof Player player))return;
        Inventory top=event.getView().getTopInventory();
        if(top.getType()==InventoryType.CRAFTING || top.getType()==InventoryType.CREATIVE)return;
        boolean topSlot=event.getRawSlot()>=0 && event.getRawSlot()<top.getSize();
        boolean denied=topSlot && (bound(event.getCursor()) || bound(event.getCurrentItem()));
        if(event.isShiftClick() && event.getClickedInventory() instanceof PlayerInventory && bound(event.getCurrentItem()))denied=true;
        if(topSlot && event.getHotbarButton()>=0 && bound(player.getInventory().getItem(event.getHotbarButton())))denied=true;
        if(topSlot && event.getClick()==ClickType.SWAP_OFFHAND && bound(player.getInventory().getItemInOffHand()))denied=true;
        if(denied)event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void drag(InventoryDragEvent event) {
        if(!closed && bound(event.getOldCursor()) && event.getRawSlots().stream().anyMatch(slot->slot>=0 && slot<event.getView().getTopInventory().getSize()))event.setCancelled(true);
    }
    @EventHandler public void enable(PluginEnableEvent event){if(event.getPlugin().getName().equals("CraftEngine"))installCustom();}
    @EventHandler public void disable(PluginDisableEvent event){if(event.getPlugin().getName().equals("CraftEngine"))removeCustom();}
    private void installCustom() {
        Plugin engine=Bukkit.getPluginManager().getPlugin("CraftEngine");
        if(closed || customListener!=null || engine==null || !engine.isEnabled())return;
        try {
            Class<? extends Event> type=Class.forName("net.momirealms.craftengine.bukkit.api.event.CustomBlockInteractEvent",true,engine.getClass().getClassLoader()).asSubclass(Event.class);
            Method item=type.getMethod("item"),action=type.getMethod("action"),hand=type.getMethod("hand");
            Listener listener=new Listener(){};
            Bukkit.getPluginManager().registerEvent(type,listener,EventPriority.LOWEST,(ignored,event)->{
                try{custom(event,item,action,hand);}
                catch(ReflectiveOperationException error){throw new org.bukkit.event.EventException(error);}
            },core,false);
            customListener=listener;
        } catch(ReflectiveOperationException | LinkageError | RuntimeException error) {
            core.getLogger().warning("菜单钟自定义方块保护未挂接，原版交互保护保留："+error.getClass().getSimpleName());
        }
    }
    /** Stable public CE event accessors only; also exercised by the isolated event fixture. */
    public void custom(Event event,Method item,Method action,Method hand)throws ReflectiveOperationException {
        if(closed || !(event instanceof PlayerEvent playerEvent) || !(event instanceof Cancellable cancelled)
                || !"RIGHT_CLICK".equals(String.valueOf(action.invoke(event))))return;
        String handName=String.valueOf(hand.invoke(event));
        EquipmentSlot slot="OFF_HAND".equals(handName)?EquipmentSlot.OFF_HAND:EquipmentSlot.HAND;
        if(!bound((ItemStack)item.invoke(event)) && !bound(playerEvent.getPlayer().getInventory().getItem(slot)))return;
        cancelled.setCancelled(true);
        if("MAIN_HAND".equals(handName))openExistingMenu(playerEvent.getPlayer());
    }
    private void openExistingMenu(Player player) {
        UUID id=player.getUniqueId();
        if(!pending.add(id))return;
        tasks.next(()->{
            pending.remove(id);
            if(closed || !player.isOnline() || Bukkit.getPlayer(id)!=player || !bound(player.getInventory().getItemInMainHand()))return;
            PlayerInteractEvent synthetic=new PlayerInteractEvent(player,Action.RIGHT_CLICK_AIR,
                player.getInventory().getItemInMainHand(),null,org.bukkit.block.BlockFace.SELF,EquipmentSlot.HAND);
            for(var registration:PlayerInteractEvent.getHandlerList().getRegisteredListeners()) {
                if(registration.getPlugin()==core && registration.getListener() instanceof ClockInteractionListener listener) {
                    listener.onInteract(synthetic);break;
                }
            }
        });
    }
    private void removeCustom(){if(customListener!=null){HandlerList.unregisterAll(customListener);customListener=null;}}
    @Override public void close(){closed=true;tasks.close();pending.clear();removeCustom();HandlerList.unregisterAll(this);}
}
