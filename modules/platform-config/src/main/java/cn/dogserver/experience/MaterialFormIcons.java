package cn.dogserver.experience;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Properties;
import org.bukkit.Material;

/**
 * Recovered from the local rc14 bytecode (CFR 0.152). The lookup table lives in the plugin JAR at
 * {@code /dogserver-material-icons.properties} and is shipped byte-identical to the original.
 */
public final class MaterialFormIcons {
    private static final Properties ICONS = new Properties();

    public static String icon(Material material) {
        String key = material.name().toLowerCase(Locale.ROOT);
        String icon = ICONS.getProperty(key);
        if (icon != null) {
            return icon;
        }
        String alias = key.replace("golden_", "gold_").replace("wooden_", "wood_");
        icon = ICONS.getProperty(alias);
        return icon != null ? icon : "textures/blocks/chest_front";
    }

    static {
        try (InputStream stream = MaterialFormIcons.class.getResourceAsStream("/dogserver-material-icons.properties")) {
            if (stream != null) {
                ICONS.load(stream);
            }
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}