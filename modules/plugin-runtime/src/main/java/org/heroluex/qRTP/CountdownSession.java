package org.heroluex.qRTP;

import org.bukkit.Location;

final class CountdownSession {
   final Location startLocation;
   private final Runnable task;

   CountdownSession(Location var1, Runnable var2) {
      this.startLocation = var1;
      this.task = var2;
   }

   void cancel() {
      this.task.run();
   }
}
