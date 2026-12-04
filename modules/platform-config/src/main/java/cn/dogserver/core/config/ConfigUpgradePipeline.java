package cn.dogserver.core.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Restored from baseline/rc14.jar (cn.dogserver.core.config.ConfigUpgradePipeline).
 *
 * <p>Applies contiguous schema steps to a clone of the caller's document; the caller's
 * instance is never mutated. Invalid step chains and downgrades are rejected with the exact
 * rc14 messages.</p>
 */
public final class ConfigUpgradePipeline {

    private final Map<Integer, ConfigUpgradeStep> steps;

    public ConfigUpgradePipeline(Collection<? extends ConfigUpgradeStep> steps) {
        Map<Integer, ConfigUpgradeStep> byVersion = new HashMap<>();
        for (ConfigUpgradeStep step : steps) {
            if (step.fromVersion() < 1 || step.toVersion() != step.fromVersion() + 1) {
                throw new IllegalArgumentException("迁移必须逐版本递增");
            }
            if (byVersion.putIfAbsent(step.fromVersion(), step) != null) {
                throw new IllegalArgumentException("重复迁移版本");
            }
        }
        this.steps = Map.copyOf(byVersion);
    }

    public YamlConfiguration upgrade(YamlConfiguration source, int targetVersion) throws Exception {
        YamlConfiguration working = ConfigurationDocument.cloneYaml(source);
        int currentVersion = working.getInt("schema-version", 1);
        if (currentVersion < 1 || targetVersion < currentVersion) {
            throw new IllegalArgumentException("禁止降级或无效配置版本");
        }
        while (currentVersion < targetVersion) {
            ConfigUpgradeStep step = this.steps.get(currentVersion);
            if (step == null) {
                throw new IllegalStateException("缺少配置升级步骤: " + currentVersion);
            }
            step.migrate(working);
            currentVersion = step.toVersion();
            working.set("schema-version", currentVersion);
        }
        return ConfigurationDocument.parse(working.saveToString());
    }
}