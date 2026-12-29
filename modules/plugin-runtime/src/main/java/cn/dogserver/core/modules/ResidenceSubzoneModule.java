package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.ui.BedrockButtonIcons;
import cn.dogserver.experience.ExperienceMenus;
import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.containers.lm;
import com.bekvon.bukkit.residence.permissions.PermissionManager.ResPerm;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import com.bekvon.bukkit.residence.protection.CuboidArea;
import com.bekvon.bukkit.residence.selection.SelectionManager;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.CustomForm.Builder;
import org.geysermc.floodgate.api.FloodgateApi;

public final class ResidenceSubzoneModule extends AbstractModule implements Listener {
   private static ResidenceSubzoneModule instance;
   private final ConcurrentHashMap<UUID, ResidenceSubzoneModule.Session> sessions = new ConcurrentHashMap<>();
   private final ConcurrentLinkedQueue<Runnable> pending = new ConcurrentLinkedQueue<>();
   private boolean live;

   public ResidenceSubzoneModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "residence-subzone-ui";
   }

   @Override
   public void enable() {
      if (Bukkit.getPluginManager().isPluginEnabled("Residence")) {
         SelectionManager.setIgnoreY(true);
         SelectionManager.setIgnoreYInSubzone(false);
         SelectionManager.setNoCostForYBlocks(true);
         SelectionManager.setSmartSelect(false);
         instance = this;
         this.live = true;
         this.register(this);
         this.plugin.kernel().onSecondGrid(this.id(), this.id(), 20L, () -> {
            Runnable var1;
            for (int var2 = 0; var2 < 32 && (var1 = this.pending.poll()) != null; var2++) {
               try {
                  var1.run();
               } catch (RuntimeException var4) {
                  this.plugin.getLogger().warning("子领地操作失败：" + var4.getClass().getSimpleName());
               }
            }

            this.sessions.entrySet().removeIf(var0 -> var0.getValue().expires < System.currentTimeMillis());
         });
      }
   }

   @Override
   public void disable() {
      this.live = false;
      if (instance == this) {
         instance = null;
      }

      this.pending.clear();
      this.sessions.clear();
      this.plugin.kernel().cancel(this.id(), this.id());
   }

   private void later(Runnable var1) {
      if (this.live && this.pending.size() < 256) {
         this.pending.add(var1);
      }
   }

   public static void openEntry(Object var0, Player var1) {
      ExperienceMenus.residence(var0, var1);
   }

   private static void legacy(Object var0, Player var1) {
      try {
         Method var2 = var0.getClass().getDeclaredMethod("openResidenceMainLegacy", Player.class);
         var2.setAccessible(true);
         var2.invoke(var0, var1);
      } catch (ReflectiveOperationException var3) {
         var1.sendMessage("§c领地菜单暂不可用。");
      }
   }

   private boolean valid(Player var1, ResidenceSubzoneModule.Session var2) {
      return this.live
         && var1.isOnline()
         && this.sessions.get(var1.getUniqueId()) == var2
         && var2.expires > System.currentTimeMillis()
         && Residence.getInstance().getResidenceManager().getByName(var2.parent.getName()) == var2.parent;
   }

   private void begin(Player var1) {
      if (!ExperienceMenus.resume(this, var1)) {
         ClaimedResidence var2 = Residence.getInstance().getResidenceManager().getByLoc(var1.getLocation());
         if (var2 == null) {
            var1.sendMessage("§c请先站在要创建子领地的父领地内部。");
         } else {
            CuboidArea var3 = var2.getAreaByLoc(var1.getLocation());
            if (var3 == null) {
               var1.sendMessage("§c未找到当前位置的父领地区域。");
            } else {
               ResidenceSubzoneModule.Session var4 = new ResidenceSubzoneModule.Session(var2, var3);
               this.sessions.put(var1.getUniqueId(), var4);
               this.show(var1, var4);
            }
         }
      }
   }

   private void show(Player var1, ResidenceSubzoneModule.Session var2) {
      if (this.valid(var1, var2)) {
         String var3 = "父领地："
            + var2.parent.getName()
            + "\n模式：3D（按两点的 X/Y/Z 范围，允许按楼层划分）\n点1："
            + point(var2.a)
            + "\n点2："
            + point(var2.b)
            + "\n名称："
            + (var2.name.isBlank() ? "未填写" : var2.name);
         if (var2.a != null && var2.b != null) {
            try {
               Location[] var4 = bounds(var2.a, var2.b, false, var2.area.getLowLocation(), var2.area.getHighLocation());
               var3 = var3 + "\n预览：" + dimensions(var4);
            } catch (IllegalArgumentException var5) {
               var3 = var3 + "\n预览：选区超出父领地或世界范围";
            }
         }

         this.menu(
            var1,
            var2,
            "创建子领地",
            var3,
            List.of("当前位置设置点1", "当前位置设置点2", "填写子领地名称", "预览并确认创建", "取消"),
            List.of(
               () -> this.setPoint(var1, var2, true),
               () -> this.setPoint(var1, var2, false),
               () -> this.name(var1, var2),
               () -> this.preview(var1, var2),
               () -> this.sessions.remove(var1.getUniqueId(), var2)
            )
         );
      }
   }

   private static String point(Location var0) {
      return var0 == null ? "未设置" : "X=" + var0.getBlockX() + ", Y=" + var0.getBlockY() + ", Z=" + var0.getBlockZ();
   }

   private static String dimensions(Location[] var0) {
      long var1 = (long)var0[1].getBlockX() - var0[0].getBlockX() + 1L;
      long var3 = (long)var0[1].getBlockZ() - var0[0].getBlockZ() + 1L;
      long var5 = (long)var0[1].getBlockY() - var0[0].getBlockY() + 1L;
      return var1 + " × " + var3 + " × " + var5 + " = " + var1 * var3 * var5 + " 方块（长×宽×高，3D）";
   }

   private void setPoint(Player var1, ResidenceSubzoneModule.Session var2, boolean var3) {
      if (this.valid(var1, var2)) {
         Location var4 = var1.getLocation().getBlock().getLocation();
         if (!var2.area.containsLoc(var4)) {
            var1.sendMessage("§c选点必须在选定的父领地区域内。");
         } else {
            if (var3) {
               var2.a = var4;
            } else {
               var2.b = var4;
            }

            ExperienceMenus.pointDone(this, var1, var2);
         }
      }
   }

   public static Location[] bounds(Location var0, Location var1, boolean var2, Location var3, Location var4) {
      if (var0 != null
         && var1 != null
         && var0.getWorld() != null
         && var0.getWorld().equals(var1.getWorld())
         && var0.getWorld().equals(var3.getWorld())
         && var0.getWorld().equals(var4.getWorld())) {
         World var6 = var0.getWorld();
         int var7 = Math.min(var0.getBlockX(), var1.getBlockX());
         int var8 = Math.max(var0.getBlockX(), var1.getBlockX());
         int var9 = Math.min(var0.getBlockZ(), var1.getBlockZ());
         int var10 = Math.max(var0.getBlockZ(), var1.getBlockZ());
         int var11 = var2 ? var3.getBlockY() : Math.min(var0.getBlockY(), var1.getBlockY());
         int var5 = var2 ? var4.getBlockY() : Math.max(var0.getBlockY(), var1.getBlockY());
         if (var7 >= var3.getBlockX()
            && var8 <= var4.getBlockX()
            && var9 >= var3.getBlockZ()
            && var10 <= var4.getBlockZ()
            && var11 >= var3.getBlockY()
            && var5 <= var4.getBlockY()
            && var11 >= var6.getMinHeight()
            && var5 < var6.getMaxHeight()) {
            return new Location[]{new Location(var6, var7, var11, var9), new Location(var6, var8, var5, var10)};
         } else {
            throw new IllegalArgumentException("outside");
         }
      } else {
         throw new IllegalArgumentException("world");
      }
   }

   private Location[] selected(Player var1, ResidenceSubzoneModule.Session var2) {
      if (this.valid(var1, var2) && var2.a != null && var2.b != null) {
         boolean var3 = var2.parent.getAreaMap().containsValue(var2.area);
         if (!var3) {
            throw new IllegalArgumentException("parent area changed");
         } else {
            return bounds(var2.a, var2.b, false, var2.area.getLowLocation(), var2.area.getHighLocation());
         }
      } else {
         throw new IllegalArgumentException("missing");
      }
   }

   private void preview(Player var1, ResidenceSubzoneModule.Session var2) {
      if (this.valid(var1, var2)) {
         if (!var2.name.matches("[\\p{L}\\p{N}_-]{1,32}")) {
            var1.sendMessage("§c请先填写1—32字的名称，可用文字、数字、下划线或短横线。");
         } else {
            try {
               Location[] var3 = this.selected(var1, var2);
               int var4 = Residence.getInstance().getPlayerManager().getResidencePlayer(var1).getGroup().getSubzoneMaxY();
               long var5 = (long)var3[1].getBlockY() - var3[0].getBlockY() + 1L;
               if (var5 > var4) {
                  var1.sendMessage("§c当前父领地的纵向高度超出子领地分组限制；请管理员核对子领地高度上限。");
                  return;
               }

               String var7 = var2.name;
               this.menu(
                  var1,
                  var2,
                  "确认创建子领地",
                  "父领地："
                     + var2.parent.getName()
                     + "\n名称："
                     + var2.name
                     + "\n模式：3D（按楼层选区）\n尺寸："
                     + dimensions(var3)
                     + "\n范围："
                     + point(var3[0])
                     + " 至 "
                     + point(var3[1])
                     + "\n子领地仅划分父领地空间，创建不重复收费；权限、额度、碰撞按 Residence 原规则校验。",
                  List.of("确认创建", "返回修改"),
                  List.of(() -> this.create(var1, var2, var3, var7), () -> this.show(var1, var2))
               );
            } catch (IllegalArgumentException var8) {
               var1.sendMessage("§c请检查选点：两点须在同一父领地区域，且不能超出世界高度。");
            }
         }
      }
   }

   private void create(Player var1, ResidenceSubzoneModule.Session var2, Location[] var3, String var4) {
      if (this.valid(var1, var2)) {
         try {
            Location[] var5 = this.selected(var1, var2);
            if (!var2.name.equals(var4) || !var5[0].equals(var3[0]) || !var5[1].equals(var3[1])) {
               var1.sendMessage("§e选区已变化，请重新预览确认。");
               return;
            }

            if (!ResPerm.create_subzone.hasPermission(var1, lm.Subzone_CantCreate)) {
               return;
            }

            if (!this.sessions.remove(var1.getUniqueId(), var2)) {
               return;
            }

            boolean var6 = var2.parent.addSubzone(var1, var5[0], var5[1], var2.name, false);
            if (var6) {
               var1.sendMessage("§a子领地创建成功：" + var2.parent.getName() + "." + var2.name);
            } else {
               this.sessions.put(var1.getUniqueId(), var2);
               var1.sendMessage("§c创建未完成，请根据Residence提示修改选区或名称。");
            }
         } catch (IllegalArgumentException var7) {
            var1.sendMessage("§c选区或父领地已变化，请重新选择。");
         }
      }
   }

   private void name(Player var1, ResidenceSubzoneModule.Session var2) {
      if (this.valid(var1, var2)) {
         if (this.bedrock(var1)) {
            Builder var3 = CustomForm.builder().title("子领地名称").input("名称", "例如：二楼商铺", var2.name).validResultHandler(var3x -> {
               String var4 = var3x.asInput(0);
               this.later(() -> {
                  if (this.valid(var1, var2)) {
                     var2.name = var4 == null ? "" : var4.trim();
                     this.show(var1, var2);
                  }
               });
            });
            FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var3);
         } else {
            var2.typing.set(true);
            var1.closeInventory();
            var1.sendMessage("§e请在聊天栏输入子领地名称，输入“取消”退出填写（不创建）。");
         }
      }
   }

   private boolean bedrock(Player var1) {
      try {
         return Bukkit.getPluginManager().isPluginEnabled("floodgate") && FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (LinkageError var3) {
         return false;
      }
   }

   private void menu(Player var1, ResidenceSubzoneModule.Session var2, String var3, String var4, List<String> var5, List<Runnable> var6) {
      if (this.live && var1.isOnline() && (var2 == null || this.valid(var1, var2))) {
         if (this.bedrock(var1)) {
            org.geysermc.cumulus.form.SimpleForm.Builder var11 = SimpleForm.builder().title(var3).content(var4);
            var5.forEach(var1x -> BedrockButtonIcons.button(var11, var1x));
            var11.validResultHandler(var4x -> {
               int var5x = var4x.clickedButtonId();
               if (var5x >= 0 && var5x < var6.size()) {
                  this.later(() -> {
                     if (var2 == null || this.valid(var1, var2)) {
                        ((Runnable)var6.get(var5x)).run();
                     }
                  });
               }
            });
            FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var11);
         } else {
            ResidenceSubzoneModule.Holder var7 = new ResidenceSubzoneModule.Holder(var1, var2, var6);
            var7.inventory = Bukkit.createInventory(var7, 27, var3);

            for (int var8 = 0; var8 < var5.size(); var8++) {
               ItemStack var9 = new ItemStack(var8 == 0 ? Material.GOLDEN_SHOVEL : (var8 == 1 ? Material.IRON_SHOVEL : Material.PAPER));
               ItemMeta var10 = var9.getItemMeta();
               var10.setDisplayName("§e" + (String)var5.get(var8));
               var10.setLore(Arrays.stream(var4.split("\\n")).map(var0 -> "§7" + var0).toList());
               var9.setItemMeta(var10);
               var7.inventory.setItem(10 + var8, var9);
            }

            var1.openInventory(var7.inventory);
         }
      }
   }

   @EventHandler
   public void click(InventoryClickEvent var1) {
      if (var1.getView().getTopInventory().getHolder(false) instanceof ResidenceSubzoneModule.Holder var3) {
         var1.setCancelled(true);
         if (var1.getWhoClicked() instanceof Player var5) {
            if (var3.user.equals(var5.getUniqueId()) && (var3.session == null || this.valid(var5, var3.session))) {
               int var6 = var1.getRawSlot() - 10;
               if (var6 >= 0 && var6 < var3.actions.size()) {
                  var5.closeInventory();
                  this.later(() -> {
                     if (var3.session == null || this.valid(var5, var3.session)) {
                        var3.actions.get(var6).run();
                     }
                  });
               }
            }
         }
      }
   }

   @EventHandler
   public void drag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder(false) instanceof ResidenceSubzoneModule.Holder) {
         var1.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void chat(AsyncChatEvent var1) {
      ResidenceSubzoneModule.Session var2 = this.sessions.get(var1.getPlayer().getUniqueId());
      if (var2 != null && var2.expires > System.currentTimeMillis() && var2.typing.compareAndSet(true, false)) {
         var1.setCancelled(true);
         String var3 = PlainTextComponentSerializer.plainText().serialize(var1.message()).trim();
         this.later(() -> {
            if (this.valid(var1.getPlayer(), var2)) {
               if (!var3.equals("取消")) {
                  var2.name = var3;
               }

               this.show(var1.getPlayer(), var2);
            }
         });
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void command(PlayerCommandPreprocessEvent var1) {
      if (!ExperienceMenus.subCommand(this, var1)) {
         String var2 = var1.getMessage().trim();
         String[] var3 = var2.split("\\s+");
         if (var3.length != 3
            || var1.getPlayer().isOp()
            || !var3[1].equalsIgnoreCase("create")
            || !var3[0].equalsIgnoreCase("/res")
               && !var3[0].equalsIgnoreCase("/residence")
               && !var3[0].equalsIgnoreCase("/residence:res")
               && !var3[0].equalsIgnoreCase("/residence:residence")) {
            if (var2.equalsIgnoreCase("/reschild") || var2.equalsIgnoreCase("/res subzone") || var2.equalsIgnoreCase("/res sub")) {
               var1.setCancelled(true);
               this.begin(var1.getPlayer());
            }
         } else {
            var1.setCancelled(true);
            ResidencePaidCreation.execute(var1.getPlayer(), "res create " + var3[2]);
         }
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      this.sessions.remove(var1.getPlayer().getUniqueId());
   }

   private static final class Holder implements InventoryHolder {
      final UUID user;
      final ResidenceSubzoneModule.Session session;
      final List<Runnable> actions;
      Inventory inventory;

      Holder(Player var1, ResidenceSubzoneModule.Session var2, List<Runnable> var3) {
         this.user = var1.getUniqueId();
         this.session = var2;
         this.actions = var3;
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }

   private static final class Session {
      final ClaimedResidence parent;
      final CuboidArea area;
      Location a;
      Location b;
      String name = "";
      long expires = System.currentTimeMillis() + 900000L;
      final AtomicBoolean typing = new AtomicBoolean();

      Session(ClaimedResidence var1, CuboidArea var2) {
         this.parent = var1;
         this.area = var2;
      }
   }
}
