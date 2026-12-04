import cn.dogserver.backup.*;
import cn.dogserver.core.DogServerCore;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.zip.*;

public class BackupNativeTest {
 static int checks;
 static void ok(boolean b,String s){checks++;if(!b)throw new AssertionError(s);}
 public static void run(DogServerCore core) throws Exception {
  Object module=core.module("backup");ok(module!=null&&core.module("backup").isEnabled(),"backup module enabled with retained cleaners");
  Path root=Files.createTempDirectory(Path.of(".").toAbsolutePath(),"backup-fixture-");
  Path folder=Files.createDirectory(root.resolve("archives"));
  Path source=Files.createDirectory(root.resolve("world"));
  byte[] content="中文方块数据 abcdefghijklmnopqrstuvwxyz\n".repeat(2000).getBytes(java.nio.charset.StandardCharsets.UTF_8);
  Files.write(source.resolve("中文区块.dat"),content);Files.writeString(root.resolve("session.lock"),"skip");
  Files.createDirectories(root.resolve("logs"));Files.writeString(root.resolve("logs/latest.log"),"excluded");
  Path old=folder.resolve("server-20000101-000000.zip");Files.writeString(old,"old archive must survive");Files.setLastModifiedTime(old,java.nio.file.attribute.FileTime.fromMillis(1));
  YamlConfiguration config=new YamlConfiguration();config.set("backup-folder",folder.toString());config.set("exclude-folders",List.of("logs"));config.set("format","zip");config.set("compression-level",5);
  config.set("max-backups",1);config.set("retention-days",1);config.set("cleanup-before-backup",true);config.set("inventory-backup-folder",folder.toString());config.set("inventory-backup-retention-days",1);
  Field settings=module.getClass().getDeclaredField("settings");settings.setAccessible(true);Object previous=settings.get(module);settings.set(module,config);
  try {
   Method zip=module.getClass().getDeclaredMethod("createBackupFromRoot",CommandSender.class,String.class,Path.class);zip.setAccessible(true);
   zip.invoke(module,Bukkit.getConsoleSender(),"",root);
   Path file;try(var paths=Files.list(folder)){file=paths.filter(p->p.toString().endsWith(".zip")&&!p.equals(old)).findFirst().orElseThrow();}
   try(ZipFile z=new ZipFile(file.toFile())){ok(Arrays.equals(z.getInputStream(z.getEntry("world/中文区块.dat")).readAllBytes(),content),"ZIP roundtrip");ok(z.getEntry("session.lock")==null&&z.getEntry("logs/latest.log")==null,"ZIP runtime exclusions");ok(z.stream().noneMatch(e->e.getName().startsWith("archives/")),"ZIP excludes destination");}
   Method cleanup=module.getClass().getDeclaredMethod("cleanupOldInventoryBackups");cleanup.setAccessible(true);cleanup.invoke(module);
   ok(Files.exists(old),"retained cleanup cannot delete server archives even overlapping folder");
   Path inventories=Files.createDirectories(root.resolve("inventory-history"));Path oldInventory=inventories.resolve("old.yml"),freshInventory=inventories.resolve("fresh.yml");
   Files.writeString(oldInventory,"old");Files.writeString(freshInventory,"new");Files.setLastModifiedTime(oldInventory,java.nio.file.attribute.FileTime.fromMillis(1));config.set("inventory-backup-folder",inventories.toString());cleanup.invoke(module);
   ok(!Files.exists(oldInventory)&&Files.exists(freshInventory),"inventory retention still works");
   Path history=Files.createDirectories(root.resolve("log-history"));Path oldLog=history.resolve("2025-01-01-1.log.gz"),latestLog=history.resolve("latest.log");Files.writeString(oldLog,"old");Files.writeString(latestLog,"current");Files.setLastModifiedTime(oldLog,java.nio.file.attribute.FileTime.fromMillis(1));Files.setLastModifiedTime(latestLog,java.nio.file.attribute.FileTime.fromMillis(1));config.set("server-log-folder",history.toString());config.set("server-log-retention-days",14);
   Method cleanLogs=module.getClass().getDeclaredMethod("cleanupOldServerLogs");cleanLogs.setAccessible(true);cleanLogs.invoke(module);
   ok(!Files.exists(oldLog)&&Files.exists(latestLog),"log retention keeps active latest.log");
   config.set("format","7z");zip.invoke(module,Bukkit.getConsoleSender(),"",root);
   Path seven;try(var paths=Files.list(folder)){seven=paths.filter(p->p.toString().endsWith(".7z")).findFirst().orElseThrow();}ok(Files.size(seven)>0,"7z module branch and integrity test");
   Path programData=core.getDataFolder().toPath().resolve("data");
   Path restored=root.resolve("restored");Process p=new ProcessBuilder(BackupOptions.executable(programData).toString(),"x",seven.toString(),"-o"+restored,"-y").redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();ok(p.waitFor()==0,"7z extract");ok(Arrays.equals(Files.readAllBytes(restored.resolve("world/中文区块.dat")),content),"7z roundtrip");
   ok(!Files.exists(restored.resolve("session.lock"))&&!Files.exists(restored.resolve("archives")),"7z exclusions");
   for(int n:new int[]{0,1,3,5,7,9}){config.set("compression-level",n);ok(BackupOptions.level(config)==n,"compression level "+n);}
   config.set("compression-level",2);try{BackupOptions.validate(config);throw new AssertionError("invalid level accepted");}catch(IllegalArgumentException expected){checks++;}
   config.set("compression-level",5);config.set("luckperms.enabled",false);ok(!BackupOptions.lpEnabled(true,config),"LP can disable export");config.set("luckperms.enabled",true);ok(BackupOptions.lpEnabled(true,config)&&!BackupOptions.lpEnabled(false,config),"LP availability");
   for(String format:List.of("zip","7z")) {
    config.set("format",format);String password=format.equals("7z")?"测试🔑12345":"Test-12345!";
    Path encrypted=BackupOptions.archive(config,root,programData,password);
    Path decrypted=root.resolve("decrypt-"+format);
    Process extraction=new ProcessBuilder(BackupOptions.executable(programData).toString(),"x","-sccUTF-8",encrypted.toString(),"-o"+decrypted,"-y").redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
    try(var input=extraction.getOutputStream()){input.write((password+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    ok(extraction.waitFor()==0,"encrypted "+format+" extraction");ok(Arrays.equals(Files.readAllBytes(decrypted.resolve("world/中文区块.dat")),content),"encrypted "+format+" content");
    Process wrong=new ProcessBuilder(BackupOptions.executable(programData).toString(),"t",encrypted.toString(),"-sccUTF-8").redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
    try(var input=wrong.getOutputStream()){input.write("wrong-password\n".getBytes());}ok(wrong.waitFor()!=0,"wrong password rejected "+format);
   }
   Path selectors=Files.createDirectories(root.resolve("selector/backup"));Files.writeString(selectors.resolve("7zz"),"Linux");Files.writeString(selectors.resolve("7za.exe"),"Windows");
   ok(BackupOptions.localExecutable(selectors.getParent(),true).getFileName().toString().equals("7za.exe"),"Windows local executable recognition");
   ok(BackupOptions.localExecutable(selectors.getParent(),false).getFileName().toString().equals("7zz"),"Linux local executable recognition");
   config.set("compression-level",2);try{BackupOptions.archive(config,root,programData,"");throw new AssertionError("invalid config accepted");}catch(IllegalArgumentException expected){checks++;}config.set("compression-level",5);
   ok(Files.exists(old)&&Files.exists(file)&&Files.exists(seven),"failure preserves all archives");
   ok(Arrays.stream(module.getClass().getDeclaredMethods()).noneMatch(m->m.getName().equals("cleanupOldBackups")),"backup pruning implementation removed");
   System.out.println("BACKUP_ACCEPTANCE_PASS checks="+checks);
  } finally {settings.set(module,previous);try(var paths=Files.walk(root)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
 }
}
