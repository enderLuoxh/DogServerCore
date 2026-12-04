package cn.dogserver.statistics.fixture;
import io.papermc.paper.registry.*;
import java.lang.reflect.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.BlockType;
import org.bukkit.inventory.ItemType;
/** Offline material classification used identically by both real StatsModule JARs. */
public final class StatisticsRegistry implements RegistryAccess {
 public <T extends Keyed> Registry<T> getRegistry(Class<T> type){return registry(type);}
 @SuppressWarnings("unchecked") public <T extends Keyed> Registry<T> getRegistry(RegistryKey<T> key){return (Registry<T>)registry((Class)(key==RegistryKey.BLOCK?BlockType.class:key==RegistryKey.ITEM?ItemType.class:Keyed.class));}
 @SuppressWarnings("unchecked") static <T extends Keyed> Registry<T> registry(Class<T> type){return (Registry<T>)Proxy.newProxyInstance(StatisticsRegistry.class.getClassLoader(),new Class[]{Registry.class},(p,m,a)->{
  if(m.getName().equals("get")||m.getName().equals("getOrThrow")){
   NamespacedKey key=(NamespacedKey)a[0];String name=key.getKey();boolean exists=type==BlockType.class?Set.of("stone","dirt","water").contains(name):type==ItemType.class&&Set.of("stone","dirt","paper").contains(name);
   if(!exists)return null;
   return Proxy.newProxyInstance(StatisticsRegistry.class.getClassLoader(),new Class[]{type},(v,n,b)->switch(n.getName()){case "getKey"->key;case "toString"->name;case "hashCode"->name.hashCode();case "equals"->v==b[0];default->zero(n.getReturnType());});
  }
  if(m.getName().equals("iterator"))return Collections.emptyIterator();if(m.getName().equals("stream"))return java.util.stream.Stream.empty();return zero(m.getReturnType());
 });}
 static Object zero(Class<?> c){if(!c.isPrimitive())return null;if(c==boolean.class)return false;if(c==int.class)return 0;if(c==long.class)return 0L;if(c==float.class)return 0f;if(c==double.class)return 0d;return 0;}
}
