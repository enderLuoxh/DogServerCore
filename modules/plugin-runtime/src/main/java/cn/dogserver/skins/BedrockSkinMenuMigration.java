package cn.dogserver.skins;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import org.bukkit.configuration.file.YamlConfiguration;

final class BedrockSkinMenuMigration {
   static boolean apply(Path var0) throws IOException {
      if (!Files.isRegularFile(var0)) {
         return false;
      }

      YamlConfiguration var1 = YamlConfiguration.loadConfiguration(var0.toFile());
      ArrayList<java.util.Map<?, ?>> var2 = new ArrayList<>(var1.getMapList("menu.items"));
      if (!var2.removeIf(var0x -> isSkinCommand(var0x.get("command")))) {
         return false;
      }

      Path var3 = var0.resolveSibling(var0.getFileName() + ".before-java-only-skins");
      if (!Files.exists(var3)) {
         Files.copy(var0, var3);
      }

      var1.set("menu.items", var2);
      var1.save(var0.toFile());
      return true;
   }

   static boolean isSkinCommand(Object var0) {
      if (!(var0 instanceof String var1)) {
         return false;
      } else {
         String var2 = var1.trim().toLowerCase(Locale.ROOT);
         if (var2.startsWith("/")) {
            var2 = var2.substring(1);
         }

         String var3 = var2.split("\\s+", 2)[0];
         if (var3.contains(":")) {
            var3 = var3.substring(var3.indexOf(58) + 1);
         }

         return var3.equals("skin") || var3.equals("skins") || var3.equals("dogskin");
      }
   }
}
