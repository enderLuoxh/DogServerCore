package cn.dogserver.qqofficial;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.Map.Entry;

public final class OfficialAdminRegistry {
   private final Path file;
   private volatile Map<String, String> admins = Map.of();
   private final Map<String, OfficialAdminRegistry.Pending> pending = new HashMap<>();
   private static final Set<String> SLOTS = Set.of("owner", "admin1", "admin2");

   public OfficialAdminRegistry(Path var1) throws IOException {
      this.file = var1;
      if (Files.exists(var1)) {
         Properties var2 = new Properties();

         try (BufferedReader var3 = Files.newBufferedReader(var1)) {
            var2.load(var3);
         }

         String var10 = var2.getProperty("schema");
         if (!"1".equals(var10) && !"2".equals(var10)) {
            throw new IOException("Unknown admin schema");
         }

         HashMap var4 = new HashMap();

         for (String var6 : SLOTS) {
            if (var2.containsKey(var6) && (!var6.equals("admin2") || "2".equals(var10))) {
               String var7 = var2.getProperty(var6);
               if (!var7.matches("[0-9]+/[A-Za-z0-9_-]{1,128}")) {
                  throw new IOException("Invalid official admin identity");
               }

               var4.put(var6, var7);
            }
         }

         this.admins = Map.copyOf(var4);
      }
   }

   public boolean authorized(String var1, String var2) {
      return this.admins.containsValue(var1 + "/" + var2);
   }

   public int size() {
      return this.admins.size();
   }

   public synchronized Path issue(String var1) throws Exception {
      if (!SLOTS.contains(var1)) {
         throw new IllegalArgumentException("Use owner/admin1/admin2");
      }

      byte[] var2 = new byte[24];
      new SecureRandom().nextBytes(var2);
      String var3 = Base64.getUrlEncoder().withoutPadding().encodeToString(var2);
      Path var4 = this.file.resolveSibling("admin-code-" + var1 + ".txt");
      Files.createDirectories(var4.toAbsolutePath().getParent());
      Files.writeString(var4, "管理员登记 " + var3 + "\n10分钟内由该管理员本人在主群发送；不要转发给无关人员。\n");
      this.pending.put(var1, new OfficialAdminRegistry.Pending(digest(var3), System.currentTimeMillis() + 600000L));
      return var4;
   }

   public synchronized String claim(String var1, String var2, String var3) throws Exception {
      if (var2.matches("[0-9]+") && var3.matches("[A-Za-z0-9_-]{1,128}")) {
         long var4 = System.currentTimeMillis();
         this.pending.entrySet().removeIf(var2x -> var2x.getValue().expires < var4);
         String var6 = null;

         for (Entry var8 : this.pending.entrySet()) {
            if (MessageDigest.isEqual(((OfficialAdminRegistry.Pending)var8.getValue()).digest.getBytes(), digest(var1).getBytes())) {
               var6 = (String)var8.getKey();
               break;
            }
         }

         if (var6 == null) {
            return null;
         }

         String var10 = var2 + "/" + var3;

         for (Entry var9 : this.admins.entrySet()) {
            if (((String)var9.getValue()).equals(var10) && !((String)var9.getKey()).equals(var6)) {
               return null;
            }
         }

         HashMap var12 = new HashMap<>(this.admins);
         var12.put(var6, var10);
         this.save(var12);
         this.pending.remove(var6);
         Files.deleteIfExists(this.file.resolveSibling("admin-code-" + var6 + ".txt"));
         return var6;
      } else {
         return null;
      }
   }

   public synchronized boolean remove(String var1) throws IOException {
      if (!SLOTS.contains(var1)) {
         throw new IllegalArgumentException("Invalid slot");
      }

      this.pending.remove(var1);
      Files.deleteIfExists(this.file.resolveSibling("admin-code-" + var1 + ".txt"));
      if (!this.admins.containsKey(var1)) {
         return false;
      }

      HashMap var2 = new HashMap<>(this.admins);
      var2.remove(var1);
      this.save(var2);
      return true;
   }

   public synchronized void clearPending() {
      this.pending.clear();

      for (String var2 : SLOTS) {
         try {
            Files.deleteIfExists(this.file.resolveSibling("admin-code-" + var2 + ".txt"));
         } catch (IOException var4) {
         }
      }
   }

   private static String digest(String var0) throws Exception {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(var0.getBytes(StandardCharsets.UTF_8)));
   }

   private void save(Map<String, String> var1) throws IOException {
      Files.createDirectories(this.file.toAbsolutePath().getParent());
      Properties var2 = new Properties();
      var2.setProperty("schema", "2");
      var1.forEach(var2::setProperty);
      Path var3 = Files.createTempFile(this.file.toAbsolutePath().getParent(), "qq-admins-", ".tmp");

      try {
         try (BufferedWriter var4 = Files.newBufferedWriter(var3)) {
            var2.store(var4, "Official admin roles; not numeric QQ accounts");
         }

         try (FileChannel var20 = FileChannel.open(var3, StandardOpenOption.WRITE)) {
            var20.force(true);
         }

         try {
            Files.move(var3, this.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
         } catch (AtomicMoveNotSupportedException var16) {
            Files.move(var3, this.file, StandardCopyOption.REPLACE_EXISTING);
         }

         this.admins = Map.copyOf(var1);
      } finally {
         Files.deleteIfExists(var3);
      }
   }

   private record Pending(String digest, long expires) {
   }
}
