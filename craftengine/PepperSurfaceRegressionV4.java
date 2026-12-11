import java.nio.file.*;
import java.lang.reflect.Proxy;
import java.util.*;
import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.core.*;
import net.minecraft.core.registries.*;
import net.minecraft.resources.RegistryOps;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.levelgen.placement.*;
import org.snakeyaml.engine.v2.api.*;
public final class PepperSurfaceRegressionV4 {
 static int n;
 static void ck(boolean b,String s){if(!b)throw new AssertionError(s);n++;}
 @SuppressWarnings("unchecked") static Map<String,Object> m(Object x){return (Map<String,Object>)x;}
 @SuppressWarnings("unchecked") static List<Map<String,Object>> l(Object x){return (List<Map<String,Object>>)x;}
 static Map<String,Object> yaml(Path p)throws Exception{try(var r=Files.newBufferedReader(p)){return m(new Load(LoadSettings.builder().setAllowDuplicateKeys(false).build()).loadFromReader(r));}}
 static WorldGenLevel world(Block at,Block below){
   return (WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),new Class[]{WorldGenLevel.class},(o,me,a)->{
     if(me.getName().equals("getBlockState"))return (((BlockPos)a[0]).getY()==100?at:below).defaultBlockState();
     throw new UnsupportedOperationException(me.getName());
   });
 }
 public static void main(String[] a)throws Exception{
  var old=m(yaml(Path.of(a[0])).get("placed_features"));var now=m(yaml(Path.of(a[1])).get("placed_features"));
  var keys=old.keySet().stream().toList(); ck(keys.size()==3&&old.keySet().equals(now.keySet()),"preserve all version branches");
  var id="rusticdelight:patch_wild_bell_peppers";
  for(int i=0;i<keys.size();i++){
    var version=keys.get(i);var left=new HashMap<>(m(old.get(version)));var right=new HashMap<>(m(now.get(version)));
    if(i==0){ck(left.equals(right),"legacy unmodified");continue;}
    var orig=new HashMap<>(m(left.remove(id)));var updated=new HashMap<>(m(right.remove(id)));
    ck(left.equals(right),"other features unchanged");
    var p=l(orig.remove("placement"));var q=l(updated.remove("placement"));
    ck(orig.equals(updated),"all feature properties unchanged");
    ck(p.size()==q.size()&&q.size()==7,"placement stage count");
    for(int j:new int[]{0,1,2,3,4,6})ck(p.get(j).equals(q.get(j)),"rare/size/geometry/biome stage unchanged "+j);
  }
  SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
  var dirt=List.of(Blocks.DIRT,Blocks.COARSE_DIRT,Blocks.ROOTED_DIRT).stream().map(BuiltInRegistries.BLOCK::wrapAsHolder).toList();
  BuiltInRegistries.BLOCK.prepareTagReload(new net.minecraft.tags.TagLoader.LoadResult<>(Registries.BLOCK,Map.of(BlockTags.DIRT,dirt))).apply();
  ck(!Blocks.GRASS_BLOCK.defaultBlockState().is(BlockTags.DIRT),"fixture uses actual 26.3 split dirt tag");
  var ops=RegistryOps.create(JsonOps.INSTANCE,RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
  var p=l(m(m(now.get(keys.getLast())).get(id)).get("placement")); var gson=new Gson();
  var pred=((BlockPredicateFilter)PlacementModifier.CODEC.parse(ops,gson.toJsonTree(p.get(5))).getOrThrow()).predicate();
  for(var surface:List.of(Blocks.DIRT,Blocks.COARSE_DIRT,Blocks.ROOTED_DIRT,Blocks.GRASS_BLOCK,Blocks.PODZOL,Blocks.MYCELIUM))
   ck(pred.test(world(Blocks.AIR,surface),new BlockPos(1,100,1)),"accepted "+surface);
  for(var surface:List.of(Blocks.SHORT_GRASS,Blocks.SAND,Blocks.STONE,Blocks.BEDROCK,Blocks.WATER,Blocks.JUNGLE_LEAVES))
   ck(!pred.test(world(Blocks.AIR,surface),new BlockPos(1,100,1)),"rejected "+surface);
  ck(!pred.test(world(Blocks.WATER,Blocks.GRASS_BLOCK),new BlockPos(1,100,1)),"water cover rejects");
  ck(!pred.test(world(Blocks.STONE,Blocks.GRASS_BLOCK),new BlockPos(1,100,1)),"solid cover rejects");
  var b=m(yaml(Path.of(a[2])).get("blocks"));
  for(String c:List.of("","pale_","dark_")){
    var behavior=m(m(b.get("rusticdelight:wild_"+c+"bell_peppers")).get("behavior"));
    ck(List.of("minecraft:grass_block","minecraft:podzol","minecraft:mycelium").equals(behavior.get("bottom_blocks")),"exact bush surfaces "+c);
    ck(List.of("minecraft:dirt").equals(behavior.get("bottom_block_tags")),"existing dirt preserved "+c);
  }
  System.out.println("PASS "+n+" pepper v4 assertions with native Paper 26.3 predicate; no server or generated chunks.");
 }
}