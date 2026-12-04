package org.heroluex.qRTP;

import org.bukkit.Location;
import org.bukkit.scheduler.BukkitTask;

final class CountdownSession {
   final Location startLocation;
   private final BukkitTask task;

   CountdownSession(Location var1, BukkitTask var2) {
      this.startLocation = var1;
      this.task = var2;
   }

   void cancel() {
      this.task.cancel();
   }
}
