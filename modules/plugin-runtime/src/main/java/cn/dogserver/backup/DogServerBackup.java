package cn.dogserver.backup;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.EditableMessages;
import cn.dogserver.core.config.ConfigurationDocument;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor.AbortPolicy;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import cn.dogserver.core.CoreKernel;

public final class DogServerBackup extends AbstractModule {
   private volatile YamlConfiguration settings;
   private Path rootSnapshot;
   private ThreadPoolExecutor worker;
   private static final Pattern MANAGED_SERVER_LOG = Pattern.compile("\\d{4}-\\d{2}-\\d{2}(?:-\\d+)?\\.log(?:\\.gz)?");
   private final AtomicBoolean running = new AtomicBoolean(false);
   private CoreKernel.Cancellation cleanupTask;

   public DogServerBackup(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "backup";
   }

   private YamlConfiguration getConfig() {
      return this.settings;
   }

   private Server getServer() {
      return this.plugin.getServer();
   }

   private Logger getLogger() {
      return this.plugin.getLogger();
   }

   private File getDataFolder() {
      return new File(this.plugin.getDataFolder(), "data/backup");
   }

   private void reloadConfig() {
      ConfigurationSection var1 = this.plugin.getConfig().getConfigurationSection("backup");
      if (var1 != null && var1.isString("backup-folder")) {
         this.settings = ConfigurationDocument.cloneYaml(var1);
      } else {
         throw new IllegalStateException(EditableMessages.text("缺少 backup 配置或备份路径，请先完成迁移。", "backup.reloadConfig-259bafe6aceb"));
      }
   }

   private void submit(Runnable var1) {
      try {
         this.worker.execute(var1);
      } catch (RejectedExecutionException var3) {
         throw new IllegalStateException(EditableMessages.text("备份队列已满或正在关闭，请稍后重试。", "backup.submit-f2270b8550be"));
      }
   }

   @Override
   public void enable() {
      if (this.getServer().getPluginManager().isPluginEnabled("DogServerBackup")) {
         throw new IllegalStateException(EditableMessages.text("独立备份插件仍在运行。", "backup.enable-a6e90038dcba"));
      }

      if (this.worker != null && !this.worker.isTerminated()) {
         throw new IllegalStateException(EditableMessages.text("旧备份任务尚未退出。", "backup.enable-919355b240d5"));
      }

      this.reloadConfig();
      this.rootSnapshot = this.getServer().getWorldContainer().toPath().toAbsolutePath().normalize();
      this.worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(2), var0 -> {
         Thread var1x = new Thread(var0, "DogServerCore-Backup");
         var1x.setDaemon(true);
         return var1x;
      }, new AbortPolicy());
      PluginCommand var1 = this.plugin.getCommand("serverbackup");
      if (var1 != null) {
         var1.setExecutor(this::onCommand);
      }

      this.scheduleCleanup();
      this.getLogger().info(EditableMessages.text("[手动备份] 已就绪；加密临时文件与正式备份使用同一个本地目录。", "backup.enable-6bd61ba445db"));
   }

   @Override
   public void disable() {
      if (this.cleanupTask != null) {
         this.tasks().cancel(this.cleanupTask);
         this.cleanupTask = null;
      }

      if (this.worker != null) {
         this.worker.shutdownNow();

         try {
            if (!this.worker.awaitTermination(5L, TimeUnit.SECONDS)) {
               this.getLogger().warning(EditableMessages.text("备份线程正在退出，暂不可再次启用。", "backup.disable-16ff4afe8265"));
            }
         } catch (InterruptedException var2) {
            Thread.currentThread().interrupt();
         }
      }
   }

   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (!var1.hasPermission("dogbackup.admin")) {
         var1.sendMessage(EditableMessages.text("没有备份管理权限。", "backup.onCommand-7e5b8deb3548"));
         return true;
      }

      if (!this.isEnabled()) {
         var1.sendMessage(EditableMessages.text("备份模块未启用。", "backup.onCommand-f11910e370cb"));
         return true;
      }

      if (var4.length > 0 && var4[0].equalsIgnoreCase("reload")) {
         if (this.running.get()) {
            var1.sendMessage(EditableMessages.text("§e备份或清理正在执行，稍后再重载配置。", "backup.onCommand-add324bf2302"));
            return true;
         } else {
            this.reloadConfig();
            this.scheduleCleanup();
            String var10 = String.valueOf(ChatColor.GREEN);
            var1.sendMessage(EditableMessages.format("backup.onCommand-c468887827c4", "{0}[手动备份] 配置已重新加载。", new Object[]{var10}));
            return true;
         }
      } else {
         if (var4.length > 0 && var4[0].equalsIgnoreCase("cleanup")) {
            String var11 = String.valueOf(ChatColor.YELLOW);
            var1.sendMessage(EditableMessages.format("backup.onCommand-fef9f4ab4f82", "{0}[数据清理] 正在按配置异步清理旧数据……", new Object[]{var11}));
            this.submit(() -> this.runCleanupCycle(var1, true));
            return true;
         }

         if (var4.length > 0) {
            String var12 = String.valueOf(ChatColor.YELLOW);
            var1.sendMessage(
               EditableMessages.format("backup.onCommand-ecbabc8ef9cc", "{0}用法：/serverbackup、/serverbackup cleanup 或 /serverbackup reload", new Object[]{var12})
            );
            return true;
         }

         if (!this.running.compareAndSet(false, true)) {
            String var13 = String.valueOf(ChatColor.YELLOW);
            var1.sendMessage(EditableMessages.format("backup.onCommand-28992ae3d287", "{0}[手动备份] 已有备份任务正在运行。", new Object[]{var13}));
            return true;
         }

         try {
            String var5;
            try {
               var5 = this.readPassword();
            } catch (IllegalArgumentException var18) {
               this.fail(var1, var18.getMessage());
               return true;
            }

            String var14 = String.valueOf(ChatColor.GOLD);
            var1.sendMessage(EditableMessages.format("backup.onCommand-d93eea56c6cb", "{0}[手动备份] 正在保存世界并导出权限数据，请稍候……", new Object[]{var14}));
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all flush");
            Path var6 = this.rootSnapshot;
            Path var7 = var6.resolve("plugins/LuckPerms/serverbackup-luckperms.json.gz");
            boolean var8 = BackupOptions.lpEnabled(this.getServer().getPluginManager().isPluginEnabled("LuckPerms"), this.getConfig());
            if (var8) {
               try {
                  Files.deleteIfExists(var7);
               } catch (IOException var17) {
                  String var15 = var17.getMessage();
                  this.fail(var1, EditableMessages.format("backup.onCommand-8f1d5d4764e6", "无法清理旧的 LuckPerms 权限快照：{0}", new Object[]{var15}));
                  return true;
               }

               if (!Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp export serverbackup-luckperms")) {
                  this.fail(var1, EditableMessages.text("LuckPerms 导出命令执行失败。", "backup.onCommand-4d25d6d3efd9"));
                  return true;
               }
            }

            this.submit(() -> {
               if (var8 && !this.waitForLuckPermsExport(var7)) {
                  this.fail(var1, EditableMessages.text("LuckPerms 权限快照未在规定时间内生成，已取消本次备份。", "backup.lambda_onCommand_1-a253071c7f6d"));
               } else {
                  this.createBackup(var1, var5);
               }
            });
            return true;
         } catch (Exception var19) {
            String var16 = this.detailedMessage(var19);
            this.fail(var1, EditableMessages.format("backup.onCommand-d8e29f132e1e", "备份准备失败，服务器继续运行：{0}", new Object[]{var16}));
            return true;
         }
      }
   }

   private String readPassword() {
      String var1 = System.getenv("DOGSERVER_BACKUP_PASSWORD");
      if (var1 == null || var1.isBlank()) {
         var1 = this.getConfig().getString("backup-password", "");
      }

      var1 = var1 == null ? "" : var1;
      if (!var1.isEmpty() && var1.length() < 8) {
         throw new IllegalArgumentException(EditableMessages.text("备份密码至少需要 8 个字符；留空可关闭加密。", "backup.readPassword-b97a48d9ad1a"));
      } else {
         return var1;
      }
   }

   private boolean waitForLuckPermsExport(Path var1) {
      long var2 = System.currentTimeMillis() + this.getConfig().getLong("luckperms.wait-seconds", 30L) * 1000L;
      long var4 = -1L;
      byte var6 = 0;

      while (System.currentTimeMillis() < var2) {
         try {
            if (Files.isRegularFile(var1) && Files.size(var1) > 0L) {
               long var7 = Files.size(var1);
               var6 = (byte)(var7 == var4 ? var6 + 1 : 0);
               if (var6 >= 2) {
                  return true;
               }

               var4 = var7;
            }

            Thread.sleep(250L);
         } catch (InterruptedException var10) {
            Thread.currentThread().interrupt();
            return false;
         } catch (IOException var11) {
         }
      }

      return false;
   }

   private void createBackup(CommandSender var1, String var2) {
      try {
         this.createBackupFromRoot(var1, var2, this.rootSnapshot);
      } catch (Exception var5) {
         String var4 = this.detailedMessage(var5);
         this.fail(var1, EditableMessages.format("backup.createBackup-228181b02172", "备份失败，服务器继续运行：{0}", new Object[]{var4}));
      }
   }

   private void createBackupFromRoot(CommandSender var1, String var2, Path var3) {
      BackupOptions.runArchive(super.plugin, this.getConfig(), var3, var1, var2);
      this.running.set(false);
   }

   private void scheduleCleanup() {
      if (this.cleanupTask != null) {
         this.tasks().cancel(this.cleanupTask);
         this.cleanupTask = null;
      }

      byte var1 = 0;
      int var2 = this.getConfig().getInt("inventory-backup-retention-days", 14);
      int var3 = this.getConfig().getInt("coreprotect-retention-days", 14);
      int var4 = this.getConfig().getInt("server-log-retention-days", 14);
      if (var1 > 0 || var2 > 0 || var3 > 0 || var4 > 0 || 0 > 0) {
         this.cleanupTask = this.tasks().repeating(() -> {
            if (!this.running.get()) {
               this.submit(this::runScheduledCleanup);
            }
         }, 6000L, 72000L);
      }
   }

   private void runScheduledCleanup() {
      int var1 = Math.max(0, Math.min(23, this.getConfig().getInt("cleanup-hour", 4)));
      if (LocalTime.now().getHour() >= var1 && !this.cleanupAlreadyRanToday()) {
         this.runCleanupCycle(null, false);
      }
   }

   private void runCleanupCycle(CommandSender var1, boolean var2) {
      if (this.running.compareAndSet(false, true)) {
         try {
            DogServerBackup.CleanupResult var3 = this.cleanupOldInventoryBackups();
            DogServerBackup.CleanupResult var4 = this.cleanupOldServerLogs();
            if (var3.deletedFiles > 0) {
               Logger var17 = this.getLogger();
               long var7 = var3.releasedMb;
               int var6 = var3.deletedFiles;
               var17.info(EditableMessages.format("backup.runCleanupCycle-5acdec6ca5bf", "[数据清理] 已删除 {0} 个过期玩家背包备份，约 {1} MB。", new Object[]{var6, var7}));
            }

            if (var4.deletedFiles > 0) {
               Logger var18 = this.getLogger();
               long var10 = var4.releasedMb;
               int var9 = var4.deletedFiles;
               var18.info(EditableMessages.format("backup.runCleanupCycle-2423bbf46041", "[数据清理] 已删除 {0} 个过期服务端历史日志，约 {1} MB。", new Object[]{var9, var10}));
            }

            this.tasks()
               .next(
                  () -> {
                     boolean var5 = this.purgeCoreProtect(var2);
                     if (!var2) {
                        this.markCleanupRanToday();
                     }

                     if (var1 != null) {
                        String var10001 = String.valueOf(ChatColor.GREEN);
                        long var8 = var3.releasedMb;
                        int var7x = var3.deletedFiles;
                        String var6x = var10001;
                        var1.sendMessage(
                           EditableMessages.format(
                              "backup.lambda_runCleanupCycle_0-a6356c1f1934", "{0}[数据清理] 背包备份清理完成：删除 {1} 个文件，约 {2} MB。", new Object[]{var6x, var7x, var8}
                           )
                        );
                        var10001 = String.valueOf(ChatColor.GREEN);
                        long var12x = var4.releasedMb;
                        int var11 = var4.deletedFiles;
                        String var10x = var10001;
                        var1.sendMessage(
                           EditableMessages.format(
                              "backup.lambda_runCleanupCycle_0-dfbda873635d", "{0}[数据清理] 服务端历史日志清理完成：删除 {1} 个文件，约 {2} MB。", new Object[]{var10x, var11, var12x}
                           )
                        );
                        if (var5) {
                           String var14 = String.valueOf(ChatColor.GREEN);
                           var10001 = EditableMessages.format(
                              "backup.lambda_runCleanupCycle_0-5ecd97e13ca3", "{0}[数据清理] CoreProtect 14天前日志清理已交给后台执行。", new Object[]{var14}
                           );
                        } else {
                           String var15x = String.valueOf(ChatColor.YELLOW);
                           var10001 = EditableMessages.format(
                              "backup.lambda_runCleanupCycle_0-c5713293046b", "{0}[数据清理] CoreProtect 未启用或清理已在今天执行。", new Object[]{var15x}
                           );
                        }

                        var1.sendMessage(var10001);
                     }
                  }
               );
         } catch (Exception var15) {
            Logger var10000 = this.getLogger();
            String var12 = this.detailedMessage(var15);
            var10000.warning(EditableMessages.format("backup.runCleanupCycle-eaa3ba7e1e6c", "旧数据清理失败，服务器继续运行：{0}", new Object[]{var12}));
         } finally {
            this.running.set(false);
         }
      }
   }

   private DogServerBackup.CleanupResult cleanupOldInventoryBackups() {
      int var1 = this.getConfig().getInt("inventory-backup-retention-days", 14);
      if (var1 <= 0) {
         return new DogServerBackup.CleanupResult(0, 0L);
      }

      Path var2 = this.rootSnapshot;
      String var3 = this.getConfig().getString("inventory-backup-folder", "plugins/InventoryRollbackPlus/backups");
      Path var4 = Path.of(var3 == null ? "plugins/InventoryRollbackPlus/backups" : var3);
      if (!var4.isAbsolute()) {
         var4 = var2.resolve(var4);
      }

      if ((var4 = var4.toAbsolutePath().normalize()).startsWith(var2) && !var4.equals(var2) && Files.isDirectory(var4, LinkOption.NOFOLLOW_LINKS)) {
         long var5 = System.currentTimeMillis() - var1 * 24L * 60L * 60L * 1000L;
         int var7 = 0;
         long var8 = 0L;

         try (Stream<java.nio.file.Path> var10 = Files.walk(var4)) {
            for (Path var12 : (java.lang.Iterable<Path>) var10.filter(var0 -> Files.isRegularFile(var0, LinkOption.NOFOLLOW_LINKS)).toList()) {
               if (Files.getLastModifiedTime(var12, LinkOption.NOFOLLOW_LINKS).toMillis() < var5) {
                  long var13 = Files.size(var12);
                  if (BackupOptions.deleteDataFile(var12, this.getConfig(), this.rootSnapshot)) {
                     var7++;
                     var8 += var13;
                  }
               }
            }
         } catch (IOException var18) {
            Logger var10000 = this.getLogger();
            String var15 = var18.getMessage();
            var10000.warning(EditableMessages.format("backup.cleanupOldInventoryBackups-e2cea4080988", "[数据清理] 背包备份清理失败：{0}", new Object[]{var15}));
            return new DogServerBackup.CleanupResult(var7, var8 / 1024L / 1024L);
         }

         this.deleteEmptyDirectories(var4);
         return new DogServerBackup.CleanupResult(var7, var8 / 1024L / 1024L);
      } else {
         return new DogServerBackup.CleanupResult(0, 0L);
      }
   }

   private DogServerBackup.CleanupResult cleanupOldServerLogs() {
      int var1 = this.getConfig().getInt("server-log-retention-days", 14);
      if (var1 <= 0) {
         return new DogServerBackup.CleanupResult(0, 0L);
      }

      Path var2 = this.rootSnapshot;
      String var3 = this.getConfig().getString("server-log-folder", "logs");
      Path var4 = Path.of(var3 == null ? "logs" : var3);
      if (!var4.isAbsolute()) {
         var4 = var2.resolve(var4);
      }

      if ((var4 = var4.toAbsolutePath().normalize()).startsWith(var2) && !var4.equals(var2) && Files.isDirectory(var4, LinkOption.NOFOLLOW_LINKS)) {
         long var5 = System.currentTimeMillis() - var1 * 24L * 60L * 60L * 1000L;
         int var7 = 0;
         long var8 = 0L;

         try (Stream<java.nio.file.Path> var10 = Files.list(var4)) {
            for (Path var12 : (java.lang.Iterable<Path>) var10.filter(var0 -> Files.isRegularFile(var0, LinkOption.NOFOLLOW_LINKS)).toList()) {
               String var13 = var12.getFileName().toString();
               if (MANAGED_SERVER_LOG.matcher(var13).matches() && Files.getLastModifiedTime(var12, LinkOption.NOFOLLOW_LINKS).toMillis() < var5) {
                  long var14 = Files.size(var12);
                  if (BackupOptions.deleteDataFile(var12, this.getConfig(), this.rootSnapshot)) {
                     var7++;
                     var8 += var14;
                  }
               }
            }
         } catch (IOException var19) {
            Logger var10000 = this.getLogger();
            String var16 = var19.getMessage();
            var10000.warning(EditableMessages.format("backup.cleanupOldServerLogs-d3d45bfb4371", "[数据清理] 服务端历史日志清理失败：{0}", new Object[]{var16}));
         }

         return new DogServerBackup.CleanupResult(var7, var8 / 1024L / 1024L);
      } else {
         return new DogServerBackup.CleanupResult(0, 0L);
      }
   }

   private void deleteEmptyDirectories(Path var1) {
      try (Stream<java.nio.file.Path> var2 = Files.walk(var1)) {
         for (Path var4 : (java.lang.Iterable<Path>) var2.filter(var0 -> Files.isDirectory(var0)).sorted(Comparator.reverseOrder()).toList()) {
            if (!var4.equals(var1)) {
               Stream<java.nio.file.Path> var5 = Files.list(var4);

               try {
                  if (var5.findAny().isEmpty()) {
                     BackupOptions.deleteDataFile(var4, this.getConfig(), this.rootSnapshot);
                  }
               } finally {
                  if (var5 != null) {
                     var5.close();
                  }
                  continue;
               }
            }
         }
      } catch (IOException var15) {
         Logger var10000 = this.getLogger();
         String var7 = var15.getMessage();
         var10000.warning(EditableMessages.format("backup.deleteEmptyDirectories-ad74d042796c", "[数据清理] 清理空备份目录失败：{0}", new Object[]{var7}));
      }
   }

   private boolean purgeCoreProtect(boolean var1) {
      int var3 = this.getConfig().getInt("coreprotect-retention-days", 14);
      if (var3 > 0 && this.getServer().getPluginManager().isPluginEnabled("CoreProtect") && (var1 || !this.cleanupAlreadyRanToday())) {
         String var4 = "co purge t:" + var3 + "d";
         if (this.getConfig().getBoolean("coreprotect-optimize", false)) {
            var4 = var4 + " #optimize";
         }

         boolean var2;
         if (var2 = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), var4)) {
            Logger var10000 = this.getLogger();
            String var5 = var4;
            var10000.info(EditableMessages.format("backup.purgeCoreProtect-e9a0a2d912d8", "[数据清理] 已执行 CoreProtect：{0}", new Object[]{var5}));
         }

         return var2;
      } else {
         return false;
      }
   }

   private boolean cleanupAlreadyRanToday() {
      Path var1 = this.getDataFolder().toPath().resolve("last-cleanup-date.txt");

      try {
         return Files.isRegularFile(var1) && Files.readString(var1).trim().equals(LocalDate.now().toString());
      } catch (IOException var3) {
         return false;
      }
   }

   private void markCleanupRanToday() {
      Path var1 = this.getDataFolder().toPath().resolve("last-cleanup-date.txt");

      try {
         Files.createDirectories(var1.getParent());
         Files.writeString(var1, LocalDate.now().toString(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
      } catch (IOException var4) {
         Logger var10000 = this.getLogger();
         String var3 = var4.getMessage();
         var10000.warning(EditableMessages.format("backup.markCleanupRanToday-d13c7d1b407b", "[数据清理] 无法写入清理状态：{0}", new Object[]{var3}));
      }
   }

   private String detailedMessage(Throwable var1) {
      if (Thread.currentThread().isInterrupted()) {
         return EditableMessages.text("备份正在停止，服务器继续运行", "backup.detailedMessage-946237a66540");
      }

      StringBuilder var2 = new StringBuilder();
      String var3 = null;

      for (Throwable var4 = var1; var4 != null; var4 = var4.getCause()) {
         String var5 = var4.getMessage();
         if (var5 != null && !var5.isBlank() && !var5.equals(var3)) {
            if (var2.length() > 0) {
               var2.append(EditableMessages.text("；原因：", "backup.detailedMessage-0c162c5a1694"));
            }

            var2.append(var5);
            var3 = var5;
         }
      }

      return var2.length() == 0 ? var1.getClass().getSimpleName() : var2.toString();
   }

   private void fail(CommandSender var1, String var2) {
      this.getLogger().severe(var2);
      this.running.set(false);
      if (this.isEnabled()) {
         try {
            this.tasks().next(() -> {
               String var10001 = String.valueOf(ChatColor.RED);
               String var3 = var2;
               String var2x = var10001;
               var1.sendMessage(EditableMessages.format("backup.lambda_fail_0-5f5ea7e9473c", "{0}[手动备份] {1}", new Object[]{var2x, var3}));
            });
         } catch (RuntimeException var4) {
         }
      }
   }

   private record CleanupResult(int deletedFiles, long releasedMb) {
   }
}
