package cn.dogserver.core.compat;

import fr.xephi.authme.api.v3.AuthMeApi;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.geyser.api.GeyserApi;

/** Main thread only. Grant only the reviewed Matrix 8.0.3 nodes to a verified session. */
public final class MatrixJavaHome implements Listener, AutoCloseable {
    private static final List<String> HOME_NODES = List.of(
            "matrix.bypass.reaction", "matrix.bypass.aim", "matrix.bypass.interact",
            "matrix.bypass.timer", "matrix.bypass.move",
            "matrix.bypass.proto.teleport", "matrix.bypass.proto.move",
            "matrix.bypass.proto.rotation", "matrix.bypass.proto.order",
            "matrix.bypass.inventory.move", "matrix.bypass.inventory.rotation",
            // 8.0.3 exposes only dig.fast and supports bypass at check level.
            "matrix.bypass.dig");
    private static final Set<String> DEPENDENCIES = Set.of("Matrix", "floodgate", "AuthMe", "Geyser-Spigot");
    private final Map<Player, PermissionAttachment> grants = new IdentityHashMap<>();
    private final Plugin owner;
    private boolean closed;

    public MatrixJavaHome(Plugin owner) {
        this.owner = owner;
    }

    public static boolean supports(Plugin matrix) {
        return matrix != null && matrix.isEnabled() && "8.0.3".equals(matrix.getPluginMeta().getVersion());
    }

    private boolean eligible(Player player) {
        try {
            if (closed || !owner.isEnabled() || !player.isOnline()
                    || Bukkit.getPlayer(player.getUniqueId()) != player) return false;
            var world = player.getWorld();
            if (!"home_world".equals(world.getName()) || Bukkit.getWorld("home_world") != world) return false;
            var pm = Bukkit.getPluginManager();
            if (!supports(pm.getPlugin("Matrix")) || !pm.isPluginEnabled("floodgate")) return false;
            var id = player.getUniqueId();
            var floodgate = FloodgateApi.getInstance();
            if (floodgate == null || floodgate.isFloodgateId(id) || floodgate.isFloodgatePlayer(id)
                    || floodgate.getPlayer(id) != null) return false;
            Plugin geyser = pm.getPlugin("Geyser-Spigot");
            if (geyser != null && (!geyser.isEnabled() || GeyserApi.api().connectionByUuid(id) != null)) return false;
            Plugin auth = pm.getPlugin("AuthMe");
            if (auth == null) return Bukkit.getOnlineMode();
            return auth.isEnabled() && AuthMeApi.getInstance().isAuthenticated(player);
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private void sync(Player player) {
        if (!eligible(player)) {
            revoke(player);
            return;
        }
        PermissionAttachment grant = grants.get(player);
        try {
            // External grants and denials can expire without a world change.
            if (grant != null && grant.getPermissions().size() == HOME_NODES.size()) return;
            for (String node : HOME_NODES) {
                if (player.isPermissionSet(node)) continue;
                if (grant == null) {
                    grant = player.addAttachment(owner);
                    if (grant == null) return;
                    grants.put(player, grant);
                }
                grant.setPermission(node, true);
            }
        } catch (RuntimeException | LinkageError error) {
            revoke(player);
            warn(error);
        }
    }

    private void revoke(Player player) {
        PermissionAttachment grant = grants.get(player);
        if (grant == null) return;
        try {
            player.removeAttachment(grant);
        } catch (IllegalArgumentException alreadyDetached) {
            // Bukkit already removed this attachment.
        } catch (RuntimeException | LinkageError error) {
            // Clear only this attachment, even when the permission provider fails to detach.
            // Keep its handle for another removal attempt on the next refresh.
            for (String node : HOME_NODES) {
                try {
                    if (grant.getPermissions().containsKey(node)) grant.unsetPermission(node);
                } catch (RuntimeException | LinkageError failedClear) {
                    warn(failedClear);
                }
            }
            warn(error);
            return;
        }
        grants.remove(player);
    }

    private boolean warned;

    private void warn(Throwable error) {
        if (warned) return;
        warned = true;
        owner.getLogger().warning("Matrix home permission sync failed: " + error.getClass().getSimpleName());
    }


    // Only load the optional AuthMe event class when AuthMe is present.
    public Listener logoutListener() {
        return new Listener() {
            @EventHandler(priority = EventPriority.MONITOR)
            public void logout(fr.xephi.authme.events.LogoutEvent event) {
                Player player = event.getPlayer();
                if (event.isAsynchronous()) Bukkit.getScheduler().runTask(owner, () -> revoke(player));
                else revoke(player);
            }
        };
    }

    public void refresh() {
        if (closed) return;
        for (Player player : List.copyOf(grants.keySet())) {
            if (!player.isOnline() || Bukkit.getPlayer(player.getUniqueId()) != player) revoke(player);
        }
        for (Player player : Bukkit.getOnlinePlayers()) sync(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        for (Player old : List.copyOf(grants.keySet())) {
            if (old != player && old.getUniqueId().equals(player.getUniqueId())) revoke(old);
        }
        sync(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void world(PlayerChangedWorldEvent event) {
        sync(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        revoke(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void dependencyDisabled(PluginDisableEvent event) {
        if (DEPENDENCIES.contains(event.getPlugin().getName())) close();
    }

    @Override public void close() {
        closed = true;
        for (Player player : List.copyOf(grants.keySet())) revoke(player);
    }
}
