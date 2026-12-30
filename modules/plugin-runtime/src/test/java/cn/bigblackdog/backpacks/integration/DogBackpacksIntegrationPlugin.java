package cn.bigblackdog.backpacks.integration;

import java.util.Map;
import java.util.UUID;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Test-only shape of the optional plugin. No plugin code is loaded. */
public final class DogBackpacksIntegrationPlugin extends JavaPlugin {
    private MountedBackProjection projection;

    public void show(UUID id, Player wearer, ItemDisplay display) {
        projection = new MountedBackProjection(Map.of(id, new MountedBackProjection.View(wearer, display)));
    }
}

record MountedBackProjection(Map<UUID, View> views) {
    record View(Player wearer, ItemDisplay display) {}
}
