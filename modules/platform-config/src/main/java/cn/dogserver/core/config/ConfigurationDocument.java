package cn.dogserver.core.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Restored from baseline/rc14.jar (cn.dogserver.core.config.ConfigurationDocument).
 *
 * <p>Reads and rewrites one YAML document while preserving comments, header and footer and
 * replacing the file only through an atomic same-directory move. This is the configuration
 * data-format adapter of the platform layer; it performs no authentication, economy or
 * persistence migration work.</p>
 */
public final class ConfigurationDocument {

    private final Path file;
    private YamlConfiguration current;

    public ConfigurationDocument(Path path) throws IOException {
        this.file = path.toAbsolutePath().normalize();
        this.current = read(this.file);
    }

    public synchronized void reload() throws IOException {
        this.current = read(this.file);
    }

    public synchronized YamlConfiguration section(String path) {
        YamlConfiguration copy = new YamlConfiguration();
        ConfigurationSection source = path.isEmpty() ? this.current : this.current.getConfigurationSection(path);
        if (source != null) {
            copy(source, copy);
        }
        return copy;
    }

    public synchronized boolean replaceSection(String path, ConfigurationSection replacement) throws IOException {
        if (path.isBlank()) {
            throw new IllegalArgumentException("Section path must not be blank");
        }
        YamlConfiguration working = cloneYaml(this.current);
        ConfigurationSection existing = working.getConfigurationSection(path);
        if (existing != null && Objects.equals(existing.getValues(true), replacement.getValues(true))) {
            return false;
        }
        YamlConfiguration currentSection = section(path);
        YamlConfiguration replacementCopy = new YamlConfiguration();
        copy(replacement, replacementCopy);
        if (currentSection.saveToString().equals(replacementCopy.saveToString())) {
            return false;
        }
        List<String> comments = working.getComments(path);
        List<String> inlineComments = working.getInlineComments(path);
        working.set(path, null);
        copy(replacement, working.createSection(path));
        working.setComments(path, comments);
        working.setInlineComments(path, inlineComments);
        String serialized = working.saveToString();
        parse(serialized);
        writeAtomic(this.file, serialized);
        this.current = working;
        return true;
    }

    public static YamlConfiguration read(Path path) throws IOException {
        if (!Files.isRegularFile(path)) {
            throw new IOException("配置不存在: " + path.getFileName());
        }
        return parse(Files.readString(path, StandardCharsets.UTF_8));
    }

    public static YamlConfiguration parse(String text) throws IOException {
        YamlConfiguration configuration = new YamlConfiguration();
        try {
            configuration.loadFromString(text);
        } catch (InvalidConfigurationException invalid) {
            throw new IOException("YAML 格式无效，已保留原配置");
        }
        return configuration;
    }

    public static YamlConfiguration cloneYaml(ConfigurationSection source) {
        YamlConfiguration copy = new YamlConfiguration();
        copy(source, copy);
        if (source instanceof YamlConfiguration yaml) {
            copy.options().setHeader(yaml.options().getHeader());
            copy.options().setFooter(yaml.options().getFooter());
        }
        return copy;
    }

    public static void copy(ConfigurationSection source, ConfigurationSection target) {
        for (String key : source.getKeys(false)) {
            ConfigurationSection child = source.getConfigurationSection(key);
            if (child != null) {
                copy(child, target.createSection(key));
            } else {
                target.set(key, copyValue(source.get(key)));
            }
            target.setComments(key, source.getComments(key));
            target.setInlineComments(key, source.getInlineComments(key));
        }
    }

    private static Object copyValue(Object value) {
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object element : list) {
                copy.add(copyValue(element));
            }
            return copy;
        }
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> copy = new LinkedHashMap<>();
            map.forEach((key, nested) -> copy.put(key, copyValue(nested)));
            return copy;
        }
        return value;
    }

    public static void writeAtomic(Path path, String text) throws IOException {
        Path parent = path.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, ".core-write-", ".tmp");
        try {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            try {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                throw new IOException("目标文件系统不支持安全原子替换，原配置未改动", unsupported);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}