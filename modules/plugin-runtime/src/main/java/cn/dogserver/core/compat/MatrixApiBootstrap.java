package cn.dogserver.core.compat;

import cn.dogserver.core.DogServerCore;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public final class MatrixApiBootstrap {
   private static final Map<Object, Integer> pending = new IdentityHashMap<>();
   private static final String JOB = "matrix-api-bootstrap";

   public static void start(Object var0, DogServerCore var1) {
      stop(var0, var1);
      pending.put(var0, 0);
      var1.kernel().onSecondGrid("matrix-compatibility", "matrix-api-bootstrap", 20L, () -> attempt(var0, var1));
   }

   public static void stop(Object var0, DogServerCore var1) {
      pending.remove(var0);
      var1.kernel().cancel("matrix-compatibility", "matrix-api-bootstrap");
   }

   private static Object call(Object var0, String var1, Class<?>[] var2, Object... var3) throws ReflectiveOperationException {
      Method var4 = var0.getClass().getDeclaredMethod(var1, var2);
      var4.setAccessible(true);
      return var4.invoke(var0, var3);
   }

   private static String describe(Throwable var0) {
      Throwable var1 = var0;

      while (var1.getCause() != null && var1.getCause() != var1) {
         var1 = var1.getCause();
      }

      String var2 = var1.getMessage();
      return var1.getClass().getSimpleName() + (var2 != null && !var2.isBlank() ? ": " + var2 : "");
   }

   private static void attempt(Object var0, DogServerCore var1) {
      Integer var2 = pending.get(var0);
      if (var2 != null) {
         if (var1.isEnabled() && Bukkit.getPluginManager().isPluginEnabled("Matrix")) {
            try {
               Plugin var3 = Bukkit.getPluginManager().getPlugin("Matrix");
               if (var3 == null || !var3.isEnabled()) {
                  stop(var0, var1);
                  return;
               }

               Object var4 = Class.forName("me.rerere.matrix.api.MatrixAPIProvider", true, var3.getClass().getClassLoader()).getMethod("getAPI").invoke(null);
               if (var4 != null) {
                  call(var0, "resolveApi", new Class[0]);
                  Field var5 = var0.getClass().getDeclaredField("matrixApi");
                  var5.setAccessible(true);
                  if (var5.get(var0) != null) {
                     for (Player var7 : Bukkit.getOnlinePlayers()) {
                        call(var0, "sync", new Class[]{Player.class}, var7);
                        call(var0, "refreshMatrixPermissions", new Class[]{Player.class}, var7);
                     }

                     stop(var0, var1);
                     return;
                  }
               }
            } catch (LinkageError | ReflectiveOperationException | RuntimeException var8) {
               if (var2 >= 59) {
                  var1.getLogger().warning("Matrix API unavailable after 60 seconds: " + describe(var8));
                  stop(var0, var1);
                  return;
               }
            }

            if (var2 >= 59) {
               var1.getLogger().warning("Matrix API not ready after 60 seconds; startup retry stopped.");
               stop(var0, var1);
            } else {
               pending.put(var0, var2 + 1);
            }
         } else {
            stop(var0, var1);
         }
      }
   }
}
