package cn.dogserver.core.compat;

import cn.dogserver.core.DogServerCore;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.*;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Observes protocol acknowledgements; never cancels, sends or rewrites packets. */
public final class MatrixTransactionDiagnostics implements Listener, AutoCloseable {
    private final DogServerCore core;
    private final Map<UUID,Session> sessions=new ConcurrentHashMap<>();
    private volatile boolean closed;
    private static final class Session {
        final Player player;
        final User user;
        final TransactionWindow window=new TransactionWindow();
        Session(Player player,User user){this.player=player;this.user=user;}
    }
    private final PacketListenerAbstract listener=new PacketListenerAbstract(PacketListenerPriority.MONITOR) {
        @Override public void onPacketSend(PacketSendEvent event) {
            if(event.getPacketType()==PacketType.Play.Server.PING)observe(event,false);
        }
        @Override public void onPacketReceive(PacketReceiveEvent event) {
            if(event.getPacketType()==PacketType.Play.Client.PONG)observe(event,true);
        }
    };
    public MatrixTransactionDiagnostics(DogServerCore core) {
        this.core=core;
        PacketEvents.getAPI().getEventManager().registerListener(listener);
        Bukkit.getPluginManager().registerEvents(this,core);
        for(Player player:Bukkit.getOnlinePlayers())track(player);
    }
    private static long now(){return System.nanoTime()/1_000_000_000L;}
    private void observe(ProtocolPacketEvent event,boolean incoming) {
        if(closed || event.getUser()==null)return;
        UUID id=event.getUser().getUUID();
        Session session=id==null?null:sessions.get(id);
        if(session!=null && session.user==event.getUser())
            session.window.record(now(),incoming,event.isCancelled());
    }
    private void track(Player player) {
        User user=PacketEvents.getAPI().getPlayerManager().getUser(player);
        if(!closed && user!=null)sessions.put(player.getUniqueId(),new Session(player,user));
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void join(PlayerJoinEvent event){track(event.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event){sessions.computeIfPresent(event.getPlayer().getUniqueId(),(id,s)->s.player==event.getPlayer()?null:s);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void kick(PlayerKickEvent event) {
        String reason=net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(event.reason()).toLowerCase(Locale.ROOT);
        if(closed || !reason.contains("transaction") || !reason.contains("timeout"))return;
        Session session=sessions.get(event.getPlayer().getUniqueId());
        if(session==null || session.player!=event.getPlayer())return;
        long[] n=session.window.snapshot(now());
        Player player=event.getPlayer();
        core.getLogger().warning("Matrix 事务超时诊断：player="+player.getName()+", world="+player.getWorld().getName()
            +", client="+session.user.getClientVersion()+", ping="+player.getPing()+"ms, window<=60s, protocolPing="+n[0]
            +", protocolPong="+n[1]+", observedCancelledPing="+n[2]+", observedCancelledPong="+n[3]
            +", lastPongAge="+n[4]+"s；仅记录实际回包情况，不修改反作弊处理");
    }
    @Override public void close() {
        closed=true;PacketEvents.getAPI().getEventManager().unregisterListener(listener);
        HandlerList.unregisterAll(this);sessions.clear();
    }
}
