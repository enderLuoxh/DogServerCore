package org.heroluex.qRTP;

import java.util.UUID;
import org.bukkit.block.Biome;
import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitTask;

final class RtpRequest {
   final UUID playerId;
   final String worldName;
   final Biome targetBiome;
   final boolean safeTeleport;
   final boolean bypassSafeTeleport;
   final boolean applyCooldown;
   final CommandSender feedbackSender;
   final long deadlineMillis;
   int attempts;
   boolean running;
   boolean loadingChunks;
   int chunkLoadId;
   RtpCandidate pendingCandidate;
   BukkitTask task;

   RtpRequest(UUID var1, String var2, Biome var3, boolean var4, boolean var5, boolean var6, CommandSender var7, long var8, long var10) {
      this.playerId = var1;
      this.worldName = var2;
      this.targetBiome = var3;
      this.safeTeleport = var4;
      this.bypassSafeTeleport = var5;
      this.applyCooldown = var6;
      this.feedbackSender = var7;
      this.deadlineMillis = var8 + var10;
   }
}
