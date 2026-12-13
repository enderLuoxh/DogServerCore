package net.momirealms.craftengine.bedrock.geyser.sound;

import java.util.HashMap;
import java.util.Map;
import net.momirealms.craftengine.bedrock.geyser.libs.gson.JsonObject;
import org.geysermc.geyser.platform.spigot.shaded.net.kyori.adventure.key.Key;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.registry.type.SoundMapping;

public final class GeyserSoundMappings {
    private final Map<Key, SoundMapping> previous = new HashMap<>();
    private final Map<Key, SoundMapping> installed = new HashMap<>();

    public void install(JsonObject data) {
        if (data == null) return;
        uninstall();
        var registry = Registries.SOUNDS.get();
        var events = data.getAsJsonObject("events");
        if (events != null) {
            for (var entry : events.entrySet()) {
                add(registry, Key.key(entry.getKey()), named(entry.getValue().getAsString()));
            }
        }
        var aliases = data.getAsJsonObject("aliases");
        if (aliases != null) {
            for (var entry : aliases.entrySet()) {
                String target = entry.getValue().getAsString();
                var mapping = registry.get(Key.key(target));
                add(registry, Key.key(entry.getKey()), mapping != null ? mapping : named(target));
            }
        }
    }

    private static SoundMapping named(String sound) {
        return new SoundMapping(sound, 1.0f, 1.0f);
    }

    private void add(Map<Key, SoundMapping> registry, Key key, SoundMapping mapping) {
        var replaced = registry.put(key, mapping);
        if (!installed.containsKey(key) || installed.get(key) != replaced) {
            previous.put(key, replaced);
        }
        installed.put(key, mapping);
    }

    public void uninstall() {
        if (installed.isEmpty()) return;
        var registry = Registries.SOUNDS.get();
        installed.forEach((key, mapping) -> {
            if (registry.get(key) == mapping) {
                var original = previous.get(key);
                if (original == null) registry.remove(key);
                else registry.put(key, original);
            }
        });
        installed.clear();
        previous.clear();
    }
}
