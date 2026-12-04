package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class ResidenceFormBridgeModule extends AbstractModule {
   public ResidenceFormBridgeModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "residence-form-bridge";
   }

   @Override
   public void enable() {
   }

   @Override
   public void disable() {
   }

   public boolean execute(CommandSender var1) {
      if (var1 instanceof Player var2) {
         if (!var2.performCommand("resui")) {
            this.plugin.language().send(var2, "residence.menu-unavailable");
         }

         return true;
      } else {
         this.plugin.language().send(var1, "player-only");
         return true;
      }
   }
}
