package cn.dogserver.qqofficial;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class PreJoinBindingService {
   private static final long TTL_MS = 300000L;
   private static final int MAX_PENDING = 256;
   private final SecureRandom random = new SecureRandom();
   private final Map<UUID, PreJoinBindingService.Ticket> pending = new HashMap<>();

   private void expire(long var1) {
      this.pending.entrySet().removeIf(var2 -> var2.getValue().expires < var1);
   }

   public synchronized PreJoinBindingService.Request begin(UUID var1, String var2, Object var3) {
      if (var1 != null && var3 != null && var2 != null && var2.matches("[A-Za-z0-9_]{3,16}")) {
         long var4 = System.currentTimeMillis();
         this.expire(var4);
         PreJoinBindingService.Ticket var6 = this.pending.get(var1);
         if (var6 != null && var6.connection == var3) {
            return new PreJoinBindingService.Request(var6.code, var6.expires);
         }

         if (this.pending.size() >= 256) {
            return null;
         }

         int var8 = 0;

         while (var8++ < 32) {
            String var7 = String.format(Locale.ROOT, "%06d", this.random.nextInt(1000000));
            if (!this.containsCode(var7)) {
               PreJoinBindingService.Ticket var9 = new PreJoinBindingService.Ticket(var1, var2, var3, var7, var4 + 300000L, null);
               this.pending.put(var1, var9);
               return new PreJoinBindingService.Request(var7, var9.expires);
            }
         }

         return null;
      } else {
         return null;
      }
   }

   private boolean containsCode(String var1) {
      return this.pending.values().stream().anyMatch(var1x -> var1x.code.equals(var1));
   }

   public synchronized boolean containsCodeForBind(String var1) {
      this.expire(System.currentTimeMillis());
      return this.containsCode(var1);
   }

   public synchronized Object verify(String var1, BindingRegistry.Member var2) {
      if (var2 != null && var1 != null) {
         this.expire(System.currentTimeMillis());

         for (PreJoinBindingService.Ticket var4 : this.pending.values()) {
            if (var4.code.equals(var1) && var4.owner == null) {
               this.pending
                  .put(
                     var4.uuid, new PreJoinBindingService.Ticket(var4.uuid, var4.name, var4.connection, var4.code, System.currentTimeMillis() + 120000L, var2)
                  );
               return var4.connection;
            }
         }

         return null;
      } else {
         return null;
      }
   }

   public synchronized BindingRegistry.Member verified(UUID var1, String var2, Object var3) {
      this.expire(System.currentTimeMillis());
      PreJoinBindingService.Ticket var4 = this.pending.get(var1);
      return var4 != null && var4.connection == var3 && var4.name.equalsIgnoreCase(var2) ? var4.owner : null;
   }

   public synchronized boolean waiting(UUID var1, String var2, Object var3) {
      this.expire(System.currentTimeMillis());
      PreJoinBindingService.Ticket var4 = this.pending.get(var1);
      return var4 != null && var4.connection == var3 && var4.name.equalsIgnoreCase(var2) && var4.owner == null;
   }

   public synchronized String code(UUID var1, Object var2) {
      this.expire(System.currentTimeMillis());
      PreJoinBindingService.Ticket var3 = this.pending.get(var1);
      return var3 != null && var3.connection == var2 ? var3.code : null;
   }

   public synchronized BindingRegistry.Member consumeVerified(UUID var1, String var2) {
      this.expire(System.currentTimeMillis());
      PreJoinBindingService.Ticket var3 = this.pending.get(var1);
      if (var3 != null && var3.owner != null && var3.name.equalsIgnoreCase(var2)) {
         this.pending.remove(var1);
         return var3.owner;
      } else {
         return null;
      }
   }

   public synchronized void cancel(UUID var1) {
      this.pending.remove(var1);
   }

   public synchronized void cancelMember(BindingRegistry.Member var1) {
      this.pending
         .replaceAll(
            (var1x, var2) -> var2.owner != null && var2.owner.equals(var1)
               ? new PreJoinBindingService.Ticket(var2.uuid, var2.name, var2.connection, var2.code, var2.expires, null)
               : var2
         );
   }

   public synchronized void clear() {
      this.pending.clear();
   }

   public record Request(String code, long expires) {
   }

   private record Ticket(UUID uuid, String name, Object connection, String code, long expires, BindingRegistry.Member owner) {
   }
}
