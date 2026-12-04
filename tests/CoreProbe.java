import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.plugin.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.*;
import org.bukkit.block.ShulkerBox;
import net.milkbowl.vault.economy.*;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.modules.*;
import cn.dogserver.daily.Daily;
import cn.dogserver.stock.Market;
import cn.dogserver.stock.ChartMaps;
import com.economyshop.EconomyShopPlugin;

/** Isolated fake economy and fake players inside real Paper. Never installed on production. */
public final class CoreProbe extends JavaPlugin {
    final Map<UUID,Double> money=new HashMap<>();final AtomicInteger payments=new AtomicInteger();
    DogServerCore core;DailyQuestsModule daily;StockMarketModule stock;Player p;ItemStack[] bag=new ItemStack[36];UUID id=UUID.fromString("11111111-1111-1111-1111-111111111111");
    int stage,ticks,checks;double start;Object session;Daily.Data data;long paidCost;String firstOther;boolean failed,done,rejectPayment,nullPayment;
    Object buyback;int beforePayments;double beforeBalance;UUID sellToken;long rewardAmount;Runnable closeHook;Inventory opened;int menuOpens;ItemStack offhand;boolean allWithdrawalTested;long allCash;double allBalance;int allShares;
    public void onEnable(){
        Economy provider=(Economy)Proxy.newProxyInstance(getClassLoader(),new Class[]{Economy.class},(proxy,m,a)->{
            String name=m.getName();if(name.equals("getName"))return "IsolatedTestEconomy";if(name.equals("fractionalDigits"))return 2;if(name.equals("currencyNameSingular")||name.equals("currencyNamePlural"))return "狗头币";
            if(name.equals("format"))return String.format(Locale.ROOT,"%.2f",a[0]);if(name.equals("getBanks"))return List.of();
            UUID account=null;if(a!=null&&a.length>0){if(a[0] instanceof OfflinePlayer o)account=o.getUniqueId();else if(a[0] instanceof String s)account=UUID.nameUUIDFromBytes(s.getBytes());}
            if(name.equals("getBalance"))return money.getOrDefault(account,100000.0);
            if(name.equals("has"))return money.getOrDefault(account,100000.0)>=(double)a[a.length-1];
            if(name.equals("depositPlayer")||name.equals("withdrawPlayer")){
                double amount=(double)a[a.length-1],balance=money.getOrDefault(account,100000.0);boolean ok=!rejectPayment&&amount>=0&&Double.isFinite(amount)&&(!name.equals("withdrawPlayer")||balance>=amount);
                if(ok){balance+=name.equals("depositPlayer")?amount:-amount;money.put(account,balance);payments.incrementAndGet();}
                if(nullPayment)return null;
                return new EconomyResponse(amount,balance,ok?EconomyResponse.ResponseType.SUCCESS:EconomyResponse.ResponseType.FAILURE,"test");
            }
            if(m.getReturnType()==boolean.class)return true;if(m.getReturnType()==double.class)return 0.0;if(m.getReturnType()==int.class)return 0;
            if(m.getReturnType()==EconomyResponse.class)return new EconomyResponse(0,0,EconomyResponse.ResponseType.NOT_IMPLEMENTED,"test");return null;
        });
        Bukkit.getServicesManager().register(Economy.class,provider,this,ServicePriority.Highest);
        if(Files.exists(Path.of("recovery-mode")))stage=100;
        Bukkit.getScheduler().runTaskTimer(this,()->{if(done)return;try{step();}catch(Throwable ex){fail(ex);}},100,3);
    }
    static Object field(Object o,String name)throws Exception{Class<?> c=o.getClass();while(c!=null){try{Field f=c.getDeclaredField(name);f.setAccessible(true);return f.get(o);}catch(NoSuchFieldException ignored){c=c.getSuperclass();}}throw new NoSuchFieldException(name);}
    static Object shopQueue(Object module)throws Exception {
        try{return field(module,"queued");} // rc14 reference package
        catch(NoSuchFieldException absent){return field(field(module,"localization"),"queued");}
    }
    static Object call(Object o,String name,Class<?>[] types,Object...args)throws Exception{Method m=o.getClass().getDeclaredMethod(name,types);m.setAccessible(true);try{return m.invoke(o,args);}catch(InvocationTargetException ex){throw (Exception)ex.getCause();}}
    void ok(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
    Object defaultValue(Class<?> type){if(type==boolean.class)return false;if(type==int.class)return 0;if(type==long.class)return 0L;if(type==double.class)return 0.0;if(type==float.class)return 0f;return null;}
    Player fake(){
        PlayerInventory inventory=(PlayerInventory)Proxy.newProxyInstance(getClassLoader(),new Class[]{PlayerInventory.class},(proxy,m,args)->{
            return switch(m.getName()){
                case "getStorageContents","getContents"->bag.clone();case "getHeldItemSlot"->0;case "getSize"->41;
                case "getItemInMainHand"->bag[0];case "getItemInOffHand"->offhand;case "getItem"->args[0] instanceof org.bukkit.inventory.EquipmentSlot hand?(hand==org.bukkit.inventory.EquipmentSlot.OFF_HAND?offhand:bag[0]):((int)args[0]<bag.length?bag[(int)args[0]]:null);
                case "setItem"->{bag[(int)args[0]]=args[1]==null?null:((ItemStack)args[1]).clone();yield null;}
                case "setItemInMainHand"->{bag[0]=(ItemStack)args[0];yield null;}
                default->defaultValue(m.getReturnType());
            };
        });
        return (Player)Proxy.newProxyInstance(getClassLoader(),new Class[]{Player.class},(proxy,m,args)->switch(m.getName()){
            case "getUniqueId"->id;case "getName","getDisplayName"->"CoreTest";case "isOnline","isValid","isOp","hasPermission","isPermissionSet","hasPlayedBefore"->true;
            case "getInventory"->inventory;case "getGameMode"->GameMode.SURVIVAL;case "getWorld"->Bukkit.getWorlds().getFirst();case "getLocation"->new Location(Bukkit.getWorlds().getFirst(),0,80,0);
            case "getServer"->Bukkit.getServer();case "getPlayer"->proxy;case "hashCode"->id.hashCode();case "equals"->proxy==args[0];case "toString"->"FakePlayer[CoreTest]";
            case "openInventory"->{if(args[0] instanceof Inventory selectedInventory){opened=selectedInventory;menuOpens++;}yield null;}
            case "closeInventory"->{opened=null;if(closeHook!=null){Runnable task=closeHook;closeHook=null;task.run();}yield null;}
            default->defaultValue(m.getReturnType());
        });
    }
    java.util.concurrent.CompletableFuture<Void> backupTest;
    java.util.concurrent.CompletableFuture<Void> b17Test;
    Inventory queuedShopCheck;
    @SuppressWarnings("unchecked") void step()throws Exception{
        if(++ticks>1200)throw new AssertionError("acceptance timeout stage="+stage);
        switch(stage){
            case -1->{if(!backupTest.isDone())return;backupTest.join();stage=0;}
            case 0->{
                core=(DogServerCore)Bukkit.getPluginManager().getPlugin("DogServerCore");ok(core!=null&&core.isEnabled(),"Core enabled");
                if(backupTest==null){LanguageNativeTest.run(core);backupTest=java.util.concurrent.CompletableFuture.runAsync(()->{try{BackupNativeTest.run(core);}catch(Exception e){throw new RuntimeException(e);}});stage=-1;return;}
                if(Boolean.getBoolean("dogcore.b17")){
                    if(b17Test==null){b17Test=B17CompatibilityTest.start(this,core,fake());return;}
                    if(!b17Test.isDone())return;b17Test.join();
                    done=true;result("COMPAT_PASS scenario=B17 known_rc14_reload_interactions=2");Bukkit.getScheduler().runTaskLater(this,Bukkit::shutdown,10);return;
                }
                stock=(StockMarketModule)core.module("stock-market");daily=(DailyQuestsModule)core.module("daily-tasks");
                ok(stock!=null&&stock.isEnabled(),"stock enabled");ok(daily!=null&&daily.isEnabled(),"daily enabled");
                ok(Bukkit.getPluginCommand("stock")!=null&&Bukkit.getPluginCommand("daily")!=null,"new commands bound");ok(Bukkit.getPluginCommand("dogmission")==null,"season command removed");
                ok(Bukkit.getPluginCommand("redeemadmin")!=null,"redeem preserved");ok(core.module("activities").isEnabled(),"redeem module enabled");
                core.getClass().getMethod("reportCareerProgress",Plugin.class,Player.class,String.class,String.class,int.class,long.class);checks++;
                p=fake();RestoredContractNativeTest.run(core,p);QrtpNativeTest.run(this,core,p);ShopBoundaryTest.run(this,core,p);MatrixLifecycleTest.run(core,p);MenuClockGuardTest.run(this,core,p);money.put(id,100000.0);daily.execute(p,new String[0]);stage++;
            }
            case 1->{
                Map<UUID,Object> cache=(Map<UUID,Object>)field(daily,"sessions");session=cache.get(id);if(session==null)return;data=(Daily.Data)field(session,"data");
                if((boolean)field(session,"writing"))return;
                ok(data.tasks.size()==4,"four daily slots");
                for(Daily.Task t:data.tasks){ok(t.icon!=null&&t.icon.startsWith("textures/"),"Bedrock task icon");}
                firstOther=data.tasks.get(1).id;call(daily,"refresh",new Class[]{Player.class,int.class,String.class,String.class,long.class},p,0,data.day,data.tasks.getFirst().id,0L);stage++;
            }
            case 2,3,4->{
                if((boolean)field(session,"writing")||(boolean)field(session,"transaction"))return;data=(Daily.Data)field(session,"data");
                ok(data.refreshes==stage-1,"single refresh count");ok(data.tasks.get(1).id.equals(firstOther),"unselected task preserved");
                if(stage<4){long cost=Daily.refreshPrice(data);call(daily,"refresh",new Class[]{Player.class,int.class,String.class,String.class,long.class},p,0,data.day,data.tasks.getFirst().id,cost);stage++;}
                else{ok(money.get(id)==99950.0,"first two free third costs exactly 50");start=money.get(id);paidCost=data.tasks.stream().mapToLong(t->t.reward).sum();
                    for(Daily.Task t:data.tasks){if(t.event.equals("PVP_WIN")||t.event.equals("PVP_FINISH")||t.event.equals("BOT_WIN"))core.reportCareerProgress(this,p,t.event,"valid-match-"+t.id,t.goal,t.started);else call(daily,"progress",new Class[]{Player.class,Daily.Progress.class},p,new Daily.Progress(t.event,"native-"+t.id,t.goal,t.started,System.currentTimeMillis()));}
                    stage++;
                }
            }
            case 5->{
                data=(Daily.Data)field(session,"data");if((boolean)field(session,"writing")||(boolean)field(session,"transaction")||!data.tasks.stream().allMatch(t->t.status.equals("PAID")))return;
                ok(money.get(id)==start+paidCost/100.0,"all four rewards auto paid exactly");int before=payments.get();
                for(Daily.Task t:data.tasks)core.reportCareerProgress(this,p,t.event,"valid-match-"+t.id,t.goal,t.started);
                ok(payments.get()==before,"duplicate progress never rewards twice");
                stock.execute(p,new String[]{"deposit","1000"});stage++;
            }
            case 6->{if((boolean)field(stock,"saving"))return;Market.State s=(Market.State)field(stock,"state");if(!s.pending.isEmpty())return;ok(s.accounts.get(id.toString()).cash==100000,"stock deposit exact");
                Market.Quote quote=Market.quote(s,"farm",true,10,50);Market.State next=new com.google.gson.Gson().fromJson(new com.google.gson.Gson().toJson(s),Market.State.class);Market.trade(next,id.toString(),quote,2000000,200000);call(stock,"save",new Class[]{Market.State.class,Runnable.class},next,(Runnable)()->{});stage++;
            }
            case 7->{if((boolean)field(stock,"saving"))return;Market.State s=(Market.State)field(stock,"state");ok(s.accounts.get(id.toString()).holdings.get("farm").shares==10,"stock trade persists");
                stock.execute(p,new String[]{"withdraw","50"});stage++;
            }
            case 8->{if((boolean)field(stock,"saving"))return;Market.State s=(Market.State)field(stock,"state");if(!allWithdrawalTested){allWithdrawalTested=true;allCash=s.accounts.get(id.toString()).cash;allShares=s.accounts.get(id.toString()).holdings.get("farm").shares;allBalance=money.get(id);stock.execute(p,new String[]{"withdrawall"});stock.execute(p,new String[]{"withdrawall"});stage=80;return;}if(!s.pending.isEmpty())return;Market.validate(s);checks++;shulkerChecks();
                Arrays.fill(bag,null);bag[0]=new ItemStack(Material.COBBLESTONE,10);beforePayments=payments.get();beforeBalance=money.get(id);sellToken=prepareSale();call(buyback,"confirm",new Class[]{Player.class,UUID.class},p,sellToken);call(buyback,"confirm",new Class[]{Player.class,UUID.class},p,sellToken);stage++;
            }
            case 9->{if(((Set<?>)field(buyback,"busy")).contains(id))return;ok(bag[0]==null,"native sale removes items");ok(payments.get()==beforePayments+1&&money.get(id)>beforeBalance,"double confirm pays once");
                bag[0]=new ItemStack(Material.COBBLESTONE,10);beforePayments=payments.get();sellToken=prepareSale();bag[0].setAmount(9);call(buyback,"confirm",new Class[]{Player.class,UUID.class},p,sellToken);ok(bag[0].getAmount()==9&&payments.get()==beforePayments,"changed inventory cancels without charge");
                rejectPayment=true;beforeBalance=money.get(id);sellToken=prepareSale();call(buyback,"confirm",new Class[]{Player.class,UUID.class},p,sellToken);stage++;
            }
            case 10->{if(((Set<?>)field(buyback,"busy")).contains(id))return;ok(bag[0]!=null&&bag[0].getAmount()==9,"payment failure restores exact items");ok(money.get(id)==beforeBalance&&payments.get()==beforePayments,"payment failure never credits");
                Daily.Data fresh=Daily.create(System.currentTimeMillis(),Daily.POOL,new Random(19));Daily.Task task=fresh.tasks.getFirst();task.id="native-bot";task.name="bot integration";task.event="BOT_WIN";task.goal=2;task.reward=12000;task.started=System.currentTimeMillis();
                Field dataField=session.getClass().getDeclaredField("data");dataField.setAccessible(true);dataField.set(session,fresh);data=fresh;
                beforeBalance=money.get(id);rewardAmount=task.reward;beforePayments=payments.get();
                core.reportCareerProgress(core,p,"BOT_WIN","bad-origin",2,task.started);ok(task.progress==0,"untrusted provider rejected");
                core.reportCareerProgress(this,p,"BOT_WIN","old-match",2,task.started-1000);ok(task.progress==0,"battle started before task rejected");
                core.reportCareerProgress(this,p,"BOT_WIN","legit-bot",2,task.started);stage++;
            }
            case 11->{if((boolean)field(session,"writing")||(boolean)field(session,"transaction"))return;data=(Daily.Data)field(session,"data");ok(data.tasks.getFirst().status.equals("DUE"),"failed reward retained for retry");ok(money.get(id)==beforeBalance&&payments.get()==beforePayments,"failed reward not double counted");
                rejectPayment=false;Field retry=session.getClass().getDeclaredField("retryAt");retry.setAccessible(true);retry.setLong(session,0);call(daily,"pump",new Class[]{session.getClass()},session);stage++;
            }
            case 12->{if((boolean)field(session,"writing")||(boolean)field(session,"transaction"))return;data=(Daily.Data)field(session,"data");ok(data.tasks.getFirst().status.equals("PAID"),"reward automatically retried successfully");ok(money.get(id)==beforeBalance+rewardAmount/100.0&&payments.get()==beforePayments+1,"retry rewards exactly once");uiChecks();
                Daily.Task task=data.tasks.get(1);task.progress=task.goal;task.status="DUE";beforeBalance=money.get(id);beforePayments=payments.get();rewardAmount=task.reward;nullPayment=true;call(daily,"pump",new Class[]{session.getClass()},session);stage++;
            }
            case 13->{if((boolean)field(session,"writing")||(boolean)field(session,"transaction"))return;
                ok(queuedShopCheck.getItem(0).getItemMeta().displayName() instanceof net.kyori.adventure.text.TranslatableComponent,"queued shop localization runs with equivalent inventory wrappers");
                ok(((Set<?>)shopQueue(core.module("shop-language"))).isEmpty(),"completed localization releases inventory reference");
                ok((boolean)field(session,"blocked"),"null daily payment response freezes settlement");ok(data.pending!=null&&data.tasks.get(1).status.equals("DUE"),"ambiguous daily payment keeps journal and reward due");
                ok(money.get(id)==beforeBalance+rewardAmount/100.0&&payments.get()==beforePayments+1,"null response may already have paid exactly once");call(daily,"pump",new Class[]{session.getClass()},session);ok(payments.get()==beforePayments+1,"ambiguous daily payment is never retried");
                beforeBalance=money.get(id);beforePayments=payments.get();stock.execute(p,new String[]{"deposit","100"});stage++;
            }
            case 14->{if((boolean)field(stock,"saving"))return;Market.State s=(Market.State)field(stock,"state");
                ok(Market.frozen(s,id.toString()),"null stock payment response freezes account");ok(money.get(id)==beforeBalance-100&&payments.get()==beforePayments+1,"null stock response may already have debited once");
                stock.execute(p,new String[]{"deposit","100"});ok(payments.get()==beforePayments+1,"ambiguous stock transfer is not repeated");ok(s.pending.size()==1,"stock pending journal survives null response");
                nullPayment=false;if(Boolean.getBoolean("dogcore.audit.lifecycle"))AuditLifecycleTest.run(core);done=true;result("PASS checks="+checks+" payments="+payments.get());Bukkit.getScheduler().runTaskLater(this,Bukkit::shutdown,10);
            }
            case 80->{if((boolean)field(stock,"saving"))return;Market.State s=(Market.State)field(stock,"state");if(!s.pending.isEmpty())return;
                ok(s.accounts.get(id.toString()).cash==0,"withdraw all empties cash exactly");ok(money.get(id)==allBalance+allCash/100.0,"duplicate withdraw-all pays exactly once");ok(s.accounts.get(id.toString()).holdings.get("farm").shares==allShares,"withdraw all never sells holdings");
                call(stock,"transfer",new Class[]{Player.class,String.class,long.class},p,"DEPOSIT",37L);stage=81;
            }
            case 81->{if((boolean)field(stock,"saving"))return;Market.State s=(Market.State)field(stock,"state");if(!s.pending.isEmpty())return;ok(s.accounts.get(id.toString()).cash==37,"fractional wallet fixture");allBalance=money.get(id);stock.execute(p,new String[]{"withdrawall"});stage=82;}
            case 82->{if((boolean)field(stock,"saving"))return;Market.State s=(Market.State)field(stock,"state");if(!s.pending.isEmpty())return;ok(s.accounts.get(id.toString()).cash==0&&money.get(id)==allBalance+0.37,"withdraw all includes sub-one-coin remainder");call(stock,"transfer",new Class[]{Player.class,String.class,long.class},p,"DEPOSIT",allCash);stage=83;}
            case 83->{if((boolean)field(stock,"saving"))return;Market.State s=(Market.State)field(stock,"state");if(!s.pending.isEmpty())return;stage=8;}
            case 100->{
                core=(DogServerCore)Bukkit.getPluginManager().getPlugin("DogServerCore");if(Boolean.getBoolean("dogcore.b17")){
                    if(b17Test==null){b17Test=B17CompatibilityTest.start(this,core,fake());return;}
                    if(!b17Test.isDone())return;b17Test.join();
                    done=true;result("COMPAT_PASS scenario=B17 known_rc14_reload_interactions=2");Bukkit.getScheduler().runTaskLater(this,Bukkit::shutdown,10);return;
                }
                stock=(StockMarketModule)core.module("stock-market");daily=(DailyQuestsModule)core.module("daily-tasks");
                ok(core.isEnabled()&&stock.isEnabled()&&daily.isEnabled(),"recovery modules enabled");p=fake();money.put(id,100000.0);daily.execute(p,new String[0]);stock.execute(p,new String[]{"deposit","100"});stage++;
            }
            case 101->{
                session=((Map<UUID,Object>)field(daily,"sessions")).get(id);if(session==null)return;
                ok((boolean)field(session,"blocked"),"ambiguous daily payment frozen after restart");
                Market.State market=(Market.State)field(stock,"state");ok(Market.frozen(market,id.toString()),"ambiguous stock payment frozen after restart");
                Class<?> type=Class.forName("cn.dogserver.buyback.ShulkerBuyback",true,core.getClass().getClassLoader());Field f=type.getDeclaredField("instance");f.setAccessible(true);buyback=f.get(null);if(!(boolean)field(buyback,"ready"))return;
                ok(((Set<?>)field(buyback,"blocked")).contains(id),"ambiguous buyback frozen after restart");ok(payments.get()==0,"restart never replays ambiguous external payments");
                Path chartFile=core.getDataFolder().toPath().resolve("data/stock-market/chart-map.json");if(Files.exists(chartFile)){int expected=com.google.gson.JsonParser.parseString(Files.readString(chartFile)).getAsJsonObject().get("id").getAsInt();ChartMaps charts=(ChartMaps)field(stock,"charts");ok(charts.show(p,"farm",96),"chart reopens after restart");ok(((MapMeta)bag[0].getItemMeta()).getMapView().getId()==expected,"restart reuses existing chart map ID");charts.clear(p);}
                done=true;result("RECOVERY_PASS checks="+checks+" payments="+payments.get());Bukkit.getScheduler().runTaskLater(this,Bukkit::shutdown,10);
            }
        }
    }
    ItemStack box(Material type,ItemStack...items){ItemStack item=new ItemStack(type);BlockStateMeta meta=(BlockStateMeta)item.getItemMeta();meta.setDisplayName("保留名称");ShulkerBox b=(ShulkerBox)meta.getBlockState();b.getInventory().setContents(items);meta.setBlockState(b);item.setItemMeta(meta);return item;}
    Object quote(Object buyback)throws Exception{return call(buyback,"quote",new Class[]{Player.class,boolean.class},p,false);}
    long number(Object o,String name)throws Exception{return ((Number)call(o,name,new Class[0])).longValue();}
    @SuppressWarnings("unchecked") void shulkerChecks()throws Exception{
        Class<?> type=Class.forName("cn.dogserver.buyback.ShulkerBuyback",true,core.getClass().getClassLoader());Field f=type.getDeclaredField("instance");f.setAccessible(true);buyback=f.get(null);ok(buyback!=null&&(boolean)field(buyback,"ready"),"buyback ready");
        EconomyShopPlugin shop=(EconomyShopPlugin)Bukkit.getPluginManager().getPlugin("EconomyShop");Material material=Material.COBBLESTONE;var product=shop.getShopItemManager().getItemByMaterial(material);ok(product!=null,"real shop product exists");
        Arrays.fill(bag,null);ItemStack special=new ItemStack(material,5);special.editMeta(meta->meta.setDisplayName("不出售的物品"));
        bag[0]=new ItemStack(material,10);bag[1]=box(Material.RED_SHULKER_BOX,new ItemStack(material,20),special);bag[2]=box(Material.BLUE_SHULKER_BOX,new ItemStack(material,30),new ItemStack(Material.BARRIER));
        Object q=quote(buyback);ok(number(q,"count")==60,"loose inventory and all boxes aggregated");ok(number(q,"boxes")==2,"all boxes scanned");
        var lines=(List<?>)call(q,"lines",new Class[0]);ok(lines.size()==1,"one dynamic quote per material");var slots=(List<?>)call(q,"slots",new Class[0]);
        for(Object slot:slots){int index=(int)number(slot,"index");ItemStack after=(ItemStack)call(slot,"after",new Class[0]);if(index==0)ok(after==null,"loose sellable removed");else{ok(after.getType()==bag[index].getType()&&after.getItemMeta().getDisplayName().equals("保留名称"),"box color/name retained");ShulkerBox b=(ShulkerBox)((BlockStateMeta)after.getItemMeta()).getBlockState();ok(b.getInventory().getItem(0)==null,"ordinary contents removed");ok(b.getInventory().getItem(1)!=null,"special/non-sellable preserved");}}
        ItemStack protectedBox=box(Material.SHULKER_BOX,new ItemStack(material,64));protectedBox.editMeta(meta->meta.getPersistentDataContainer().set(new NamespacedKey(this,"protected"),org.bukkit.persistence.PersistentDataType.BYTE,(byte)1));bag[3]=protectedBox;ok(number(quote(buyback),"count")==60,"PDC protected box skipped");
        Arrays.fill(bag,null);for(int i=0;i<36;i++){ItemStack[] content=new ItemStack[27];for(int j=0;j<27;j++)content[j]=new ItemStack(material,64);bag[i]=box(Material.SHULKER_BOX,content);}
        long[] times=new long[40];for(int i=0;i<40;i++){long t=System.nanoTime();Object full=quote(buyback);times[i]=System.nanoTime()-t;ok(number(full,"count")==36*27*64,"972 slots counted exactly");}
        Arrays.sort(times);getLogger().info("BUYBACK_BENCH 972slots p50_ms="+times[20]/1e6+" p95_ms="+times[38]/1e6+" max_ms="+times[39]/1e6);
    }
    @SuppressWarnings("unchecked") UUID prepareSale()throws Exception{Object q=quote(buyback);((Map<UUID,Object>)field(buyback,"pending")).put(id,q);return (UUID)call(q,"token",new Class[0]);}
    @SuppressWarnings("unchecked") void uiChecks()throws Exception{
        ok(core.module("menu").isEnabled(),"menu loader enabled");
        var main=core.menuModule().menuPage("java","main");ok(main!=null,"Java main menu loads");
        ok(!main.contains("items.old_season")&&main.getInt("items.daily.slot")==29,"actual loader replaces main stock link with daily in same position before caching");
        ok(main.getString("items.daily.display_name").contains("每日任务"),"actual loader upgrades old career title");ok(main.getString("items.custom.display_name").equals("KeepMe"),"custom menu preserved");
        ok(main.getStringList("items.daily.lore").equals(List.of("&7快来完成每日任务吧")),"daily tooltip matches requested wording");
        var bedrock=core.menuModule().menuPage("bedrock","main");var items=bedrock.getMapList("menu.items");ok(items.stream().noneMatch(i->"stock".equals(i.get("command"))),"Bedrock cached main stock entry removed");
        ok(items.stream().anyMatch(i->"daily".equals(i.get("command"))&&"§b§l每日任务".equals(i.get("text"))&&"textures/items/book_writable".equals(i.get("icon"))),"actual Bedrock loader replaces career entry and adds daily icon");
        ok(items.stream().noneMatch(i->Objects.toString(i.get("text"),"").contains("职业")),"cached Bedrock menu has no old career title");
        ChartMaps charts=(ChartMaps)field(stock,"charts");Arrays.fill(bag,new ItemStack(Material.STONE,64));ItemStack[] before=bag.clone();ok(!charts.show(p,"farm",96),"full backpack rejects chart");ok(Arrays.equals(before,bag),"full backpack preserves every item");
        Arrays.fill(bag,null);stock.execute(p,new String[0]);ok(opened!=null&&opened.getSize()==27,"compact stock company selector opens");
        Object translator=core.module("shop-language");
        ok(core.module("shop-language").isEnabled(),"shop language enabled alongside stock as on production");
        ok(!translator.getClass().getMethod("onClick",org.bukkit.event.inventory.InventoryClickEvent.class).getAnnotation(org.bukkit.event.EventHandler.class).ignoreCancelled(),"shop GUI cancelled clicks still refresh localized product names");
        call(translator,"schedule",new Class[]{HumanEntity.class,Inventory.class},p,opened);
        call(translator,"translateInventory",new Class[]{Inventory.class},opened);
        ok(((Set<?>)shopQueue(translator)).isEmpty(),"nonshop inventory never queues localization work");
        AtomicInteger examinedSlots=new AtomicInteger();
        Inventory nonshop=(Inventory)Proxy.newProxyInstance(getClassLoader(),new Class[]{Inventory.class},(proxy,method,args)->{
            if(method.getName().equals("getHolder"))return opened.getHolder();
            if(method.getName().equals("getContents")||method.getName().equals("getItem")){examinedSlots.incrementAndGet();throw new AssertionError("nonshop inventory scanned");}
            return defaultValue(method.getReturnType());
        });
        for(int attempt=0;attempt<1000;attempt++)call(translator,"schedule",new Class[]{HumanEntity.class,Inventory.class},p,nonshop);
        ok(examinedSlots.get()==0&&((Set<?>)shopQueue(translator)).isEmpty(),"1000 nonshop interactions read no item slots and queue no tasks");
        for(int affectedSlot:new int[]{14,26}) {
            ItemStack translated=opened.getItem(affectedSlot).clone();
            call(translator,"translateProduct",new Class[]{ItemStack.class},translated);
            String expected=affectedSlot==14?"深岩矿业":"转出全部可用余额";
            String actual=net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(translated.getItemMeta().displayName());
            getLogger().info("SHOP_LANGUAGE_REGRESSION slot="+affectedSlot+" expected="+expected+" actual="+actual);
            ok(actual.equals(expected),"shop language never overwrites stock names for inventory/sell lore");
        }
        var shopHolder=new com.economyshop.gui.shop.CategoryBrowseHolder(0,1,List.of());
        Inventory shopInventory=Bukkit.createInventory(shopHolder,27,"系统商店");shopHolder.setInventory(shopInventory);
        ItemStack vanillaProduct=new ItemStack(Material.IRON_INGOT);
        vanillaProduct.editMeta(meta->{meta.setDisplayName("Iron Ingot");meta.setLore(List.of("Buy 10","库存 64"));});
        shopInventory.setItem(0,vanillaProduct);
        ItemStack customProduct=vanillaProduct.clone();customProduct.editMeta(meta->meta.setDisplayName("纪念铁锭"));shopInventory.setItem(1,customProduct);
        ItemStack buyAction=vanillaProduct.clone();buyAction.editMeta(meta->meta.setDisplayName("确认买入"));shopInventory.setItem(2,buyAction);
        ItemStack plainInventory=vanillaProduct.clone();Inventory unrelated=Bukkit.createInventory(null,27,"库存，卖出");unrelated.setItem(0,plainInventory);
        call(translator,"translateInventory",new Class[]{Inventory.class},unrelated);
        ok(unrelated.getItem(0).getItemMeta().getDisplayName().equals("Iron Ingot"),"lore keywords and menu titles cannot opt nonshop inventories into translation");
        call(translator,"translateInventory",new Class[]{Inventory.class},shopInventory);
        ok(shopInventory.getItem(0).getItemMeta().displayName() instanceof net.kyori.adventure.text.TranslatableComponent,"real EconomyShop ordinary product still uses client localization");
        ok(shopInventory.getItem(1).getItemMeta().getDisplayName().equals("纪念铁锭"),"configured custom shop product name preserved");
        ok(shopInventory.getItem(2).getItemMeta().getDisplayName().equals("确认买入"),"shop action button name preserved");
        ItemStack localized=shopInventory.getItem(0).clone();call(translator,"translateInventory",new Class[]{Inventory.class},shopInventory);
        ok(shopInventory.getItem(0).equals(localized),"repeat localization is idempotent");
        queuedShopCheck=shopInventory;shopInventory.setItem(0,vanillaProduct.clone());
        var craftInventory=Class.forName("org.bukkit.craftbukkit.inventory.CraftInventory");
        Object container=craftInventory.getMethod("getInventory").invoke(shopInventory);
        Inventory equivalent=(Inventory)craftInventory.getConstructor(Class.forName("net.minecraft.world.Container")).newInstance(container);
        InventoryView shopView=(InventoryView)Proxy.newProxyInstance(getClassLoader(),new Class[]{InventoryView.class},(proxy,method,args)->method.getName().equals("getTopInventory")?equivalent:defaultValue(method.getReturnType()));
        HumanEntity viewer=(HumanEntity)Proxy.newProxyInstance(getClassLoader(),new Class[]{HumanEntity.class},(proxy,method,args)->switch(method.getName()){
            case "isValid"->true;case "getOpenInventory"->shopView;default->defaultValue(method.getReturnType());
        });
        for(int attempt=0;attempt<100;attempt++)call(translator,"schedule",new Class[]{HumanEntity.class,Inventory.class},viewer,attempt%2==0?shopInventory:equivalent);
        ok(((Set<?>)shopQueue(translator)).size()==1,"100 interactions with equivalent shop wrappers coalesce to one next-tick task");
        for(int diagnosticSlot:new int[]{14,26}) {
            ItemStack diagnostic=opened.getItem(diagnosticSlot);
            var craft=Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack");
            Object nativeItem=craft.getMethod("asNMSCopy",ItemStack.class).invoke(null,diagnostic);
            getLogger().info("STOCK_NAME_DIAGNOSTIC slot="+diagnosticSlot+" serialized="+diagnostic.serialize()+" native="+nativeItem.getClass().getMethod("getHoverName").invoke(nativeItem)+" patch="+nativeItem.getClass().getMethod("getComponentsPatch").invoke(nativeItem));
            Object server=Class.forName("net.minecraft.server.MinecraftServer").getMethod("getServer").invoke(null);
            Object registry=server.getClass().getMethod("registryAccess").invoke(server);
            Object buffer=Class.forName("io.netty.buffer.Unpooled").getMethod("buffer").invoke(null);
            var byteBuf=Class.forName("io.netty.buffer.ByteBuf");
            Object friendly=Class.forName("net.minecraft.network.RegistryFriendlyByteBuf").getConstructor(byteBuf,Class.forName("net.minecraft.core.RegistryAccess")).newInstance(buffer,registry);
            try {
                Object codec=nativeItem.getClass().getField("STREAM_CODEC").get(null);
                Class.forName("net.minecraft.network.codec.StreamEncoder").getMethod("encode",Object.class,Object.class).invoke(codec,friendly,nativeItem);
                Object decoded=Class.forName("net.minecraft.network.codec.StreamDecoder").getMethod("decode",Object.class).invoke(codec,friendly);
                Object hover=decoded.getClass().getMethod("getHoverName").invoke(decoded);
                String hoverText=(String)Class.forName("net.minecraft.network.chat.Component").getMethod("getString").invoke(hover);
                getLogger().info("STOCK_NAME_WIRE slot="+diagnosticSlot+" name="+hoverText);
                ok(hoverText.equals(diagnosticSlot==14?"深岩矿业":"转出全部可用余额"),"native protocol item codec preserves menu name");
            } finally {byteBuf.getMethod("release").invoke(buffer);}
        }
        int companySlot=10;for(var company:((Market.State)field(stock,"state")).companies.values()) {
            var meta=opened.getItem(companySlot).getItemMeta();ok(meta.hasDisplayName()&&ChatColor.stripColor(meta.getDisplayName()).equals(company.name),"stock selector display name is company name");
            ok(meta.hasItemName()&&ChatColor.stripColor(meta.getItemName()).equals(company.name),"stock selector fixed item name is company name");companySlot+=2;
        }
        var actions=(Map<Integer,Runnable>)field(opened.getHolder(),"clicks");ok(actions.keySet().containsAll(List.of(10,12,14,16))&&actions.size()==8,"main menu only contains companies and account controls");
        ok(ChatColor.stripColor(opened.getItem(26).getItemMeta().getDisplayName()).equals("转出全部可用余额")&&opened.getItem(26).getItemMeta().getItemName().equals("转出全部可用余额"),"withdraw all shows actual action in both item name components");
        ok(opened.getItem(4)==null,"stock selector has no top paper icon");ok(Arrays.stream(opened.getContents()).filter(Objects::nonNull).noneMatch(i->i.getType().name().endsWith("GLASS_PANE")),"stock selector has no filler panes");
        int opens=menuOpens;actions.get(10).run();ok(menuOpens==opens+1&&opened.getSize()==27,"company opens compact second-level trading menu");
        actions=(Map<Integer,Runnable>)field(opened.getHolder(),"clicks");ok(actions.keySet().containsAll(List.of(10,11,12,19,20,21,14,15,26)),"company page contains trades, map and range controls");
        ok(Arrays.stream(opened.getContents()).filter(Objects::nonNull).noneMatch(i->i.getType().name().endsWith("GLASS_PANE")),"company trading menu has no filler panes");
        opens=menuOpens;actions.get(14).run();ok(menuOpens==opens&&opened==null,"map opens directly from company menu without another chart page");ok(bag[0]!=null&&bag[0].getType()==Material.FILLED_MAP,"map button delivers chart");charts.clear(p);
        stock.execute(p,new String[0]);((Map<Integer,Runnable>)field(opened.getHolder(),"clicks")).get(10).run();actions=(Map<Integer,Runnable>)field(opened.getHolder(),"clicks");actions.get(10).run();ok(opened.getSize()==27,"company buy button opens trade confirmation");
        ((Map<Integer,Runnable>)field(opened.getHolder(),"clicks")).get(15).run();ok(((Map<?,?>)field(opened.getHolder(),"clicks")).containsKey(14),"cancel returns to company trading menu");
        ok(Arrays.stream(stock.getClass().getDeclaredMethods()).noneMatch(m->m.getName().equals("grid")||m.getName().equals("detailPage")),"separate inline chart rendering remains removed");
        Arrays.fill(bag,null);bag[0]=new ItemStack(Material.DIAMOND,5);ItemStack original=bag[0].clone();ok(charts.show(p,"farm",96),"native chart opens");ok(bag[0].equals(original),"chart never replaces existing item");ok(bag[1]!=null&&bag[1].getType()==Material.FILLED_MAP,"chart uses empty slot");
        org.bukkit.map.MapView view=((MapMeta)bag[1].getItemMeta()).getMapView();int mapId=view.getId();ok(view.getRenderers().size()==1&&view.getRenderers().getFirst().isContextual(),"one per-player contextual map renderer");
        AtomicInteger pixels=new AtomicInteger();org.bukkit.map.MapCanvas canvas=(org.bukkit.map.MapCanvas)Proxy.newProxyInstance(getClassLoader(),new Class[]{org.bukkit.map.MapCanvas.class},(proxy,m,a)->{if(m.getName().equals("setPixel"))pixels.incrementAndGet();return defaultValue(m.getReturnType());});
        view.getRenderers().getFirst().render(view,canvas,p);ok(pixels.get()==16384,"real map canvas receives full 128x128 chart");view.getRenderers().getFirst().render(view,canvas,p);ok(pixels.get()==16384,"unchanged chart does not redraw");
        Market.State state=(Market.State)field(stock,"state");state.version++;view.getRenderers().getFirst().render(view,canvas,p);ok(pixels.get()==16384,"wallet transfers do not trigger map repaint");state.version--;
        var heldEvent=new org.bukkit.event.player.PlayerItemHeldEvent(p,1,0);heldEvent.setCancelled(true);charts.held(heldEvent);ok(bag[1]!=null,"cancelled held-slot change keeps chart");heldEvent.setCancelled(false);charts.held(heldEvent);ok(bag[0].equals(original)&&bag[1]==null,"changing held slot removes only chart");
        ok(charts.show(p,"tech",36),"second company chart opens");ok(((MapMeta)bag[1].getItemMeta()).getMapView().getId()==mapId,"all companies reuse one map ID");var swapEvent=new org.bukkit.event.player.PlayerSwapHandItemsEvent(p,bag[0],bag[1]);charts.swap(swapEvent);ok(swapEvent.isCancelled()&&bag[1]==null&&bag[0].equals(original),"offhand swap closes chart without swapping real items");
        Arrays.fill(bag,null);closeHook=()->bag[0]=new ItemStack(Material.GOLD_BLOCK,3);ok(!charts.show(p,"farm",96),"inventory change while closing menu aborts chart");ok(bag[0].getType()==Material.GOLD_BLOCK&&bag[0].getAmount()==3,"closing event cannot cause item overwrite");
        getLogger().info("STOCK_UI_PASS checks="+checks+" mapId="+mapId+" pixels="+pixels.get());
    }
    void result(String text){try{Files.writeString(Path.of("acceptance.txt"),text+"\n");}catch(Exception ignored){}getLogger().info("CORE_ACCEPTANCE_"+text);}
    void fail(Throwable error){if(failed)return;failed=true;done=true;error.printStackTrace();result("FAIL stage="+stage+" checks="+checks+" "+error);Bukkit.getScheduler().runTaskLater(this,Bukkit::shutdown,10);}
}
