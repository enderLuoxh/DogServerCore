package dev.enderluoxh.pdcompat;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import io.netty.channel.embedded.EmbeddedChannel;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.LevelEvent;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.packet.*;
import org.geysermc.geyser.api.extension.ExtensionLogger;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.BlockBreakHandler;
import org.geysermc.geyser.translator.protocol.java.level.JavaBlockDestructionTranslator;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.BlockBreakStage;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundBlockDestructionPacket;
import static org.mockito.Mockito.*;

public final class Mining {
    static void require(boolean value, String label) { if (!value) throw new AssertionError(label); }
    public static void main(String[] args) {
        var session = mock(GeyserSession.class);
        var logger = mock(ExtensionLogger.class);
        var handler = new BlockBreakHandler(session);
        when(session.getBlockBreakHandler()).thenReturn(handler);
        var clock = new AtomicLong(30);
        when(session.getClientTicks()).thenAnswer(i -> clock.get());
        var channel = new EmbeddedChannel(new SessionPackets(session,logger,Path.of(args[0])));
        List<LevelEventPacket> packets = new ArrayList<>();
        doAnswer(call -> {
            LevelEventPacket p = call.getArgument(0);
            var type = p.getType();
            int rate = p.getData();
            var wrapper = BedrockPacketWrapper.create(0,0,0,p,null);
            require(channel.writeOutbound(wrapper),"packet dropped");
            require(channel.readOutbound()==wrapper && p.getType()==type && p.getData()==rate,"native rate or type changed");
            packets.add(p);
            wrapper.release();
            return null;
        }).when(session).sendUpstreamPacket(any());
        var translator = new JavaBlockDestructionTranslator();
        var a=Vector3i.from(0,64,0);
        var b=Vector3i.from(1,64,0);
        for(int i=0;i<32;i++) {
            packets.clear();
            for(var pos : List.of(a,b)) {
                for(var stage : List.of(BlockBreakStage.STAGE_1,BlockBreakStage.STAGE_2,BlockBreakStage.STAGE_2,BlockBreakStage.STAGE_4,BlockBreakStage.RESET)) {
                    clock.addAndGet(5);
                    translator.translate(session,new ClientboundBlockDestructionPacket(1,pos,stage));
                }
                require(handler.getDestructionStageCache().getIfPresent(pos)==null,"reset did not clear position");
            }
            require(packets.size()==8,"duplicate stage or missing packet");
            for(int k : List.of(0,4)) {
                var pos=k==0?a:b;
                require(packets.get(k).getPosition().equals(pos.toFloat()),"wrong target");
                require(packets.get(k).getType()==LevelEvent.BLOCK_START_BREAK && packets.get(k).getData()==10,"start");
                require(packets.get(k+1).getType()==LevelEvent.BLOCK_UPDATE_BREAK && packets.get(k+1).getData()>10,"update");
                require(packets.get(k+2).getType()==LevelEvent.BLOCK_UPDATE_BREAK,"skipped stage");
                require(packets.get(k+3).getType()==LevelEvent.BLOCK_STOP_BREAK,"stop");
            }
        }
        packets.clear();
        for(var step : List.of(
                new ClientboundBlockDestructionPacket(1,a,BlockBreakStage.STAGE_4),
                new ClientboundBlockDestructionPacket(1,b,BlockBreakStage.STAGE_1),
                new ClientboundBlockDestructionPacket(1,a,BlockBreakStage.STAGE_1),
                new ClientboundBlockDestructionPacket(1,b,BlockBreakStage.RESET),
                new ClientboundBlockDestructionPacket(1,a,BlockBreakStage.RESET))) {
            clock.addAndGet(4);
            translator.translate(session,step);
        }
        require(packets.size()==5 && packets.get(2).getType()==LevelEvent.BLOCK_START_BREAK
                && packets.get(2).getPosition().equals(a.toFloat())
                && packets.get(3).getType()==LevelEvent.BLOCK_STOP_BREAK
                && packets.get(3).getPosition().equals(b.toFloat()),"independent target and stage restart");
        verify(logger,never()).error(anyString(),any(Throwable.class));
        channel.finishAndReleaseAll();
        System.out.println("MINING_PASS real JavaBlockDestructionTranslator -> SessionPackets.write; 64 sequences, 261 forwarded packets including overlapping targets and stage restart, native rate, reset, target switch, no module error");
    }
}
