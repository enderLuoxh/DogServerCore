package cn.dogserver.core.compat;

import cn.dogserver.core.DogServerCore;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.protocol.packet.PacketTracker;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class ViaHomePacketPolicy implements AutoCloseable {
   private final ConcurrentHashMap<UUID, PacketTracker> home = new ConcurrentHashMap<>();
   private final PacketListenerAbstract listener;
   private final MethodHandle clearWarnings;
   private final DogServerCore plugin;
   private volatile boolean closed;

   ViaHomePacketPolicy(DogServerCore var1) {
      this.plugin = var1;

      try {
         this.clearWarnings = MethodHandles.publicLookup().findVirtual(PacketTracker.class, "setWarnings", MethodType.methodType(void.class, int.class));
      } catch (ReflectiveOperationException var3) {
         throw new IllegalStateException("ViaVersion does not expose per-connection sustained-warning control", var3);
      }

      this.listener = new PacketListenerAbstract(PacketListenerPriority.LOWEST) {
         @Override
         public void onPacketReceive(PacketReceiveEvent var1) {
            if (!ViaHomePacketPolicy.this.closed) {
               UUID var2 = var1.getUser().getUUID();
               PacketTracker var3 = var2 == null ? null : ViaHomePacketPolicy.this.home.get(var2);
               if (var3 != null) {
                  ViaHomePacketPolicy.this.clear(var3);
               }
            }
         }
      };
      PacketEvents.getAPI().getEventManager().registerListener(this.listener);
   }

   void update(UUID var1, boolean var2) {
      if (var2 && !this.closed) {
         UserConnection var3 = Via.getManager().getConnectionManager().getConnectedClient(var1);
         if (var3 != null) {
            PacketTracker var4 = var3.getPacketTracker();
            this.home.put(var1, var4);
            if (var3.getChannel() != null) {
               var3.getChannel().eventLoop().execute(() -> {
                  if (!this.closed && this.home.get(var1) == var4) {
                     this.clear(var4);
                  }
               });
            }
         }
      } else {
         this.home.remove(var1);
      }
   }

   private void clear(PacketTracker var1) {
      try {
         this.clearWarnings.invokeExact((PacketTracker)var1, (int)0);
      } catch (Throwable var3) {
         if (!this.closed) {
            this.closed = true;
            this.home.clear();
            this.plugin.getLogger().warning("家园发包兼容调用失败，已保留 ViaVersion 原有保护：" + var3.getClass().getSimpleName());
         }
      }
   }

   @Override
   public void close() {
      this.closed = true;
      this.home.clear();
      PacketEvents.getAPI().getEventManager().unregisterListener(this.listener);
   }
}
