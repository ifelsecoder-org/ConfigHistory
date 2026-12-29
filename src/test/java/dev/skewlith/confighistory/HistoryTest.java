package dev.skewlith.confighistory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.skewlith.confighistory.History.Version;
import dev.skewlith.confighistory.History.When;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class HistoryTest {
    private static final String CONFIG = "plugins/Foo/config.yml";

    @TempDir
    Path temp;
    private Path root;
    private int clock = 100_000;

    @BeforeEach
    void folder() throws IOException {
        root = Files.createDirectory(temp.resolve("server"));
    }

    private History open(int keep, int maxChanges) throws IOException {
        return new History(root, root.resolve("plugins/ConfigHistory/history"),
                new History.Settings(keep, 90, 1024, maxChanges, List.of("**/playerdata/**", "plugins/Foo/skip-*")),
                LoggerFactory.getLogger("test"));
    }

    private void write(String file, String content) throws IOException {
        Path path = root.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
        Files.setLastModifiedTime(path, FileTime.fromMillis(System.currentTimeMillis() - (clock -= 10)));
    }

    private String text(String file) throws IOException {
        return Files.readString(root.resolve(file));
    }

    private static List<String> files(History history) {
        return history.newestFirst().stream().map(Version::file).sorted().toList();
    }

    @Test
    void restoreThenUndo() throws IOException {
        History history = open(50, 12);
        write(CONFIG, "a: 1\n");
        history.scan(When.BETWEEN_RUNS);
        write(CONFIG, "a: 2\n");
        history.scan(When.RUNNING);
        write(CONFIG, "a: 3 # never scanned\n");
        Files.setPosixFilePermissions(root.resolve(CONFIG), PosixFilePermissions.fromString("rw-r--r--"));

        Version undo = history.restore(1);
        assertEquals("a: 1\n", text(CONFIG));
        assertEquals("rw-r--r--", PosixFilePermissions.toString(Files.getPosixFilePermissions(root.resolve(CONFIG))));
        assertNull(history.restore(1), "nothing left to do");
        history.restore(undo.id());
        assertEquals("a: 3 # never scanned\n", text(CONFIG));
        try (Stream<Path> left = Files.list(root.resolve("plugins/Foo"))) {
            assertEquals(1, left.count(), "no temporary file is left");
        }
        int versions = history.newestFirst().size();
        History reopened = open(50, 12);
        reopened.scan(When.BETWEEN_RUNS);
        assertEquals(versions, reopened.newestFirst().size());
    }

    @Test
    void undoSurvivesTheSmallestLimit() throws IOException {
        History history = open(2, 12);
        for (int i = 1; i <= 3; i++) {
            write(CONFIG, "a: " + i);
            history.scan(When.RUNNING);
        }
        Version undo = history.restore(2);
        assertEquals("a: 2", text(CONFIG));
        history.restore(undo.id());
        assertEquals("a: 3", text(CONFIG));
        assertEquals(2, history.newestFirst().size());
    }

    @Test
    void deletedFileCanBeRestoredAndDeletedAgain() throws IOException {
        History history = open(50, 12);
        write(CONFIG, "a: 1");
        history.scan(When.RUNNING);
        Files.delete(root.resolve(CONFIG));
        Files.delete(root.resolve("plugins/Foo"));
        history.scan(When.RUNNING);
        Version deletion = history.newestFirst().iterator().next();
        assertTrue(deletion.deleted());
        assertEquals(deletion, history.restore(1));
        assertEquals("a: 1", text(CONFIG));
        history.restore(deletion.id());
        assertFalse(Files.exists(root.resolve(CONFIG)));
    }

    @Test
    void recordsOnlyConfigFiles() throws IOException {
        write("server.properties", "a=1");
        write("config/paper-global.yml", "a: 1");
        write(CONFIG, "a: 1");
        write("plugins/Foo/lang/en.JSON", "{}");
        for (String ignored : List.of("ops.json", "start.sh", "config/deep/a.yml", "plugins/Foo/data.db",
                "plugins/Foo/playerdata/x/a.yml", "plugins/Foo/skip-me.yml",
                "plugins/ConfigHistory/history/note.txt")) {
            write(ignored, "a: 1");
        }
        write("plugins/Foo/big.yml", "x".repeat(1025));
        write("plugins/Foo/binary.txt", "a\0b");
        History history = open(50, 12);
        history.scan(When.BETWEEN_RUNS);
        assertEquals(List.of("config/paper-global.yml", CONFIG, "plugins/Foo/lang/en.JSON", "server.properties"),
                files(history));
    }

    @Test
    void linksAreNotFollowed() throws IOException {
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Files.writeString(outside.resolve("config.yml"), "outside");
        write(CONFIG, "inside");
        Files.createSymbolicLink(root.resolve("plugins/Linked"), outside);
        Files.createSymbolicLink(root.resolve("plugins/Foo/link.yml"), outside.resolve("config.yml"));
        History history = open(50, 12);
        history.scan(When.BETWEEN_RUNS);
        assertEquals(List.of(CONFIG), files(history));

        Files.delete(root.resolve("plugins/Foo/link.yml"));
        Files.delete(root.resolve(CONFIG));
        Files.delete(root.resolve("plugins/Foo"));
        Files.createSymbolicLink(root.resolve("plugins/Foo"), outside);
        assertThrows(IOException.class, () -> history.restore(1));
        assertEquals("outside", Files.readString(outside.resolve("config.yml")));
    }

    @Test
    void refusesPathsOutside() throws IOException {
        History history = open(50, 12);
        for (String bad : List.of("../server.properties", "plugins/../../a.yml", "/etc/a.yml", "ops.json",
                "plugins/Foo.jar", "plugins/../start.sh")) {
            assertThrows(IOException.class, () -> history.safe(bad), bad);
        }
        assertEquals(root.toRealPath().resolve(CONFIG), history.safe(CONFIG));
    }

    @Test
    void historyIsReadableByTheOwnerOnly() throws IOException {
        History history = open(50, 12);
        write(CONFIG, "password: x");
        history.scan(When.RUNNING);
        Path stored = history.get(1).stored();
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(stored)));
        assertEquals("rwx------", PosixFilePermissions.toString(
                Files.getPosixFilePermissions(root.resolve("plugins/ConfigHistory/history"))));
    }

    @Test
    void busyFilesPauseWhileRunningOnly() throws IOException {
        History history = open(50, 3);
        for (int i = 0; i < 10; i++) {
            write(CONFIG, "a: " + i);
            history.scan(When.RUNNING);
        }
        assertEquals(3, history.newestFirst().size());
        history.scan(When.SHUTDOWN);
        assertEquals("a: 9", new String(history.read(history.get(4))));
    }

    @Test
    void ignoresTheDateInPropertiesFiles() throws IOException {
        History history = open(50, 12);
        write("server.properties", "#Minecraft server properties\n#Fri Dec 25 14:02:11 CET 2026\npvp=true\n");
        history.scan(When.RUNNING);
        write("server.properties", "#Minecraft server properties\n#Sat Dec 26 09:00:00 CET 2026\npvp=true\n");
        history.scan(When.RUNNING);
        assertEquals(1, history.newestFirst().size());
        write("server.properties", "#Minecraft server properties\n#Sat Dec 26 09:00:00 CET 2026\npvp=false\n");
        history.scan(When.RUNNING);
        assertEquals(2, history.newestFirst().size());
    }

    @Test
    void pruning() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 25, 12, 0);
        List<Version> versions = Stream.of(400, 300, 100, 10, 0)
                .map(days -> new Version(1000 - days, now.minusDays(days), When.RUNNING, CONFIG, false, null)).toList();
        assertEquals(versions.subList(0, 2), History.expired(versions, 50, 90, now));
        assertEquals(versions.subList(0, 3), History.expired(versions, 2, 0, now));
        assertEquals(List.of(), History.expired(versions, 50, 0, now));
        assertEquals(List.of(), History.expired(versions.subList(0, 1), 2, 90, now));
    }
}
