package cn.dogserver.core.io;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.configuration.file.YamlConfiguration;

public final class LegacyYamlBridge {
   private static final Field CORE = field("core");
   private static final Field GENERATIONS = field("dataGenerations");
   private static final Method WRITE = writer();

   private LegacyYamlBridge() {
   }

   public static void save(LegacyPluginAdapter var0, YamlConfiguration var1, File var2, String var3) {
      if (var1 != null && var2 != null) {
         try {
            DogServerCore var4 = (DogServerCore)CORE.get(var0);
            Map var5 = (Map)GENERATIONS.get(var0);
            AtomicLong var6 = (AtomicLong) (var5.computeIfAbsent(var2.getAbsolutePath(), var0x -> new AtomicLong()));
            long var7 = var6.incrementAndGet();
            BatchedYamlIO.saveGuarded(var4, var2, var1, var5x -> {
               try {
                  WRITE.invoke(var0, var2, var5x, var6, var7);
               } catch (ReflectiveOperationException var7x) {
                  throw new IllegalStateException("Legacy YAML commit failed", var7x);
               }
            });
         } catch (IllegalAccessException var9) {
            throw new IllegalStateException("Legacy YAML bridge unavailable", var9);
         }
      }
   }

   private static Field field(String var0) {
      try {
         Field var1 = LegacyPluginAdapter.class.getDeclaredField(var0);
         var1.setAccessible(true);
         return var1;
      } catch (Exception var2) {
         throw new ExceptionInInitializerError(var2);
      }
   }

   private static Method writer() {
      try {
         Method var0 = LegacyPluginAdapter.class.getDeclaredMethod("writeYamlIfCurrent", File.class, String.class, AtomicLong.class, long.class);
         var0.setAccessible(true);
         return var0;
      } catch (Exception var1) {
         throw new ExceptionInInitializerError(var1);
      }
   }
}
