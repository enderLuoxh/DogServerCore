package cn.dogserver.backup;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.EditableMessages;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

public final class BackupOptions {
   public static int level(YamlConfiguration var0) {
      int var1 = var0.getInt("compression-level", 5);
      if (!Set.of(0, 1, 3, 5, 7, 9).contains(var1)) {
         throw new IllegalArgumentException(EditableMessages.text("压缩等级只能是 0、1、3、5、7、9", "backup.level-9488f1b0c4b9"));
      } else {
         return var1;
      }
   }

   public static boolean lpEnabled(boolean var0, YamlConfiguration var1) {
      return var0 && var1.getBoolean("luckperms.enabled", true);
   }

   public static void validate(YamlConfiguration var0) {
      level(var0);
      String var1 = var0.getString("format", "zip").toLowerCase(Locale.ROOT);
      if (!Set.of("zip", "7z").contains(var1)) {
         throw new IllegalArgumentException(EditableMessages.text("备份格式只能是 zip 或 7z", "backup.validate-51da517774aa"));
      } else {
         int var2 = var0.getInt("luckperms.wait-seconds", 30);
         if (var2 < 1 || var2 > 600) {
            throw new IllegalArgumentException(EditableMessages.text("LP 导出等待时间应在 1～600 秒之间", "backup.validate-71e099c2699d"));
         }
      }
   }

   public static boolean deleteDataFile(Path var0, YamlConfiguration var1, Path var2) throws IOException {
      Path var3 = Path.of(var1.getString("backup-folder", "backups"));
      if (!var3.isAbsolute()) {
         var3 = var2.resolve(var3);
      }

      var3 = Files.exists(var3) ? var3.toRealPath() : var3.toAbsolutePath().normalize();
      Path var4 = Files.exists(var0) ? var0.toRealPath() : var0.toAbsolutePath().normalize();
      return !var4.startsWith(var3) && !var3.startsWith(var4) ? Files.deleteIfExists(var0) : false;
   }

   public static Path localExecutable(Path var0, boolean var1) throws IOException {
      List var2 = var1 ? List.of("7za.exe", "7z.exe") : List.of("7zz", "7za", "7z");

      for (Path var4 : List.of(var0.resolve("backup"), var0)) {
         for (String var6 : (java.lang.Iterable<String>) var2) {
            Path var7 = var4.resolve(var6);
            if (Files.isRegularFile(var7, LinkOption.NOFOLLOW_LINKS)) {
               if (!var1 && !Files.isExecutable(var7)) {
                  try {
                     Set var8 = Files.getPosixFilePermissions(var7);
                     var8.add(PosixFilePermission.OWNER_EXECUTE);
                     Files.setPosixFilePermissions(var7, var8);
                  } catch (Exception var11) {
                     String var9 = String.valueOf(var7);
                     throw new IOException(
                        EditableMessages.format("backup.localExecutable-0a1c6d13612b", "请给 {0} 设置执行权限（chmod u+x）", new Object[]{var9}), var11
                     );
                  }
               }

               if (!Files.isExecutable(var7)) {
                  String var10 = String.valueOf(var7);
                  throw new IOException(EditableMessages.format("backup.localExecutable-3346ad24d1d6", "7-Zip 程序没有执行权限：{0}", new Object[]{var10}));
               }

               return var7.toAbsolutePath();
            }
         }
      }

      return null;
   }

   public static Path executable(Path var0) throws IOException {
      boolean var1 = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
      Path var2 = localExecutable(var0, var1);
      if (var2 != null) {
         return var2;
      }

      ArrayList var3 = new ArrayList();

      for (String var7 : System.getenv().getOrDefault("PATH", "").split(Pattern.quote(File.pathSeparator))) {
         for (String var9 : var1 ? List.of("7za.exe", "7z.exe") : List.of("7zz", "7za", "7z")) {
            if (!var7.isBlank()) {
               var3.add(Path.of(var7, var9));
            }
         }
      }

      String var12 = System.getenv("ProgramFiles");
      if (var12 != null) {
         var3.add(Path.of(var12, "7-Zip", "7z.exe"));
      }

      for (Path var14 : (java.lang.Iterable<Path>) var3) {
         if (Files.isRegularFile(var14) && Files.isExecutable(var14)) {
            return var14;
         }
      }

      String var10002 = var1 ? "7za.exe" : "7zz";
      String var11 = String.valueOf(var0.resolve("backup"));
      String var10 = var10002;
      throw new IOException(EditableMessages.format("backup.executable-8846f99f7245", "请把 {0} 放入 {1}", new Object[]{var10, var11}));
   }

   public static Path archive(YamlConfiguration config, Path root, Path data, String password) throws Exception {
      Path diagnostic = data.resolve("backup/last-7zip-failure.log");
      SevenZipProcess.Phase[] phase = {SevenZipProcess.Phase.COMPRESSION};
      try {
         return archiveInternal(config, root, data, password, diagnostic, phase);
      } catch (SevenZipProcess.Failure error) {
         throw error;
      } catch (Exception error) {
         throw SevenZipProcess.failure(phase[0], diagnostic, password, error, "process not started or preparation/publication failed");
      }
   }

   private static Path archiveInternal(YamlConfiguration var0, Path var1, Path var2, String var3,
                                       Path diagnostic, SevenZipProcess.Phase[] phase) throws Exception {
      validate(var0);
      if (var3.indexOf(10) < 0 && var3.indexOf(13) < 0 && var3.indexOf(0) < 0) {
         String var4 = var0.getString("format", "zip").toLowerCase(Locale.ROOT);
         if (var4.equals("zip") && var3.chars().anyMatch(var0x -> var0x < 32 || var0x > 126)) {
            throw new IOException(EditableMessages.text("7-Zip 的 ZIP 密码请使用英文、数字和英文符号；中文密码请使用 7z 格式", "backup.archive-ae282914c804"));
         }

         Path var5 = executable(var2);
         var1 = var1.toRealPath();
         String var6 = var0.getString("backup-folder", "");
         if (var6 != null && !var6.isBlank()) {
            Path var7 = Path.of(var6);
            if (!var7.isAbsolute()) {
               var7 = var1.resolve(var7);
            }

            Files.createDirectories(var7);
            var7 = var7.toRealPath();
            if (var1.startsWith(var7)) {
               throw new IOException(EditableMessages.text("备份目录不能是服务器目录或它的上级目录", "backup.archive-90c601957037"));
            }

            Path var8 = var7.resolve(
               "server-"
                  + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                  + "-"
                  + UUID.randomUUID().toString().substring(0, 8)
                  + "."
                  + var4
            );
            Path var9 = var8.resolveSibling(var8.getFileName() + ".part");
            Path var10 = Files.createTempFile(var7, ".backup-list-", ".txt");
            boolean var12 = false;
            Exception failure = null;

            try {
               HashSet var13 = new HashSet();

               for (String var15 : var0.getStringList("exclude-folders")) {
                  var13.add(var15.toLowerCase(Locale.ROOT));
               }

               Path var37 = var1;
               Path var38 = var7;
               int var16 = 0;

               try (
                  BufferedWriter var17 = Files.newBufferedWriter(var10);
                  Stream<java.nio.file.Path> var18 = Files.walk(var37);
               ) {
                  Iterator var19 = var18.iterator();

                  while (var19.hasNext()) {
                     if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedIOException(EditableMessages.text("备份已取消", "backup.archive-1d56c2430fd4"));
                     }

                     Path var20 = (Path)var19.next();
                     if (Files.isRegularFile(var20, LinkOption.NOFOLLOW_LINKS) && !var20.startsWith(var38)) {
                        String var21 = var20.getFileName().toString().toLowerCase(Locale.ROOT);
                        Path var22 = var37.relativize(var20);
                        if (!var13.contains(var22.getName(0).toString().toLowerCase(Locale.ROOT))
                           && !BackupFilePolicy.isRuntimeOnly(var21)
                           && !var21.endsWith(".mv.db")
                           && !var21.endsWith(".lock.db")
                           && !var21.endsWith(".trace.db")) {
                           String var23 = var22.toString();
                           if (var23.contains("\n") || var23.contains("\r")) {
                              throw new IOException(EditableMessages.text("不支持包含换行的文件名", "backup.archive-b4b66f0af622"));
                           }

                           var17.write(var23);
                           var17.newLine();
                           var16++;
                        }
                     }
                  }
               }

               if (var16 == 0) {
                  throw new IOException(EditableMessages.text("没有可以备份的文件", "backup.archive-b27b374e07ea"));
               }

               ArrayList var39 = new ArrayList<>(
                  List.of(
                     var5.toString(),
                     "a",
                     "-t" + var4,
                     "-mx=" + level(var0),
                     "-mmt=2",
                     "-scsUTF-8",
                     "-sccUTF-8",
                     "-spd",
                     "-bd",
                     "-y",
                     "-i@" + var10,
                     var9.toString()
                  )
               );
               if (var4.equals("7z")) {
                  var39.add("-ms=off");
               } else {
                  var39.add("-mcu=on");
               }

               if (!var3.isEmpty()) {
                  var39.add("-p");
                  var39.add(var4.equals("7z") ? "-mhe=on" : "-mem=AES256");
               }

               boolean warned = SevenZipProcess.runCompression(var39, var1, diagnostic, var3);
               if (!warned) {
                  phase[0] = SevenZipProcess.Phase.VERIFICATION;
                  SevenZipProcess.run(List.of(var5.toString(), "t", "-t" + var4, "-sccUTF-8", "-bd", var9.toString()),
                     var1, diagnostic, var3, false, phase[0]);
               }
               phase[0] = SevenZipProcess.Phase.PUBLICATION;
               Files.move(var9, var8);
               var12 = true;
               return var8;
            } catch (Exception error) {
               failure = error;
               throw error;
            } finally {
               // Try every cleanup and keep the process failure as the primary diagnostic.
               IOException cleanupFailure = null;
               for (Path temporary : var12 ? List.of(var10) : List.of(var10, var9)) {
                  try { Files.deleteIfExists(temporary); }
                  catch (IOException error) {
                     IOException safe = new IOException("temporary backup cleanup failed: " + error.getClass().getSimpleName());
                     if (failure != null) failure.addSuppressed(safe);
                     else if (cleanupFailure == null) cleanupFailure = safe;
                     else cleanupFailure.addSuppressed(safe);
                  }
               }
               if (cleanupFailure != null) throw cleanupFailure;
            }
         } else {
            throw new IOException(EditableMessages.text("未设置备份目录", "backup.archive-6c15ffef99ac"));
         }
      } else {
         throw new IOException(EditableMessages.text("密码不能包含换行或空字符", "backup.archive-1909f3fe5e87"));
      }
   }

   public static void runArchive(DogServerCore var0, YamlConfiguration var1, Path var2, CommandSender var3, String var4) {
      try {
         Path var5 = archive(var1, var2, var0.getDataFolder().toPath().resolve("data"), var4);
         var0.getServer().getScheduler().runTask(var0, () -> {
            String var2x = String.valueOf(var5.getFileName());
            var3.sendMessage(EditableMessages.format("backup.lambda_runArchive_0-40857309dd4b", "§a[手动备份] 完成：{0}", new Object[]{var2x}));
         });
      } catch (Exception var7) {
         if (var7 instanceof InterruptedException) {
            Thread.currentThread().interrupt();
         }

         String var6 = var7.getMessage();
         throw new IllegalStateException(EditableMessages.format("backup.runArchive-8f276c590fc7", "备份失败：{0}", new Object[]{var6}), var7);
      }
   }
}
