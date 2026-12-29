package cn.dogcoin.redpacket;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.legacy.LegacyPluginAdapter;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.plugin.RegisteredServiceProvider;

public final class DogRedPacket extends LegacyPluginAdapter implements Listener {
   private static final String PULSE_JOB_ID = "red-packet-expiry";
   private Economy economy;
   private final Set<UUID> waitingAmount = ConcurrentHashMap.newKeySet();
   private final Map<UUID, Double> waitingShares = new ConcurrentHashMap<>();

   public DogRedPacket(DogServerCore var1) {
      super(var1, "DogRedPacket", "features.red-packet", "data/red-packet", Map.of("active", "state.yml"));
   }

   @Override
   public void onEnable() {
      this.saveDefaultConfig();
      this.getConfig().options().copyDefaults(true);
      this.saveConfig();
      RegisteredServiceProvider var1 = this.getServer().getServicesManager().getRegistration(Economy.class);
      if (var1 == null) {
         throw new IllegalStateException("未找到 Vault 经济服务");
      }

      this.economy = (Economy)var1.getProvider();
      this.getServer().getPluginManager().registerEvents(this, this);
      this.migrateLegacyActivePacket();
      long var2 = Math.max(100L, this.getConfig().getLong("settings.check-interval-seconds", 10L) * 20L);
      this.core().kernel().onSecondGrid("red-packet", "red-packet-expiry", var2, () -> this.expireIfNeeded(true));
      this.getLogger().info("[狗头币红包] v1.2.0 已启用：红包到期后自动退还未领取余额。");
   }

   @Override
   public void onDisable() {
      this.core().kernel().cancel("red-packet", "red-packet-expiry");
   }

   @Override
   public boolean onCommand(CommandSender var1, Command var2, String var3, String[] var4) {
      if (!(var1 instanceof Player var5)) {
         var1.sendMessage("仅玩家可用。");
         return true;
      } else {
         if (var2.getName().equalsIgnoreCase("grab")) {
            return this.grab(var5);
         }

         if (var4.length == 0) {
            this.beginAmountInput(var5);
            return true;
         }

         if (var4.length != 2) {
            var5.sendMessage(this.c("&c参数无效，请从红包菜单重新操作。"));
            return true;
         }

         try {
            double var6 = this.money(Double.parseDouble(var4[0]));
            int var8 = Integer.parseInt(var4[1]);
            this.createPacket(var5, var6, var8);
         } catch (NumberFormatException var9) {
            var5.sendMessage(this.c("&c金额或份数无效。"));
         }

         return true;
      }
   }

   private void beginAmountInput(Player var1) {
      this.expireIfNeeded(false);
      if (this.isActive()) {
         var1.sendMessage(this.c("&c当前已有红包，请等待抢完或到期退款后再发送。"));
      } else {
         this.waitingShares.remove(var1.getUniqueId());
         this.waitingAmount.add(var1.getUniqueId());
         var1.closeInventory();
         var1.sendMessage(this.c("&6[自定义红包] &f请在聊天输入红包总金额，输入 &c取消 &f可退出。"));
         Bukkit.getScheduler().runTaskLater(this, () -> {
            if (this.waitingAmount.remove(var1.getUniqueId()) && var1.isOnline()) {
               var1.sendMessage(this.c("&e红包金额输入已超时。"));
            }
         }, 1200L);
      }
   }

   @EventHandler
   public void onChat(AsyncPlayerChatEvent var1) {
      Player var2 = var1.getPlayer();
      UUID var3 = var2.getUniqueId();
      boolean var4 = this.waitingAmount.remove(var3);
      Double var5 = this.waitingShares.remove(var3);
      if (var4 || var5 != null) {
         var1.setCancelled(true);
         String var6 = var1.getMessage().trim();
         Bukkit.getScheduler().runTask(this, () -> this.handleInput(var2, var3, var6, var4, var5));
      }
   }

   private void handleInput(Player var1, UUID var2, String var3, boolean var4, Double var5) {
      if (var3.equalsIgnoreCase("取消") || var3.equalsIgnoreCase("cancel")) {
         var1.sendMessage(this.c("&e已取消发送红包。"));
      } else if (var4) {
         double var7;
         try {
            var7 = this.money(Double.parseDouble(var3));
         } catch (NumberFormatException var10) {
            var1.sendMessage(this.c("&c金额无效，发送已取消。"));
            return;
         }

         if (!(var7 < 1.0) && !(var7 > 1000000.0)) {
            this.waitingShares.put(var2, var7);
            var1.sendMessage(this.c("&6[自定义红包] &f金额 &e" + this.format(var7) + "&f，请继续输入红包份数（1-100）。"));
            Bukkit.getScheduler().runTaskLater(this, () -> {
               if (this.waitingShares.remove(var2, var7) && var1.isOnline()) {
                  var1.sendMessage(this.c("&e红包份数输入已超时。"));
               }
            }, 1200L);
         } else {
            var1.sendMessage(this.c("&c总金额必须在 1 至 1000000 狗头币之间。"));
         }
      } else {
         int var6;
         try {
            var6 = Integer.parseInt(var3);
         } catch (NumberFormatException var11) {
            var1.sendMessage(this.c("&c份数无效，发送已取消。"));
            return;
         }

         this.createPacket(var1, var5 == null ? 0.0 : var5, var6);
      }
   }

   private boolean createPacket(Player var1, double var2, int var4) {
      this.expireIfNeeded(false);
      if (this.isActive()) {
         var1.sendMessage(this.c("&c当前已有红包，请等待抢完或到期退款后再发送。"));
         return false;
      } else if (var2 < 1.0 || var2 > 1000000.0 || var4 < 1 || var4 > 100 || var2 < var4 * 0.01) {
         var1.sendMessage(this.c("&c金额至少1狗头币，份数为1-100，每份至少0.01。"));
         return false;
      } else if (!this.economy.has(var1, var2)) {
         var1.sendMessage(this.c("&c狗头币余额不足。"));
         return false;
      } else {
         EconomyResponse var5 = this.economy.withdrawPlayer(var1, var2);
         if (!var5.transactionSuccess()) {
            var1.sendMessage(this.c("&c扣款失败，请稍后再试。"));
            return false;
         } else {
            long var6 = System.currentTimeMillis();
            int var8 = this.expiryMinutes();
            this.getConfig().set("active.enabled", true);
            this.getConfig().set("active.owner", var1.getUniqueId().toString());
            this.getConfig().set("active.owner-name", var1.getName());
            this.getConfig().set("active.remaining", this.money(var2));
            this.getConfig().set("active.count", var4);
            this.getConfig().set("active.claimed", new ArrayList());
            this.getConfig().set("active.created-at", var6);
            this.getConfig().set("active.expires-at", var6 + var8 * 60000L);
            this.saveConfig();
            Bukkit.broadcastMessage(
               this.c(
                  "&6[全服红包] &e" + var1.getName() + " &f发出了 &6" + this.format(var2) + " 狗头币 &f共 &e" + var4 + " &f份！输入 &a/grab &f领取，&e" + var8 + "分钟&f后剩余余额自动退回。"
               )
            );
            return true;
         }
      }
   }

   private boolean grab(Player var1) {
      if (!this.expireIfNeeded(false) && this.isActive()) {
         ArrayList var3 = new ArrayList<>(this.getConfig().getStringList("active.claimed"));
         String var2;
         if (var3.contains(var2 = var1.getUniqueId().toString())) {
            var1.sendMessage(this.c("&c你已经领取过这个红包。"));
            return true;
         }

         int var4 = this.getConfig().getInt("active.count", 0);
         double var5 = this.money(this.getConfig().getDouble("active.remaining", 0.0));
         if (var4 > 0 && !(var5 < 0.01)) {
            double var7 = this.calculateShare(var5, var4);
            EconomyResponse var9 = this.economy.depositPlayer(var1, var7);
            if (!var9.transactionSuccess()) {
               var1.sendMessage(this.c("&c领取失败，狗头币未扣除，请稍后重试。"));
               return true;
            }

            var3.add(var2);
            var5 = this.money(var5 - var7);
            this.getConfig().set("active.claimed", var3);
            this.getConfig().set("active.remaining", var5);
            this.getConfig().set("active.count", --var4);
            if (var4 > 0 && !(var5 < 0.01)) {
               this.saveConfig();
            } else {
               this.finishPacket();
               Bukkit.broadcastMessage(this.c("&6[全服红包] &a红包已被抢完！"));
            }

            var1.sendMessage(this.c("&a你抢到了 &e" + this.format(var7) + " &a狗头币！"));
            return true;
         } else {
            this.finishPacket();
            var1.sendMessage(this.c("&c当前没有可领取的红包。"));
            return true;
         }
      } else {
         var1.sendMessage(this.c("&c当前没有可领取的红包。"));
         return true;
      }
   }

   private double calculateShare(double var1, int var3) {
      if (var3 <= 1) {
         return var1;
      }

      double var6 = this.money(var1 - (var3 - 1) * 0.01);
      double var4;
      double var8 = Math.min(var6, Math.max(0.01, (var4 = var1 / var3) * 2.0));
      if (var8 <= 0.01) {
         return 0.01;
      }

      double var10 = ThreadLocalRandom.current().nextDouble(0.01, var8 + 1.0E-5);
      return Math.max(0.01, Math.min(var6, this.money(var10)));
   }

   private void migrateLegacyActivePacket() {
      if (this.isActive()) {
         long var1 = this.getConfig().getLong("active.expires-at", 0L);
         if (var1 <= 0L) {
            long var3 = System.currentTimeMillis();
            this.getConfig().set("active.created-at", var3);
            this.getConfig().set("active.expires-at", var3 + this.expiryMinutes() * 60000L);
            this.saveConfig();
            this.getLogger().info("[狗头币红包] 已为旧版本未完成红包补充到期时间。");
         }
      }
   }

   private boolean expireIfNeeded(boolean var1) {
      if (!this.isActive()) {
         return false;
      } else {
         long var2 = this.getConfig().getLong("active.expires-at", 0L);
         if (var2 <= 0L) {
            this.migrateLegacyActivePacket();
            return false;
         } else {
            return System.currentTimeMillis() < var2 ? false : this.refundExpiredPacket(var1);
         }
      }
   }

   private boolean refundExpiredPacket(boolean var1) {
      double var2 = this.money(this.getConfig().getDouble("active.remaining", 0.0));
      String var4 = this.getConfig().getString("active.owner-name", "发包玩家");
      OfflinePlayer var5 = this.resolveOwner();
      if (var2 > 0.0 && var5 != null) {
         EconomyResponse var6 = this.economy.depositPlayer(var5, var2);
         if (!var6.transactionSuccess()) {
            if (var1) {
               this.getLogger().warning("[狗头币红包] 到期退款失败，将在下次检查重试：" + var6.errorMessage);
            }

            return false;
         }
      } else if (var2 > 0.0) {
         this.getLogger().warning("[狗头币红包] 无法识别发包玩家，暂不关闭红包，避免余额丢失。");
         return false;
      }

      this.finishPacket();
      if (var2 > 0.0) {
         Bukkit.broadcastMessage(this.c("&6[全服红包] &e红包已到期，未领取的 &6" + this.format(var2) + " 狗头币 &e已自动退回给 " + var4 + "。"));
      } else {
         Bukkit.broadcastMessage(this.c("&6[全服红包] &e红包已到期。"));
      }

      return true;
   }

   private OfflinePlayer resolveOwner() {
      String var1 = this.getConfig().getString("active.owner", "");

      try {
         if (!var1.isBlank()) {
            return Bukkit.getOfflinePlayer(UUID.fromString(var1));
         }
      } catch (IllegalArgumentException var3) {
      }

      String var2 = this.getConfig().getString("active.owner-name", "");
      return var2.isBlank() ? null : Bukkit.getOfflinePlayer(var2);
   }

   private void finishPacket() {
      this.getConfig().set("active.enabled", false);
      this.getConfig().set("active.owner", "");
      this.getConfig().set("active.owner-name", "");
      this.getConfig().set("active.remaining", 0.0);
      this.getConfig().set("active.count", 0);
      this.getConfig().set("active.claimed", new ArrayList());
      this.getConfig().set("active.created-at", 0L);
      this.getConfig().set("active.expires-at", 0L);
      this.saveConfig();
   }

   private boolean isActive() {
      return this.getConfig().getBoolean("active.enabled", false);
   }

   private int expiryMinutes() {
      return Math.max(1, this.getConfig().getInt("settings.expiry-minutes", 10));
   }

   private double money(double var1) {
      return Math.round(var1 * 100.0) / 100.0;
   }

   private String format(double var1) {
      return String.format(Locale.ROOT, "%.2f", var1);
   }

   private String c(String var1) {
      return ChatColor.translateAlternateColorCodes('&', var1);
   }
}
