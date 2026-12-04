package cn.dogserver.core.config;

import org.bukkit.configuration.file.YamlConfiguration;

/**
 * One schema upgrade step. Restored from baseline/rc14.jar, where the interface is
 * exactly this single method set.
 */
public interface ConfigUpgradeStep {

    int fromVersion();

    int toVersion();

    void migrate(YamlConfiguration configuration) throws Exception;
}