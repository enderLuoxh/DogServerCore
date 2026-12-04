package com.fluxcraft.MiaoMenu.foliacall;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;

public final class FoliaFactory {
   private static final boolean IS_FOLIA;
   private static final FoliaAdapter ADAPTER;

   public static FoliaAdapter getAdapter() {
      return ADAPTER;
   }

   public static boolean isFolia() {
      return IS_FOLIA;
   }

   static {
      boolean var0;
      try {
         Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
         var0 = true;
      } catch (ClassNotFoundException var2) {
         var0 = false;
      }

      IS_FOLIA = var0;
      ADAPTER = var0 ? new FoliaFactory.FoliaSchedulerAdapter() : new FoliaFactory.BukkitSchedulerAdapter();
   }

   private static final class BukkitSchedulerAdapter implements FoliaAdapter {
      private final BukkitScheduler scheduler = Bukkit.getScheduler();

      @Override
      public void runTaskLaterForEntity(Plugin var1, Entity var2, Runnable var3, long var4) {
         this.scheduler.runTaskLater(var1, var3, var4);
      }
   }

   private static final class FoliaSchedulerAdapter implements FoliaAdapter {
      @Override
      public void runTaskLaterForEntity(Plugin var1, Entity var2, Runnable var3, long var4) {
         var2.getScheduler().runDelayed(var1, var1x -> var3.run(), null, var4);
      }
   }
}
