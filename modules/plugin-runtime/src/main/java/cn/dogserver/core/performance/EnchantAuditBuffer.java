package cn.dogserver.core.performance;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;

public final class EnchantAuditBuffer extends AbstractModule {
   private static EnchantAuditBuffer current;
   private final ArrayDeque<EnchantAuditBuffer.Entry> pending = new ArrayDeque<>();
   private final Object disk = new Object();
   private boolean running;
   private boolean closed;
   private long warningAt;

   public EnchantAuditBuffer(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "enchant-audit-buffer";
   }

   @Override
   public void enable() {
      current = this;
      this.closed = false;
      this.plugin.kernel().onSecondGrid(this.id(), this.id(), 20L, this::schedule);
   }

   @Override
   public void disable() {
      this.plugin.kernel().cancel(this.id(), this.id());
      synchronized (this) {
         this.closed = true;
      }

      try {
         this.flush();
      } catch (IOException var3) {
         this.plugin.getLogger().severe("附魔审计停服写入失败，待写记录=" + this.size() + ": " + var3.getMessage());
      }

      if (current == this) {
         current = null;
      }
   }

   public static Path deferredDirectories(Path var0, FileAttribute<?>... var1) {
      return var0;
   }

   public static Path writeString(Path var0, CharSequence var1, Charset var2, OpenOption... var3) throws IOException {
      EnchantAuditBuffer var4 = current;
      if (var4 == null) {
         Files.createDirectories(var0.getParent());
         return Files.writeString(var0, var1, var2, var3);
      } else {
         var4.append(new EnchantAuditBuffer.Entry(var0, var1.toString(), var2, (OpenOption[])var3.clone()));
         return var0;
      }
   }

   private synchronized int size() {
      return this.pending.size();
   }

   private void append(EnchantAuditBuffer.Entry var1) throws IOException {
      if (this.size() >= 1024) {
         this.flush();
      }

      synchronized (this) {
         if (this.pending.size() >= 1024) {
            throw new IOException("附魔审计队列已满");
         }

         this.pending.addLast(var1);
      }
   }

   private void schedule() {
      synchronized (this) {
         if (this.closed || this.running || this.pending.isEmpty()) {
            return;
         }

         this.running = true;
      }

      this.plugin.asyncTasks().supplyIo(this.id(), () -> {
         try {
            this.flush();
            return true;
         } catch (IOException var2) {
            throw new UncheckedIOException(var2);
         }
      }, var1 -> this.finished(null), this::finished);
   }

   private synchronized void finished(Throwable var1) {
      this.running = false;
      if (var1 != null) {
         long var2 = System.nanoTime();
         if (this.warningAt == 0L || var2 - this.warningAt > 300000000000L) {
            this.warningAt = var2;
            this.plugin.getLogger().warning("附魔审计写入暂缓，将自动重试；待写=" + this.pending.size() + ": " + var1.getMessage());
         }
      }
   }

   private void flush() throws IOException {
      synchronized (this.disk) {
         ArrayList var2;
         synchronized (this) {
            var2 = new ArrayList<>(this.pending);
         }

         if (!var2.isEmpty()) {
            int var3 = 0;

            while (var3 < var2.size()) {
               EnchantAuditBuffer.Entry var4 = (EnchantAuditBuffer.Entry)var2.get(var3);
               StringBuilder var5 = new StringBuilder();

               int var6;
               for (var6 = var3; var6 < var2.size(); var6++) {
                  EnchantAuditBuffer.Entry var7 = (EnchantAuditBuffer.Entry)var2.get(var6);
                  if (!var7.path.equals(var4.path) || !var7.charset.equals(var4.charset) || !Arrays.equals(var7.options, var4.options)) {
                     break;
                  }

                  var5.append(var7.text);
               }

               Files.createDirectories(var4.path.getParent());
               Files.writeString(var4.path, var5, var4.charset, var4.options);
               synchronized (this) {
                  for (int var8 = var3; var8 < var6; var8++) {
                     this.pending.removeFirst();
                  }
               }

               var3 = var6;
            }
         }
      }
   }

   private record Entry(Path path, String text, Charset charset, OpenOption[] options) {
   }
}
