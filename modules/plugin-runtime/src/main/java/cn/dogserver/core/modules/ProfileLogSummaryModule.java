package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.Filter.Result;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.core.filter.AbstractFilterable;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.core.impl.Log4jLogEvent.Builder;
import org.apache.logging.log4j.message.SimpleMessage;

public final class ProfileLogSummaryModule extends AbstractModule {
   private final Map<AbstractFilterable, AbstractFilter> filters = new HashMap<>();

   public ProfileLogSummaryModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "profile-log-summary";
   }

   @Override
   public void enable() {
      LoggerContext var1 = (LoggerContext)LogManager.getContext(false);

      for (String var3 : List.of("TerminalConsole", "ServerGuiConsole")) {
         Appender var4 = var1.getConfiguration().getAppender(var3);
         if (var4 instanceof AbstractFilterable var5) {
            AbstractFilter var6 = filterFor(var4);
            var5.addFilter(var6);
            this.filters.put(var5, var6);
         }
      }
   }

   @Override
   public void disable() {
      this.filters.forEach((var0, var1) -> var0.removeFilter(var1));
      this.filters.clear();
   }

   public static AbstractFilter filterFor(final Appender var0) {
      return new AbstractFilter() {
         @Override
         public Result filter(LogEvent var1) {
            try {
               String var2 = var1.getMessage() == null ? "" : var1.getMessage().getFormattedMessage();
               if (!var2.startsWith("Couldn't look up profile properties for ")) {
                  return Result.NEUTRAL;
               }

               boolean var3 = false;
               boolean var4 = false;
               Throwable var5 = var1.getThrown();
               Set var6 = Collections.newSetFromMap(new IdentityHashMap());

               for (int var7 = 0; var5 != null && var7 < 12 && var6.add(var5); var5 = var5.getCause()) {
                  if (var5 instanceof SocketTimeoutException) {
                     var3 = true;
                  }

                  if (var5.getMessage() != null && var5.getMessage().contains("https://sessionserver.mojang.com/session/minecraft/profile/")) {
                     var4 = true;
                  }

                  var7++;
               }

               if (var3 && var4) {
                  String var10 = var2.substring("Couldn't look up profile properties for ".length()).trim();
                  if (!var10.matches("[a-fA-F0-9-]{32,36}")) {
                     return Result.NEUTRAL;
                  }

                  Log4jLogEvent var8 = new Builder(var1)
                     .setMessage(new SimpleMessage("[资料服务] Mojang资料请求超时，UUID=" + var10 + "；完整堆栈见 logs/latest.log"))
                     .setThrown(null)
                     .setThrownProxy(null)
                     .build();
                  var0.append(var8);
                  return Result.DENY;
               } else {
                  return Result.NEUTRAL;
               }
            } catch (Throwable var9) {
               return Result.NEUTRAL;
            }
         }
      };
   }
}
