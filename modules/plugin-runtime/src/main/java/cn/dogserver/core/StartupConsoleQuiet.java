package cn.dogserver.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.Filter.Result;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.core.filter.AbstractFilterable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;

public final class StartupConsoleQuiet extends AbstractFilter implements Listener, AutoCloseable {
   private static final Pattern COLORS = Pattern.compile("\u001b\\[[;\\d]*m|§[0-9a-fk-orx]", 2);
   private static final Set<String> SHOP_CHATTER = Set.of(
      "QuickShop Hikari",
      "Reading the configuration...",
      "Let's start loading the plugin",
      "Starting plugin self-test, please wait...",
      "Setting up ItemExpressionRegistry...",
      "Registering commands...",
      "Registering listeners...",
      "Cleaning MsgUtils...",
      "Setting up privacy controller...",
      "Setting up QuickShop registry....",
      "Setting up metrics manager...",
      "Register InventoryWrapper...",
      "Initializing NexusManager..."
   );
   private final DogServerCore plugin;
   private final List<AbstractFilterable> attached = new ArrayList<>();
   private final AtomicInteger hidden = new AtomicInteger();
   private final long deadline = System.nanoTime() + 180000000000L;
   private volatile boolean active = true;
   private volatile boolean startupFiltering = true;
   private volatile boolean coreBannerPrinted;
   private static final String[] CORE_BANNER = new String[]{
      "  ___                  ___",
      " |   \\   ___   __ _   / __|  ___   _ _   ___",
      " | |) | / _ \\ / _` | | (__  / _ \\ | '_| / -_)",
      " |___/  \\___/ \\__, |  \\___| \\___/ |_|   \\___|",
      "              |___|"
   };

   public StartupConsoleQuiet(DogServerCore var1) {
      this.plugin = var1;
   }

   public void install() {
      if (LogManager.getContext(false) instanceof LoggerContext var2) {
         this.start();

         for (Appender var4 : var2.getConfiguration().getAppenders().values()) {
            String var5 = var4.getClass().getSimpleName();
            if ((var5.equals("ConsoleAppender") || var5.equals("TerminalConsoleAppender")) && var4 instanceof AbstractFilterable var6) {
               var6.addFilter(this);
               this.attached.add(var6);
            }
         }

         if (this.attached.isEmpty()) {
            this.plugin.getLogger().warning("未发现支持的控制台输出器，不精简日志。");
         }
      }
   }

   public void watchStartup() {
      this.plugin.getServer().getPluginManager().registerEvents(this, this.plugin);
   }

   @EventHandler
   public void loaded(ServerLoadEvent var1) {
      this.plugin.getServer().getScheduler().runTaskLater(this.plugin, () -> this.startupFiltering = false, 600L);
   }

   @Override
   public Result filter(LogEvent var1) {
      if (this.active && var1 != null && var1.getMessage() != null) {
         String var2 = var1.getMessage().getFormattedMessage();
         if (var2 == null) {
            return Result.NEUTRAL;
         }

         String var3 = var1.getLoggerName() == null ? "" : var1.getLoggerName();
         String var4 = var3.toLowerCase(Locale.ROOT);
         String var5 = COLORS.matcher(var2).replaceAll("");
         String var6 = var5.strip();
         boolean var7 = var4.equals("dogservercore")
            || var4.startsWith("dogservercore.")
            || var4.startsWith("cn.dogserver.core.")
            || var6.startsWith("[DogServerCore] ");
         if (var7) {
            if (var1.getLevel() != Level.WARN && var1.getLevel() != Level.ERROR && var1.getLevel() != Level.FATAL && !this.isCoreBannerLine(var5)) {
               if ((var6.equals("已启用") || var6.equals("[DogServerCore] 已启用")) && !this.coreBannerPrinted) {
                  this.coreBannerPrinted = true;
                  this.printCoreBanner();
               }

               this.hidden.incrementAndGet();
               return Result.DENY;
            } else {
               return Result.NEUTRAL;
            }
         } else if (this.startupFiltering
            && System.nanoTime() < this.deadline
            && var1.getLevel() == Level.INFO
            && var1.getThrown() == null
            && var1.getThrownProxy() == null) {
            String var8 = var4.contains("quickshop")
               ? "[QuickShop-Hikari] "
               : (var4.contains("guild") ? "[GuildPlugin] " : (var4.contains("coreprotect") ? "[CoreProtect] " : ""));
            if (selfPluginStartupInfo(var4, var2) || cosmetic(var2) || !var8.isEmpty() && cosmetic(var8 + var2)) {
               this.hidden.incrementAndGet();
               return Result.DENY;
            } else {
               return Result.NEUTRAL;
            }
         } else {
            return Result.NEUTRAL;
         }
      } else {
         return Result.NEUTRAL;
      }
   }

   private boolean isCoreBannerLine(String var1) {
      for (String var5 : CORE_BANNER) {
         if (var5.equals(var1)) {
            return true;
         }
      }

      return "[大黑狗综合核心] 已启用".equals(var1.strip());
   }

   private void printCoreBanner() {
      for (String var4 : CORE_BANNER) {
         this.plugin.getLogger().info(var4);
      }

      this.plugin.getLogger().info("[大黑狗综合核心] 已启用");
   }

   public static boolean cosmetic(String var0) {
      if (var0 != null && var0.length() <= 12000) {
         String var2 = COLORS.matcher(var0).replaceAll("").strip();
         String var3 = var2.toLowerCase(Locale.ROOT);

         for (String var5 : List.of(
            "error",
            "fail",
            "exception",
            "warn",
            "database",
            "backup",
            "migrat",
            "saving",
            "saved",
            "disabled",
            "not found",
            "错误",
            "失败",
            "异常",
            "备份",
            "迁移",
            "保存",
            "作弊"
         )) {
            if (var3.contains(var5)) {
               return false;
            }
         }

         if (warzoneStartupNoise(var2)) {
            return true;
         }

         if (var2.isEmpty() || var2.matches("[-=_*]{8,}")) {
            return true;
         }

         if (var2.equals("__") || var2.startsWith("|    |__)   LuckPerms v") || var2.equals("|___ |      Running on Bukkit - Paper")) {
            return true;
         }

         if (var2.startsWith("[CoreProtect] 对 CoreProtect 感到满意吗？") || var2.startsWith("[CoreProtect] Discord：www.coreprotect.net/discord/")) {
            return true;
         }

         if (var2.startsWith("[QuickShop-Hikari] ")) {
            String var6 = var2.substring("[QuickShop-Hikari] ".length());
            return SHOP_CHATTER.contains(var6)
               || var6.startsWith("[OK] ")
               || var6.startsWith("Contributors: ")
               || var6.startsWith("Original author: ")
               || var6.startsWith("Registering Bukkit Service: ");
         }

         if (!var2.startsWith("[GuildPlugin] ")) {
            return false;
         }

         String var1 = var2.substring("[GuildPlugin] ".length());
         return var1.startsWith("Loaded external core languages: ")
            || var1.startsWith("Loaded external GUI languages: ")
            || var1.startsWith("Loaded bundled core language file: ")
            || var1.startsWith("Loaded bundled GUI language file: ")
            || var1.startsWith("Loading config file: ")
            || var1.startsWith("Module language default: ");
      } else {
         return false;
      }
   }

   private static boolean selfPluginStartupInfo(String var0, String var1) {
      if (var1 != null && var1.length() <= 12000) {
         String var2 = COLORS.matcher(var1).replaceAll("").strip();
         String var3 = var0 == null ? "" : var0.toLowerCase(Locale.ROOT);
         String[] var4 = new String[]{"DogServerCore", "DogWarzone", "DogArena", "DogBedwars", "DogStairShape", "DogBedrockGateway"};
         String var5 = "";

         for (String var9 : var4) {
            String var10 = var9.toLowerCase(Locale.ROOT);
            if (var3.contains(var10) || var2.startsWith("[" + var9 + "] ")) {
               var5 = var9;
               String var11 = "[" + var9 + "] ";
               if (var2.startsWith(var11)) {
                  var2 = var2.substring(var11.length());
               }
               break;
            }
         }

         if (!var5.isEmpty() && !var2.equals("已启用")) {
            if (!var5.equals("DogServerCore")
               || !var2.startsWith("模块已启用:")
                  && !var2.startsWith("模块已关闭:")
                  && !var2.startsWith("[手动备份] 已就绪：")
                  && !var2.startsWith("个人统计改为异步文件读取，目录：")
                  && !var2.startsWith("个人统计改为异步文件读取，目录:")
                  && !var2.startsWith("[大黑狗综合核心] 已加载")
                  && !var2.startsWith("已加载掉落物找回数据：玩家 ")) {
               if (var5.equals("DogWarzone") && var2.startsWith("[搜打撤物品] 已逐项校验并加载 ") && var2.contains("拒绝 0 个")) {
                  return true;
               }

               String var12 = var2.toLowerCase(Locale.ROOT);

               for (String var15 : List.of(
                  "error",
                  "fail",
                  "exception",
                  "warn",
                  "database",
                  "backup",
                  "migrat",
                  "saving",
                  "saved",
                  "disabled",
                  "not found",
                  "error:",
                  "player=",
                  "错误",
                  "失败",
                  "异常",
                  "备份",
                  "迁移",
                  "保存",
                  "拒绝",
                  "作弊",
                  "未就绪",
                  "玩家 ",
                  "警告"
               )) {
                  if (var12.contains(var15)) {
                     return false;
                  }
               }
               return switch (var5) {
                  case "DogServerCore" -> var2.startsWith("个人赛季已启用：")
                     || var2.startsWith("[高风险机器保护]")
                     || var2.startsWith("已加载掉落物找回数据：")
                     || var2.startsWith("家园建造兼容已启用：")
                     || var2.startsWith("[称号系统]")
                     || var2.startsWith("[职业] 已启用")
                     || var2.startsWith("[兑换码]")
                     || var2.startsWith("[狗头币红包]")
                     || var2.startsWith("[公共传送菜单]")
                     || var2.startsWith("已载入 ")
                     || var2.startsWith("已载入")
                     || var2.startsWith("基岩版商店购买/出售原生表单已启用")
                     || var2.startsWith("[基岩工会表单]")
                     || var2.startsWith("[经验与多世界修复]")
                     || var2.startsWith("Java 正版皮肤获取")
                     || var2.startsWith("Java 观看基岩皮肤桥接已启用")
                     || var2.startsWith("Java 皮肤获取/上传与")
                     || var2.startsWith("[随机传送]")
                     || var2.startsWith("[生存功能]")
                     || var2.startsWith("[Java 全局告示牌优化]")
                     || var2.startsWith("[玩家箱子商店适配]")
                     || var2.startsWith("[潜影盒回收]")
                     || var2.startsWith("动态定价已接管");
                  case "DogWarzone" -> warzoneStartupNoise(var2)
                     || var2.startsWith("[搜打撤物品] 已逐项校验并加载")
                     || var2.startsWith("[搜打撤] 已加载行动地图：")
                     || var2.startsWith("检测到发行包中的战域大厅维度")
                     || var2.startsWith("[搜打撤物资] 已加载 ")
                     || var2.startsWith("[搜打撤物资] 异步物资箱准备完成")
                     || var2.startsWith("DogWarzone 搜打撤模式已启用：");
                  case "DogArena" -> var2.startsWith("竞技场 模板已就绪")
                     || var2.startsWith("竞技场 房间已就绪")
                     || var2.startsWith("竞技世界可见范围：")
                     || var2.startsWith("已提交竞技场地图异步预热：")
                     || var2.startsWith("已导入竞技场 schem 地图：")
                     || var2.startsWith("DogArena 1.5.0 SMP");
                  case "DogBedwars" -> var2.startsWith("四队地图模板就绪")
                     || var2.startsWith("起床战争房间就绪")
                     || var2.startsWith("竞技世界可见范围：")
                     || var2.startsWith("起床战争子玩法已加载：");
                  case "DogBedrockGateway" -> var2.startsWith("Geyser 已初始化，信令 TCP 本机可连接") || var2.startsWith("公网入口 ") || var2.startsWith("独立异步 UDP 分流已启用");
                  default -> false;
               };
            } else {
               return true;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private static boolean warzoneStartupNoise(String var0) {
      return var0.startsWith("[搜打撤] 地图 ") && var0.contains(" 出生点已设为 ")
         || var0.startsWith("[搜打撤] 已提交地图预加载：")
         || var0.startsWith("已注册战域子玩法：")
         || var0.startsWith("[搜打撤物资] 地图 ") && (var0.contains(" 已准备 ") || var0.contains("：新增 "))
         || var0.startsWith("[搜打撤物资] 准备进度：")
         || var0.startsWith("[搜打撤终端] 分批加载 ")
         || var0.equals("[搜打撤终端] 物资点仍在准备，完成后再校验并补齐终端。")
         || var0.startsWith("已清理 ") && var0.endsWith(" 个掉落的战域系统物品。");
   }

   @Override
   public void close() {
      this.active = false;

      for (AbstractFilterable var2 : this.attached) {
         var2.removeFilter(this);
      }

      this.attached.clear();
      this.stop();
   }
}
