package cn.dogserver.core.audit;

import cn.dogserver.core.DogServerCore;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import net.coreprotect.event.CoreProtectPreLogEvent;
import org.bukkit.Location;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.PluginManager;

public final class CoreProtectWorldFilter implements Listener {
   private static final String CONFIG = "coreprotect-world-filter.";
   private final Set<String> worlds;
   private final List<String> prefixes;

   private CoreProtectWorldFilter(List<String> var1, List<String> var2) {
      this.worlds = normalize(var1).stream().collect(Collectors.toUnmodifiableSet());
      this.prefixes = normalize(var2);
   }

   public static void register(DogServerCore var0) {
      PluginManager var1 = var0.getServer().getPluginManager();
      if (var0.isEnabled() && var1.isPluginEnabled("CoreProtect")) {
         FileConfiguration var2 = var0.getConfig();
         if (var2.getBoolean("coreprotect-world-filter.enabled", true)) {
            try {
               CoreProtectWorldFilter var3 = new CoreProtectWorldFilter(
                  var2.contains("coreprotect-world-filter.excluded-worlds")
                     ? var2.getStringList("coreprotect-world-filter.excluded-worlds")
                     : List.of("bedwars"),
                  var2.contains("coreprotect-world-filter.excluded-world-prefixes")
                     ? var2.getStringList("coreprotect-world-filter.excluded-world-prefixes")
                     : List.of("dogbedwars_room_")
               );
               var1.registerEvents(var3, var0);
               var0.getLogger().info("已启用 CoreProtect 世界记录过滤。");
            } catch (LinkageError var4) {
               var0.getLogger().warning("当前 CoreProtect 缺少兼容的预记录事件，世界记录过滤未启用。");
            }
         }
      }
   }

   private static List<String> normalize(List<String> var0) {
      return var0.stream().map(String::strip).filter(var0x -> !var0x.isEmpty()).map(var0x -> var0x.toLowerCase(Locale.ROOT)).distinct().toList();
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void onPreLog(CoreProtectPreLogEvent var1) {
      Location var2 = var1.getLocation();
      if (var2 != null && var2.getWorld() != null) {
         String var3 = var2.getWorld().getName().toLowerCase(Locale.ROOT);
         if (this.worlds.contains(var3)) {
            var1.setCancelled(true);
         } else {
            for (String var5 : this.prefixes) {
               if (var3.startsWith(var5)) {
                  var1.setCancelled(true);
                  return;
               }
            }
         }
      }
   }
}
