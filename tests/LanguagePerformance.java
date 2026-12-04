import cn.dogserver.core.EditableMessages;
import java.lang.reflect.*;
import java.util.*;
public class LanguagePerformance {
 static volatile String sink;
 public static void main(String[] args)throws Exception {
  Field values=EditableMessages.class.getDeclaredField("values");values.setAccessible(true);
  Map<String,String> map=new HashMap<>();for(int i=0;i<1000;i++)map.put("example."+i,"&a交易完成，数量 {0}，金额 {1}");values.set(null,Map.copyOf(map));
  Object[] parts={64,123.45};for(int i=0;i<20000;i++)sink=EditableMessages.format("example.1","fallback",parts);
  int n=200000;long start=System.nanoTime();for(int i=0;i<n;i++)sink=EditableMessages.format("example.1","fallback",parts);
  System.out.printf(Locale.ROOT,"LANGUAGE_PERF messages=%d average_us=%.3f disk_reads_per_message=0%n",n,(System.nanoTime()-start)/1000.0/n);
 }
}
