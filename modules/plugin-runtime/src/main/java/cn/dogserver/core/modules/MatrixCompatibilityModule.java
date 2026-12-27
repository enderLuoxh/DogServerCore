package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.RuntimeConsoleQuiet;
import cn.dogserver.core.compat.HomeNetworkCompatibility;
import cn.dogserver.core.compat.HomeRules;
import cn.dogserver.core.compat.MatrixApiBootstrap;
import cn.dogserver.core.compat.MatrixJavaHome;
import cn.dogserver.core.compat.MatrixAdapterVersion;
import cn.dogserver.core.compat.MatrixSessionQueue;
import cn.dogserver.core.compat.MatrixTransactionDiagnostics;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.geysermc.floodgate.api.FloodgateApi;

public final class MatrixCompatibilityModule
extends AbstractModule
implements Listener {
    private final Map<UUID, PermissionAttachment> attachments = new HashMap<UUID, PermissionAttachment>();
    private Set<String> movementWorlds = Set.of();
    private Set<String> movementChecks = Set.of();
    private MatrixJavaHome javaHome;
    private Object matrixApi;
    private Method reloadPermissionCache;
    private Method markAsBedrockPlayer;
    private RuntimeConsoleQuiet consoleQuiet;
    private boolean warned;
    private boolean closing;
    private MatrixSessionQueue<Player> syncQueue;
    private MatrixTransactionDiagnostics diagnostics;
    private final Set<UUID> markedBedrock = new HashSet<>();

    public MatrixCompatibilityModule(DogServerCore dogServerCore) {
        super(dogServerCore);
    }

    @Override
    public String id() {
        return "matrix-compatibility";
    }

    @Override
    public void enable() {
        this.closing=false;
        this.warned=false;
        this.syncQueue=new MatrixSessionQueue<>(
            (work,ticks)->{var task=tasks().later(work,ticks);return task::cancel;},
            Player::getUniqueId,
            player->!closing && player.isOnline() && Bukkit.getPlayer(player.getUniqueId())==player,
            this::applyMatrix, MatrixSessionQueue::playerNotReady, this::warnOnce);
        Plugin plugin;
        if (this.plugin.getConfig().getBoolean("logging.quiet-runtime-console", true)) {
            this.consoleQuiet = new RuntimeConsoleQuiet(this.plugin);
            this.consoleQuiet.install();
        }
        if ((plugin = Bukkit.getPluginManager().getPlugin("Matrix")) == null || !plugin.isEnabled()) {
            HomeNetworkCompatibility.enable(this.plugin);
            return;
        }
        if (!MatrixAdapterVersion.supportsLegacyBridge(plugin)) {
            if (MatrixJavaHome.supports(plugin)) {
                this.javaHome = new MatrixJavaHome(this.plugin);
                this.register(this.javaHome);
                if (Bukkit.getPluginManager().isPluginEnabled("AuthMe")) {
                    this.register(this.javaHome.logoutListener());
                }
                this.javaHome.refresh();
                this.tasks().repeating(this.javaHome::refresh, 1L, 20L);
                this.plugin.getLogger().info("Matrix 8 家园权限同步已启动，仅限已认证 Java 玩家在 home_world 的 move 和 interact。");
            } else {
                this.plugin.getLogger().warning("Matrix 版本未适配，未授予家园权限。");
            }
            HomeNetworkCompatibility.enable(this.plugin);
            return;
        }
        this.movementWorlds = this.lowerSet(this.plugin.getConfig().getStringList("matrix-compatibility.home-movement-bypass-worlds"));
        List<String> list = this.plugin.getConfig().getStringList("matrix-compatibility.home-movement-bypass-checks");
        this.movementChecks = HomeRules.buildingChecks(this.lowerSet(list.isEmpty() ? List.of("MOVE", "BADPACKETS", "BLOCK") : list), this.plugin.getConfig().getBoolean("matrix-compatibility.home-printer-scaffold-bypass", true));
        MatrixApiBootstrap.start(this, this.plugin);
        this.register(this);
        if(Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
            try {this.diagnostics=new MatrixTransactionDiagnostics(this.plugin);}
            catch(LinkageError | RuntimeException error) {this.plugin.getLogger().warning("Matrix 事务诊断未启用："+error.getClass().getSimpleName());}
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            this.sync(player);
        }
        HomeNetworkCompatibility.enable(this.plugin);
    }

    @Override
    public void disable() {
        this.closing=true;
        if (this.javaHome != null) {
            this.javaHome.close();
            this.javaHome = null;
        }
        if(this.syncQueue!=null)this.syncQueue.close();
        if(this.diagnostics!=null){this.diagnostics.close();this.diagnostics=null;}
        MatrixApiBootstrap.stop(this, this.plugin);
        HomeNetworkCompatibility.disable(this.plugin);
        if (this.consoleQuiet != null) {
            this.consoleQuiet.close();
            this.consoleQuiet = null;
        }
        for (UUID uUID : List.copyOf(this.attachments.keySet())) {
            Player player = Bukkit.getPlayer((UUID)uUID);
            if (player != null) {
                this.remove(player);
                continue;
            }
            this.attachments.remove(uUID);
        }
        this.movementWorlds = Set.of();
        this.movementChecks = Set.of();
        this.matrixApi = null;
        this.reloadPermissionCache = null;
        this.markAsBedrockPlayer = null;
        this.warned = false;
        this.markedBedrock.clear();
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent playerJoinEvent) {
        this.sync(playerJoinEvent.getPlayer());
        if(this.matrixApi!=null)this.syncQueue.request(playerJoinEvent.getPlayer(),20L);
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent playerChangedWorldEvent) {
        this.sync(playerChangedWorldEvent.getPlayer());
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent playerQuitEvent) {
        Player player=playerQuitEvent.getPlayer();
        this.syncQueue.cancel(player.getUniqueId());
        this.markedBedrock.remove(player.getUniqueId());
        // Matrix may already have removed this login. Only detach our own permissions.
        this.remove(player);
    }

    private void sync(Player player) {
        if(this.closing || !player.isOnline() || Bukkit.getPlayer(player.getUniqueId())!=player)return;
        if (!MatrixAdapterVersion.supportsCurrentLegacyBridge()) {
            this.remove(player);
            return;
        }
        boolean bl = this.movementWorlds.contains(player.getWorld().getName().toLowerCase(Locale.ROOT));
        PermissionAttachment permissionAttachment = this.attachments.get(player.getUniqueId());
        if (bl && permissionAttachment == null) {
            PermissionAttachment permissionAttachment2 = player.addAttachment((Plugin)this.plugin);
            for (String string : this.movementChecks) {
                permissionAttachment2.setPermission("matrix.bypass." + string, true);
            }
            this.attachments.put(player.getUniqueId(), permissionAttachment2);
            player.recalculatePermissions();

        } else if (!bl && permissionAttachment != null) {
            this.remove(player);
        }
        this.refreshMatrixPermissions(player);
    }

    private void applyMatrix(Player player) throws ReflectiveOperationException {
        if (!MatrixAdapterVersion.supportsCurrentLegacyBridge() || this.matrixApi==null || this.reloadPermissionCache==null)return;
        if(this.markAsBedrockPlayer!=null && !markedBedrock.contains(player.getUniqueId()) && bedrock(player)) {
            this.markAsBedrockPlayer.invoke(this.matrixApi,player);
            markedBedrock.add(player.getUniqueId());
        }
        this.reloadPermissionCache.invoke(this.matrixApi,player);
    }

    private boolean bedrock(Player player) {
        try{return FloodgateApi.getInstance().isFloodgatePlayer(player.getUniqueId());}
        catch(LinkageError | RuntimeException error){return false;}
    }

    private void remove(Player player) {
        PermissionAttachment permissionAttachment = this.attachments.remove(player.getUniqueId());
        if (permissionAttachment == null) {
            return;
        }
        try {
            player.removeAttachment(permissionAttachment);
        }
        catch (IllegalArgumentException illegalArgumentException) {
            // empty catch block
        }
        player.recalculatePermissions();
    }

    private void resolveApi() throws ReflectiveOperationException {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("Matrix");
        if (!MatrixAdapterVersion.supportsLegacyBridge(plugin)) {
            throw new IllegalStateException("Matrix 7 bridge is unavailable");
        }
        ClassLoader classLoader = plugin.getClass().getClassLoader();
        Class<?> clazz = Class.forName("me.rerere.matrix.api.MatrixAPIProvider", true, classLoader);
        Class<?> clazz2 = Class.forName("me.rerere.matrix.api.MatrixAPI", true, classLoader);
        Object object = clazz.getMethod("getAPI", new Class[0]).invoke(null, new Object[0]);
        if (object == null) {
            throw new IllegalStateException("MatrixAPIProvider.getAPI() returned null");
        }
        this.matrixApi = object;
        this.reloadPermissionCache = clazz2.getMethod("reloadPermissionCache", Player.class);
        this.markAsBedrockPlayer = clazz2.getMethod("markAsBedrockPlayer", Player.class);
    }

    private void refreshMatrixPermissions(Player player) {
        if(this.closing || this.syncQueue==null || this.matrixApi==null || this.reloadPermissionCache==null)return;
        this.syncQueue.request(player,1L);
    }

    private Set<String> lowerSet(List<String> list) {
        HashSet<String> hashSet = new HashSet<String>();
        for (String string : list) {
            if (string == null || string.isBlank()) continue;
            hashSet.add(string.trim().toLowerCase(Locale.ROOT));
        }
        return Set.copyOf(hashSet);
    }

    private void warnOnce(Throwable throwable) {
        Throwable throwable2;
        if (this.warned) {
            return;
        }
        this.warned = true;
        for (throwable2 = throwable; throwable2.getCause() != null && throwable2.getCause() != throwable2; throwable2 = throwable2.getCause()) {
        }
        Object object = throwable2.getMessage();
        object = object == null || ((String)object).isBlank() ? throwable2.getClass().getName() : throwable2.getClass().getSimpleName() + ": " + (String)object;
        this.plugin.getLogger().warning("Matrix 玩家数据同步失败，已停止本次有限重试，不影响其他模块：" + (String)object);
    }
}

