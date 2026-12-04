package cn.dogserver.experience;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.homes.AchievementResidenceLimits;
import fr.xephi.authme.api.v3.AuthMeApi;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class ExperienceMenus implements Listener {
   private static DogServerCore core;
   private static ExperienceMenus instance;
   private static final Map<UUID, String> origins = new HashMap<>();
   private static final Map<UUID, UUID> tokens = new HashMap<>();

   public static void menuOpened(Player var0, String var1) {
      origins.put(var0.getUniqueId(), var1);
   }

   public static void enable(DogServerCore var0) {
      core = var0;
      instance = new ExperienceMenus();
      Bukkit.getPluginManager().registerEvents(instance, var0);
   }

   public static void disable() {
      if (instance != null) {
         for (Player var1 : Bukkit.getOnlinePlayers()) {
            if (var1.getOpenInventory().getTopInventory().getHolder(false) instanceof ExperienceMenus.Page) {
               var1.closeInventory();
            }
         }

         HandlerList.unregisterAll(instance);
      }

      tokens.clear();
      origins.clear();
      core = null;
      instance = null;
   }

   public static Object field(Object var0, String var1) {
      try {
         Class var2 = var0 instanceof Class ? (Class)var0 : var0.getClass();
         Field var3 = var2.getDeclaredField(var1);
         var3.setAccessible(true);
         return var3.get(var0 instanceof Class ? null : var0);
      } catch (Exception var4) {
         throw new IllegalStateException(var1, var4);
      }
   }

   public static Object call(Object var0, String var1, Class<?>[] var2, Object... var3) {
      try {
         Method var4 = var0.getClass().getDeclaredMethod(var1, var2);
         var4.setAccessible(true);
         return var4.invoke(var0, var3);
      } catch (Exception var5) {
         throw new IllegalStateException(var1, var5);
      }
   }

   public static boolean authenticated(Player var0) {
      return !Bukkit.getPluginManager().isPluginEnabled("AuthMe") || AuthMeApi.getInstance().isAuthenticated(var0);
   }

   private static void next(Player var0, Runnable var1) {
      if (core != null && core.isEnabled()) {
         Bukkit.getScheduler().runTask(core, () -> {
            if (core != null && var0.isOnline() && authenticated(var0)) {
               var1.run();
            }
         });
      }
   }

   public static void trashBack(Player var0) {
      String var1 = origins.getOrDefault(var0.getUniqueId(), "personal_tools");
      if (!Set.of("main", "personal_tools").contains(var1)) {
         var1 = "personal_tools";
      }

      String var2 = var1;
      var0.closeInventory();
      next(var0, () -> var0.performCommand("dgeysermenu open " + var2));
   }

   public static void residence(Object var0, Player var1) {
      List var2 = List.of("设置 A 点", "设置 B 点", "创建主领地 2D", "创建子领地 3D / 继续选区", "扩建当前领地", "管理我的领地", "领地快捷传送", "Residence 高级菜单", "返回上一页");
      List var3 = List.of(
         Material.GOLDEN_SHOVEL,
         Material.IRON_SHOVEL,
         Material.EMERALD_BLOCK,
         Material.OAK_DOOR,
         Material.PISTON,
         Material.REPEATER,
         Material.ENDER_PEARL,
         Material.BOOK,
         Material.BARRIER
      );
      ArrayList<Runnable> var4 = new ArrayList();
      int[] var5 = new int[]{0, 1, 2, -1, 3, 4, 5, 6, 7};

      for (int var9 : var5) {
         var4.add(
            var9 < 0
               ? () -> ResidenceMenuRepair.command(var1, "reschild")
               : () -> call(var0, "residenceAction", new Class[]{Player.class, int.class}, var1, var9)
         );
      }

      menu(var1, "领地管理", "主领地按全高 2D 创建；子领地可按楼层选择 3D。".concat(AchievementResidenceLimits.description(var1)), var2, var3, var4);
   }

   public static boolean openPersonal(Player var0, String var1) {
      if (var1.equalsIgnoreCase("personal") && core != null) {
         Object var2 = field(core, "modules");

         try {
            Map var3 = (Map)var2.getClass().getMethod("modules").invoke(var2);
            Object var4 = var3.get("staff-menu");
            if (var4 instanceof AbstractModule var5 && var5.isEnabled()) {
               call(var4, "personal", new Class[]{CommandSender.class}, var0);
               return true;
            } else {
               return false;
            }
         } catch (ReflectiveOperationException var6) {
            throw new IllegalStateException(var6);
         }
      } else {
         return false;
      }
   }

   public static boolean resume(Object var0, Player var1) {
      Object var2 = ((Map)field(var0, "sessions")).get(var1.getUniqueId());
      if (var2 == null) {
         return false;
      }

      boolean var3 = (Boolean)call(var0, "valid", new Class[]{Player.class, var2.getClass()}, var1, var2);
      if (!var3) {
         return false;
      }

      call(var0, "show", new Class[]{Player.class, var2.getClass()}, var1, var2);
      return true;
   }

   public static void pointDone(Object var0, Player var1, Object var2) {
      var1.closeInventory();
      var1.sendMessage("§a选点已保存。可以自由移动，再用 /reschild 继续选区，或 /reschild p1、/reschild p2 设置当前坐标。15 分钟内保留选区。");
   }

   public static boolean subCommand(Object var0, PlayerCommandPreprocessEvent var1) {
      String[] var2 = var1.getMessage().trim().split("\\s+");
      if (var2.length == 2 && var2[0].equalsIgnoreCase("/reschild")) {
         if (!Set.of("p1", "p2", "cancel").contains(var2[1].toLowerCase(Locale.ROOT))) {
            return false;
         }

         var1.setCancelled(true);
         Player var3 = var1.getPlayer();
         if (!authenticated(var3)) {
            return true;
         }

         Map var4 = (Map)field(var0, "sessions");
         Object var5 = var4.get(var3.getUniqueId());
         if (var5 == null) {
            var3.sendMessage("§e请先用 /reschild 开始子领地选区。");
            return true;
         }

         if (var2[1].equalsIgnoreCase("cancel")) {
            var4.remove(var3.getUniqueId());
            var3.sendMessage("§e已取消选区。");
         } else {
            call(var0, "setPoint", new Class[]{Player.class, var5.getClass(), boolean.class}, var3, var5, var2[1].equalsIgnoreCase("p1"));
         }

         return true;
      } else {
         return false;
      }
   }

   public static boolean staff(Object var0, CommandSender var1) {
      if (var1 instanceof Player var2) {
         if (!(Boolean)call(var0, "staff", new Class[]{Player.class}, var2)) {
            var2.sendMessage("§c只有管理员或服主可打开此菜单。");
            return true;
         } else {
            List<Runnable> var3 = List.of(
               () -> var2.performCommand("dgeysermenu open codeadmin"),
               () -> var2.performCommand("irp restore"),
               () -> BountyLifecycle.adminMenu(var2, var0),
               () -> call(var0, "personal", new Class[]{CommandSender.class}, var2)
            );
            menu(
               var2,
               "管理员菜单",
               "仅管理员和服主可使用",
               List.of("兑换码管理", "玩家背包备份管理", "悬赏管理", "返回上一页"),
               List.of(Material.COMMAND_BLOCK, Material.CHEST_MINECART, Material.WRITABLE_BOOK, Material.BARRIER),
               var3
            );
            return true;
         }
      } else {
         return true;
      }
   }

   public static void menu(Player var0, String var1, String var2, List<String> var3, List<Material> var4, List<Runnable> var5) {
      if (authenticated(var0)) {
         boolean var6 = false;

         try {
            var6 = FloodgateApi.getInstance().isFloodgatePlayer(var0.getUniqueId());
         } catch (Exception | LinkageError var12) {
         }

         if (var6) {
            UUID var13 = UUID.randomUUID();
            tokens.put(var0.getUniqueId(), var13);
            Builder var14 = SimpleForm.builder().title(var1).content(var2);

            for (int var15 = 0; var15 < var3.size(); var15++) {
               var14.button((String)var3.get(var15), Type.PATH, icon((Material)var4.get(var15)));
            }

            FloodgateApi.getInstance().sendForm(var0.getUniqueId(), var14.validResultHandler(var3x -> next(var0, () -> {
               int var4x = var3x.clickedButtonId();
               if (tokens.remove(var0.getUniqueId(), var13) && var4x >= 0 && var4x < var5.size()) {
                  ((Runnable)var5.get(var4x)).run();
               }
            })).build());
         } else {
            ExperienceMenus.Page var7 = new ExperienceMenus.Page(var0.getUniqueId());
            var7.inventory = Bukkit.createInventory(var7, 54, var1);

            for (int var8 = 0; var8 < var3.size() && var8 < 45; var8++) {
               ItemStack var9 = new ItemStack((Material)var4.get(var8));
               ItemMeta var10 = var9.getItemMeta();
               var10.setDisplayName("§e" + (String)var3.get(var8));
               var10.setLore(Arrays.asList(var2.split("\n")));
               var9.setItemMeta(var10);
               int var11 = layout(var1, var8);
               var7.inventory.setItem(var11, var9);
               var7.actions.put(var11, (Runnable)var5.get(var8));
            }

            var0.openInventory(var7.inventory);
         }
      }
   }

   private static int layout(String var0, int var1) {
      if (var0.equals("领地管理")) {
         return new int[]{10, 12, 14, 16, 28, 30, 32, 34, 49}[var1];
      } else {
         return var0.equals("管理员菜单") ? new int[]{11, 13, 15, 49}[var1] : var1 + 9;
      }
   }

   private static String icon(Material var0) {
      return MaterialFormIcons.icon(var0);
   }

   @EventHandler
   public void click(InventoryClickEvent var1) {
      if (var1.getView().getTopInventory().getHolder(false) instanceof ExperienceMenus.Page var2) {
         var1.setCancelled(true);
         if (var1.getWhoClicked() instanceof Player var5 && var2.owner.equals(var5.getUniqueId())) {
            Runnable var6 = var2.actions.get(var1.getRawSlot());
            if (var6 != null) {
               next(var5, () -> {
                  if (var5.getOpenInventory().getTopInventory() == var2.inventory) {
                     var6.run();
                  }
               });
            }
         }
      }
   }

   @EventHandler
   public void drag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder(false) instanceof ExperienceMenus.Page) {
         var1.setCancelled(true);
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      tokens.remove(var1.getPlayer().getUniqueId());
      origins.remove(var1.getPlayer().getUniqueId());
   }

   private static final class Page implements InventoryHolder {
      final UUID owner;
      Inventory inventory;
      final Map<Integer, Runnable> actions = new HashMap<>();

      Page(UUID var1) {
         this.owner = var1;
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }
}
