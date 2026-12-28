package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.RuntimeConsoleQuiet;
import cn.dogserver.core.compat.HomeNetworkCompatibility;
import cn.dogserver.core.compat.MatrixJavaHome;
import org.bukkit.Bukkit;

public final class MatrixCompatibilityModule extends AbstractModule {
    private MatrixJavaHome javaHome;
    private RuntimeConsoleQuiet consoleQuiet;

    public MatrixCompatibilityModule(DogServerCore plugin) {
        super(plugin);
    }

    @Override public String id() {
        return "matrix-compatibility";
    }

    @Override public void enable() {
        if (plugin.getConfig().getBoolean("logging.quiet-runtime-console", true)) {
            consoleQuiet = new RuntimeConsoleQuiet(plugin);
            consoleQuiet.install();
        }
        // The existing Paper/Via policy has its own world list and grants no Matrix permissions.
        HomeNetworkCompatibility.enable(plugin);
        var manager = Bukkit.getPluginManager();
        var matrix = manager.getPlugin("Matrix");
        if (matrix == null || !matrix.isEnabled()) return;
        if (!MatrixJavaHome.supports(matrix)) {
            plugin.getLogger().warning("此版本仅适配 Matrix 8.0.3，未启用家园权限。");
            return;
        }
        javaHome = new MatrixJavaHome(plugin);
        register(javaHome);
        if (manager.isPluginEnabled("AuthMe")) register(javaHome.logoutListener());
        javaHome.refresh();
        tasks().repeating(javaHome::refresh, 1L, 20L);
        plugin.getLogger().info("Matrix 8.0.3 家园权限同步已启动，仅限已认证 Java 玩家在 home_world 的 reaction、aim、interact、timer、move、proto.teleport、proto.move、proto.rotation、proto.order、inventory.move、inventory.rotation 和 dig（仅 fast）。");
    }

    @Override public void disable() {
        if (javaHome != null) {
            javaHome.close();
            javaHome = null;
        }
        HomeNetworkCompatibility.disable(plugin);
        if (consoleQuiet != null) {
            consoleQuiet.close();
            consoleQuiet = null;
        }
    }
}
