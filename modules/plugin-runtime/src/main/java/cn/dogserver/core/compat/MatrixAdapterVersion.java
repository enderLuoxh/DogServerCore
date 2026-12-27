package cn.dogserver.core.compat;

import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

/** Gate only the pre-existing Matrix 7 bridge. Do not infer compatibility from a plugin name. */
public final class MatrixAdapterVersion {
    private static final Pattern LEGACY_VERSION = Pattern.compile("7\\.[0-9]+\\.[0-9]+(?:[-+][0-9A-Za-z.-]+)?");

    private MatrixAdapterVersion() {}

    public static boolean supportsVersion(String version) {
        return version != null && LEGACY_VERSION.matcher(version).matches();
    }

    public static boolean supportsLegacyBridge(Plugin plugin) {
        return plugin != null && plugin.isEnabled() && supportsVersion(plugin.getPluginMeta().getVersion());
    }

    public static boolean supportsCurrentLegacyBridge() {
        return supportsLegacyBridge(Bukkit.getPluginManager().getPlugin("Matrix"));
    }
}
