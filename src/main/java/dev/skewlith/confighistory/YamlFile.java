package dev.skewlith.confighistory;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

final class YamlFile {
    private YamlFile() {
    }

    static YamlConfiguration load(Path folder, String name, ComponentLogger logger) throws IOException {
        YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                new InputStreamReader(resource(name), StandardCharsets.UTF_8));
        Path file = folder.resolve(name);
        if (!Files.exists(file)) {
            Files.createDirectories(folder);
            try (InputStream in = resource(name)) {
                Files.copy(in, file);
            }
            return defaults;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            logger.error("Cannot read {}, using defaults: {}", name, e.getMessage());
            return defaults;
        }
        boolean changed = false;
        for (String key : defaults.getKeys(true)) {
            if (!yaml.contains(key) && !defaults.isConfigurationSection(key)) {
                yaml.set(key, defaults.get(key));
                yaml.setComments(key, defaults.getComments(key));
                changed = true;
            }
        }
        if (changed) {
            try {
                yaml.save(file.toFile());
            } catch (IOException e) {
                logger.warn("Cannot save {}: {}", name, e.getMessage());
            }
        }
        return yaml;
    }

    private static InputStream resource(String name) {
        return YamlFile.class.getResourceAsStream("/" + name);
    }
}
