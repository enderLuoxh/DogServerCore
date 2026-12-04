import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.compat.MenuClockUseGuard;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.*;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import java.lang.reflect.*;
import java.util.*;

public final class MenuClockGuardTest {
    static int checks;
    static void ok(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    public static final class Custom extends PlayerEvent implements Cancellable {
        static final HandlerList HANDLERS=new HandlerList();
        ItemStack item;boolean cancelled;String action="RIGHT_CLICK",hand="MAIN_HAND";
        Custom(Player p,ItemStack item){super(p);this.item=item;}
        public ItemStack item(){return item;}public String action(){return action;}public String hand(){return hand;}
        public boolean isCancelled(){return cancelled;}public void setCancelled(boolean value){cancelled=value;}
        public HandlerList getHandlers(){return HANDLERS;}public static HandlerList getHandlerList(){return HANDLERS;}
    }
    static ItemStack menu(String namespace){ItemStack item=new ItemStack(Material.CLOCK);item.editMeta(meta->meta.getPersistentDataContainer().set(new NamespacedKey(namespace,"menu_clock"),PersistentDataType.BYTE,(byte)1));return item;}
    public static void run(CoreProbe probe,DogServerCore core,Player player)throws Exception {
        Field field=MenuClockUseGuard.class.getDeclaredField("ACTIVE");field.setAccessible(true);
        MenuClockUseGuard guard=(MenuClockUseGuard)((Map<?,?>)field.get(null)).get(core);
        ok(guard!=null&&core.module("menu-clock").isEnabled(),"guard installed by menu-clock module lifecycle");
        ItemStack[] saved=probe.bag.clone();ItemStack savedOffhand=probe.offhand;
        try {
            for(String ns:List.of("miaomenu","quickmenu","dogwarzone")) {
                ItemStack bound=menu(ns);ok(MenuClockUseGuard.bound(bound),"bound menu recognized: "+ns);
                for(EquipmentSlot hand:List.of(EquipmentSlot.HAND,EquipmentSlot.OFF_HAND)) {
                    var event=new PlayerInteractEvent(player,Action.RIGHT_CLICK_BLOCK,bound,player.getWorld().getBlockAt(0,80,0),BlockFace.UP,hand);
                    Bukkit.getPluginManager().callEvent(event);
                    ok(event.useInteractedBlock()==Event.Result.DENY&&event.useItemInHand()==Event.Result.DENY,"block use denied in both hands");
                }
                Custom event=new Custom(player,bound);
                guard.custom(event,Custom.class.getMethod("item"),Custom.class.getMethod("action"),Custom.class.getMethod("hand"));
                ok(event.isCancelled(),"custom block behaviour denied for tagged menu");
                event=new Custom(player,bound);event.hand="OFF_HAND";
                guard.custom(event,Custom.class.getMethod("item"),Custom.class.getMethod("action"),Custom.class.getMethod("hand"));
                ok(event.isCancelled(),"custom offhand behaviour denied");
            }
            ItemStack ordinary=new ItemStack(Material.CLOCK);ordinary.editMeta(meta->meta.setDisplayName("大黑狗菜单"));
            ok(!MenuClockUseGuard.bound(ordinary),"renaming an ordinary clock never binds it");
            var normal=new PlayerInteractEvent(player,Action.RIGHT_CLICK_BLOCK,ordinary,player.getWorld().getBlockAt(0,80,0),BlockFace.UP,EquipmentSlot.HAND);
            guard.use(normal);ok(normal.useItemInHand()!=Event.Result.DENY,"ordinary clock use remains allowed");
            Custom custom=new Custom(player,ordinary);guard.custom(custom,Custom.class.getMethod("item"),Custom.class.getMethod("action"),Custom.class.getMethod("hand"));ok(!custom.isCancelled(),"ordinary custom-block ingredients unaffected");
            var left=new PlayerInteractEvent(player,Action.LEFT_CLICK_BLOCK,menu("miaomenu"),player.getWorld().getBlockAt(0,80,0),BlockFace.UP,EquipmentSlot.HAND);
            guard.use(left);ok(left.useItemInHand()!=Event.Result.DENY,"left clicks preserved");
            ItemStack[] dropped={menu("miaomenu")};
            Item item=(Item)Proxy.newProxyInstance(MenuClockGuardTest.class.getClassLoader(),new Class[]{Item.class},(p,m,a)->switch(m.getName()){
                case "getItemStack"->dropped[0];case "getWorld"->player.getWorld();case "getLocation"->player.getLocation();default->probe.defaultValue(m.getReturnType());});
            Inventory hopper=Bukkit.createInventory(null,InventoryType.HOPPER);
            var spawn=new ItemSpawnEvent(item);Bukkit.getPluginManager().callEvent(spawn);ok(spawn.isCancelled(),"external World.dropItem cannot spawn a bound menu");
            var pickup=new InventoryPickupItemEvent(hopper,item);Bukkit.getPluginManager().callEvent(pickup);ok(pickup.isCancelled(),"hopper cannot absorb an existing bound drop");
            var move=new InventoryMoveItemEvent(hopper,dropped[0],Bukkit.createInventory(null,9),true);Bukkit.getPluginManager().callEvent(move);ok(move.isCancelled(),"hopper transfer of bound item denied");
            dropped[0]=ordinary;spawn=new ItemSpawnEvent(item);Bukkit.getPluginManager().callEvent(spawn);ok(!spawn.isCancelled(),"ordinary clock drops preserved");
            pickup=new InventoryPickupItemEvent(hopper,item);Bukkit.getPluginManager().callEvent(pickup);ok(!pickup.isCancelled(),"ordinary clock hopper pickup preserved");
            ItemStack[] cursor={null};
            InventoryView view=(InventoryView)Proxy.newProxyInstance(MenuClockGuardTest.class.getClassLoader(),new Class[]{InventoryView.class},(p,m,a)->switch(m.getName()){
                case "getTopInventory"->hopper;case "getBottomInventory"->player.getInventory();case "getPlayer"->player;case "getType"->InventoryType.HOPPER;
                case "getCursor"->cursor[0];case "getItem"->((int)a[0]<5?hopper.getItem((int)a[0]):probe.bag[(int)a[0]-5]);
                case "getInventory"->(int)a[0]<5?hopper:player.getInventory();case "convertSlot"->(int)a[0]<5?(int)a[0]:(int)a[0]-5;
                default->probe.defaultValue(m.getReturnType());});
            probe.offhand=menu("miaomenu");var click=new InventoryClickEvent(view,InventoryType.SlotType.CONTAINER,0,ClickType.SWAP_OFFHAND,InventoryAction.HOTBAR_SWAP);
            Bukkit.getPluginManager().callEvent(click);ok(click.isCancelled(),"offhand swap into hopper denied");
            probe.bag[1]=menu("miaomenu");click=new InventoryClickEvent(view,InventoryType.SlotType.CONTAINER,0,ClickType.NUMBER_KEY,InventoryAction.HOTBAR_SWAP,1);
            Bukkit.getPluginManager().callEvent(click);ok(click.isCancelled(),"number-key swap into hopper denied");
            cursor[0]=menu("miaomenu");click=new InventoryClickEvent(view,InventoryType.SlotType.CONTAINER,0,ClickType.LEFT,InventoryAction.PLACE_ALL);
            Bukkit.getPluginManager().callEvent(click);ok(click.isCancelled(),"cursor placement into hopper denied");
            cursor[0]=null;click=new InventoryClickEvent(view,InventoryType.SlotType.CONTAINER,6,ClickType.SHIFT_LEFT,InventoryAction.MOVE_TO_OTHER_INVENTORY);
            Bukkit.getPluginManager().callEvent(click);ok(click.isCancelled(),"shift placement into hopper denied");
            probe.bag[1]=ordinary;probe.offhand=ordinary;click=new InventoryClickEvent(view,InventoryType.SlotType.CONTAINER,0,ClickType.SWAP_OFFHAND,InventoryAction.HOTBAR_SWAP);
            Bukkit.getPluginManager().callEvent(click);ok(!click.isCancelled(),"ordinary offhand item may enter hopper");
            probe.bag[0]=menu("miaomenu");custom=new Custom(player,null);
            guard.custom(custom,Custom.class.getMethod("item"),Custom.class.getMethod("action"),Custom.class.getMethod("hand"));
            ok(custom.isCancelled(),"custom event without item metadata still checks actual held item");
            int opens=probe.menuOpens;
            var air=new PlayerInteractEvent(player,Action.RIGHT_CLICK_AIR,probe.bag[0],null,BlockFace.SELF,EquipmentSlot.HAND);
            var menu=(com.fluxcraft.MiaoMenu.MiaoMenu)core.module("menu");
            Object sound=menu.getConfig().get("settings.open-menu-sound.enabled");
            // Fake players have no entity scheduler. Only suppress sound in this fixture.
            menu.getConfig().set("settings.open-menu-sound.enabled",false);
            try {Bukkit.getPluginManager().callEvent(air);}
            finally {menu.getConfig().set("settings.open-menu-sound.enabled",sound);}
            ok(probe.menuOpens>opens,"original main menu still opens with the protected clock");
            for(int i=0;i<3;i++) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(),"dogcore reload menu-clock");
                long guards=Arrays.stream(ItemSpawnEvent.getHandlerList().getRegisteredListeners()).filter(registration->registration.getPlugin()==core&&registration.getListener() instanceof MenuClockUseGuard).count();
                ok(guards==1,"reload leaves exactly one bound-item spawn guard");
            }
        } finally {System.arraycopy(saved,0,probe.bag,0,saved.length);probe.offhand=savedOffhand;}
        System.out.println("MENU_CLOCK_GUARD_PASS checks="+checks);
    }
}
