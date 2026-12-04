package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.geysermc.floodgate.api.FloodgateApi;

public final class BedrockAdvancementModule extends AbstractModule {
   public BedrockAdvancementModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "bedrock-advancements";
   }

   @Override
   public void enable() {
   }

   @Override
   public void disable() {
   }

   public boolean execute(CommandSender var1) {
      if (var1 instanceof Player var2) {
         if (!this.isBedrock(var2)) {
            var2.sendMessage("§aJava 版成就系统未被修改，请按 §fL §a查看原版进度。");
            return true;
         }

         Plugin var3 = this.plugin.getServer().getPluginManager().getPlugin("Geyser-Spigot");
         if (var3 != null && var3.isEnabled()) {
            PermissionAttachment var4 = var2.addAttachment(this.plugin);
            var4.setPermission("geyser.command", true);
            var4.setPermission("geyser.command.advancements", true);

            boolean var5;
            try {
               var5 = this.plugin.getServer().dispatchCommand(var2, "geyser advancements");
            } finally {
               var2.removeAttachment(var4);
               var2.recalculatePermissions();
            }

            if (!var5) {
               var2.sendMessage("§c未能打开成就界面，请联系管理员检查 Geyser 命令状态。");
            }

            return true;
         } else {
            var2.sendMessage("§c基岩版成就界面暂不可用：Geyser 未启用，请联系管理员。");
            return true;
         }
      } else {
         var1.sendMessage("§c该命令只能由玩家使用。");
         return true;
      }
   }

   private boolean isBedrock(Player var1) {
      try {
         return FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (IllegalStateException | NoClassDefFoundError var3) {
         return false;
      }
   }
}
