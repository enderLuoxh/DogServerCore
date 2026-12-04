package cn.dogserver.skins;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

final class JavaPremiumSkinApplier {
   private JavaPremiumSkinApplier() {
   }

   static boolean accepts(String var0, boolean var1, String var2) {
      return "JAVA".equals(var0) && !var1 && var2 != null && !var2.isBlank();
   }

   static boolean apply(Player var0, String var1, String var2) {
      if (!Bukkit.isPrimaryThread()) {
         throw new IllegalStateException("Skin profile changes require the server thread");
      }

      if (var0.isOnline() && var1 != null && !var1.isBlank() && var2 != null && !var2.isBlank()) {
         PlayerProfile var3 = var0.getPlayerProfile();
         var3.getProperties().removeIf(var0x -> "textures".equals(var0x.getName()));
         var3.getProperties().add(new ProfileProperty("textures", var1, var2));
         var0.setPlayerProfile(var3);
         boolean var4 = var0.getPlayerProfile()
            .getProperties()
            .stream()
            .anyMatch(var2x -> "textures".equals(var2x.getName()) && var1.equals(var2x.getValue()) && var2.equals(var2x.getSignature()));
         if (var4) {
            var0.sendHealthUpdate();
         }

         return var4;
      } else {
         return false;
      }
   }
}
