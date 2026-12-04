import cn.dogserver.core.DogServerCore;
import org.heroluex.qRTP.QRTP;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.block.*;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.*;
import org.bukkit.scheduler.BukkitTask;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Synthetic player/world inputs inside the real isolated Paper entry point.
 * No actual player, terrain write, chunk generation or successful teleport. */
public final class QrtpNativeTest {
 static int checks; static final StringBuilder evidence=new StringBuilder();
 static void ok(boolean v,String label){checks++;if(!v)throw new AssertionError("qRTP "+label);evidence.append(label).append('\n');}
 static Object get(Object o,String f)throws Exception{
  if(!(o instanceof QRTP))return CoreProbe.field(o,f);
  // Looking up every declared field eagerly resolves optional PlaceholderAPI.
  // Resolve only the requested owned field; do not install/activate an optional plugin just for reflection.
  Class<?> type=switch(f){
   case "settings"->Class.forName("org.heroluex.qRTP.RtpSettings",false,o.getClass().getClassLoader());
   case "safeLocationValidator"->Class.forName("org.heroluex.qRTP.SafeLocationValidator",false,o.getClass().getClassLoader());
   case "cooldowns","countdowns","activeRequests"->Map.class;
   case "requestQueue"->Queue.class;case "runningSearches"->int.class;default->throw new IllegalArgumentException(f);
  };
  try{return java.lang.invoke.MethodHandles.privateLookupIn(QRTP.class,java.lang.invoke.MethodHandles.lookup()).findGetter(QRTP.class,f,type).invoke(o);}
  catch(Throwable e){throw new RuntimeException(f,e);}
 }
 static void set(Object o,String f,Object v)throws Exception{Field x=o.getClass().getDeclaredField(f);x.setAccessible(true);x.set(o,v);}
 static Object invoke(Object o,String name,Class<?>[] types,Object... args)throws Exception{
  Method m=o.getClass().getDeclaredMethod(name,types);m.setAccessible(true);
  try{return m.invoke(o,args);}catch(InvocationTargetException e){throw new RuntimeException(name,e.getCause());}
 }
 static Player player(Player base,UUID id,boolean cooldownBypass){
  return (Player)Proxy.newProxyInstance(QrtpNativeTest.class.getClassLoader(),new Class[]{Player.class},(p,m,a)->{
   if(m.getName().equals("getUniqueId"))return id;
   if(m.getName().equals("hasPermission")&&String.valueOf(a[0]).startsWith("qrtp.bypass"))return cooldownBypass;
   if(m.getName().equals("hashCode"))return id.hashCode();
   if(m.getName().equals("equals"))return p==a[0];
   try{return m.invoke(base,a);}catch(InvocationTargetException e){throw e.getCause();}
  });
 }
 static World world(CoreProbe probe,Material ground,Material feet,Material head,List<String> trace){
  World[] holder=new World[1];
  holder[0]=(World)Proxy.newProxyInstance(QrtpNativeTest.class.getClassLoader(),new Class[]{World.class},(p,m,a)->switch(m.getName()){
   case "getMinHeight"->-64;case "getMaxHeight"->320;case "getName"->"synthetic-qrtp";
   case "getUID"->UUID.fromString("22222222-2222-2222-2222-222222222222");
   case "getKey"->NamespacedKey.minecraft("synthetic_qrtp");case "hashCode"->222;case "equals"->p==a[0];
   case "getBlockAt"->{int x=(int)a[0],y=(int)a[1],z=(int)a[2];trace.add(x+","+y+","+z);Material mat=y==79?ground:y==80?feet:y==81?head:Material.AIR;
    yield Proxy.newProxyInstance(QrtpNativeTest.class.getClassLoader(),new Class[]{Block.class},(bp,bm,ba)->switch(bm.getName()){
     case "getType"->mat;case "getBlockData"->mat.createBlockData();case "getBiome"->Biome.PLAINS;
     case "isLiquid"->mat==Material.WATER||mat==Material.LAVA;case "isPassable"->!mat.isSolid();
     case "getWorld"->holder[0];default->probe.defaultValue(bm.getReturnType());
    });
   }
   default->probe.defaultValue(m.getReturnType());
  });return holder[0];
 }
 @SuppressWarnings("unchecked") public static void run(CoreProbe probe,DogServerCore core,Player base)throws Exception{
  QRTP q=new QRTP(core);q.setModuleEnabled(true);q.onEnable();
  try{
   Object settings=get(q,"settings");World actual=base.getWorld();
   ok((int)get(settings,"maxConcurrentSearches")>0,"default positive concurrency");
   ok((int)get(settings,"attemptsPerTick")>0,"default bounded attempts per tick");
   ok(q.onTabComplete(base,Bukkit.getPluginCommand("qrtp"),"qrtp",new String[]{"re"}).equals(List.of("reload")),"command tab reload");
   long tasksBefore=Bukkit.getScheduler().getPendingTasks().size();
   ok(q.onCommand(base,Bukkit.getPluginCommand("rtp"),"rtp",new String[]{"world","__synthetic_missing__"}),"invalid world handled at command entry");
   ok(Bukkit.getScheduler().getPendingTasks().size()==tasksBefore,"invalid world queues no work");
   set(settings,"worldFilterMode","WHITELIST");set(settings,"worldFilterWorlds",List.of(actual.getWorldFolder().getName().toUpperCase(Locale.ROOT)));
   ok((boolean)invoke(q,"isWorldAllowed",new Class[]{Player.class,World.class},base,actual),"world folder alias case insensitive");
   set(settings,"worldFilterWorlds",List.of("__synthetic_missing__"));
   ok(!(boolean)invoke(q,"isWorldAllowed",new Class[]{Player.class,World.class},base,actual),"whitelist excludes unknown world");
   set(settings,"worldFilterMode","BLACKLIST");
   ok((boolean)invoke(q,"isWorldAllowed",new Class[]{Player.class,World.class},base,actual),"blacklist permits other world");
   set(settings,"worldFilterWorlds",List.of(actual.getWorldFolder().getName()));
   ok(!(boolean)invoke(q,"isWorldAllowed",new Class[]{Player.class,World.class},base,actual),"blacklist excludes configured world");
   set(settings,"worldFilterWorlds",List.of());
   Location from=new Location(actual,0.1,80,0.1);set(settings,"countdownMovementThreshold",0.0);
   ok(!(boolean)invoke(q,"hasMoved",new Class[]{Location.class,Location.class},from,new Location(actual,0.9,80,0.9)),"block movement threshold");
   ok((boolean)invoke(q,"hasMoved",new Class[]{Location.class,Location.class},from,new Location(actual,1.0,80,0.1)),"block crossing movement");
   set(settings,"countdownMovementThreshold",0.5);
   ok(!(boolean)invoke(q,"hasMoved",new Class[]{Location.class,Location.class},from,new Location(actual,0.6,80,0.1)),"metric movement exact boundary");
   ok((boolean)invoke(q,"hasMoved",new Class[]{Location.class,Location.class},from,new Location(actual,0.601,80,0.1)),"metric movement outside boundary");
   set(settings,"countdownMovementThreshold",0.0);set(settings,"countdownCancelOnMove",true);
   Player noBypass=player(base,base.getUniqueId(),false);Map<UUID,Long> cooldowns=(Map<UUID,Long>)get(q,"cooldowns");
   set(settings,"cooldownSeconds",30);cooldowns.put(base.getUniqueId(),System.currentTimeMillis()+30000);
   ok((boolean)invoke(q,"isOnCooldown",new Class[]{Player.class},noBypass),"active cooldown enforced");
   cooldowns.put(base.getUniqueId(),System.currentTimeMillis()-1);
   ok(!(boolean)invoke(q,"isOnCooldown",new Class[]{Player.class},noBypass)&&cooldowns.isEmpty(),"expired cooldown removed");
   Map<UUID,Object> countdowns=(Map<UUID,Object>)get(q,"countdowns");
   invoke(q,"startCountdown",new Class[]{Player.class,World.class,Biome.class},base,actual,null);
   Object session=countdowns.get(base.getUniqueId());BukkitTask task=(BukkitTask)get(session,"task");
   ok(countdowns.size()==1&&!task.isCancelled(),"countdown creates one scheduled task");
   Location start=base.getLocation();q.onPlayerMove(new PlayerMoveEvent(base,start,start.clone().add(1,0,0)));
   ok(countdowns.isEmpty()&&task.isCancelled(),"move event cancels countdown task");
   invoke(q,"startCountdown",new Class[]{Player.class,World.class,Biome.class},base,actual,null);
   q.onPlayerQuit(new PlayerQuitEvent(base,net.kyori.adventure.text.Component.empty()));
   ok(countdowns.isEmpty(),"quit event cancels countdown");
   // Exercise unchanged landing validator through synthetic blocks, with scan trace.
   set(settings,"neighborhoodCheckEnabled",false);set(settings,"avoidWater",true);set(settings,"avoidOceanBiomes",false);
   set(settings,"minY",Integer.MIN_VALUE);set(settings,"maxY",Integer.MAX_VALUE);
   Object validator=get(q,"safeLocationValidator");
   List<String> trace=new ArrayList<>();
   for(Material mat:List.of(Material.STONE,Material.AIR,Material.WATER,Material.LAVA,Material.MAGMA_BLOCK,Material.CACTUS,Material.OAK_LEAVES,Material.OAK_FENCE)){
    World w=world(probe,mat,Material.AIR,Material.AIR,trace);
    Object result=invoke(validator,"validate",new Class[]{Location.class,boolean.class},new Location(w,0.5,80,0.5),true);
    boolean safe=(boolean)invoke(result,"safe",new Class[]{});String reason=(String)invoke(result,"reason",new Class[]{});
    ok(safe==(mat==Material.STONE),"landing ground "+mat+" safe="+safe);evidence.append(reason).append('\n');
   }
   for(int y:List.of(-64,-63,318,319,320)){
    Object result=invoke(validator,"validate",new Class[]{Location.class,boolean.class},new Location(world(probe,Material.STONE,Material.AIR,Material.AIR,trace),0.5,y,0.5),true);
    evidence.append(y).append(':').append(invoke(result,"safe",new Class[]{})).append(':').append(invoke(result,"reason",new Class[]{})).append('\n');checks++;
   }
   evidence.append(trace).append('\n');
   // At command entry: one running + two waiting; fourth rejected; duplicate coalesced.
   set(settings,"maxConcurrentSearches",1);set(settings,"queueSize",2);set(settings,"countdownSeconds",0);set(settings,"worldFilterWorlds",List.of());
   for(int i=1;i<=4;i++)q.onCommand(player(base,new UUID(0,i),true),Bukkit.getPluginCommand("rtp"),"rtp",new String[0]);
   Map<?,?> active=(Map<?,?>)get(q,"activeRequests");Queue<?> queue=(Queue<?>)get(q,"requestQueue");
   ok((int)get(q,"runningSearches")==1&&queue.size()==2&&active.size()==3,"queue concurrency and capacity at command entry");
   int taskCount=Bukkit.getScheduler().getPendingTasks().size();
   q.onCommand(player(base,new UUID(0,1),true),Bukkit.getPluginCommand("rtp"),"rtp",new String[0]);
   ok(active.size()==3&&queue.size()==2&&Bukkit.getScheduler().getPendingTasks().size()==taskCount,"duplicate command creates no new task");
   List<BukkitTask> work=new ArrayList<>();for(Object request:active.values()){BukkitTask t=(BukkitTask)get(request,"task");if(t!=null)work.add(t);}
   q.onDisable();
   ok(active.isEmpty()&&queue.isEmpty()&&(int)get(q,"runningSearches")==0&&work.stream().allMatch(BukkitTask::isCancelled),"disable clears queues and cancels search tasks");
   System.out.println("QRTP_NATIVE_PASS checks="+checks+" trace_sha256="+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(evidence.toString().getBytes(StandardCharsets.UTF_8)))+" actual_teleports=0 generated_chunks=0");
  }finally{q.onDisable();HandlerList.unregisterAll((org.bukkit.event.Listener)q);Bukkit.getScheduler().cancelTasks(q);q.setModuleEnabled(false);}
 }
}
