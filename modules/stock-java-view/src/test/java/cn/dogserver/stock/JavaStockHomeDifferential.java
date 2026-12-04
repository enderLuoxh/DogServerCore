package cn.dogserver.stock;
import java.util.*;
import java.util.function.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;

public final class JavaStockHomeDifferential {
 static int checks;static StringBuilder transcript=new StringBuilder();
 static List<String> render(Class<?> type,int count,int failAt,boolean clicks,boolean translated)throws Exception {
  List<String> events=new ArrayList<>();int[] steps={0};Runnable tick=()->{if(++steps[0]==failAt)throw new IllegalArgumentException("synthetic-stage-"+failAt);};
  Map<Integer,Runnable> actions=new LinkedHashMap<>(){public Runnable put(Integer k,Runnable v){events.add("put:"+k);tick.run();return super.put(k,v);}};
  Inventory inventory=(Inventory)Proxy.newProxyInstance(type.getClassLoader(),new Class[]{Inventory.class},(p,m,a)->{
   if(m.getName().equals("setItem")){events.add("slot:"+a[0]);tick.run();if((int)a[0]>=27)throw new IndexOutOfBoundsException("slot:"+a[0]);}return null;});
  List<StockHomeView.Row> rows=new ArrayList<>();Map<String,Market.Company> companies=new HashMap<>();
  for(int i=0;i<count;i++){String id="company-"+i;Market.Company c=new Market.Company();c.id=id;companies.put(id,c);rows.add(new StockHomeView.Row(id,"Name"+i,i%4,100,90,i,"color"+i,"1.00","+1.00%"));}
  Function<String,Market.Company> lookup=id->{events.add("lookup:"+id);tick.run();return companies.get(id);};
  Function<Market.Company,Material> icons=c->{events.add("icon:"+c.id);tick.run();return Material.PAPER;};
  Function<Market.Company,String> details=c->{events.add("detail:"+c.id);tick.run();return "details:"+c.id;};
  Supplier<String> account=()->{events.add("account");tick.run();return "account text";};
  BiFunction<String,String,String> messages=(text,key)->{events.add("text:"+key+":"+text);tick.run();return translated?"CUSTOM:"+text:text;};
  Class<?> factory=Arrays.stream(type.getDeclaredClasses()).filter(c->c.getSimpleName().equals("ItemFactory")).findFirst().orElseThrow();
  Object items=Proxy.newProxyInstance(type.getClassLoader(),new Class[]{factory},(p,m,a)->{events.add("item:"+a[0]+":"+a[1]+":"+a[2]);tick.run();return null;});
  Consumer<String> open=id->events.add("open:"+id);LongConsumer deposit=n->events.add("deposit:"+n);LongConsumer withdraw=n->events.add("withdraw:"+n);Runnable all=()->events.add("withdraw-all");
  Method render=Arrays.stream(type.getDeclaredMethods()).filter(m->m.getName().equals("render")).findFirst().orElseThrow();
  try {render.invoke(null,inventory,actions,rows,lookup,icons,details,account,messages,items,open,deposit,withdraw,all);events.add("render-return");if(clicks)for(var e:actions.entrySet()){events.add("click:"+e.getKey());e.getValue().run();}}
  catch(InvocationTargetException e){events.add("throws:"+e.getCause().getClass().getName()+":"+e.getCause().getMessage());}
  return events;
 }
 public static void main(String[] args)throws Exception {
  for(int n:new int[]{0,1,4,7,8,10,12})for(int fail=0;fail<45;fail++)for(boolean translated:new boolean[]{false,true}) {
   List<String> before=render(PreviousJavaStockHome.class,n,fail,true,translated),after=render(JavaStockHomeInventory.class,n,fail,true,translated);
   if(!before.equals(after))throw new AssertionError("trace delta n="+n+" failure="+fail+"\n"+before+"\n"+after);
   checks++;transcript.append(n).append('/').append(fail).append('/').append(translated).append(after).append('\n');
  }
  List<String> normal=render(JavaStockHomeInventory.class,4,0,true,false);
  for(String required:List.of("slot:10","slot:12","slot:14","slot:16","slot:22","slot:18","slot:19","slot:25","slot:26","deposit:10000","deposit:100000","withdraw:10000","withdraw-all","open:company-0")){if(!normal.contains(required))throw new AssertionError(required);checks++;}
  System.out.println("JAVA_STOCK_HOME_DIFFERENTIAL_PASS checks="+checks+" digest="+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(transcript.toString().getBytes(StandardCharsets.UTF_8))));
 }
}
