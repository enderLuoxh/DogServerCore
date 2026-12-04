package org.heroluex.qRTP;

import java.io.File;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

public class QrtpExpansion extends PlaceholderExpansion {
   private final QRTP plugin;
   private final YamlConfiguration playerData;
   private final File playerDataFile;

   public QrtpExpansion(QRTP var1, YamlConfiguration var2, File var3) {
      this.plugin = var1;
      this.playerData = var2;
      this.playerDataFile = var3;
   }

   @Override
   public String getIdentifier() {
      return "qrtp";
   }

   @Override
   public String getAuthor() {
      return "Heroluex";
   }

   @Override
   public String getVersion() {
      return this.plugin.getDescription().getVersion();
   }

   @Override
   public String onPlaceholderRequest(Player var1, String var2) {
      if (var2.equalsIgnoreCase("global_usage_count")) {
         int var7 = 0;

         for (String var9 : this.playerData.getKeys(false)) {
            var7 += this.playerData.getInt(var9 + ".rtp_count", 0);
         }

         return String.valueOf(var7);
      } else if (!var2.equalsIgnoreCase("global_blocks_count")) {
         if (var1 == null) {
            return "";
         } else {
            String var6 = var1.getUniqueId().toString();
            if (var2.equalsIgnoreCase("player_usage_count") || var2.equalsIgnoreCase("rtp_count")) {
               return String.valueOf(this.playerData.getInt(var6 + ".rtp_count", 0));
            } else {
               return !var2.equalsIgnoreCase("player_blocks_count") && !var2.equalsIgnoreCase("rtp_blocks")
                  ? ""
                  : String.valueOf((int)this.playerData.getDouble(var6 + ".rtp_blocks", 0.0));
            }
         }
      } else {
         int var3 = 0;

         for (String var5 : this.playerData.getKeys(false)) {
            var3 += (int)this.playerData.getDouble(var5 + ".rtp_blocks", 0.0);
         }

         return String.valueOf(var3);
      }
   }
}
