package dev.enderluoxh.pdcompat;
import java.nio.file.Path;
import io.netty.channel.embedded.EmbeddedChannel;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.LevelEvent;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.packet.LevelEventPacket;
import org.geysermc.geyser.api.block.custom.CustomBlockState;
import org.geysermc.geyser.api.extension.ExtensionLogger;
import org.geysermc.geyser.platform.spigot.shaded.it.unimi.dsi.fastutil.Pair;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.BlockBreakHandler;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.BlockBreakStage;
import static org.mockito.Mockito.*;
public final class Legacy {
    static final Vector3i A=Vector3i.from(4,64,4), B=Vector3i.from(5,64,4);
    static void send(EmbeddedChannel channel,Vector3i pos,LevelEvent type,int input,int expected,boolean suppressed) {
        var p=new LevelEventPacket();
        p.setType(type); p.setPosition(pos.toFloat()); p.setData(input);
        var wrapper=BedrockPacketWrapper.create(0,0,0,p,null);
        boolean sent=channel.writeOutbound(wrapper);
        if(sent==suppressed) throw new AssertionError("legacy suppression");
        if(sent) {
            if(channel.readOutbound()!=wrapper || p.getData()!=expected || p.getType()!=type)
                throw new AssertionError("legacy rate/type: "+p);
            wrapper.release();
        }
    }
    public static void main(String[] args) {
        var session=mock(GeyserSession.class,RETURNS_DEEP_STUBS);
        var handler=new BlockBreakHandler(session);
        var log=mock(ExtensionLogger.class);
        when(session.getBlockBreakHandler()).thenReturn(handler);
        when(session.getInventoryHolder()).thenReturn(null);
        var world=session.getGeyser().getWorldManager();
        when(world.blockAt(session,A).javaId()).thenReturn(734054);
        when(world.blockAt(session,B).javaId()).thenReturn(734055);
        var custom=mock(CustomBlockState.class,RETURNS_DEEP_STUBS);
        when(custom.block().name()).thenReturn("ce/world/test");
        BlockRegistries.CUSTOM_BLOCK_STATE_OVERRIDES.get().put(734054,custom);
        var cache=handler.getDestructionStageCache();
        var channel=new EmbeddedChannel(new SessionPackets(session,log,Path.of(args[0])));
        cache.put(A,Pair.of(100L,BlockBreakStage.STAGE_1));
        send(channel,A,LevelEvent.BLOCK_START_BREAK,10,327,false);
        cache.put(A,Pair.of(105L,BlockBreakStage.STAGE_2));
        send(channel,A,LevelEvent.BLOCK_UPDATE_BREAK,10,1310,false);
        send(channel,A,LevelEvent.BLOCK_UPDATE_BREAK,10,0,true);
        cache.invalidate(A);
        send(channel,A,LevelEvent.BLOCK_STOP_BREAK,0,0,false);
        cache.put(B,Pair.of(110L,BlockBreakStage.STAGE_1));
        send(channel,B,LevelEvent.BLOCK_START_BREAK,10,10,false);
        verify(log,never()).error(anyString(),any(Throwable.class));
        channel.finishAndReleaseAll();
        System.out.println("LEGACY_PASS b1318 CE rates 327/1310, duplicate suppression, cancel, vanilla target switch");
    }
}
