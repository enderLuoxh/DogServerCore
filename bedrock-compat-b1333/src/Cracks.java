package dev.enderluoxh.pdcompat;

import java.util.*;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.LevelEvent;
import org.cloudburstmc.protocol.bedrock.packet.LevelEventPacket;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.session.GeyserSession;

final class Cracks {
    // b1328 tracks displayed progress and rate itself. Rewriting its packets would
    // desynchronize the client from Geyser's next rate calculation.
    private static final boolean NATIVE_PROGRESS = hasNativeProgress();

    private static boolean hasNativeProgress() {
        try {
            Class.forName("org.geysermc.geyser.session.cache.BlockBreakHandler$DestructionProgress",
                    false, GeyserSession.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException legacyGeyser) {
            return false;
        }
    }

    private record Progress(long tick,int stage,int rate) {}
    private final Map<Vector3i,Progress> progress=new HashMap<>();
    private final GeyserSession session;
    int corrected;
    Cracks(GeyserSession session) { this.session=session; }
    static int rate(long elapsed,int stages) {
        long perStage=stages<=0?20L:Math.max(1L,Math.min(2000L,elapsed)/stages);
        return (int)Math.max(1L,Math.min(65535L,65535L/(10L*perStage)));
    }
    boolean apply(LevelEventPacket packet) {
        if (NATIVE_PROGRESS) return false;
        if (packet.getType()!=LevelEvent.BLOCK_START_BREAK && packet.getType()!=LevelEvent.BLOCK_UPDATE_BREAK
                && packet.getType()!=LevelEvent.BLOCK_STOP_BREAK) return false;
        var position=packet.getPosition().toInt();
        if (packet.getType()==LevelEvent.BLOCK_STOP_BREAK) { progress.remove(position); return false; }
        var cached=session.getBlockBreakHandler().getDestructionStageCache().getIfPresent(position);
        if (cached==null) return progress.containsKey(position) && packet.getData()==0;
        var previous=progress.get(position);
        if (previous==null) {
            int state=session.getGeyser().getWorldManager().blockAt(session,position).javaId();
            var custom=BlockRegistries.CUSTOM_BLOCK_STATE_OVERRIDES.get(state);
            if (custom==null || !custom.block().name().startsWith("ce/world/")) return false;
        }
        long tick=cached.first(); int stage=cached.second().ordinal();
        if (previous!=null && stage<=previous.stage() && tick-previous.tick()<100) return true;
        int rate=previous==null?rate(0,0):rate(Math.max(1L,tick-previous.tick()),stage-previous.stage());
        if (progress.size()>=32) progress.clear();
        progress.put(position,new Progress(tick,stage,rate));
        packet.setType(previous==null?LevelEvent.BLOCK_START_BREAK:LevelEvent.BLOCK_UPDATE_BREAK);
        packet.setData(rate); corrected++;
        return false;
    }
    void clear() { progress.clear(); }
}
