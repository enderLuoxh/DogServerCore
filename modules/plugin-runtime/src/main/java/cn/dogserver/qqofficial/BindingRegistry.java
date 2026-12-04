package cn.dogserver.qqofficial;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.stream.Collectors;

public final class BindingRegistry {
   private final Path file;
   private final int perMember;
   private volatile BindingRegistry.Snapshot state;

   private static BindingRegistry.Snapshot snapshot(Map<UUID, BindingRegistry.Binding> var0, Map<UUID, Map<String, Long>> var1) {
      HashMap<String, List<BindingRegistry.Binding>> var2 = new HashMap();

      for (BindingRegistry.Binding var4 : var0.values()) {
         var2.computeIfAbsent(var4.owner.app + "/" + var4.owner.member, var0x -> new ArrayList<>()).add(var4);
      }

      var2.replaceAll((var0x, var1x) -> List.copyOf(var1x));
      return new BindingRegistry.Snapshot(Map.copyOf(var0), Map.copyOf(var1), Map.copyOf(var2));
   }

   private static boolean sameActor(BindingRegistry.Member var0, BindingRegistry.Member var1) {
      return var0.app.equals(var1.app) && var0.member.equals(var1.member);
   }

   public BindingRegistry(Path var1, int var2) throws IOException {
      this.file = var1;
      this.perMember = var2;
      if (var2 < 1) {
         throw new IllegalArgumentException();
      }

      HashMap var3 = new HashMap();
      HashMap var4 = new HashMap();
      if (Files.exists(var1)) {
         Properties var5 = new Properties();

         try (BufferedReader var6 = Files.newBufferedReader(var1)) {
            var5.load(var6);
         }

         String var22 = var5.getProperty("schema");
         if (!Set.of("1", "2").contains(Objects.toString(var22, ""))) {
            throw new IOException("Unknown official binding schema");
         }

         try {
            for (String var8 : var5.stringPropertyNames()) {
               if (var8.endsWith(".owner")) {
                  UUID var9 = UUID.fromString(var8.substring(0, var8.length() - 6));
                  String[] var10 = var5.getProperty(var8).split("/", -1);
                  if (var10.length != 3) {
                     throw new IllegalArgumentException();
                  }

                  BindingRegistry.Member var11 = new BindingRegistry.Member(var10[0], var10[1], var10[2]);
                  long var12 = Long.parseLong(var5.getProperty(var9 + ".boundAt", "0"));
                  var3.put(
                     var9, new BindingRegistry.Binding(var9, var5.getProperty(var9 + ".name", ""), var11, var12, var5.getProperty(var9 + ".privateUser", ""))
                  );
                  HashMap var14 = new HashMap();
                  String var15 = var9 + ".membership.";
                  if (var22.equals("2")) {
                     for (String var17 : var5.stringPropertyNames()) {
                        if (var17.startsWith(var15)) {
                           String var18 = var17.substring(var15.length());
                           new BindingRegistry.Member(var11.app, var18, var11.member);
                           var14.put(var18, Long.parseLong(var5.getProperty(var17)));
                        }
                     }
                  }

                  if (var22.equals("1")) {
                     var14.put(var11.group, var12);
                  }

                  if (var14.isEmpty() || !var14.containsKey(var11.group)) {
                     throw new IllegalArgumentException("Invalid membership sources");
                  }

                  var4.put(var9, Map.copyOf(var14));
               }
            }
         } catch (RuntimeException var21) {
            throw new IOException("Invalid binding file; preserved unchanged", var21);
         }
      }

      this.state = snapshot(var3, var4);
   }

   public BindingRegistry.Binding get(UUID var1) {
      return this.state.records.get(var1);
   }

   public boolean authorized(UUID var1) {
      return this.state.records.containsKey(var1);
   }

   public Set<String> activeGroups(UUID var1) {
      return this.state.sources.getOrDefault(var1, Map.of()).keySet();
   }

   public List<BindingRegistry.Binding> owned(BindingRegistry.Member var1) {
      return this.state.owners.getOrDefault(var1.app + "/" + var1.member, List.of());
   }

   public synchronized void bind(UUID var1, String var2, BindingRegistry.Member var3) throws IOException {
      BindingRegistry.Snapshot var4 = this.state;
      BindingRegistry.Binding var5 = var4.records.get(var1);
      if (var5 != null && !sameActor(var5.owner, var3)) {
         throw new IllegalStateException("Account already owned");
      }

      if (var5 == null && this.owned(var3).size() >= this.perMember) {
         throw new IllegalStateException("Binding limit reached");
      }

      HashMap var6 = new HashMap<>(var4.records);
      HashMap<UUID, Map<String, Long>> var7 = new HashMap<>(var4.sources);
      String var8 = var5 != null
         ? var5.privateUser
         : this.owned(var3).stream().map(BindingRegistry.Binding::privateUser).filter(var0 -> !var0.isBlank()).findFirst().orElse("");
      long var9 = System.currentTimeMillis();
      var6.put(var1, new BindingRegistry.Binding(var1, var2, var5 == null ? var3 : var5.owner, var5 == null ? var9 : var5.boundAt, var8));
      HashMap var11 = (HashMap) (new HashMap(var7.getOrDefault(var1, Map.of())));
      var11.putIfAbsent(var3.group, var9);
      var7.put(var1, Map.copyOf(var11));
      this.commit(var6, var7);
   }

   public synchronized void observeMember(BindingRegistry.Member var1, long var2) throws IOException {
      BindingRegistry.Snapshot var4 = this.state;
      HashMap var5 = new HashMap<>(var4.sources);
      boolean var6 = false;

      for (BindingRegistry.Binding var8 : this.owned(var1)) {
         if (!((Map)var5.get(var8.uuid)).containsKey(var1.group)) {
            HashMap var9 = new HashMap((Map)var5.get(var8.uuid));
            var9.put(var1.group, var2);
            var5.put(var8.uuid, Map.copyOf(var9));
            var6 = true;
         }
      }

      if (var6) {
         this.commit(var4.records, var5);
      }
   }

   public synchronized List<UUID> unbind(BindingRegistry.Member var1) throws IOException {
      return this.unbindSelected(var1, this.owned(var1).stream().map(BindingRegistry.Binding::uuid).collect(Collectors.toSet()));
   }

   public synchronized List<UUID> unbindSelected(BindingRegistry.Member var1, Set<UUID> var2) throws IOException {
      if (var2 != null && !var2.isEmpty()) {
         BindingRegistry.Snapshot var3 = this.state;
         List var4 = this.owned(var1).stream().map(BindingRegistry.Binding::uuid).filter(var2::contains).toList();
         if (var4.isEmpty()) {
            return var4;
         }

         HashMap var5 = new HashMap<>(var3.records);
         HashMap var6 = new HashMap<>(var3.sources);

         for (UUID var8 : (java.lang.Iterable<UUID>) var4) {
            var5.remove(var8);
            var6.remove(var8);
         }

         this.commit(var5, var6);
         return var4;
      } else {
         return List.of();
      }
   }

   public synchronized List<UUID> removeDeparted(BindingRegistry.Member var1, long var2) throws IOException {
      return this.removeSource(var1.app, var1.group, var1.member, var2);
   }

   public synchronized List<UUID> removeGroupAt(String var1, String var2, long var3) throws IOException {
      return this.removeSource(var1, var2, null, var3);
   }

   public synchronized List<UUID> removeGroup(String var1, String var2) throws IOException {
      return this.removeSource(var1, var2, null, Long.MAX_VALUE);
   }

   private List<UUID> removeSource(String var1, String var2, String var3, long var4) throws IOException {
      BindingRegistry.Snapshot var6 = this.state;
      HashMap var7 = new HashMap<>(var6.records);
      HashMap var8 = new HashMap<>(var6.sources);
      ArrayList var9 = new ArrayList();
      boolean var10 = false;

      for (BindingRegistry.Binding var12 : var6.records.values()) {
         if (var12.owner.app.equals(var1) && (var3 == null || var12.owner.member.equals(var3))) {
            Long var13 = var6.sources.get(var12.uuid).get(var2);
            if (var13 != null && var13 / 1000L <= var4 / 1000L) {
               HashMap var14 = new HashMap<>(var6.sources.get(var12.uuid));
               var14.remove(var2);
               var10 = true;
               if (var14.isEmpty()) {
                  var7.remove(var12.uuid);
                  var8.remove(var12.uuid);
                  var9.add(var12.uuid);
               } else {
                  var8.put(var12.uuid, Map.copyOf(var14));
                  if (var12.owner.group.equals(var2)) {
                     String var15 = (String)var14.keySet().stream().sorted().findFirst().orElseThrow();
                     var7.put(
                        var12.uuid,
                        new BindingRegistry.Binding(
                           var12.uuid, var12.name, new BindingRegistry.Member(var1, var15, var12.owner.member), var12.boundAt, var12.privateUser
                        )
                     );
                  }
               }
            }
         }
      }

      if (var10) {
         this.commit(var7, var8);
      }

      return var9;
   }

   public List<BindingRegistry.Binding> byUser(String var1, String var2) {
      return this.state
         .records
         .values()
         .stream()
         .filter(var2x -> var2x.owner.app.equals(var1) && !var2x.privateUser.isBlank() && var2x.privateUser.equals(var2))
         .toList();
   }

   public synchronized void linkPrivate(BindingRegistry.Member var1, String var2) throws IOException {
      if (var2 != null && var2.matches("[A-Za-z0-9_-]{1,128}")) {
         List var3 = this.owned(var1);
         if (var3.isEmpty()) {
            throw new IllegalStateException("Bind a game account first");
         }

         for (BindingRegistry.Binding var5 : this.state.records.values()) {
            if (var5.privateUser.equals(var2) && !sameActor(var5.owner, var1)) {
               throw new IllegalStateException("Private identity already linked");
            }
         }

         HashMap var7 = new HashMap<>(this.state.records);

         for (BindingRegistry.Binding var6 : (java.lang.Iterable<BindingRegistry.Binding>) var3) {
            var7.put(var6.uuid, new BindingRegistry.Binding(var6.uuid, var6.name, var6.owner, var6.boundAt, var2));
         }

         this.commit(var7, this.state.sources);
      } else {
         throw new IllegalArgumentException("Invalid user identity");
      }
   }

   private void commit(Map<UUID, BindingRegistry.Binding> var1, Map<UUID, Map<String, Long>> var2) throws IOException {
      Properties var3 = new Properties();
      var3.setProperty("schema", "2");

      for (BindingRegistry.Binding var5 : var1.values()) {
         var3.setProperty(var5.uuid + ".name", var5.name);
         var3.setProperty(var5.uuid + ".owner", var5.owner.app + "/" + var5.owner.group + "/" + var5.owner.member);
         var3.setProperty(var5.uuid + ".boundAt", Long.toString(var5.boundAt));
         var3.setProperty(var5.uuid + ".privateUser", var5.privateUser);

         for (Entry var7 : (java.lang.Iterable<Entry>) ((Map)var2.get(var5.uuid)).entrySet()) {
            var3.setProperty(var5.uuid + ".membership." + (String)var7.getKey(), Long.toString((Long)var7.getValue()));
         }
      }

      Path var22 = this.file.toAbsolutePath().getParent();
      Files.createDirectories(var22);
      Path var23 = Files.createTempFile(var22, "official-bindings-", ".tmp");

      try {
         try (BufferedWriter var24 = Files.newBufferedWriter(var23)) {
            var3.store(var24, "Official QQ binding sources; no inferred cross-group identity");
         }

         try (FileChannel var25 = FileChannel.open(var23, StandardOpenOption.WRITE)) {
            var25.force(true);
         }

         try {
            Files.move(var23, this.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
         } catch (AtomicMoveNotSupportedException var18) {
            Files.move(var23, this.file, StandardCopyOption.REPLACE_EXISTING);
         }

         this.state = snapshot(var1, var2);
      } finally {
         Files.deleteIfExists(var23);
      }
   }

   public record Binding(UUID uuid, String name, BindingRegistry.Member owner, long boundAt, String privateUser) {
   }

   public record Member(String app, String group, String member) {
      public Member(String app, String group, String member) {
         for (String var5 : List.of(app, group, member)) {
            if (var5.isBlank() || var5.length() > 128 || !var5.matches("[A-Za-z0-9_-]+")) {
               throw new IllegalArgumentException("Invalid official identity");
            }
         }

         this.app = app;
         this.group = group;
         this.member = member;
      }
   }

   private record Snapshot(Map<UUID, BindingRegistry.Binding> records, Map<UUID, Map<String, Long>> sources, Map<String, List<BindingRegistry.Binding>> owners) {
   }
}
