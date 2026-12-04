package com.fluxcraft.MiaoMenu.managers;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

public class SoundsClock {
   private final MiaoMenu plugin;

   public SoundsClock(MiaoMenu var1) {
      this.plugin = var1;
   }

   public void playMenuOpenSound(Player var1) {
      if (this.plugin.getConfig().getBoolean("settings.open-menu-sound.enabled", false)) {
         String var2 = this.plugin.getConfig().getString("settings.open-menu-sound.sound", "entity.experience_orb.pickup");
         float var3 = (float)this.plugin.getConfig().getDouble("settings.open-menu-sound.volume", 1.0);
         float var4 = (float)this.plugin.getConfig().getDouble("settings.open-menu-sound.pitch", 1.0);
         var1.getScheduler().run(this.plugin.owner(), var4x -> var1.playSound(var1.getLocation(), var2, SoundCategory.MASTER, var3, var4), null);
      }
   }
}
