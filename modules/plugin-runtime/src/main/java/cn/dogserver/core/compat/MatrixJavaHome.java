package cn.dogserver.core.compat;

import fr.xephi.authme.api.v3.AuthMeApi;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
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

/** Main thread only. Grant the two documented Matrix 8 checks to a verified session. */
public final class MatrixJavaHome implements Listener, AutoCloseable {
    private static final Pattern MODERN = Pattern.compile("8\\.[0-9]+\\.[0-9]+");
    private static final Set<String> DEPENDENCIES = Set.of("Matrix", "floodgate", "AuthMe", "Geyser-Spigot");
    private final Map<Player, PermissionAttachment> grants = new IdentityHashMap<>();
    private final Plugin owner;
    private boolean closed;

    public MatrixJavaHome(Plugin owner) {
        this.owner = owner;
    }

    public static boolean supports(Plugin matrix) {
        return matrix != null && matrix.isEnabled() && MODERN.matcher(matrix.getPluginMeta().getVersion()).matches();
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
        if (grants.containsKey(player)) return;
        PermissionAttachment grant = player.addAttachment(owner);
        if (grant == null) return;
        grants.put(player, grant);
        try {
            grant.setPermission("matrix.bypass.move", true);
            grant.setPermission("matrix.bypass.interact", true);
        } catch (RuntimeException | LinkageError error) {
            revoke(player);
            throw error;
        }
    }

    private void revoke(Player player) {
        PermissionAttachment grant = grants.remove(player);
        if (grant == null) return;
        try {
            player.removeAttachment(grant);
        } catch (IllegalArgumentException alreadyDetached) {
            // Bukkit already removed the attachment during disconnect.
        }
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
