package com.fluxcraft.MiaoMenu.proxy;

import cn.dogserver.core.DogServerCore;
import com.fluxcraft.MiaoMenu.MiaoMenu;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.Locale;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;

public final class ProxyManager implements PluginMessageListener {
   private static final String BUNGEECORD_CHANNEL = "BungeeCord";
   private final MiaoMenu plugin;
   private ProxyManager.ProxyType proxyType = ProxyManager.ProxyType.NONE;

   public ProxyManager(MiaoMenu var1) {
      this.plugin = var1;
   }

   public void initialize() {
      this.detectProxyType();
      if (this.proxyType != ProxyManager.ProxyType.NONE) {
         DogServerCore var1 = this.plugin.owner();
         this.plugin.getServer().getMessenger().registerIncomingPluginChannel(var1, "BungeeCord", this);
         this.plugin.getServer().getMessenger().registerOutgoingPluginChannel(var1, "BungeeCord");
         this.plugin.getLogger().info("菜单跨服通道已启用: " + this.proxyType.name().toLowerCase(Locale.ROOT));
      }
   }

   private void detectProxyType() {
      String var1 = this.plugin.getConfig().getString("settings.proxy-type", "none").trim().toLowerCase(Locale.ROOT);
      if (this.plugin.getConfig().getBoolean("settings.velocity-network", false) && var1.equals("none")) {
         var1 = "velocity";
      }

      if (this.plugin.getConfig().getBoolean("settings.bungeecord-network", false) && var1.equals("none")) {
         var1 = "bungeecord";
      }
      this.proxyType = switch (var1) {
         case "bungee", "bungeecord" -> ProxyManager.ProxyType.BUNGEECORD;
         case "velocity" -> ProxyManager.ProxyType.VELOCITY;
         default -> ProxyManager.ProxyType.NONE;
      };
   }

   public boolean isProxyConnected() {
      return this.proxyType != ProxyManager.ProxyType.NONE;
   }

   public boolean sendServerCommand(Player var1, String var2) {
      if (this.proxyType != ProxyManager.ProxyType.NONE && var2 != null && !var2.isBlank()) {
         try {
            var1.sendPluginMessage(this.plugin.owner(), "BungeeCord", this.createBungeeCordServerMessage(var2));
            return true;
         } catch (RuntimeException var4) {
            this.plugin.getLogger().warning("菜单跨服传送发送失败: " + var4.getMessage());
            return false;
         }
      } else {
         return false;
      }
   }

   private byte[] createBungeeCordServerMessage(String var1) {
      try (
         ByteArrayOutputStream var2 = new ByteArrayOutputStream();
         DataOutputStream var3 = new DataOutputStream(var2);
      ) {
         var3.writeUTF("Connect");
         var3.writeUTF(var1);
         var3.flush();
         return var2.toByteArray();
      } catch (Exception var10) {
         throw new IllegalStateException("无法创建菜单跨服消息", var10);
      }
   }

   @Override
   public void onPluginMessageReceived(String var1, Player var2, byte[] var3) {
      if ("BungeeCord".equals(var1)) {
         try (DataInputStream var4 = new DataInputStream(new ByteArrayInputStream(var3))) {
            var4.readUTF();
         } catch (Exception var9) {
         }
      }
   }

   public enum ProxyType {
      NONE,
      BUNGEECORD,
      VELOCITY;
   }
}
