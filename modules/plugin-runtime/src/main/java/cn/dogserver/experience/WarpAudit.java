package cn.dogserver.experience;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

public final class WarpAudit {
   private static final int LIMIT = 1024;
   private static final long INTERVAL = 60000000000L;
   private static final LinkedHashMap<String, long[]> LAST = new LinkedHashMap<>();

   public static synchronized String message(String var0, long var1) {
      long[] var3 = LAST.get(var0);
      if (var3 != null && var1 - var3[0] < 60000000000L) {
         var3[1]++;
         return null;
      }

      long var4 = var3 == null ? 0L : var3[1];
      LAST.remove(var0);

      while (LAST.size() >= 1024) {
         LAST.remove(LAST.keySet().iterator().next());
      }

      LAST.put(var0, new long[]{var1, 0L});
      return "公共传送点 " + var0 + " 的世界身份与保存记录不符，已阻止本次传送，请管理员核实后更新。" + (var4 == 0L ? "" : "（过去60秒抑制重复警告 " + var4 + " 条）");
   }

   public static void warn(Object var0) {
      try {
         Field var1 = var0.getClass().getDeclaredField("id");
         var1.setAccessible(true);
         String var2 = message(String.valueOf(var1.get(var0)), System.nanoTime());
         Plugin var3 = Bukkit.getPluginManager().getPlugin("DogServerCore");
         if (var2 != null && var3 != null && var3.isEnabled()) {
            var3.getLogger().warning(var2);
         }
      } catch (ReflectiveOperationException var4) {
         throw new IllegalStateException("Cannot identify saved public warp", var4);
      }
   }

   public static synchronized void reset() {
      LAST.clear();
   }

   public static synchronized int size() {
      return LAST.size();
   }
}
