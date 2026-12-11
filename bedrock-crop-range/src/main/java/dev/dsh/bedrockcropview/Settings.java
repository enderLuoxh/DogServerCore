package dev.dsh.bedrockcropview;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record Settings(
        boolean enabled,
        Set<String> cropIds,
        double nearDistance,
        double farDistance,
        int scanIntervalTicks,
        int hysteresisIntervalTicks,
        int maxChunkRadius,
        int maxCropsPerPlayer,
        boolean debug
) {
    public Settings {
        if (cropIds == null || cropIds.isEmpty()) {
            throw new IllegalArgumentException("crop-ids must contain at least one block id");
        }
        if (!(nearDistance > 0.0D) || Double.isNaN(nearDistance) || Double.isInfinite(nearDistance)) {
            throw new IllegalArgumentException("near-distance must be a finite positive number");
        }
        if (!(farDistance > nearDistance) || Double.isNaN(farDistance) || Double.isInfinite(farDistance)) {
            throw new IllegalArgumentException("far-distance must be finite and greater than near-distance");
        }
        if (scanIntervalTicks < 1) {
            throw new IllegalArgumentException("scan-interval-ticks must be >= 1");
        }
        if (hysteresisIntervalTicks < 1) {
            throw new IllegalArgumentException("hysteresis-interval-ticks must be >= 1");
        }
        if (maxChunkRadius < 1 || maxChunkRadius > 8) {
            throw new IllegalArgumentException("max-chunk-radius must be in 1..8");
        }
        if (maxCropsPerPlayer < 1 || maxCropsPerPlayer > 4096) {
            throw new IllegalArgumentException("max-crops-per-player must be in 1..4096");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String id : cropIds) {
            if (id != null && !id.isBlank()) {
                normalized.add(id.trim().toLowerCase(Locale.ROOT));
            }
        }
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("crop-ids must contain at least one non-blank block id");
        }
        cropIds = Collections.unmodifiableSet(normalized);
    }

    public static Settings load(FileConfiguration config) {
        List<String> configuredIds = config.getStringList("crop-ids");
        Set<String> ids = new LinkedHashSet<>(configuredIds);
        return new Settings(
                config.getBoolean("enabled", false),
                ids,
                config.getDouble("near-distance", 16.0D),
                config.getDouble("far-distance", 20.0D),
                config.getInt("scan-interval-ticks", 20),
                config.getInt("hysteresis-interval-ticks", 5),
                config.getInt("max-chunk-radius", 4),
                config.getInt("max-crops-per-player", 256),
                config.getBoolean("debug", false)
        );
    }
}