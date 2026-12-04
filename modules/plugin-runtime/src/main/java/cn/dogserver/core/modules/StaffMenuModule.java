package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.experience.ExperienceMenus;
import java.io.File;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import net.luckperms.api.query.QueryOptions;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class StaffMenuModule extends AbstractModule implements Listener {
   public StaffMenuModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "staff-menu";
   }

   @Override
   public void enable() {
      this.register(this);
   }

   @Override
   public void disable() {
      this.unregister(this);
   }

   private boolean staff(Player var1) {
      if (var1.isOp()) {
         return true;
      }

      if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
         return false;
      }

      try {
         User var2 = LuckPermsProvider.get().getUserManager().getUser(var1.getUniqueId());
         return var2 != null
            && var2.getInheritedGroups(QueryOptions.defaultContextualOptions())
               .stream()
               .anyMatch(var0 -> var0.getName().equalsIgnoreCase("admin") || var0.getName().equalsIgnoreCase("owner"));
      } catch (RuntimeException var3) {
         this.plugin.getLogger().warning("无法读取 LuckPerms 管理员组，已拒绝打开管理员菜单：" + var3.getMessage());
         return false;
      }
   }

   private boolean bedrock(Player var1) {
      try {
         return FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (RuntimeException var3) {
         return false;
      }
   }

   public boolean personal(CommandSender var1) {
      if (var1 instanceof Player var2) {
         if (!this.bedrock(var2)) {
            Bukkit.dispatchCommand(var2, "dgeysermenu open personal");
            return true;
         }

         File var3 = new File(this.plugin.getDataFolder(), "data/menu/bedrock_menus/personal.yml");
         YamlConfiguration var4 = YamlConfiguration.loadConfiguration(var3);
         Builder var5 = SimpleForm.builder().title("§6§l个人中心").content("§7选择个人功能");
         ArrayList var6 = new ArrayList();
         String var7 = "§7返回上一页";
         String var8 = "textures/blocks/barrier";
         String var9 = "dgeysermenu open main";

         for (Map var11 : var4.getMapList("menu.items")) {
            String var12 = Objects.toString(var11.get("text"), "");
            String var13 = Objects.toString(var11.get("icon"), "textures/items/book_normal");
            String var14 = Objects.toString(var11.get("command"), "");
            if (!var14.isBlank()) {
               if (var14.equalsIgnoreCase("dgeysermenu open main")) {
                  var7 = var12;
                  var8 = var13;
                  var9 = var14;
               } else {
                  var5.button(var12, Type.PATH, var13);
                  var6.add(var14);
               }
            }
         }

         if (this.staff(var2)) {
            var5.button("§c§l管理员菜单\n§7兑换码、背包备份与悬赏管理", Type.PATH, "textures/items/repeater");
            var6.add("dogstaff");
         }

         var5.button(var7, Type.PATH, var8);
         var6.add(var9);
         var5.validResultHandler(var3x -> Bukkit.getScheduler().runTask(this.plugin, () -> {
            int var3xx = var3x.clickedButtonId();
            if (var2.isOnline() && var3xx >= 0 && var3xx < var6.size()) {
               Bukkit.dispatchCommand(var2, (String)var6.get(var3xx));
            }
         }));
         FloodgateApi.getInstance().sendForm(var2.getUniqueId(), var5.build());
         return true;
      } else {
         return true;
      }
   }

   public boolean admin(CommandSender var1) {
      return ExperienceMenus.staff(this, var1);
   }

   private static ItemStack item(Material var0, String var1) {
      ItemStack var2 = new ItemStack(var0);
      ItemMeta var3 = var2.getItemMeta();
      var3.setDisplayName(var1);
      var2.setItemMeta(var3);
      return var2;
   }

   @EventHandler
   public void hideJavaEntry(InventoryOpenEvent var1) {
      if (var1.getPlayer() instanceof Player var2 && !this.staff(var2)) {
         if (ChatColor.stripColor(var1.getView().getTitle()).equals("个人中心") && var1.getInventory().getSize() > 31) {
            var1.getInventory().setItem(31, null);
         }
      }
   }

   @EventHandler(priority = EventPriority.LOWEST)
   public void click(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2) {
         if (ChatColor.stripColor(var1.getView().getTitle()).equals("个人中心") && var1.getRawSlot() == 31 && !this.staff(var2)) {
            var1.setCancelled(true);
         } else if (var1.getView().getTopInventory().getHolder() instanceof StaffMenuModule.StaffHolder) {
            var1.setCancelled(true);
            if (!this.staff(var2)) {
               var2.closeInventory();
            } else {
               switch (var1.getRawSlot()) {
                  case 11:
                     Bukkit.getScheduler().runTask(this.plugin, () -> Bukkit.dispatchCommand(var2, "dgeysermenu open codeadmin"));
                     break;
                  case 15:
                     Bukkit.getScheduler().runTask(this.plugin, () -> Bukkit.dispatchCommand(var2, "irp restore"));
                     break;
                  case 22:
                     Bukkit.getScheduler().runTask(this.plugin, () -> this.personal(var2));
               }
            }
         }
      }
   }

   @EventHandler
   public void drag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof StaffMenuModule.StaffHolder) {
         var1.setCancelled(true);
      }
   }

   private static final class StaffHolder implements InventoryHolder {
      Inventory inventory;

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }
}
