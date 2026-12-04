package cn.dogserver.qqofficial;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

public final class PasswordRecoveryService {
   private static final long CODE_TTL = 300000L;
   private static final long WAIT_TTL = 300000L;
   private static final long REISSUE_INTERVAL = 60000L;
   private static final long IP_WINDOW = 600000L;
   private static final long SUCCESS_COOLDOWN = 600000L;
   private static final int MAX_GLOBAL = 2048;
   private static final int MAX_PER_ACCOUNT = 2;
   private final SecureRandom random = new SecureRandom();
   private final Clock clock;
   private final Map<String, PasswordRecoveryService.State> byCode = new HashMap<>();
   private final Map<UUID, Long> successAt = new HashMap<>();
   private final Map<Object, Long> sessionRequestAt = new IdentityHashMap<>();
   private final Map<String, List<Long>> ipRequests = new HashMap<>();
   private final Map<BindingRegistry.Member, List<Long>> badAttempts = new HashMap<>();

   public PasswordRecoveryService() {
      this(Clock.systemUTC());
   }

   public PasswordRecoveryService(Clock var1) {
      this.clock = Objects.requireNonNull(var1);
   }

   public synchronized PasswordRecoveryService.Request begin(UUID var1, String var2, Object var3, String var4, BindingRegistry.Member var5) {
      Objects.requireNonNull(var1);
      Objects.requireNonNull(var2);
      Objects.requireNonNull(var3);
      Objects.requireNonNull(var4);
      Objects.requireNonNull(var5);
      long var6 = this.clock.millis();
      this.expire(var6);
      if (!var2.matches("[A-Za-z0-9_]{3,16}") || var2.startsWith(".") || this.byCode.size() >= 2048) {
         return null;
      }

      if (var6 - this.successAt.getOrDefault(var1, -4611686018427387904L) < 600000L) {
         return null;
      }

      if (var6 - this.sessionRequestAt.getOrDefault(var3, -4611686018427387904L) < 60000L) {
         return null;
      }

      if (this.byCode.values().stream().filter(var1x -> var1x.uuid.equals(var1)).count() >= 2L) {
         return null;
      }

      if (this.ipRequests.size() >= 8192 && !this.ipRequests.containsKey(var4)) {
         return null;
      }

      List<Long> var8 = this.ipRequests.computeIfAbsent(var4, var0 -> new ArrayList<>());
      var8.removeIf(var2x -> var6 - var2x > 600000L);
      if (var8.size() >= 3) {
         return null;
      }

      String var9;
      do {
         var9 = String.format(Locale.ROOT, "%06d", this.random.nextInt(1000000));
      } while (this.byCode.containsKey(var9));

      PasswordRecoveryService.State var10 = new PasswordRecoveryService.State(var1, var2, var3, var4, var9, var5, var6);
      this.byCode.put(var9, var10);
      var8.add(var6);
      this.sessionRequestAt.put(var3, var6);
      return new PasswordRecoveryService.Request(var1, var2, var9, var6 + 300000L);
   }

   public synchronized boolean approve(String var1, BindingRegistry.Member var2, Predicate<UUID> var3, Predicate<Object> var4) {
      return this.approveInternal(var1, var2, var3, var4, false);
   }

   public synchronized boolean approveVerifiedGroup(String var1, BindingRegistry.Member var2, Predicate<UUID> var3, Predicate<Object> var4) {
      return this.approveInternal(var1, var2, var3, var4, true);
   }

   private boolean approveInternal(String var1, BindingRegistry.Member var2, Predicate<UUID> var3, Predicate<Object> var4, boolean var5) {
      if (var2 != null && var1 != null && var1.matches("[0-9]{6}")) {
         long var6 = this.clock.millis();
         this.expire(var6);
         if (this.badAttempts.size() >= 4096 && !this.badAttempts.containsKey(var2)) {
            return false;
         }

         List<Long> var8 = this.badAttempts.computeIfAbsent(var2, var0 -> new ArrayList<>());
         var8.removeIf(var2x -> var6 - var2x > 600000L);
         if (var8.size() >= 5) {
            return false;
         }

         PasswordRecoveryService.State var9 = this.byCode.get(var1);
         if (var9 != null
            && var9.phase == PasswordRecoveryService.Phase.WAITING_GROUP
            && (var9.expectedOwner.equals(var2) || var5 && var9.expectedOwner.app().equals(var2.app()) && var9.expectedOwner.member().equals(var2.member()))
            && var3.test(var9.uuid)
            && var4.test(var9.session)) {
            var9.phase = PasswordRecoveryService.Phase.READY_TO_SET;
            var9.expiresAt = var6 + 300000L;
            return true;
         }

         if (this.badAttempts.size() <= 4096) {
            var8.add(var6);
         }

         return false;
      } else {
         return false;
      }
   }

   public synchronized Object approvedConnection(String var1) {
      this.expire(this.clock.millis());
      PasswordRecoveryService.State var2 = this.byCode.get(var1);
      return var2 != null && var2.phase == PasswordRecoveryService.Phase.READY_TO_SET ? var2.session : null;
   }

   public synchronized String pendingCode(UUID var1, Object var2) {
      this.expire(this.clock.millis());

      for (PasswordRecoveryService.State var4 : this.byCode.values()) {
         if (var4.uuid.equals(var1) && var4.session == var2 && var4.phase == PasswordRecoveryService.Phase.WAITING_GROUP) {
            return var4.code;
         }
      }

      return null;
   }

   public synchronized PasswordRecoveryService.Claim consume(UUID var1, Object var2, BindingRegistry.Member var3) {
      long var4 = this.clock.millis();
      this.expire(var4);

      for (PasswordRecoveryService.State var7 : this.byCode.values()) {
         if (var7.phase == PasswordRecoveryService.Phase.READY_TO_SET && var7.uuid.equals(var1) && var7.session == var2 && var7.expectedOwner.equals(var3)) {
            var7.phase = PasswordRecoveryService.Phase.CONSUMED;
            this.byCode.remove(var7.code);
            return new PasswordRecoveryService.Claim(var1, var7.name);
         }
      }

      return null;
   }

   public synchronized void completed(UUID var1) {
      long var2 = this.clock.millis();
      this.expire(var2);
      this.successAt.put(var1, var2);
      this.byCode.values().removeIf(var1x -> var1x.uuid.equals(var1));
   }

   public synchronized PasswordRecoveryService.Phase phase(UUID var1, Object var2) {
      this.expire(this.clock.millis());

      for (PasswordRecoveryService.State var4 : this.byCode.values()) {
         if (var4.uuid.equals(var1) && var4.session == var2) {
            return var4.phase;
         }
      }

      return null;
   }

   public synchronized void disconnect(Object var1) {
      this.byCode.values().removeIf(var1x -> var1x.session == var1);
      this.sessionRequestAt.remove(var1);
   }

   public synchronized void revokeBinding(UUID var1) {
      this.byCode.values().removeIf(var1x -> var1x.uuid.equals(var1));
   }

   public synchronized void clearAll() {
      this.byCode.clear();
      this.successAt.clear();
      this.sessionRequestAt.clear();
      this.ipRequests.clear();
      this.badAttempts.clear();
   }

   private void expire(long var1) {
      this.byCode.values().removeIf(var2 -> var1 >= var2.expiresAt);
      this.successAt.entrySet().removeIf(var2 -> var1 - var2.getValue() > 600000L);
      this.sessionRequestAt.entrySet().removeIf(var2 -> var1 - var2.getValue() > 60000L);
      this.ipRequests.values().forEach(var2 -> var2.removeIf(var2x -> var1 - var2x > 600000L));
      this.ipRequests.entrySet().removeIf(var0 -> var0.getValue().isEmpty());
      this.badAttempts.values().forEach(var2 -> var2.removeIf(var2x -> var1 - var2x > 600000L));
      this.badAttempts.entrySet().removeIf(var0 -> var0.getValue().isEmpty());
   }

   public record Claim(UUID uuid, String name) {
   }

   public enum Phase {
      WAITING_GROUP,
      READY_TO_SET,
      CONSUMED;
   }

   public record Request(UUID uuid, String name, String code, long expiresAt) {
   }

   private static final class State {
      final UUID uuid;
      final String name;
      final Object session;
      final String ip;
      final String code;
      final BindingRegistry.Member expectedOwner;
      final long createdAt;
      long expiresAt;
      PasswordRecoveryService.Phase phase;

      State(UUID var1, String var2, Object var3, String var4, String var5, BindingRegistry.Member var6, long var7) {
         this.uuid = var1;
         this.name = var2;
         this.session = var3;
         this.ip = var4;
         this.code = var5;
         this.expectedOwner = var6;
         this.createdAt = var7;
         this.expiresAt = var7 + 300000L;
         this.phase = PasswordRecoveryService.Phase.WAITING_GROUP;
      }
   }
}
