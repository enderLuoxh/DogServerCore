package cn.dogserver.backup;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual child processes, all fixtures contained in the supplied Gradle build directory. */
public final class SevenZipProcessTest {
   private static int checks;
   private static final String PASSWORD = "test-only-SECRET-密碼";
   public static void main(String[] args) throws Exception {
      if (args[0].equals("child")) { child(args[1]); return; }
      Path root = Path.of(args[0]).toAbsolutePath().resolve("run-" + java.util.UUID.randomUUID()); Files.createDirectories(root);
      Path log = root.resolve("last-7zip-failure.log");
      Path old = root.resolve("old.zip"); Files.writeString(old,"previous backup sentinel");
      SevenZipProcess.run(command("ok"), root, log, "", false, SevenZipProcess.Phase.COMPRESSION);
      check("successful child does not create failure log", !Files.exists(log));
      var compression = failure(() -> SevenZipProcess.run(command("exit1"), root, log, "", false, SevenZipProcess.Phase.COMPRESSION));
      check("compression phase", compression.phase() == SevenZipProcess.Phase.COMPRESSION);
      check("nonzero 1 refused", compression.getMessage().contains("exit code 1"));
      check("output retained", Files.readString(log).contains("child-exit1"));
      var verification = failure(() -> SevenZipProcess.run(command("large"), root, log, PASSWORD, true, SevenZipProcess.Phase.VERIFICATION));
      String retained = Files.readString(log);
      check("verification phase", verification.phase() == SevenZipProcess.Phase.VERIFICATION);
      check("verification distinct", retained.contains("stage=verification"));
      check("large output bounded", Files.size(log) <= SevenZipProcess.MAX_LOG_BYTES);
      check("tail retained", retained.contains("ENDTAIL") && retained.contains("stderr-tail"));
      check("password across writes removed", !retained.contains(PASSWORD) && retained.contains("[REDACTED]"));
      check("exception password removed", !verification.getMessage().contains(PASSWORD));
      check("old backup untouched", Files.readString(old).equals("previous backup sentinel"));
      byte[] previous = Files.readAllBytes(log);
      SevenZipProcess.run(command("ok"), root, log, "", false, SevenZipProcess.Phase.COMPRESSION);
      check("success keeps latest failure", java.util.Arrays.equals(previous,Files.readAllBytes(log)));
      failure(() -> SevenZipProcess.run(List.of(root.resolve("missing-program").toString()), root, log, PASSWORD, false, SevenZipProcess.Phase.COMPRESSION));
      check("start failure diagnosed", Files.readString(log).contains("stage=compression"));
      failure(() -> SevenZipProcess.run(command("sleep"), root, log, "", false, SevenZipProcess.Phase.VERIFICATION, Duration.ofSeconds(1)));
      check("timeout diagnosed", Files.readString(log).contains("timed out"));
      AtomicBoolean interrupted = new AtomicBoolean();
      AtomicBoolean caught = new AtomicBoolean();
      Thread worker = Thread.ofPlatform().start(() -> {
         try { SevenZipProcess.run(command("sleep"), root, log, "", false, SevenZipProcess.Phase.COMPRESSION); }
         catch (Exception expected) { caught.set(true); interrupted.set(Thread.currentThread().isInterrupted()); }
      });
      Thread.sleep(300); worker.interrupt(); worker.join(10000);
      check("interrupted process finishes", !worker.isAlive() && caught.get());
      check("interruption restored", interrupted.get());
      check("interruption keeps log", Files.isRegularFile(log) && Files.size(log) > 0);
      Thread.currentThread().interrupt();
      SevenZipProcess.failure(SevenZipProcess.Phase.COMPRESSION,log,PASSWORD,new java.io.InterruptedIOException("preparation interrupted"),"preparation-output");
      boolean flag=Thread.interrupted();
      check("pre-interrupted preparation keeps log",Files.readString(log).contains("preparation-output"));
      check("pre-interrupted flag restored",flag);
      SevenZipProcess.Failure nested=SevenZipProcess.failure(SevenZipProcess.Phase.COMPRESSION,log,PASSWORD,
         new java.io.IOException("outer",new java.io.IOException("root-cause " + PASSWORD)),"nested-output");
      check("nested startup cause retained",Files.readString(log).contains("root-cause") && nested.getMessage().contains("root-cause"));
      check("nested startup cause sanitized",!Files.readString(log).contains(PASSWORD) && !nested.getMessage().contains(PASSWORD));
      Path notDirectory=root.resolve("not-directory"); Files.writeString(notDirectory,"sentinel");
      var unsaved = failure(() -> SevenZipProcess.run(command("exit1"),root,notDirectory.resolve("failure.log"),PASSWORD,false,SevenZipProcess.Phase.VERIFICATION));
      check("diagnostic save failure keeps primary", unsaved.getMessage().contains("exit code 1") && unsaved.getMessage().contains("child-exit1"));
      check("diagnostic save failure sanitized", !unsaved.getMessage().contains(PASSWORD));
      try(var files=Files.list(root)) { check("no rotating/raw process logs", files.noneMatch(p -> p.getFileName().toString().startsWith(".7zip-failure-"))); }
      System.out.println("SEVENZIP_PROCESS_PASS checks="+checks);
   }
   private static List<String> command(String mode) {
      List<String> command=new ArrayList<>();
      command.add(Path.of(System.getProperty("java.home"),"bin","java.exe").toString());
      command.add("-Dfile.encoding=UTF-8"); command.add("-cp"); command.add(System.getProperty("java.class.path"));
      command.add(SevenZipProcessTest.class.getName()); command.add("child"); command.add(mode); return command;
   }
   private static void child(String mode) throws Exception {
      System.setOut(new java.io.PrintStream(System.out,true,StandardCharsets.UTF_8));
      System.setErr(new java.io.PrintStream(System.err,true,StandardCharsets.UTF_8));
      if (mode.equals("large")) {
         var input=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));
         String password=input.readLine(); input.readLine();
         for(int i=0;i<512;i++) System.out.print("x".repeat(4096));
         System.out.print("ENDTAIL:");
         for(char c:password.toCharArray()) { System.out.print(c); System.out.flush(); }
         System.err.println(" stderr-tail"); System.exit(2);
      }
      if(mode.equals("sleep")) { System.out.println("child-ready");System.out.flush();Thread.sleep(60000); }
      System.out.println("child-"+mode); System.exit(mode.equals("exit1")?1:0);
   }
   interface Checked { void run() throws Exception; }
   private static SevenZipProcess.Failure failure(Checked action) throws Exception {
      try { action.run(); throw new AssertionError("expected failure"); }
      catch (SevenZipProcess.Failure expected) { return expected; }
   }
   private static void check(String name,boolean pass) {
      checks++; if(!pass) throw new AssertionError(name); System.out.println("PASS "+name);
   }
}
