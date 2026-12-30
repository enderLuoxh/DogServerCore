package cn.dogserver.experience;

import cn.dogserver.core.DogServerCore;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

public final class BountyLifecycle {
   private static final String EXPIRATION_JOB = "bounty-expiration";
   private static Object module;
   private static DogServerCore core;
   private static final long TTL = 2592000000L;
   private static final Set<String> CHECK = Set.of("OPEN", "TAKEN", "REVIEW", "ITEM_SUBMITTED");
   private static final Set<String> DENIED = Set.of(
      "COMMAND_BLOCK",
      "CHAIN_COMMAND_BLOCK",
      "REPEATING_COMMAND_BLOCK",
      "COMMAND_BLOCK_MINECART",
      "BEDROCK",
      "BARRIER",
      "STRUCTURE_BLOCK",
      "STRUCTURE_VOID",
      "JIGSAW",
      "DEBUG_STICK",
      "LIGHT",
      "KNOWLEDGE_BOOK",
      "END_PORTAL_FRAME",
      "SPAWNER",
      "TRIAL_SPAWNER",
      "VAULT",
      "REINFORCED_DEEPSLATE",
      "BUDDING_AMETHYST"
   );
   private static final ArrayDeque<String> queue = new ArrayDeque<>();
   private static long nextFill;

   public static boolean prohibited(String var0) {
      return var0 != null && (DENIED.contains(var0.toUpperCase(Locale.ROOT)) || var0.toUpperCase(Locale.ROOT).endsWith("_SPAWN_EGG"));
   }

   private static YamlConfiguration data() {
      return (YamlConfiguration)ExperienceMenus.field(module, "data");
   }

   private static String root(String var0) {
      return "listings." + var0;
   }

   private static String status(String var0) {
      return data().getString(root(var0) + ".status", "");
   }

   private static Object invoke(String var0, String var1) {
      return ExperienceMenus.call(module, var0, new Class[]{String.class}, var1);
   }

   public static void start(Object var0, DogServerCore var1) {
      module = var0;
      core = var1;
      boolean var2 = false;
      ConfigurationSection var3 = data().getConfigurationSection("listings");
      if (var3 != null) {
         for (String var5 : var3.getKeys(false)) {
            if (CHECK.contains(status(var5)) && !data().contains(root(var5) + ".expires-at")) {
               data().set(root(var5) + ".expires-at", System.currentTimeMillis() + TTL);
               data().set(root(var5) + ".expiry-policy", "30-day-grace-v1");
               var2 = true;
            }
         }
      }

      if (var2) {
         ExperienceMenus.call(module, "saveOrPause", new Class[0]);
      }

      var1.kernel().onSecondGrid("bounty-market", EXPIRATION_JOB, 20L, BountyLifecycle::pulse);
   }

   public static void stop() {
      if (core != null) {
         core.kernel().cancel("bounty-market", EXPIRATION_JOB);
      }

      queue.clear();
      module = null;
      core = null;
      nextFill = 0L;
   }

   public static boolean creation(Player var0, String var1, String var2) {
      if (!ExperienceMenus.authenticated(var0)) {
         return false;
      } else if (!var1.equals("BUILD") && prohibited(var2)) {
         var0.sendMessage("§c不能悬赏命令方块、基岩等管理员或不可正常获取的物品。");
         return false;
      } else {
         var0.sendMessage("§e悬赏有效期最多 30 天。到期自动下架，未使用的托管报酬退还，已提交物品保留领取。");
         return true;
      }
   }

   private static long expires(String var0) {
      long var1 = data().getLong(root(var0) + ".expires-at");
      if (var1 > 0L) {
         return var1;
      }

      long var3 = data().getLong(root(var0) + ".created-at");
      return var3 <= 0L ? Long.MAX_VALUE : (var3 > Long.MAX_VALUE - TTL ? Long.MAX_VALUE : var3 + TTL);
   }

   private static boolean expired(String var0) {
      return System.currentTimeMillis() >= expires(var0);
   }

   public static String description(String var0, Object var1, String var2) {
      if (module == null) {
         module = var1;
      }

      return var0
         + "\n有效期至 "
         + (expires(var2) == Long.MAX_VALUE ? "待管理员核对发布时间" : Instant.ofEpochMilli(expires(var2)).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate())
         + "，最长 30 天";
   }

   public static boolean action(Object var0, Player var1, String var2) {
      if (!ExperienceMenus.authenticated(var1)) {
         return false;
      }

      if (module != var0) {
         return false;
      }

      if (!expired(var2) && !prohibited(data().getString(root(var2) + ".material"))) {
         return true;
      }

      settle(var2, "到期或物品不允许");
      var1.sendMessage("§e这条悬赏已经下架，托管资产按原交易记录结算。");
      return false;
   }

   private static void pulse() {
      if (module != null && !Boolean.TRUE.equals(ExperienceMenus.field(module, "readOnly"))) {
         long var0 = System.currentTimeMillis();
         if (queue.isEmpty() && var0 >= nextFill) {
            ConfigurationSection var2 = data().getConfigurationSection("listings");
            if (var2 != null) {
               queue.addAll(var2.getKeys(false));
            }

            nextFill = var0 + 60000L;
         }

         for (int var4 = 0; var4 < 4 && !queue.isEmpty(); var4++) {
            String var3 = queue.removeFirst();
            if (CHECK.contains(status(var3)) && (expired(var3) || prohibited(data().getString(root(var3) + ".material")))) {
               settle(var3, "自动到期/禁止物品");
            }
         }
      }
   }

   private static void settle(String var0, String var1) {
      if (!Boolean.TRUE.equals(ExperienceMenus.field(module, "readOnly"))) {
         String var2 = status(var0);
         if (CHECK.contains(var2)) {
            data().set(root(var0) + ".closure-reason", var1);
            if ((Boolean)ExperienceMenus.call(module, "saveOrPause", new Class[0])) {
               if (var2.equals("ITEM_SUBMITTED")) {
                  invoke("payout", var0);
               } else if (data().getString(root(var0) + ".type", "").equals("POOL_ITEM")) {
                  if (var2.equals("OPEN")) {
                     invoke("closePool", var0);
                  }
               } else {
                  invoke("refund", var0);
               }
            }
         }
      }
   }

   public static void adminMenu(Player var0, Object var1) {
      adminMenu(var0, var1, 0);
   }

   private static boolean staff(Player var0, Object var1) {
      return ExperienceMenus.authenticated(var0) && (Boolean)ExperienceMenus.call(var1, "staff", new Class[]{Player.class}, var0);
   }

   private static void adminMenu(Player var0, Object var1, int var2) {
      if (module != null && staff(var0, var1)) {
         ConfigurationSection var3 = data().getConfigurationSection("listings");
         List var4 = var3 == null ? new ArrayList() : var3.getKeys(false).stream().filter(var0x -> CHECK.contains(status(var0x))).toList();
         int var5 = Math.max(1, (var4.size() + 17) / 18);
         int var6 = Math.max(0, Math.min(var2, var5 - 1));
         ArrayList var7 = new ArrayList();
         ArrayList var8 = new ArrayList();
         ArrayList<Runnable> var9 = new ArrayList();

         for (String var11 : (java.lang.Iterable<String>) var4.subList(var6 * 18, Math.min(var4.size(), var6 * 18 + 18))) {
            var7.add(
               "#"
                  + var11
                  + " "
                  + data().getString(root(var11) + ".description", "")
                  + "\n"
                  + data().getString(root(var11) + ".owner-name", "")
                  + " "
                  + status(var11)
            );
            var8.add(Material.WRITABLE_BOOK);
            var9.add(() -> confirm(var0, var1, var11, var6));
         }

         if (var6 > 0) {
            var7.add("上一页");
            var8.add(Material.PAPER);
            var9.add(() -> adminMenu(var0, var1, var6 - 1));
         }

         if (var6 + 1 < var5) {
            var7.add("下一页");
            var8.add(Material.PAPER);
            var9.add(() -> adminMenu(var0, var1, var6 + 1));
         }

         var7.add("返回管理员菜单");
         var8.add(Material.BARRIER);
         var9.add(() -> ExperienceMenus.staff(var1, var0));
         ExperienceMenus.menu(var0, "悬赏管理 " + (var6 + 1) + "/" + var5, "点击悬赏确认下架。原托管记录、待领取物品及对账状态会保留。", var7, var8, var9);
      }
   }

   private static void confirm(Player var0, Object var1, String var2, int var3) {
      if (staff(var0, var1)) {
         ExperienceMenus.menu(
            var0, "确认下架 #" + var2, "未交付的报酬退还发布者；已交付物品先结算并保留领取。", List.of("确认下架", "返回列表"), List.of(Material.REDSTONE_BLOCK, Material.BARRIER), List.of(() -> {
               if (staff(var0, var1)) {
                  settle(var2, "管理员 " + var0.getUniqueId() + " 下架");
               }

               adminMenu(var0, var1, var3);
            }, () -> adminMenu(var0, var1, var3))
         );
      }
   }
}
