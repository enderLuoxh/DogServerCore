package review;
import cn.dogserver.buyback.ShulkerBuyback;
import cn.dogserver.buyback.BuybackCraftEngineIdentityTest;
import cn.dogserver.core.*;
import cn.dogserver.shopform.BedrockEconomyShopForm;
import com.economyshop.EconomyShopPlugin;
import com.economyshop.economy.EconomyProvider;
import com.economyshop.event.ShopSellEvent;
import com.economyshop.manager.*;
import com.economyshop.model.*;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.plugin.*;
import java.lang.reflect.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;

/** Independent test: patched artifact only; synthetic fixtures; never executes queued I/O/UI. */
public final class SaleFixture {
    static Object unsafe;static int checks,scenarios,eventCount;static Runnable eventAction;static boolean cancel;static boolean bedrockTarget;static int sentForms;static org.geysermc.cumulus.form.Form capturedForm;
    static final Logger LOG=Logger.getLogger("offline-independent-core");
    static final Class<?> FIX=BuybackCraftEngineIdentityTest.class;
    static final List<Runnable> queued=new ArrayList<>();
    static final class QueueExecutor extends ThreadPoolExecutor{
        QueueExecutor(){super(1,1,1,TimeUnit.SECONDS,new LinkedBlockingQueue<>());}
        public void execute(Runnable r){queued.add(r);}
    }
    public static class Stock extends StockManager{
        int added,deducted;
        public Stock(){super(null);}
        public void addStock(int id,int n){added+=n;}
        public boolean deductStock(int id,int n){deducted+=n;return true;}
    }
    public static class Transactions extends TransactionManager{
        int logged;
        public Transactions(){super(null);}
        public void logTransaction(ShopTransaction t){logged++;}
    }
    static final class F{
        EconomyShopPlugin shop; DogServerCore core; ShulkerBuyback buyback; Object form;
        ItemStack[] slots=new ItemStack[36];Player player;PlayerInventory inventory;
        Stock stock;Transactions transactions;
        boolean pay=true;int attempts,paid,writes,records;BigDecimal credit=BigDecimal.ZERO;
        Runnable closed;
        F()throws Exception{
            shop=(EconomyShopPlugin)fixture("shop",new Class[]{});
            enable(shop);set(shop,"logger",LOG);
            YamlConfiguration config=(YamlConfiguration)get(shop.getShopConfig(),"config");
            config.set("modules.admin-shop",true);config.set("modules.sell-commands",true);
            stock=allocate(Stock.class);transactions=allocate(Transactions.class);
            set(shop,"stockManager",stock);set(shop,"transactionManager",transactions);
            var pricing=shop.getPricingService();
            set(shop,"economyProvider",new EconomyProvider(){
                public String getName(){return "offline-memory";}
                public boolean has(OfflinePlayer p,double n){throw new AssertionError("Unexpected has");}
                public boolean withdraw(OfflinePlayer p,double n){throw new AssertionError("Unexpected withdrawal");}
                public boolean deposit(OfflinePlayer p,double n){
                    attempts++;if(pay){paid++;credit=credit.add(BigDecimal.valueOf(n));}return pay;
                }
                public String format(double n){return Double.toString(n);}
            });
            core=allocate(DogServerCore.class);enable(core);set(core,"logger",LOG);
            AsyncTaskPool pool=allocate(AsyncTaskPool.class);set(pool,"plugin",core);set(pool,"executor",new QueueExecutor());
            set(core,"asyncTasks",pool);
            buyback=(ShulkerBuyback)fixture("buyback",new Class[]{EconomyShopPlugin.class},shop);
            set(buyback,"core",core);set(buyback,"ready",true);
            form=allocate(BedrockEconomyShopForm.class);set(form,"shop",shop);
            set(form,"menuClockKey",new NamespacedKey("test","menu"));set(form,"chineseNames",new HashMap<>());
            inventory=proxy(PlayerInventory.class,(p,m,a)->switch(m.getName()){
                case "getStorageContents","getContents"->slots.clone();
                case "getItem"->slots[(Integer)a[0]];
                case "getItemInMainHand"->slots[0];
                case "getHeldItemSlot"->0;
                case "getSize"->slots.length;
                case "setStorageContents"->{System.arraycopy((ItemStack[])a[0],0,slots,0,slots.length);writes++;yield null;}
                case "setItem"->{slots[(Integer)a[0]]=(ItemStack)a[1];writes++;yield null;}
                case "addItem"->{for(ItemStack x:(ItemStack[])a[0])add(x);yield new HashMap<Integer,ItemStack>();}
                default->def(m.getReturnType());
            });
            player=proxy(Player.class,(p,m,a)->switch(m.getName()){
                case "getUniqueId"->UUID.fromString("00000000-0000-0000-0000-0000000000b2");
                case "getName"->"independent-synthetic";
                case "getInventory"->inventory;
                case "isOnline","hasPermission"->true;
                case "getGameMode"->GameMode.SURVIVAL;
                case "closeInventory"->{if(closed!=null){Runnable r=closed;closed=null;r.run();}yield null;}
                default->def(m.getReturnType());
            });
        }
        void add(ItemStack x)throws Exception{
            int n=x.getAmount();
            for(int i=0;i<slots.length&&n>0;i++)if(slots[i]!=null&&slots[i].getType()==x.getType()&&ShulkerBuyback.plain(slots[i])){
                slots[i].setAmount(slots[i].getAmount()+n);n=0;writes++;
            }
            if(n>0)for(int i=0;i<slots.length;i++)if(slots[i]==null){slots[i]=stack(x.getType(),n);n=0;writes++;break;}
            if(n>0)throw new AssertionError("Fixture capacity exhausted");
        }
        int amount(int i){return slots[i]==null?0:slots[i].getAmount();}
        int sum(Material material){int n=0;for(var s:slots)if(s!=null&&s.getType()==material)n+=s.getAmount();return n;}
        void sellForm(int qty)throws Exception{
            invoke(BedrockEconomyShopForm.class,form,"sell",
                new Class[]{Player.class,ShopCategory.class,ShopItem.class,int.class,int.class},
                player,null,shop.getShopItemManager().getItem(101),0,qty);scenarios++;
        }
        Object quote(boolean hand)throws Exception{return invoke(ShulkerBuyback.class,buyback,"quote",new Class[]{Player.class,boolean.class},player,hand);}
        void commit(Object q)throws Exception{
            invoke(ShulkerBuyback.class,buyback,"commit",new Class[]{Player.class,q.getClass()},player,q);scenarios++;
        }
    }
    static Object fixture(String n,Class<?>[] ts,Object... a)throws Exception{return invoke(FIX,null,n,ts,a);}
    static ItemStack stack(Material m,int n)throws Exception{return (ItemStack)fixture("stack",new Class[]{Material.class,int.class},m,n);}
    static ItemStack box(ItemStack... contents)throws Exception{return (ItemStack)fixture("box",new Class[]{ItemStack[].class},(Object)contents);}
    static void custom(ItemStack s)throws Exception{
        Class<?> ce=Class.forName("net.momirealms.craftengine.bukkit.api.CraftEngineItems");
        ((Set<ItemStack>)ce.getField("CUSTOM").get(null)).add(s);
    }
    static void check(String n,boolean pass){if(!pass)throw new AssertionError(n);checks++;System.out.println("PASS "+n);}
    static void setup()throws Exception{
        Field u=Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");u.setAccessible(true);unsafe=u.get(null);
        Field fu=FIX.getDeclaredField("unsafe");fu.setAccessible(true);fu.set(null,unsafe);
        Plugin ce=(Plugin)fixture("craftEngine",new Class[]{});
        PluginManager pm=proxy(PluginManager.class,(p,m,a)->switch(m.getName()){
            case "getPlugin"->"CraftEngine".equals(a[0])?ce:null;
            case "isPluginEnabled"->"CraftEngine".equals(a[0]);
            case "callEvent"->{
                if(a[0] instanceof ShopSellEvent e){eventCount++;if(eventAction!=null){Runnable r=eventAction;eventAction=null;r.run();}if(cancel)e.setCancelled(true);}
                yield null;
            }
            default->def(m.getReturnType());
        });
        var scheduler=proxy(org.bukkit.scheduler.BukkitScheduler.class,(p,m,a)->{
            for(Object x:a==null?new Object[]{}:a)if(x instanceof Runnable r)queued.add(r);
            return def(m.getReturnType());
        });
        Server server=proxy(Server.class,(p,m,a)->switch(m.getName()){
            case "getPluginManager"->pm;
            case "getScheduler"->scheduler;
            case "isPrimaryThread"->true;
            case "getLogger"->LOG;
            default->def(m.getReturnType());
        });
        set(null,Bukkit.class,"server",server);
        var target=proxy(org.geysermc.floodgate.api.player.FloodgatePlayer.class,(p,m,a)->{
            if(m.getName().equals("sendForm")){sentForms++;capturedForm=(org.geysermc.cumulus.form.Form)a[0];return true;}
            return def(m.getReturnType());
        });
        var api=proxy(org.geysermc.floodgate.api.FloodgateApi.class,(p,m,a)->switch(m.getName()){
            case "getPlayer"->bedrockTarget?target:null;
            case "isFloodgatePlayer"->bedrockTarget;
            default->def(m.getReturnType());
        });
        set(null,Class.forName("org.geysermc.floodgate.api.InstanceHolder"),"api",api);
    }
    static void enable(Object p)throws Exception{set(p,org.bukkit.plugin.java.JavaPlugin.class,"isEnabled",true);}
    static Field field(Class<?> c,String n)throws Exception{for(;c!=null;c=c.getSuperclass())try{Field f=c.getDeclaredField(n);f.setAccessible(true);return f;}catch(NoSuchFieldException ignored){}throw new NoSuchFieldException(n);}
    static Object get(Object p,String n)throws Exception{return field(p.getClass(),n).get(p);}
    static void set(Object p,String n,Object v)throws Exception{field(p.getClass(),n).set(p,v);}
    static void set(Object p,Class<?> c,String n,Object v)throws Exception{field(c,n).set(p,v);}
    static Object invoke(Class<?> c,Object p,String n,Class<?>[] ts,Object... a)throws Exception{
        Method m=c.getDeclaredMethod(n,ts);m.setAccessible(true);
        try{return m.invoke(p,a);}catch(InvocationTargetException e){throw new AssertionError("Invocation "+c.getName()+"."+n,e.getCause());}
    }
    @SuppressWarnings("unchecked")static <T>T allocate(Class<T> c)throws Exception{return (T)unsafe.getClass().getMethod("allocateInstance",Class.class).invoke(unsafe,c);}
    @SuppressWarnings("unchecked")static <T>T proxy(Class<T> c,InvocationHandler h){return (T)Proxy.newProxyInstance(SaleFixture.class.getClassLoader(),new Class[]{c},h);}
    static Object def(Class<?> c){if(!c.isPrimitive())return null;if(c==boolean.class)return false;if(c==int.class)return 0;if(c==long.class)return 0L;if(c==double.class)return 0d;if(c==float.class)return 0f;if(c==short.class)return (short)0;if(c==byte.class)return (byte)0;if(c==char.class)return '\0';return null;}
}
