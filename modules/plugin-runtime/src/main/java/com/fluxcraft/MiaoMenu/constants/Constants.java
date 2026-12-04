package com.fluxcraft.MiaoMenu.constants;

public final class Constants {
   private Constants() {
   }

   public static String stripLeadingSlash(String var0) {
      if (var0 == null) {
         return "";
      } else {
         return var0.startsWith("/") ? var0.substring(1) : var0;
      }
   }

   public static class Config {
      public static final int INVENTORY_MAX_ROWS = 6;
      public static final int INVENTORY_MIN_ROWS = 1;
      public static final int INVENTORY_ROW_SIZE = 9;
      public static final int TITLE_MAX_LENGTH = 32;
      public static final int DEFAULT_MENU_ROWS = 3;
   }
}
