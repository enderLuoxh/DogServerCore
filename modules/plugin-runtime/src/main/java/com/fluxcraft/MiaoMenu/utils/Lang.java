package com.fluxcraft.MiaoMenu.utils;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

public final class Lang {
   private static MiaoMenu plugin;
   private static final LegacyComponentSerializer AMPERSAND = LegacyComponentSerializer.legacyAmpersand();
   private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.legacySection();

   public static void init(MiaoMenu var0) {
      plugin = var0;
   }

   public static String get(String var0) {
      if (plugin == null) {
         return var0;
      }

      String var1 = plugin.getConfig().getString("messages." + var0);
      if (var1 == null) {
         var1 = plugin.getConfig().getString(var0);
      }

      return var1 == null ? var0 : SECTION.serialize(AMPERSAND.deserialize(var1));
   }
}
