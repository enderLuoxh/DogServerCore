package cn.dogserver.core.compat;

import cn.dogserver.core.DogServerCore;
import com.github.retrooper.packetevents.PacketEvents;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public final class HomeTickBoundary {
   private static final Map<DogServerCore, HomeTickBoundary.State> STATES = new ConcurrentHashMap<>();
   private static final String NAME = "dogcore_home_tick_boundary";

   public static void update(DogServerCore var0, Player var1, boolean var2) {
      if (Bukkit.getMinecraftVersion().startsWith("26.3") && Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
         HomeTickBoundary.State var3 = STATES.computeIfAbsent(var0, var0x -> new HomeTickBoundary.State());
         UUID var4 = var1.getUniqueId();
         if (var2 && !bedrock(var4)) {
            var3.homes.add(var4);
            if (PacketEvents.getAPI().getPlayerManager().getChannel(var1) instanceof Channel var6) {
               if (var3.channels.put(var4, var6) != var6) {
                  var6.eventLoop().execute(() -> {
                     if (!var3.closed && var3.homes.contains(var4) && var6.isActive()) {
                        if (var6.pipeline().get("dogcore_home_tick_boundary") == null) {
                           if (var6.pipeline().get("packet_handler") == null) {
                              var3.channels.remove(var4, var6);
                              var0.getLogger().warning("家园移动兼容未挂接：找不到 packet_handler；保留原校验。");
                           } else {
                              var6.pipeline().addBefore("packet_handler", "dogcore_home_tick_boundary", new HomeTickBoundary.TickGate(var3, var4, var6));
                           }
                        }
                     }
                  });
               }
            }
         } else {
            var3.homes.remove(var4);
            Channel var5 = var3.channels.remove(var4);
            if (var5 != null) {
               var5.eventLoop().execute(() -> {
                  if (var5.pipeline().get("dogcore_home_tick_boundary") != null) {
                     var5.pipeline().remove("dogcore_home_tick_boundary");
                  }
               });
            }
         }
      }
   }

   static boolean finite(ServerboundMovePlayerPacket var0) {
      return Double.isFinite(var0.getX(0.0))
         && Double.isFinite(var0.getY(0.0))
         && Double.isFinite(var0.getZ(0.0))
         && Float.isFinite(var0.getYRot(0.0F))
         && Float.isFinite(var0.getXRot(0.0F));
   }

   private static boolean bedrock(UUID var0) {
      if (var0.getMostSignificantBits() == 0L) {
         return true;
      }

      try {
         Class var1 = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
         Object var2 = var1.getMethod("getInstance").invoke(null);
         return (Boolean)var1.getMethod("isFloodgatePlayer", UUID.class).invoke(var2, var0);
      } catch (ReflectiveOperationException | LinkageError var3) {
         return false;
      }
   }

   public static void close(DogServerCore var0) {
      HomeTickBoundary.State var1 = STATES.remove(var0);
      if (var1 != null) {
         var1.closed = true;
         var1.homes.clear();

         for (Channel var3 : var1.channels.values()) {
            var3.eventLoop().execute(() -> {
               if (var3.pipeline().get("dogcore_home_tick_boundary") != null) {
                  var3.pipeline().remove("dogcore_home_tick_boundary");
               }
            });
         }

         var1.channels.clear();
      }
   }

   static final class State {
      volatile boolean closed;
      final Set<UUID> homes = ConcurrentHashMap.newKeySet();
      final Map<UUID, Channel> channels = new ConcurrentHashMap<>();
   }

   static final class TickGate extends ChannelInboundHandlerAdapter {
      final HomeTickBoundary.State state;
      final UUID id;
      final Channel channel;
      boolean position = true;

      TickGate(HomeTickBoundary.State var1, UUID var2, Channel var3) {
         this.state = var1;
         this.id = var2;
         this.channel = var3;
      }

      @Override
      public void channelRead(ChannelHandlerContext var1, Object var2) throws Exception {
         if (var2 instanceof ServerboundClientTickEndPacket) {
            this.position = false;
         } else if (var2 instanceof ServerboundMovePlayerPacket var3 && var3.hasPosition()) {
            if (!this.state.closed && this.state.homes.contains(this.id) && HomeTickBoundary.finite(var3) && this.position) {
               var1.fireChannelRead(ServerboundClientTickEndPacket.INSTANCE);
            }

            this.position = true;
         }

         var1.fireChannelRead(var2);
      }

      @Override
      public void channelInactive(ChannelHandlerContext var1) throws Exception {
         this.state.channels.remove(this.id, this.channel);
         this.state.homes.remove(this.id);
         var1.fireChannelInactive();
      }
   }
}
