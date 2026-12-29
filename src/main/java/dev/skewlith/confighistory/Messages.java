package dev.skewlith.confighistory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.file.YamlConfiguration;

final class Messages {
    private final YamlConfiguration yaml;

    Messages(Path folder, String language, ComponentLogger logger) throws IOException {
        yaml = YamlFile.load(folder, "vi".equalsIgnoreCase(language) ? "messages_vi.yml" : "messages_en.yml", logger);
    }

    Component get(String key, TagResolver... placeholders) {
        return MiniMessage.miniMessage().deserialize(Objects.requireNonNull(yaml.getString(key), key), placeholders);
    }
}
