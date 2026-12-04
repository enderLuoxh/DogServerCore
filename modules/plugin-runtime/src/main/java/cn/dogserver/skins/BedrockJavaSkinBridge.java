package cn.dogserver.skins;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.Action;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.PlayerInfo;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;

final class BedrockJavaSkinBridge extends PacketListenerAbstract {
   private final Map<UUID, TextureProperty> textures = new ConcurrentHashMap<>();
   private final Set<UUID> bedrockViewers = ConcurrentHashMap.newKeySet();

   BedrockJavaSkinBridge() {
      super(PacketListenerPriority.HIGHEST);
   }

   void start() {
      PacketEvents.getAPI().getEventManager().registerListener(this);
   }

   void close() {
      PacketEvents.getAPI().getEventManager().unregisterListener(this);
      this.textures.clear();
      this.bedrockViewers.clear();
   }

   void markBedrock(UUID var1) {
      this.bedrockViewers.add(var1);
   }

   void forget(UUID var1) {
      this.textures.remove(var1);
      this.bedrockViewers.remove(var1);
   }

   void clearTexture(UUID var1) {
      this.textures.remove(var1);
   }

   int size() {
      return this.textures.size();
   }

   boolean has(UUID var1) {
      return this.textures.containsKey(var1);
   }

   boolean put(UUID var1, String var2, String var3) {
      if (!var2.isBlank() && !var3.isBlank()) {
         TextureProperty var4 = new TextureProperty("textures", var2, var3);
         TextureProperty var5 = this.textures.put(var1, var4);
         return var5 == null || !var2.equals(var5.getValue()) || !var3.equals(var5.getSignature());
      } else {
         return false;
      }
   }

   @Override
   public void onPacketSend(PacketSendEvent var1) {
      if (!var1.isCancelled()
         && var1.getPacketType() == Server.PLAYER_INFO_UPDATE
         && var1.getUser() != null
         && var1.getUser().getUUID() != null
         && !this.bedrockViewers.contains(var1.getUser().getUUID())
         && !this.textures.isEmpty()) {
         WrapperPlayServerPlayerInfoUpdate var2 = new WrapperPlayServerPlayerInfoUpdate(var1);
         if (var2.getActions().contains(Action.ADD_PLAYER)) {
            List var3 = this.forViewer(var1.getUser().getUUID(), var2.getEntries());
            if (var3 != var2.getEntries()) {
               var2.setEntries(var3);
               var1.markForReEncode(true);
            }
         }
      }
   }

   List<PlayerInfo> forViewer(UUID var1, List<PlayerInfo> var2) {
      return var1 != null && !this.bedrockViewers.contains(var1) ? rewrite(var2, this.textures) : var2;
   }

   static List<PlayerInfo> rewrite(List<PlayerInfo> var0, Map<UUID, TextureProperty> var1) {
      ArrayList var2 = null;

      for (int var3 = 0; var3 < var0.size(); var3++) {
         PlayerInfo var4 = (PlayerInfo)var0.get(var3);
         TextureProperty var5 = (TextureProperty)var1.get(var4.getProfileId());
         if (var5 != null && var4.getGameProfile() != null) {
            if (var2 == null) {
               var2 = new ArrayList(var0);
            }

            UserProfile var6 = var4.getGameProfile();
            var var7 = new ArrayList<>(var6.getTextureProperties());
            var7.removeIf(var0x -> "textures".equals(var0x.getName()));
            var7.add(var5);
            PlayerInfo var8 = new PlayerInfo(var4);
            var8.setGameProfile(new UserProfile(var6.getUUID(), var6.getName(), var7));
            var2.set(var3, var8);
         }
      }

      return var2 == null ? var0 : var2;
   }

   static byte[] png(byte[] var0, int var1, int var2) throws IOException {
      if (!supported(var0, var1, var2)) {
         throw new IllegalArgumentException("Unsupported skin dimensions");
      }

      int var3 = var1 / 64;
      BufferedImage var4 = new BufferedImage(64, var2 / var3, 2);

      for (int var5 = 0; var5 < var4.getHeight(); var5++) {
         for (int var6 = 0; var6 < 64; var6++) {
            int var7 = (var5 * var3 * var1 + var6 * var3) * 4;
            int var8 = (var0[var7 + 3] & 255) << 24 | (var0[var7] & 255) << 16 | (var0[var7 + 1] & 255) << 8 | var0[var7 + 2] & 255;
            var4.setRGB(var6, var5, var8);
         }
      }

      ByteArrayOutputStream var9 = new ByteArrayOutputStream();
      if (!ImageIO.write(var4, "png", var9)) {
         throw new IOException("PNG encoder unavailable");
      } else {
         return var9.toByteArray();
      }
   }

   static boolean supported(byte[] var0, int var1, int var2) {
      return var0 != null && (var1 == 64 && (var2 == 32 || var2 == 64) || var1 == 128 && (var2 == 64 || var2 == 128)) && var0.length == var1 * var2 * 4;
   }
}
