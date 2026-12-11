package dev.dsh.bedrockcropview;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

public final class BedrockCropViewRangePlugin extends JavaPlugin implements Listener {
    private CropRangeService service;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Settings settings;
        try {
            settings = Settings.load(getConfig());
        } catch (IllegalArgumentException exception) {
            getLogger().log(Level.SEVERE, "Invalid config.yml: " + exception.getMessage());
            return;
        }
        if (!settings.enabled()) {
            getLogger().info("Disabled by config (enabled: false). No display packets will be sent.");
            return;
        }
        if (Bukkit.getPluginManager().getPlugin("CraftEngine") == null) {
            getLogger().warning("CraftEngine is not present; plugin will stay inactive.");
            return;
        }
        try {
            // Preflight the packet bridge. It lives in CraftEngine's proxy jar,
            // which is exposed through paper-plugin.yml join-classpath. Fail
            // closed instead of throwing NoClassDefFoundError inside a task.
            Class.forName(
                    "net.momirealms.craftengine.proxy.minecraft.network.protocol.game.ClientboundSetEntityDataPacketProxy",
                    false,
                    getClass().getClassLoader()
            );
        } catch (Throwable throwable) {
            getLogger().log(Level.SEVERE,
                    "CraftEngine packet bridge is not visible; plugin will stay inactive.", throwable);
            return;
        }
        service = new CropRangeService(this, settings);
        Bukkit.getPluginManager().registerEvents(this, this);
        service.start();
        getLogger().info("Enabled for Bedrock players only; crop view range "
                + settings.farDistance() + " -> " + settings.nearDistance()
                + " blocks (near/far hysteresis).");
    }

    @Override
    public void onDisable() {
        if (service != null) {
            service.stop();
            service = null;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        if (service != null) {
            service.onQuit(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        if (service != null) {
            service.onWorldChange(event.getPlayer());
        }
    }
}