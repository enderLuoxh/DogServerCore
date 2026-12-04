package cn.dogserver.fixes;
import java.lang.reflect.*;import java.nio.file.*;import java.util.*;import org.bukkit.*;import org.bukkit.block.Block;import org.bukkit.entity.Player;import org.bukkit.plugin.*;import net.momirealms.craftengine.core.block.ImmutableBlockState;import net.momirealms.craftengine.bukkit.api.CraftEngineBlocks;
/** API-shaped simulation only, no third-party plugin initialization. */
public final class CropManifestProbe {
 enum Half{LOWER,UPPER}static int checks;static Map<String,Block> blocks=new HashMap<>();static List<String> attempts=new ArrayList<>();static Set<String> failures=new HashSet<>();
 static void check(boolean b,String s){checks++;if(!b)throw new AssertionError(s);}
 static String pos(int x,int y,int z){return x+":"+y+":"+z;}
 static Object zero(Class<?> t){if(!t.isPrimitive())return null;if(t==boolean.class)return false;if(t==int.class)return 0;if(t==long.class)return 0L;return 0;}
 static Block block(int x,int y,int z){return blocks.computeIfAbsent(pos(x,y,z),k->(Block)Proxy.newProxyInstance(CropManifestProbe.class.getClassLoader(),new Class[]{Block.class},(p,m,a)->switch(m.getName()){
 case "getX"->x;case "getY"->y;case "getZ"->z;case "getRelative"->block(x+(Integer)a[0],y+(Integer)a[1],z+(Integer)a[2]);case "getType"->Material.WHEAT;case "hashCode"->System.identityHashCode(p);case "equals"->p==a[0];case "toString"->k;default->zero(m.getReturnType());}));}
 static ImmutableBlockState state(String id,int age,Boolean rope,String half){Map<String,Comparable> p=new HashMap<>();if(age>=0)p.put("age",age);if(rope!=null)p.put("ropelogged",rope);if(half!=null)p.put("half",half.equals("upper")?Half.UPPER:Half.LOWER);return new ImmutableBlockState(id,p);}
 static Block plant(int x,int y,String id,int age,Boolean rope,String half){Block b=block(x,y,0);CraftEngineBlocks.STATES.put(b,state(id,age,rope,half));return b;}
 static void reset(){CraftEngineBlocks.STATES.clear();blocks.clear();attempts.clear();failures.clear();}
 static Player player(){return (Player)Proxy.newProxyInstance(CropManifestProbe.class.getClassLoader(),new Class[]{Player.class},(p,m,a)->{
 if(m.getName().equals("breakBlock")){Block b=(Block)a[0];String key=b.toString();attempts.add(key);if(failures.contains(key))return false;var s=CraftEngineBlocks.STATES.remove(b);if(s!=null&&s.id.equals("farmersdelight:advanced_pitcher_crop"))CraftEngineBlocks.STATES.remove(b.getRelative(0,1,0));return true;}return zero(m.getReturnType());});}
 public static void main(String[] args)throws Exception {
  Plugin plugin=(Plugin)Proxy.newProxyInstance(CropManifestProbe.class.getClassLoader(),new Class[]{Plugin.class},(p,m,a)->zero(m.getReturnType()));
  PluginManager pm=(PluginManager)Proxy.newProxyInstance(CropManifestProbe.class.getClassLoader(),new Class[]{PluginManager.class},(p,m,a)->m.getName().equals("getPlugin")&&a[0].equals("CraftEngine")?plugin:zero(m.getReturnType()));
  Server server=(Server)Proxy.newProxyInstance(CropManifestProbe.class.getClassLoader(),new Class[]{Server.class},(p,m,a)->m.getName().equals("getPluginManager")?pm:zero(m.getReturnType()));Field f=Bukkit.class.getDeclaredField("server");f.setAccessible(true);f.set(null,server);
  for(String row:Files.readAllLines(Path.of(args[0]))){String[] v=row.split("\t");String id=v[0];int max=Integer.parseInt(v[1]);boolean doubled=Boolean.parseBoolean(v[2]);check(CraftEngineCrops.isCropId(id),"manifest positive "+id);
   if(max<0){check(CraftEngineCrops.matureOfState(state(id,-1,null,doubled?"upper":null)),"one-shot wild "+id);continue;}
   for(int age=0;age<=max+1;age++)for(String half:doubled?List.of("lower","upper"):List.of("single"))check(CraftEngineCrops.matureOfState(state(id,age,id.equals("farmersdelight:tomatoes")?false:null,half.equals("single")?null:half))==(age==max),id+" age="+age+" half="+half);
   check(!CraftEngineCrops.matureOfState(state(id,-1,id.equals("farmersdelight:tomatoes")?false:null,doubled?"lower":null)),"age required "+id);
  }
  for(String id:Files.readAllLines(Path.of(args[1])))check(!CraftEngineCrops.isCropId(id),"manifest non-crop rejected "+id);
  for(int age=0;age<=8;age++)check(CraftEngineCrops.matureOfState(state("farmersdelight:tomatoes",age,true,null))==(age==3),"roped age "+age);
  check(!CraftEngineCrops.matureOfState(state("farmersdelight:tomatoes",7,null,null)),"unknown rope state rejected");
  for(String id:List.of("farmersdelight:onion_crop","farmersdelight:rice_crop","farmersdelight:rope","farmersdelight:rice_bale","farmersdelight:tomato_crate","farmersdelight:onion_bag","farmersdelight:stove","farmersdelight:advanced_pumpkin_stem","farmersdelight:attached_advanced_pumpkin_stem","farmersdelight:advanced_melon_stem","farmersdelight:attached_advanced_melon_stem","other:cabbages","minecraft:carrots"))check(!CraftEngineCrops.isCropId(id),"negative identity "+id);
  for(String id:List.of("farmersdelight:rice","farmersdelight:wild_rice","farmersdelight:advanced_pitcher_crop")){
   reset();int age=id.contains("wild_")?-1:id.endsWith("rice")?3:4;
   Block lower=plant(0,64,id,age,null,"lower"),upper=plant(0,65,id,age,null,"upper");Block anchor=id.endsWith("pitcher_crop")?lower:upper;
   check(CraftEngineCrops.harvestBlock(lower,CraftEngineBlocks.STATES.get(lower))==anchor,"lower normalized "+id);check(CraftEngineCrops.harvestBlock(upper,CraftEngineBlocks.STATES.get(upper))==anchor,"upper normalized "+id);
   plant(1,64,id,age,null,"lower");plant(1,65,id,age,null,"upper");
   check(CraftEngineCrops.breakConnected(player(),anchor,id,9)==1,"one adjacent plant "+id);check(attempts.size()==1,"no double drops "+id);check(attempts.getFirst().equals(id.endsWith("pitcher_crop")?"1:64:0":"1:65:0"),"correct harvest half "+id);
   reset();lower=plant(0,64,id,age,null,"lower");check(CraftEngineCrops.harvestBlock(lower,CraftEngineBlocks.STATES.get(lower))==null,"missing half rejected "+id);
  }
  reset();Block root=plant(0,64,"farmersdelight:onions",7,null,null);plant(1,64,"farmersdelight:onions",7,null,null);plant(2,64,"farmersdelight:onions",7,null,null);plant(-1,64,"farmersdelight:cabbages",7,null,null);failures.add("1:64:0");check(CraftEngineCrops.breakConnected(player(),root,"farmersdelight:onions",8)==0,"cancel/failure barrier");check(attempts.equals(List.of("1:64:0")),"no cross species or traversal after failed break");
  failures.clear();attempts.clear();check(CraftEngineCrops.breakConnected(player(),root,"farmersdelight:onions",1)==1,"configured limit");check(attempts.size()==1,"once only");
  reset();root=plant(0,64,"farmersdelight:tomatoes",7,false,null);plant(1,64,"farmersdelight:tomatoes",3,true,null);plant(2,64,"farmersdelight:tomatoes",2,true,null);check(CraftEngineCrops.breakConnected(player(),root,"farmersdelight:tomatoes",9)==1,"same tomato species variants, immature barrier");
  check(CraftEngineCrops.breakConnected(player(),root,"farmersdelight:tomatoes",0)==0,"zero limit");
  // Invoke the actual Bukkit listener: a custom WHEAT carrier must return before vanilla traversal.
  reset();Block carrier=plant(0,64,"farmersdelight:advanced_wheat",7,null,null);
  Field uf=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");uf.setAccessible(true);var unsafe=(sun.misc.Unsafe)uf.get(null);
  var listener=(DogSurvivalFixes)unsafe.allocateInstance(DogSurvivalFixes.class);
  listener.onBreak(new org.bukkit.event.block.BlockBreakEvent(carrier,player()));check(attempts.isEmpty(),"actual vanilla listener excludes custom carrier before touching vanilla state");
  System.out.println("CROP_MANIFEST_API_SIMULATION_PASS checks="+checks+" source="+CraftEngineCrops.class.getProtectionDomain().getCodeSource().getLocation());
 }
}
