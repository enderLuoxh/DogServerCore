package cn.dogserver.backup;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipFile;
import org.bukkit.configuration.file.YamlConfiguration;

/** Runs the production archive entry point against 7-Zip and deterministic failure executables. */
public final class BackupArchiveTest {
   static int checks;
   public static void main(String[] args) throws Exception {
      Path run=Path.of(args[0]).toAbsolutePath().resolve("run-"+UUID.randomUUID());Files.createDirectories(run);
      Path source=run.resolve("server"),out=run.resolve("backups"),data=run.resolve("core-data");
      Files.createDirectories(source.resolve("world"));Files.createDirectories(out);Files.createDirectories(data.resolve("backup"));
      Files.writeString(source.resolve("world/example.txt"),"legal test payload");
      Path old=out.resolve("server-old.zip");Files.writeString(old,"old backup sentinel");byte[] oldBytes=Files.readAllBytes(old);
      Path real=Path.of(System.getProperty("dogcore.test.7zip","C:/Program Files/7-Zip/7z.exe"));
      check("real 7-Zip available",Files.isRegularFile(real));
      Files.copy(real,data.resolve("backup/7z.exe"));Files.copy(real.resolveSibling("7z.dll"),data.resolve("backup/7z.dll"));
      YamlConfiguration config=new YamlConfiguration();config.set("backup-folder",out.toString());config.set("format","zip");config.set("compression-level",1);
      Path result=BackupOptions.archive(config,source,data,"");
      check("real archive published after validation",Files.isRegularFile(result)&&!result.toString().endsWith(".part"));
      try(ZipFile zip=new ZipFile(result.toFile())) {
         var entry=zip.getEntry("world/example.txt");
         check("real archive payload readable",entry!=null && new String(zip.getInputStream(entry).readAllBytes(),StandardCharsets.UTF_8).equals("legal test payload"));
      }
      Path encrypted=BackupOptions.archive(config,source,data,"test-password-only-456");
      check("real encrypted ZIP compression and validation",Files.isRegularFile(encrypted));
      config.set("format","7z");
      Path seven=BackupOptions.archive(config,source,data,"test-password-密碼");
      check("real encrypted 7z compression and validation",Files.isRegularFile(seven));
      config.set("format","zip");
      check("old archive unchanged after success",Arrays.equals(oldBytes,Files.readAllBytes(old)));
      check("success leaves no failure log",!Files.exists(data.resolve("backup/last-7zip-failure.log")));
      Path fixture=data.resolve("backup/7za.exe");
      Path compiler=Path.of(System.getenv("SystemRoot"),"Microsoft.NET/Framework64/v4.0.30319/csc.exe");
      Process build=new ProcessBuilder(compiler.toString(),"/nologo","/out:"+fixture,Path.of(args[1]).toString()).redirectErrorStream(true).start();
      String compilerOutput=new String(build.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
      if(build.waitFor()!=0)throw new AssertionError("fixture compilation: "+compilerOutput);
      final String password="TEST-only-password-789";
      long published=count(out,".zip");
      Path log=data.resolve("backup/last-7zip-failure.log");
      for(String mode:List.of("compress2","verify1","cleanup")) {
         Files.writeString(data.resolve("backup/scenario.txt"),mode);
         SevenZipProcess.Failure error=failed(()->BackupOptions.archive(config,source,data,password));
         String content=Files.readString(log);
         var phase=mode.equals("verify1")?SevenZipProcess.Phase.VERIFICATION:SevenZipProcess.Phase.COMPRESSION;
         check(mode+" correct failure phase",error.phase()==phase);
         check(mode+" nonzero refused",error.getMessage().contains(mode.equals("verify1")?"exit code 1":"exit code 2"));
         check(mode+" stage output retained",content.contains("mode="+mode));
         check(mode+" password redacted",!content.contains(password)&&!error.getMessage().contains(password)&&content.contains("[REDACTED]"));
         check(mode+" bounded diagnostic",Files.size(log)<=SevenZipProcess.MAX_LOG_BYTES);
         check(mode+" no final publication",count(out,".zip")==published);
         check(mode+" old backups unchanged",Arrays.equals(oldBytes,Files.readAllBytes(old))&&Files.isRegularFile(result));
         if(!mode.equals("cleanup"))check(mode+" part removed",count(out,".part")==0);
         else check("cleanup failure keeps primary diagnosis",error.getSuppressed().length>0&&content.contains("mode=cleanup"));
      }
      Files.writeString(source.resolve("world/disappears.jfr.tmp"),"transient");
      Files.writeString(data.resolve("backup/scenario.txt"),"disappears");
      byte[] previousFailure=Files.readAllBytes(log);
      Path degraded=BackupOptions.archive(config,source,data,"");
      check("warning archive published with regular filename",Files.isRegularFile(degraded)
         && degraded.getParent().equals(out) && degraded.toString().endsWith(".zip"));
      check("archive count increases on warning",count(out,".zip")==published+1);
      try(ZipFile zip=new ZipFile(degraded.toFile())) {
         check("warning archive contains surviving file",zip.getEntry("world/example.txt")!=null);
         check("vanished file not present",zip.getEntry("world/disappears.jfr.tmp")==null);
      }
      String warning=Files.readString(data.resolve("backup/last-7zip-warning.log"));
      check("warning records actual vanished filename",warning.contains("exit=1")&&warning.contains("disappears.jfr.tmp"));
      check("warning leaves previous failure log intact",Arrays.equals(previousFailure,Files.readAllBytes(log)));
      // A later valid run must not erase the latest failure or touch older archives.
      byte[] latest=Files.readAllBytes(log);Files.delete(fixture);
      Path second=BackupOptions.archive(config,source,data,"");
      check("valid backup after failure succeeds",Files.isRegularFile(second));
      check("latest failure retained after success",Arrays.equals(latest,Files.readAllBytes(log)));
      check("prior valid/old backups unchanged",Arrays.equals(oldBytes,Files.readAllBytes(old))&&Files.isRegularFile(result));
      try(var paths=Files.list(out)) {check("no raw process or list logs remain",paths.noneMatch(p->p.getFileName().toString().startsWith(".backup-")));}
      // Fail before a process can start: preparation errors must also have a stage and retained diagnostic.
      Path invalidRoot=run.resolve("missing-server-root");
      SevenZipProcess.Failure early=failed(()->BackupOptions.archive(config,invalidRoot,data,password));
      check("pre-process exception diagnosed",early.phase()==SevenZipProcess.Phase.COMPRESSION && Files.readString(log).contains("process not started"));
      System.out.println("BACKUP_ARCHIVE_PASS checks="+checks+"; REAL WINDOWS 7-ZIP SUCCESS + FAILURE FIXTURES; NO SERVER");
   }
   static long count(Path folder,String suffix)throws Exception{try(var paths=Files.list(folder)){return paths.filter(p->p.getFileName().toString().endsWith(suffix)).count();}}
   interface Checked{void run()throws Exception;}
   static SevenZipProcess.Failure failed(Checked action)throws Exception{try{action.run();throw new AssertionError("expected failure");}catch(SevenZipProcess.Failure e){return e;}}
   static void check(String name,boolean pass){checks++;if(!pass)throw new AssertionError(name);System.out.println("PASS "+name);}
}
