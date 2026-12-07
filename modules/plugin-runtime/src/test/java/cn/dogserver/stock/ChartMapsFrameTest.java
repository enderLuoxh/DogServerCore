package cn.dogserver.stock;

import java.lang.reflect.*;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.*;
import org.bukkit.util.Vector;

/** Real Bukkit event objects, inert item metadata and inventory; no server/client is started. */
public final class ChartMapsFrameTest {
   static int checks, mutations;
   static Object unsafe;
   static final NamespacedKey KEY=new NamespacedKey("dogservercore","stock_chart_tool");
   static ItemStack main,off,cursor;
   static final ItemStack[] storage=new ItemStack[36];
   public static void main(String[] args) throws Exception {
      Field f=Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");f.setAccessible(true);unsafe=f.get(null);
      ChartMaps maps=allocate(ChartMaps.class);
      field(maps,"key",KEY); field(maps,"selections",new HashMap<>()); field(maps,"issued",new HashMap<>());
      PlayerInventory inventory=proxy(PlayerInventory.class,(p,m,a)->switch(m.getName()) {
         case "getItem" -> a[0] instanceof EquipmentSlot s ? (s==EquipmentSlot.HAND?main:off) : storage[(int)a[0]];
         case "getItemInMainHand" -> main;
         case "getItemInOffHand" -> off;
         case "getStorageContents" -> storage.clone();
         case "setItem" -> { mutations++;storage[(int)a[0]]=(ItemStack)a[1];yield null; }
         case "setItemInOffHand" -> { mutations++;off=(ItemStack)a[0];yield null; }
         default -> zero(m.getReturnType());
      });
      Player player=proxy(Player.class,(p,m,a)->switch(m.getName()) {
         case "getInventory" -> inventory;
         case "getUniqueId" -> UUID.fromString("12345678-1234-1234-1234-123456789012");
         case "getItemOnCursor" -> cursor;
         case "setItemOnCursor" -> { mutations++;cursor=(ItemStack)a[0];yield null; }
         case "isOp" -> false;
         default -> zero(m.getReturnType());
      });
      ItemStack chart=stack(Material.FILLED_MAP,KEY,PersistentDataType.BYTE);
      ItemStack ordinary=stack(Material.FILLED_MAP,null,null);
      ItemStack wrongType=stack(Material.FILLED_MAP,KEY,PersistentDataType.STRING);
      ItemStack wrongNamespace=stack(Material.FILLED_MAP,new NamespacedKey("other","stock_chart_tool"),PersistentDataType.BYTE);
      ItemStack wrongMaterial=stack(Material.MAP,KEY,PersistentDataType.BYTE);
      List<ItemStack> unmarked=Arrays.asList(ordinary,wrongType,wrongNamespace,wrongMaterial,null);
      for(Class<? extends Entity> target:List.of(ItemFrame.class,GlowItemFrame.class)) {
         Entity frame=proxy(target,(p,m,a)->{if(m.getName().startsWith("set"))throw new AssertionError("frame modified");return zero(m.getReturnType());});
         for(EquipmentSlot hand:List.of(EquipmentSlot.HAND,EquipmentSlot.OFF_HAND)) {
            main=hand==EquipmentSlot.HAND?chart:ordinary;off=hand==EquipmentSlot.OFF_HAND?chart:ordinary;
            var event=new PlayerInteractEntityEvent(player,frame,hand); maps.useOnItemFrame(event);
            check(target.getSimpleName()+" "+hand+" chart denied",event.isCancelled());
            var at=new PlayerInteractAtEntityEvent(player,frame,new Vector(),hand);maps.useAtItemFrame(at);
            check(target.getSimpleName()+" "+hand+" at-entity denied",at.isCancelled());
            for(ItemStack item:unmarked) {
               main=hand==EquipmentSlot.HAND?item:chart;off=hand==EquipmentSlot.OFF_HAND?item:chart;
               event=new PlayerInteractEntityEvent(player,frame,hand); maps.useOnItemFrame(event);
               check(target.getSimpleName()+" "+hand+" ordinary/wrong marker allowed",!event.isCancelled());
            }
         }
      }
      main=chart;off=chart;
      Entity armor=proxy(ArmorStand.class,(p,m,a)->zero(m.getReturnType()));
      var unrelated=new PlayerInteractEntityEvent(player,armor,EquipmentSlot.HAND);maps.useOnItemFrame(unrelated);
      check("other entity unaffected",!unrelated.isCancelled());
      check("frame interactions do not consume/clear items",mutations==0 && main==chart && off==chart);
      check("cutting board clicked chart still guarded",ChartMaps.isCuttingBoardChartInput(chart,ordinary,KEY));
      check("cutting board main-hand safeguard preserved",ChartMaps.isCuttingBoardChartInput(ordinary,chart,KEY));
      check("cutting board ordinary maps allowed",!ChartMaps.isCuttingBoardChartInput(ordinary,ordinary,KEY));
      storage[0]=chart;storage[1]=ordinary;off=chart;cursor=chart;
      var cancelled=new PlayerItemHeldEvent(player,0,1);cancelled.setCancelled(true);maps.held(cancelled);
      check("cancelled slot switch keeps chart",storage[0]==chart);
      maps.held(new PlayerItemHeldEvent(player,0,1));
      check("slot switch clears marked chart",storage[0]==null && off==null && cursor==null);
      check("slot switch preserves ordinary map",storage[1]==ordinary);
      EventHandler annotation=ChartMaps.class.getMethod("useOnItemFrame",PlayerInteractEntityEvent.class).getAnnotation(EventHandler.class);
      check("frame handler priority/cancel contract",annotation.priority()==EventPriority.HIGHEST && annotation.ignoreCancelled());
      System.out.println("CHART_MAP_FRAME_PASS checks="+checks+"; OFFLINE EVENT HARNESS ONLY");
   }
   static final class Stack extends ItemStack {
      Material material;ItemMeta meta;
      @Override public Material getType(){return material;}
      @Override public boolean hasItemMeta(){return meta!=null;}
      @Override public ItemMeta getItemMeta(){return meta;}
   }
   static ItemStack stack(Material material,NamespacedKey key,PersistentDataType<?,?> type) throws Exception {
      Stack stack=allocate(Stack.class);stack.material=material;
      PersistentDataContainer pdc=proxy(PersistentDataContainer.class,(p,m,a)->m.getName().equals("has") ? Objects.equals(key,a[0]) && a.length==2 && type==a[1] : zero(m.getReturnType()));
      stack.meta=proxy(ItemMeta.class,(p,m,a)->switch(m.getName()) {
         case "getPersistentDataContainer" -> pdc;
         case "hasDisplayName" -> true;
         case "getDisplayName" -> "Stock chart - display names are not identity";
         default -> zero(m.getReturnType());
      }); return stack;
   }
   @SuppressWarnings("unchecked") static <T> T proxy(Class<T> type,InvocationHandler handler){return (T)Proxy.newProxyInstance(ChartMapsFrameTest.class.getClassLoader(),new Class<?>[]{type},handler);}
   @SuppressWarnings("unchecked") static <T> T allocate(Class<T> type) throws Exception{return (T)unsafe.getClass().getMethod("allocateInstance",Class.class).invoke(unsafe,type);}
   static void field(Object target,String name,Object value)throws Exception{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);}
   static Object zero(Class<?> t){if(!t.isPrimitive()||t==void.class)return null;if(t==boolean.class)return false;if(t==int.class)return 0;if(t==long.class)return 0L;if(t==double.class)return 0d;if(t==float.class)return 0f;if(t==short.class)return (short)0;if(t==byte.class)return (byte)0;return (char)0;}
   static void check(String name,boolean pass){checks++;if(!pass)throw new AssertionError(name);System.out.println("PASS "+name);}
}
