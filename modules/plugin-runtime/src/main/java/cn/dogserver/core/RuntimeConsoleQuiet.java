package cn.dogserver.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.Filter.Result;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.core.filter.AbstractFilterable;

public final class RuntimeConsoleQuiet extends AbstractFilter implements AutoCloseable {
   private static final Pattern MOVEMENT = Pattern.compile("^\\S+ moved (wrongly!|too quickly!.*)$");
   private final List<AbstractFilterable> attached = new ArrayList<>();
   private final AtomicLong matrixTransactions = new AtomicLong();

   public RuntimeConsoleQuiet(DogServerCore var1) {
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
      }
   }

   public static int category(String var0) {
      if (var0 == null) {
         return 0;
      } else if (MOVEMENT.matcher(var0).matches()) {
         return 1;
      } else {
         return !var0.startsWith("[Matrix] ")
               || !var0.contains("'s waiting transaction queue is too long(queue:")
                  && (!var0.startsWith("[Matrix] queue: ") || !var0.contains("recent pong ids:"))
            ? 0
            : 2;
      }
   }

   @Override
   public Result filter(LogEvent var1) {
      if (var1 != null && var1.getLevel() == Level.WARN && var1.getThrown() == null && var1.getThrownProxy() == null && var1.getMessage() != null) {
         int var2 = category(var1.getMessage().getFormattedMessage());
         if (var2 == 0) {
            return Result.NEUTRAL;
         } else if (var2 == 1) {
            return Result.DENY;
         } else {
            return this.matrixTransactions.incrementAndGet() == 1L ? Result.NEUTRAL : Result.DENY;
         }
      } else {
         return Result.NEUTRAL;
      }
   }

   @Override
   public void close() {
      for (AbstractFilterable var2 : this.attached) {
         var2.removeFilter(this);
      }

      this.attached.clear();
      this.stop();
   }
}
