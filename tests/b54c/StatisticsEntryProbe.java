package cn.dogserver.statistics.fixture;
import cn.dogserver.core.*;
import cn.dogserver.core.modules.StatsModule;
import java.lang.reflect.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;
import sun.misc.Unsafe;
/** Executes actual StatsModule.execute and LanguageService.text, not a copied aggregation oracle. */
public final class StatisticsEntryProbe {
 static final Unsafe U=unsafe();static List<String> events;static int step,fail,pattern;static boolean custom;
 static Unsafe unsafe(){try{Field f=Unsafe.class.getDeclaredField("theUnsafe");f.setAccessible(true);return(Unsafe)f.get(null);}catch(Exception e){throw new RuntimeException(e);}}
 static void tick(String e){events.add(e);if(++step==fail)throw new IllegalStateException("step-"+step);}
 public static final class Messages extends YamlConfiguration {
  @Override public String getString(String key,String fallback){tick("language:"+key);return (custom?"&aCUSTOM:":"")+key+":"+switch(key){case "stats.play-time"->"{days}/{hours}/{minutes}";case "stats.header","player-only"->"header";default->"{value}";};}
 }
 static int value(Statistic s,Material m){return switch(pattern){case 0->0;case 1->Integer.MAX_VALUE;case 2->Integer.MIN_VALUE;case 3->s.ordinal()*1031+(m==null?19:m.ordinal())*17;default->s==Statistic.PLAY_ONE_MINUTE?1729239:1234567;};}
 static Object zero(Class<?> c){if(!c.isPrimitive())return null;if(c==boolean.class)return false;if(c==int.class)return 0;if(c==long.class)return 0L;if(c==float.class)return 0f;if(c==double.class)return 0d;return 0;}
 static void field(Object o,Class<?> owner,String name,Object value)throws Exception{Field f=owner.getDeclaredField(name);f.setAccessible(true);f.set(o,value);}
 static List<String> run(boolean player,int kind,int failure,boolean translated)throws Exception{
  events=new ArrayList<>();step=0;fail=failure;pattern=kind;custom=translated;
  DogServerCore core=(DogServerCore)U.allocateInstance(DogServerCore.class);LanguageService language=(LanguageService)U.allocateInstance(LanguageService.class);field(language,LanguageService.class,"language",new Messages());field(core,DogServerCore.class,"language",language);
  CommandSender sender=(CommandSender)Proxy.newProxyInstance(StatisticsEntryProbe.class.getClassLoader(),new Class[]{player?Player.class:CommandSender.class},(p,m,a)->{
   if(m.getName().equals("getStatistic")){Statistic stat=(Statistic)a[0];Material material=a.length==2?(Material)a[1]:null;tick("stat:"+stat+":"+material);return value(stat,material);}
   if(m.getName().equals("sendMessage")){tick("send:"+String.valueOf(a[0]));return null;}
   if(m.getName().equals("getUniqueId"))return UUID.fromString("11111111-1111-1111-1111-111111111111");return zero(m.getReturnType());
  });
  try {boolean result=new StatsModule(core).execute(sender,new String[]{"ignored"});events.add("returned:"+result);}catch(Throwable e){events.add("throws:"+e.getClass().getName()+":"+e.getMessage());}
  return List.copyOf(events);
 }
 public static void main(String[] args)throws Exception{
  org.bukkit.UnsafeValues legacy=(org.bukkit.UnsafeValues)Proxy.newProxyInstance(StatisticsEntryProbe.class.getClassLoader(),new Class[]{org.bukkit.UnsafeValues.class},(p,m,a)->m.getReturnType()==Material.class?Material.AIR:zero(m.getReturnType()));
  org.bukkit.Server server=(org.bukkit.Server)Proxy.newProxyInstance(StatisticsEntryProbe.class.getClassLoader(),new Class[]{org.bukkit.Server.class},(p,m,a)->m.getName().equals("getUnsafe")?legacy:zero(m.getReturnType()));
  Field serverField=Bukkit.class.getDeclaredField("server");serverField.setAccessible(true);serverField.set(null,server);
  StringBuilder trace=new StringBuilder();int cases=0;
  for(Locale locale:List.of(Locale.ROOT,Locale.forLanguageTag("tr-TR"))){Locale.setDefault(locale);for(boolean player:new boolean[]{false,true})for(int kind=0;kind<5;kind++)for(int f=0;f<45;f++)for(boolean translated:new boolean[]{false,true}){trace.append(locale.toLanguageTag()).append('/').append(player).append('/').append(kind).append('/').append(f).append('/').append(translated).append(run(player,kind,f,translated)).append('\n');cases++;}}
  List<String> normal=run(true,4,0,false);if(!normal.contains("returned:true")||normal.stream().noneMatch(s->s.startsWith("send:stats.distance:"))||normal.stream().noneMatch(s->s.startsWith("stat:MINE_BLOCK:")))throw new AssertionError("entry failed before real output: "+normal);
  Files.writeString(Path.of(args[0]),trace.toString(),StandardCharsets.UTF_8);
  System.out.println("STATS_ENTRY_TRACE_PASS cases="+cases+" source="+StatsModule.class.getProtectionDomain().getCodeSource().getLocation()+" digest="+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.toString().getBytes(StandardCharsets.UTF_8))));
 }
}
