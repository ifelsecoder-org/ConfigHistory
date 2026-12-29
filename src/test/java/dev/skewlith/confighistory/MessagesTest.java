package dev.skewlith.confighistory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class MessagesTest {
    private static YamlConfiguration load(String name) {
        return YamlConfiguration.loadConfiguration(
                new InputStreamReader(MessagesTest.class.getResourceAsStream(name), StandardCharsets.UTF_8));
    }

    private static Set<String> tags(String message) {
        Set<String> tags = new TreeSet<>();
        Pattern.compile("(?<!\\\\)<[a-z]+>").matcher(message).results().forEach(match -> tags.add(match.group()));
        return tags;
    }

    @Test
    void bothLanguagesHaveTheSameMessages() {
        YamlConfiguration english = load("/messages_en.yml");
        YamlConfiguration vietnamese = load("/messages_vi.yml");
        assertEquals(english.getKeys(true), vietnamese.getKeys(true));
        for (String key : english.getKeys(true)) {
            if (english.isString(key)) {
                assertEquals(tags(english.getString(key)), tags(vietnamese.getString(key)), key);
                String shown = MiniMessage.miniMessage().stripTags(vietnamese.getString(key));
                assertTrue(!key.equals("usage") || shown.contains("<số>"), shown);
                assertFalse(shown.contains("\\"), shown);
            }
        }
    }
}
