import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.modules.ShopLanguageModule;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;

/** Real scheduler/reload checks at the inventory event entry point; also runnable against rc14. */
public final class ShopBoundaryTest {
    static int checks;
    static void ok(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    static long pending(DogServerCore core){return Bukkit.getScheduler().getPendingTasks().stream().filter(t->t.getOwner()==core).count();}
    static Inventory inventory(CoreProbe probe,InventoryHolder holder,AtomicInteger reads) {
        return (Inventory)Proxy.newProxyInstance(probe.getClass().getClassLoader(),new Class[]{Inventory.class},(proxy,m,a)->switch(m.getName()){
            case "getHolder"->holder;
            case "getItem","getContents","getSize"->{reads.incrementAndGet();throw new AssertionError("unexpected inventory scan");}
            case "hashCode"->System.identityHashCode(proxy);
            case "equals"->proxy==a[0];
            default->probe.defaultValue(m.getReturnType());
        });
    }
    static InventoryOpenEvent open(CoreProbe probe,Player player,Inventory inventory) {
        InventoryView view=(InventoryView)Proxy.newProxyInstance(probe.getClass().getClassLoader(),new Class[]{InventoryView.class},(proxy,m,a)->switch(m.getName()){
            case "getTopInventory"->inventory;
            case "getBottomInventory"->player.getInventory();
            case "getPlayer"->player;
            default->probe.defaultValue(m.getReturnType());
        });
        return new InventoryOpenEvent(view);
    }
    public static void run(CoreProbe probe,DogServerCore core,Player player)throws Exception {
        ShopLanguageModule module=(ShopLanguageModule)core.module("shop-language");
        AtomicInteger reads=new AtomicInteger();
        Inventory foreign=inventory(probe,new com.economyshop.gui.ForeignShopHolder(),reads);
        long initial=pending(core);
        for(int i=0;i<1000;i++)module.onOpen(open(probe,player,foreign));
        ok(reads.get()==0,"foreign package holder must not trigger any slot or size reads");
        ok(pending(core)==initial,"foreign loader cannot enqueue a task");
        ok(((Set<?>)CoreProbe.shopQueue(module)).isEmpty(),"foreign loader cannot retain inventory");
        Inventory shop=inventory(probe,new com.economyshop.gui.shop.CategoryBrowseHolder(0,1,java.util.List.of()),reads);
        for(int reload=0;reload<3;reload++) {
            long before=pending(core);
            for(int i=0;i<100;i++)module.onOpen(open(probe,player,shop));
            ok(pending(core)==before+1,"100 shop events create exactly one Bukkit task");
            ok(((Set<?>)CoreProbe.shopQueue(module)).size()==1,"one retained inventory per burst");
            ok(reads.get()==0,"shop scanning remains delayed until the next tick");
            ok(Bukkit.dispatchCommand(Bukkit.getConsoleSender(),"dogcore reload shop-language"),"reload dispatch");
            ok(core.module("shop-language").isEnabled(),"shop module reload succeeds");
            ok(((Set<?>)CoreProbe.shopQueue(module)).isEmpty(),"reload releases queued inventory");
            ok(pending(core)==before,"reload cancels old next-tick task without duplication");
        }
        System.out.println("SHOP_BOUNDARY_PASS checks="+checks+" foreign_events=1000 slot_reads=0 tasks=0 shop_events_per_burst=100 tasks_per_burst=1 reloads=3");
    }
}
