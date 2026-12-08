package cn.dogserver.backup;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Drains 7-Zip output without an unbounded or unredacted on-disk process log. */
public final class SevenZipProcess {
   public static final int MAX_LOG_BYTES = 64 * 1024;
   private static final int TAIL_CHARS = 12 * 1024;
   private static final String REDACTED = "[REDACTED]";

   public enum Phase {
      COMPRESSION("compression", "压缩"), VERIFICATION("verification", "校验"), PUBLICATION("publication", "发布");
      final String id;
      final String label;
      Phase(String id, String label) { this.id = id; this.label = label; }
   }

   public static final class Failure extends IOException {
      private final Phase phase;
      private Failure(Phase phase, String message) { super(message); this.phase = phase; }
      public Phase phase() { return this.phase; }
   }

   private SevenZipProcess() {}

   public static void run(List<String> command, Path directory, Path diagnostic, String password,
                          boolean confirmPassword, Phase phase) throws IOException {
      run(command, directory, diagnostic, password, confirmPassword, phase, Duration.ofHours(6));
   }

   static void run(List<String> command, Path directory, Path diagnostic, String password,
                   boolean confirmPassword, Phase phase, Duration timeout) throws IOException {
      execute(command, directory, diagnostic, password, confirmPassword, phase, timeout, false);
   }

   /** Return true when the compressor completed with non-fatal warnings. */
   public static boolean runCompression(List<String> command, Path directory, Path diagnostic, String password)
      throws IOException {
      return execute(command, directory, diagnostic, password, true, Phase.COMPRESSION, Duration.ofHours(6), true);
   }

   private static boolean execute(List<String> command, Path directory, Path diagnostic, String password,
                                  boolean confirmPassword, Phase phase, Duration timeout, boolean allowWarning)
      throws IOException {
      boolean warning = false;
      Process process = null;
      Capture capture = null;
      Thread reader = null;
      Exception problem = null;
      boolean interrupted = false;
      try {
         process = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).start();
         capture = new Capture(process, password);
         reader = Thread.ofPlatform().daemon().name("dogcore-7zip-output").start(capture);
         try (OutputStream stdin = process.getOutputStream()) {
            if (!password.isEmpty()) {
               byte[] bytes = (password + "\n" + (confirmPassword ? password + "\n" : "")).getBytes(StandardCharsets.UTF_8);
               try { stdin.write(bytes); stdin.flush(); }
               finally { Arrays.fill(bytes, (byte) 0); }
            }
         }
         if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) throw new IOException("process timed out");
         int exit = process.exitValue();
         warning = allowWarning && exit == 1;
         if (exit != 0 && !warning) throw new IOException("exit code " + exit);
      } catch (Exception error) {
         problem = error;
         interrupted = error instanceof InterruptedException;
      } finally {
         if (process != null && process.isAlive()) {
            process.destroy();
            try {
               if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly();
            } catch (InterruptedException error) {
               interrupted = true;
               process.destroyForcibly();
               if (problem == null) problem = error;
            }
         }
         if (process != null && !process.isAlive() && process.exitValue() != 0 && problem != null) {
            // A fast failure may close stdin before its password can be written.
            // Retain the exit code as well as that I/O error and the captured output.
            problem = new IOException("exit code " + process.exitValue(), problem);
         }
         if (reader != null) {
            try {
               reader.join(5000);
               if (reader.isAlive()) {
                  process.getInputStream().close();
                  reader.join(1000);
                  if (problem == null) problem = new IOException("process output did not close");
               }
            } catch (InterruptedException error) {
               interrupted = true;
               if (problem == null) problem = error;
            } catch (IOException error) {
               if (problem == null) problem = error;
            }
            if (problem == null && capture.error != null) problem = capture.error;
         }
      }
      try {
         if (problem != null) throw failure(phase, diagnostic, password, problem, capture == null ? "" : capture.snapshot());
         if (warning) {
            Path warningLog = diagnostic.resolveSibling("last-7zip-warning.log");
            String report = "time=" + Instant.now() + "\nstage=compression\nstatus=warning\nexit=1\noutput (bounded tail):\n"
               + redact(capture.snapshot(), password) + "\n";
            byte[] bytes = report.getBytes(StandardCharsets.UTF_8);
            try {
               writeLatest(warningLog, bytes.length > MAX_LOG_BYTES ? Arrays.copyOf(bytes, MAX_LOG_BYTES) : bytes);
            } catch (IOException | RuntimeException ex) {
               System.getLogger(SevenZipProcess.class.getName()).log(System.Logger.Level.WARNING, report);
            }
         }
         return warning;
      } finally {
         // Persist first: an interrupted FileChannel can otherwise lose the failure log.
         if (interrupted) Thread.currentThread().interrupt();
      }
   }

   /** Also used for preparation/publication failures outside a child process. */
   public static Failure failure(Phase phase, Path diagnostic, String password, Exception problem, String output) {
      boolean interrupted = Thread.interrupted();
      try { return recordFailure(phase, diagnostic, password, problem, output); }
      finally { if (interrupted) Thread.currentThread().interrupt(); }
   }

   private static Failure recordFailure(Phase phase, Path diagnostic, String password, Exception problem, String output) {
      String reason = describe(problem, password);
      if (reason.length() > 2048) reason = reason.substring(0, 2048);
      String safeOutput = redact(output, password);
      String contents = "time=" + Instant.now() + "\nstage=" + phase.id + "\nreason=" + reason
         + "\noutput (bounded tail):\n" + safeOutput + "\n";
      byte[] bytes = contents.getBytes(StandardCharsets.UTF_8);
      if (bytes.length > MAX_LOG_BYTES) bytes = Arrays.copyOf(bytes, MAX_LOG_BYTES);
      String message = "7-Zip " + phase.label + "阶段失败：" + reason;
      try {
         writeLatest(diagnostic, bytes);
         message += "；诊断：" + redact(diagnostic.toAbsolutePath().toString(), password);
      } catch (IOException | RuntimeException saveError) {
         // Preserve the primary error and sanitized output even if diagnostics cannot be saved.
         message += "；诊断保存失败 (" + saveError.getClass().getSimpleName() + ")；输出："
            + safeOutput.substring(Math.max(0, safeOutput.length() - 1024));
      }
      return new Failure(phase, message);
   }

   private static void writeLatest(Path diagnostic, byte[] bytes) throws IOException {
      Path parent = diagnostic.toAbsolutePath().getParent();
      Files.createDirectories(parent);
      Path temporary = Files.createTempFile(parent, ".7zip-failure-", ".tmp");
      IOException problem = null;
      try {
         Files.write(temporary, bytes);
         try { Files.move(temporary, diagnostic, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
         catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, diagnostic, StandardCopyOption.REPLACE_EXISTING); }
      } catch (IOException error) {
         problem = error;
         throw error;
      } finally {
         try { Files.deleteIfExists(temporary); }
         catch (IOException cleanup) { if (problem == null) throw cleanup; else problem.addSuppressed(cleanup); }
      }
   }

   private static String describe(Throwable problem, String password) {
      StringBuilder details = new StringBuilder();
      for (Throwable cause = problem; cause != null && details.length() < 2048; cause = cause.getCause()) {
         if (!details.isEmpty()) details.append("; caused by ");
         details.append(redact(cause.getClass().getSimpleName() + ": " + String.valueOf(cause.getMessage()), password));
         if (cause.getCause() == cause) break;
      }
      return details.toString();
   }

   private static String redact(String text, String password) {
      return password.isEmpty() ? text : text.replace(password, REDACTED);
   }

   private static final class Capture implements Runnable {
      private final Process process;
      private final String password;
      private final StringBuilder tail = new StringBuilder();
      volatile IOException error;
      Capture(Process process, String password) { this.process = process; this.password = password; }

      @Override public void run() {
         StringBuilder pending = new StringBuilder();
         try (var input = new InputStreamReader(this.process.getInputStream(), StandardCharsets.UTF_8)) {
            char[] buffer = new char[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
               if (this.password.isEmpty()) { append(new String(buffer, 0, count)); continue; }
               pending.append(buffer, 0, count);
               int found;
               while ((found = pending.indexOf(this.password)) >= 0) {
                  append(pending.substring(0, found)); append(REDACTED);
                  pending.delete(0, found + this.password.length());
               }
               int safe = pending.length() - this.password.length() + 1;
               if (safe > 0) { append(pending.substring(0, safe)); pending.delete(0, safe); }
            }
         } catch (IOException failure) {
            this.error = failure;
         } finally {
            // A killed process can end midway through an echoed password.
            for (int length = Math.min(pending.length(), this.password.length() - 1); length > 0; length--) {
               if (pending.substring(pending.length() - length).equals(this.password.substring(0, length))) {
                  pending.replace(pending.length() - length, pending.length(), REDACTED);
                  break;
               }
            }
            append(pending.toString());
         }
      }

      private synchronized void append(String text) {
         this.tail.append(text);
         if (this.tail.length() > TAIL_CHARS) this.tail.delete(0, this.tail.length() - TAIL_CHARS);
      }
      synchronized String snapshot() { return this.tail.toString(); }
   }
}
