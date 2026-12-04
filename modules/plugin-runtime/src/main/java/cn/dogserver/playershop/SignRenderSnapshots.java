package cn.dogserver.playershop;

import net.kyori.adventure.text.Component;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;

public final class SignRenderSnapshots {
   private SignRenderSnapshots() {
   }

   public static void blank(Player var0, Sign var1) {
      Sign var2 = (Sign)var1.copy();

      for (Side var6 : Side.values()) {
         for (int var7 = 0; var7 < 4; var7++) {
            var2.getSide(var6).line(var7, Component.empty());
         }
      }

      var0.sendBlockUpdate(var1.getLocation(), var2);
   }
}
