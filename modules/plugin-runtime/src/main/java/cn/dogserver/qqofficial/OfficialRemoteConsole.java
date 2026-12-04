package cn.dogserver.qqofficial;

import cn.dogserver.core.DogServerCore;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.ConsoleCommandSender;

public final class OfficialRemoteConsole {
   private final DogServerCore core;
   private final String app;
   private final OfficialRemoteConsole.Main main;
   private final OfficialAdminRegistry admins;
   private final Path audit;
   private final Map<String, Long> cooldown = new HashMap<>();
   private volatile boolean closed;

   public OfficialRemoteConsole(DogServerCore var1, String var2, OfficialRemoteConsole.Main var3) throws Exception {
      this.core = var1;
      this.app = var2;
      this.main = var3;
      Path var4 = var1.getDataFolder().toPath().resolve("data/qq-official");
      this.admins = new OfficialAdminRegistry(var4.resolve("admins.properties"));
      this.audit = var4.resolve("remote-console-audit.jsonl");
   }

   public OfficialAdminRegistry admins() {
      return this.admins;
   }

   public static String validate(String var0, int var1) {
      if (var0 != null && !var0.isBlank()) {
         if (var0.length() > var1) {
            return "命令过长。";
         } else {
            return var0.codePoints().anyMatch(Character::isISOControl) ? "命令不能包含换行或控制字符。" : null;
         }
      } else {
         return "命令不能为空。";
      }
   }

   public boolean isCommand(String var1) {
      String var2 = this.core.getConfig().getString("features.qq.remote-console.prefix", "!cmd");
      return var1.startsWith("管理员登记 ") || !var2.isBlank() && (var1.equals(var2) || var1.startsWith(var2 + " "));
   }

   public OfficialRemoteConsole.Result handle(String var1, String var2, String var3) throws Exception {
      if (this.closed) {
         return new OfficialRemoteConsole.Result(true, null);
      }

      if (var3.startsWith("管理员登记 ")) {
         String var18 = this.admins.claim(var3.substring(6).trim(), this.app, var2);
         return new OfficialRemoteConsole.Result(true, var18 == null ? null : "管理员登记成功，远程命令权限已启用。");
      }

      String var4 = "features.qq.remote-console.";
      String var5 = this.core.getConfig().getString(var4 + "prefix", "!cmd");
      if (!var5.isBlank() && (var3.equals(var5) || var3.startsWith(var5 + " "))) {
         if (this.core.getConfig().getBoolean(var4 + "enabled", true) && this.admins.authorized(this.app, var2)) {
            String var6 = var3.substring(var5.length()).trim();
            if (var6.startsWith("/")) {
               var6 = var6.substring(1).trim();
            }

            if (!var6.equals("?") && !var6.equalsIgnoreCase("help")) {
               String var7 = validate(var6, Math.max(32, Math.min(512, this.core.getConfig().getInt(var4 + "max-command-length", 256))));
               if (var7 != null) {
                  return new OfficialRemoteConsole.Result(true, "[远程命令] 已拒绝：" + var7);
               }

               long var8 = System.currentTimeMillis();
               long var10 = Math.max(0L, this.core.getConfig().getLong(var4 + "cooldown-seconds", 2L)) * 1000L;
               if (var8 - this.cooldown.getOrDefault(var2, 0L) < var10) {
                  return new OfficialRemoteConsole.Result(true, "[远程命令] 操作过快，请稍后再试。");
               }

               this.cooldown.put(var2, var8);
               String var12 = var6;
               String var13 = var12.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);

               try {
                  this.writeAudit(var1, var2, var13, "SCHEDULED");
               } catch (Exception var17) {
                  return new OfficialRemoteConsole.Result(true, "审计记录暂时不可写，命令未执行。");
               }

               String var14;
               try {
                  var14 = this.main
                     .execute(
                        () -> {
                           if (!this.closed && this.admins.authorized(this.app, var2)) {
                              OfficialRemoteConsole.Capture var5x = new OfficialRemoteConsole.Capture(
                                 Bukkit.getConsoleSender(),
                                 Math.max(1, Math.min(50, this.core.getConfig().getInt(var4 + "result-max-lines", 20))),
                                 Math.max(200, Math.min(3500, this.core.getConfig().getInt(var4 + "result-max-chars", 1500)))
                              );
                              boolean var6x = Bukkit.dispatchCommand(var5x.sender(), var12);
                              if (var13.matches("(?:.*:)?(?:authme|changepassword|password|login|register|qqstatus)")) {
                                 return var6x ? "敏感命令已执行，具体结果请在服务器核对。" : "敏感命令未执行，请在服务器核对。";
                              }

                              int var7x = Bukkit.getOnlinePlayers().size();
                              double var8x = Bukkit.getTPS()[0];
                              double var10x = Bukkit.getAverageTickTime();
                              return safePublicResult(var13, var6x, var7x, var8x, var10x);
                           } else {
                              return "权限已撤销，未执行。";
                           }
                        }
                     );
                  this.safeAudit(var1, var2, var13, "RETURNED");
               } catch (Exception var16) {
                  this.safeAudit(var1, var2, var13, "OUTCOME_UNKNOWN");
                  var14 = "执行结果未确认，请核对服务器；不会自动重试。";
               }

               return new OfficialRemoteConsole.Result(true, "[远程命令]\n" + var14);
            } else {
               return new OfficialRemoteConsole.Result(true, "[远程命令] 格式：" + var5 + " <控制台命令>。仅已登记的服主和管理员可用，执行前写入审计。");
            }
         } else {
            return new OfficialRemoteConsole.Result(true, null);
         }
      } else {
         return new OfficialRemoteConsole.Result(false, null);
      }
   }

   public static String safePublicResult(String var0, boolean var1, int var2, double var3, double var5) {
      if (!var1) {
         return "命令未执行或参数不正确，请在服务器控制台查看。";
      } else if (var0.equals("list") || var0.endsWith(":list")) {
         return "在线人数：" + Math.max(0, var2) + "（为保护玩家名，不向 QQ 转发名单）。";
      } else {
         return !var0.equals("tps") && !var0.endsWith(":tps")
            ? "命令已执行。完整输出可能包含玩家名，请在服务器控制台查看。"
            : "TPS："
               + String.format(Locale.ROOT, "%.1f", Double.isFinite(var3) ? Math.min(20.0, Math.max(0.0, var3)) : 0.0)
               + "  MSPT："
               + String.format(Locale.ROOT, "%.1f", Double.isFinite(var5) ? Math.max(0.0, var5) : 0.0)
               + "ms";
      }
   }

   private void safeAudit(String var1, String var2, String var3, String var4) {
      try {
         this.writeAudit(var1, var2, var3, var4);
      } catch (Exception var6) {
         this.core.getLogger().warning("[QQ远程命令] 结果审计写入失败；不会重试已派发的命令。");
      }
   }

   private void writeAudit(String var1, String var2, String var3, String var4) throws Exception {
      Files.createDirectories(this.audit.toAbsolutePath().getParent());
      if (Files.exists(this.audit) && Files.size(this.audit) > 2097152L) {
         Files.move(this.audit, this.audit.resolveSibling("remote-console-audit.previous.jsonl"), StandardCopyOption.REPLACE_EXISTING);
      }

      String var5 = HexFormat.of()
         .formatHex(MessageDigest.getInstance("SHA-256").digest((this.app + "/" + var2).getBytes(StandardCharsets.UTF_8)))
         .substring(0, 12);
      String var6 = "{\"time\":\""
         + Instant.now()
         + "\",\"actor\":\""
         + var5
         + "\",\"commandRoot\":\""
         + var3.replaceAll("[^a-z0-9:_-]", "")
         + "\",\"status\":\""
         + var4
         + "\"}\n";
      Files.writeString(this.audit, var6, StandardOpenOption.CREATE, StandardOpenOption.APPEND);

      try (FileChannel var7 = FileChannel.open(this.audit, StandardOpenOption.WRITE)) {
         var7.force(true);
      }
   }

   public void close() {
      this.closed = true;
      this.admins.clearPending();
   }

   private static final class Capture implements InvocationHandler {
      final ConsoleCommandSender delegate;
      final int maxLines;
      final int maxChars;
      final List<String> lines = new ArrayList<>();
      int size;

      Capture(ConsoleCommandSender var1, int var2, int var3) {
         this.delegate = var1;
         this.maxLines = var2;
         this.maxChars = var3;
      }

      ConsoleCommandSender sender() {
         return (ConsoleCommandSender)Proxy.newProxyInstance(ConsoleCommandSender.class.getClassLoader(), new Class[]{ConsoleCommandSender.class}, this);
      }

      void collect(Object var1) {
         if (var1 != null && !(var1 instanceof UUID)) {
            if (var1 instanceof Object[] var9) {
               for (Object var14 : var9) {
                  this.collect(var14);
               }
            } else {
               String var2 = var1 instanceof Component var3 ? PlainTextComponentSerializer.plainText().serialize(var3) : var1.toString();
               var2 = ChatColor.stripColor(var2).replace('\u0000', ' ');

               for (String var6 : var2.split("\\R")) {
                  if (this.lines.size() >= this.maxLines || this.size >= this.maxChars) {
                     return;
                  }

                  String var7 = var6.substring(0, Math.min(var6.length(), this.maxChars - this.size));
                  this.lines.add(var7);
                  this.size = this.size + var7.length() + 1;
               }
            }
         }
      }

      String text() {
         return String.join("\n", this.lines);
      }

      @Override
      public Object invoke(Object var1, Method var2, Object[] var3) throws Throwable {
         String var4 = var2.getName();
         if (var4.equals("equals")) {
            return var1 == var3[0];
         }

         if (var4.equals("hashCode")) {
            return System.identityHashCode(var1);
         }

         if (var4.equals("toString")) {
            return "QQRemoteConsole";
         }

         if (!var4.equals("sendMessage") && !var4.equals("sendRawMessage") && !var4.equals("sendPlainMessage")) {
            if (var4.equals("getName")) {
               return "QQRemoteConsole";
            }

            if (var4.equals("name")) {
               return Component.text("QQRemoteConsole");
            }

            try {
               return var2.invoke(this.delegate, var3);
            } catch (InvocationTargetException var9) {
               throw var9.getCause();
            }
         } else {
            if (var3 != null) {
               for (Object var8 : var3) {
                  this.collect(var8);
               }
            }

            return null;
         }
      }
   }

   @FunctionalInterface
   public interface Main {
      String execute(Callable<String> var1) throws Exception;
   }

   public record Result(boolean handled, String reply) {
   }
}
