package dev.skewlith.confighistory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import org.junit.jupiter.api.Test;

class MaskTest {
    private static String mask(String text) {
        List<String> lines = text.lines().toList();
        List<String> masked = Mask.lines(lines);
        assertEquals(lines.size(), masked.size());
        return String.join("\n", masked);
    }

    @Test
    void hidesEveryForm() {
        for (String text : List.of(
                "password: HIDE", "  bot-token: \"HIDE\"", "rcon.password=HIDE", "\"apiKey\": \"HIDE\",",
                "dbPass = HIDE", "db.pass: HIDE", "licenseKey: HIDE", "client_secret = 'HIDE' # x", "PASSWORD: HIDE",
                "# password: HIDE", "- token: HIDE", "mysql: {user: root, password: HIDE, port: 1}",
                "{\"a\":1,\"token\":\"HIDE\",\"b\":2}", "url: jdbc:mysql://h/db?user=a&password=HIDE",
                "uri: mongodb://admin:HIDE@host/db", "uri: redis://:a@HIDE@host", "discord: https://discord.com/api/webhooks/1/HIDE",
                "tokens:\n- HIDE\n- HIDE", "tokens:\n  - HIDE\n\n  - HIDE", "secret:\n  value: HIDE\n  other: HIDE",
                "private-key: |\n  HIDE\n  HIDE=", "password: >-\n  HIDE", "key = \"\"\"\nHIDE\nHIDE\n\"\"\"",
                "\"secrets\": [\n\"HIDE\",\n{\n\"a\": \"HIDE\"\n},\n\"HIDE\"\n]", "secret {\nvalue = HIDE\n}",
                "[secrets]\na = \"HIDE\"\nb = \"HIDE\"", "[[auth.tokens]]\na = \"HIDE\"",
                "cert: x\n-----BEGIN PRIVATE KEY-----\nHIDE\n-----END PRIVATE KEY-----",
                "secret:\n  a: HIDE\n# note\n  b: HIDE", "# secret:\n#   a: HIDE", "password: HIDE:HIDE=HIDE")) {
            String masked = mask(text);
            assertFalse(masked.contains("HIDE"), masked);
        }
    }

    @Test
    void keepsTheRest() {
        for (String text : List.of(
                "motd: Welcome", "max-players: 20", "bypass-limit: 5", "compass: true", "require-token: true",
                "password: ''", "url: https://example.com/a?b=c", "# Put your password here", "a:\n  b: 1")) {
            assertEquals(text, mask(text));
        }
        assertEquals("password: ***\nport: 1", mask("password: x\nport: 1"));
        assertEquals("secret:\n  ***\nport: 1", mask("secret:\n  a: x\nport: 1"));
        assertEquals("\"token\": {\n***\n***\n\"port\": 1", mask("\"token\": {\n\"a\": 1\n},\n\"port\": 1"));
        assertEquals("[token]\n***\n[db]\nport = 1", mask("[token]\na = 1\n[db]\nport = 1"));
    }
}
