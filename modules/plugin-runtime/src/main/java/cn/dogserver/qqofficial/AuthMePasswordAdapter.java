package cn.dogserver.qqofficial;

import fr.xephi.authme.api.v3.AuthMeApi;
import fr.xephi.authme.data.auth.PlayerAuth;
import fr.xephi.authme.data.auth.PlayerCache;
import fr.xephi.authme.datasource.DataSource;
import fr.xephi.authme.security.PasswordSecurity;
import fr.xephi.authme.security.crypts.HashedPassword;
import fr.xephi.authme.service.ValidationService;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public final class AuthMePasswordAdapter {
   private static final String EXPECTED_VERSION = "6.0.1-b2770";
   private static final String EXPECTED_JAR_SHA256 = "7704335E9E73A634D9D926344F77897F4C74F78F82453A59F5AA0F8D2722450A";
   private final AuthMeApi authApi;
   private final DataSource data;
   private final PasswordSecurity passwords;
   private final ValidationService validation;
   private final PlayerCache cache;

   private AuthMePasswordAdapter(AuthMeApi var1, DataSource var2, PasswordSecurity var3, ValidationService var4, PlayerCache var5) {
      this.authApi = var1;
      this.data = var2;
      this.passwords = var3;
      this.validation = var4;
      this.cache = var5;
   }

   private static Object internalField(AuthMeApi var0, String var1) throws ReflectiveOperationException {
      Field var2 = AuthMeApi.class.getDeclaredField(var1);
      var2.setAccessible(true);
      return Objects.requireNonNull(var2.get(var0), var1);
   }

   public static AuthMePasswordAdapter validated(Plugin var0) throws Exception {
      if (var0 != null && var0.isEnabled() && "6.0.1-b2770".equals(var0.getDescription().getVersion())) {
         Path var1 = Path.of(var0.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
         MessageDigest var2 = MessageDigest.getInstance("SHA-256");

         try (InputStream var3 = Files.newInputStream(var1)) {
            byte[] var4 = new byte[32768];

            int var5;
            while ((var5 = var3.read(var4)) != -1) {
               var2.update(var4, 0, var5);
            }
         }

         if (!"7704335E9E73A634D9D926344F77897F4C74F78F82453A59F5AA0F8D2722450A".equalsIgnoreCase(HexFormat.of().formatHex(var2.digest()))) {
            throw new IllegalStateException("AuthMe file hash changed; recovery adapter disabled");
         }

         YamlConfiguration var8 = YamlConfiguration.loadConfiguration(var0.getDataFolder().toPath().resolve("config.yml").toFile());
         if (var8.getBoolean("settings.registration.dialog.preJoin.enable")
            && var8.getBoolean("settings.registration.dialog.showForgotPasswordButton")
            && !var8.getBoolean("settings.registration.dialog.postJoin.enable")
            && var8.getInt("settings.restrictions.loginTimeout") >= 480) {
            AuthMeApi var9 = AuthMeApi.getInstance();
            if (var9 == null) {
               throw new IllegalStateException("AuthMe API unavailable");
            } else {
               return new AuthMePasswordAdapter(
                  var9,
                  (DataSource)internalField(var9, "dataSource"),
                  (PasswordSecurity)internalField(var9, "passwordSecurity"),
                  (ValidationService)internalField(var9, "validationService"),
                  (PlayerCache)internalField(var9, "playerCache")
               );
            }
         } else {
            throw new IllegalStateException("AuthMe Pre-Join dialog / 480s timeout not configured");
         }
      } else {
         throw new IllegalStateException("AuthMe version differs from tested adapter");
      }
   }

   public void logoutAnyLivePlayer(String var1) {
      Player var2 = Bukkit.getPlayerExact(var1);
      if (var2 != null && var2.isOnline()) {
         this.authApi.forceLogout(var2);
         var2.kickPlayer("此 Java 账号的登录密码已重置，请使用新密码重新进入。");
      }
   }

   public boolean passwordMatches(String var1, String var2) {
      return var2 != null && !var2.isBlank() && this.authApi.checkPassword(var1, var2);
   }

   public boolean isRegistered(String var1) {
      return this.authApi.isRegistered(var1);
   }

   public AuthMePasswordAdapter.Result updateAndRevoke(String var1, String var2) {
      String var3 = var1.toLowerCase(Locale.ROOT);

      try {
         if (!this.data.isAuthAvailable(var3)) {
            return AuthMePasswordAdapter.Result.reject("not-registered");
         }

         if (this.validation.validatePassword(var2, var3).hasError()) {
            return AuthMePasswordAdapter.Result.reject("password-not-allowed");
         }

         HashedPassword var4 = this.data.getPassword(var3);
         if (var4 != null && !this.passwords.comparePassword(var2, var4, var3)) {
            HashedPassword var5 = this.passwords.computeHash(var2, var3);
            this.data.revokeSession(var3);
            if (this.data.hasSession(var3)) {
               return AuthMePasswordAdapter.Result.reject("session-revoke-failed-before-write");
            } else if (!this.data.updatePassword(var3, var5)) {
               return AuthMePasswordAdapter.Result.reject("database-update-failed");
            } else {
               this.data.invalidateCache(var3);
               this.data.refreshCache(var3);
               this.cache.removePlayer(var3);
               PlayerAuth var6 = this.data.getAuth(var3);
               if (var6 != null && this.passwords.comparePassword(var2, var6.getPassword(), var3)) {
                  this.data.revokeSession(var3);
                  return this.data.hasSession(var3)
                     ? AuthMePasswordAdapter.Result.reject("cannot-confirm-session-revocation")
                     : AuthMePasswordAdapter.Result.ok();
               } else {
                  return AuthMePasswordAdapter.Result.reject("cannot-confirm-persisted-password");
               }
            }
         } else {
            return AuthMePasswordAdapter.Result.reject("must-differ-from-old");
         }
      } catch (Throwable var7) {
         return AuthMePasswordAdapter.Result.reject("authme-adapter-failure:" + var7.getClass().getSimpleName());
      }
   }

   public record Result(boolean success, String reason) {
      public static AuthMePasswordAdapter.Result ok() {
         return new AuthMePasswordAdapter.Result(true, "ok");
      }

      public static AuthMePasswordAdapter.Result reject(String var0) {
         return new AuthMePasswordAdapter.Result(false, var0);
      }
   }
}
