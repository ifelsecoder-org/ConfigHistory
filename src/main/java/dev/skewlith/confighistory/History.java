package dev.skewlith.confighistory;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;

final class History {
    enum When {
        BETWEEN_RUNS, STARTUP, RUNNING, SHUTDOWN, RESTORE;

        String id() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    record Settings(int keepVersions, int keepDays, long maxBytes, int maxChangesPerDay, List<String> exclude) {
    }

    record Version(int id, LocalDateTime time, When when, String file, boolean deleted, Path stored) {
    }

    record Stamp(long modified, long size) {
    }

    private static final Set<String> SERVER_FILES =
            Set.of("server.properties", "bukkit.yml", "spigot.yml", "commands.yml");
    private static final Pattern TRACKED = Pattern.compile(
            "config/[^/]+\\.yml|plugins/.+\\.(yml|yaml|json|conf|toml|properties|txt)", Pattern.CASE_INSENSITIVE);
    private static final Pattern STORED =
            Pattern.compile("(\\d{6,9})_(\\d{4}-\\d\\d-\\d\\d_\\d\\d-\\d\\d-\\d\\d)_([a-z-]+)\\.\\w+");
    private static final Pattern PROPERTIES_DATE =
            Pattern.compile("(?m)^#\\w{3} \\w{3} \\d\\d \\d\\d:\\d\\d:\\d\\d .*\\d{4}\\R");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final long SETTLE = 2000;

    private final Path root;
    private final Path store;
    private final Settings settings;
    private final Logger logger;
    private final List<PathMatcher> excluded = new ArrayList<>();
    private final Map<String, List<Version>> byFile = new TreeMap<>();
    private final ConcurrentSkipListMap<Integer, Version> byId = new ConcurrentSkipListMap<>();
    private final Map<String, Stamp> stamps = new HashMap<>();
    private final Set<String> warned = new HashSet<>();
    private volatile int watched;

    History(Path root, Path store, Settings settings, Logger logger) throws IOException {
        this.root = root.toRealPath();
        Files.createDirectories(store);
        this.store = store.toRealPath();
        this.settings = settings;
        this.logger = logger;
        if (posix(this.store)) {
            Files.setPosixFilePermissions(this.store, PosixFilePermissions.fromString("rwx------"));
        }
        for (String glob : settings.exclude()) {
            try {
                excluded.add(FileSystems.getDefault().getPathMatcher("glob:" + glob));
            } catch (IllegalArgumentException e) {
                logger.warn("Ignoring the exclude rule {}: {}", glob, e.getMessage());
            }
        }
        List<Path> files;
        try (Stream<Path> walk = Files.walk(this.store)) {
            files = walk.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).toList();
        }
        for (Path path : files) {
            Matcher name = STORED.matcher(path.getFileName().toString());
            if (!name.matches()) {
                continue;
            }
            try {
                String file = this.store.relativize(path.getParent()).toString().replace('\\', '/');
                index(new Version(Integer.parseInt(name.group(1)), LocalDateTime.parse(name.group(2), TIME),
                        When.valueOf(name.group(3).toUpperCase(Locale.ROOT).replace('-', '_')), file,
                        path.toString().endsWith(".deleted"), path));
            } catch (IllegalArgumentException | java.time.DateTimeException e) {
                logger.warn("Ignoring {}: {}", path, e.getMessage());
            }
        }
        byFile.values().forEach(versions -> versions.sort(Comparator.comparingInt(Version::id)));
    }

    int watched() {
        return watched;
    }

    Collection<Version> newestFirst() {
        return byId.descendingMap().values();
    }

    Version get(int id) {
        return byId.get(id);
    }

    synchronized Version previous(Version version) {
        List<Version> versions = byFile.getOrDefault(version.file(), List.of());
        int index = versions.indexOf(version);
        return index > 0 ? versions.get(index - 1) : null;
    }

    byte[] read(Version version) throws IOException {
        return version.deleted() ? null : Files.readAllBytes(version.stored());
    }

    synchronized boolean busy(String file) {
        LocalDateTime since = LocalDateTime.now().minusDays(1);
        return byFile.getOrDefault(file, List.of()).stream()
                .filter(version -> version.when() == When.RUNNING && version.time().isAfter(since))
                .count() >= settings.maxChangesPerDay();
    }

    synchronized void scan(When when) {
        Set<String> seen = new HashSet<>();
        for (String name : SERVER_FILES) {
            walk(root.resolve(name), 0, when, seen);
        }
        walk(root.resolve("config"), 1, when, seen);
        walk(root.resolve("plugins"), Integer.MAX_VALUE, when, seen);
        watched = seen.size();
        for (List<Version> versions : List.copyOf(byFile.values())) {
            String file = versions.getLast().file();
            if (!versions.getLast().deleted() && !seen.contains(file)
                    && Files.notExists(root.resolve(file), LinkOption.NOFOLLOW_LINKS)) {
                attempt(file, () -> add(file, null, when, false));
            }
            attempt(file, () -> prune(file));
        }
    }

    private void walk(Path start, int depth, When when, Set<String> seen) {
        if (Files.notExists(start, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            Files.walkFileTree(start, EnumSet.noneOf(java.nio.file.FileVisitOption.class), depth,
                    new SimpleFileVisitor<>() {
                        @Override
                        public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) {
                            return folder.equals(store) || excluded(folder.resolve("any/file"))
                                    ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) {
                            String file = root.relativize(path).toString().replace('\\', '/');
                            if (attributes.isRegularFile() && tracked(file) && !excluded(path)
                                    && attributes.size() <= settings.maxBytes()) {
                                seen.add(file);
                                attempt(file, () -> check(file, path, attributes, when));
                            }
                            return FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult visitFileFailed(Path path, IOException e) {
                            attempt(root.relativize(path).toString(), () -> {
                                throw e;
                            });
                            return FileVisitResult.CONTINUE;
                        }
                    });
        } catch (IOException e) {
            logger.warn("Cannot read {}: {}", start, e.toString());
        }
    }

    private void check(String file, Path path, BasicFileAttributes attributes, When when) throws IOException {
        Stamp stamp = new Stamp(attributes.lastModifiedTime().toMillis(), attributes.size());
        if (stamp.equals(stamps.get(file))) {
            return;
        }
        long age = System.currentTimeMillis() - stamp.modified();
        boolean settled = age < 0 || age >= SETTLE;
        if (when == When.RUNNING && (!settled || busy(file))) {
            return;
        }
        byte[] content = Files.readAllBytes(path);
        Version latest = latest(file);
        if (latest == null || latest.deleted() || !sameConfig(file, read(latest), content)) {
            for (byte b : content) {
                if (b == 0) {
                    return;
                }
            }
            add(file, content, when, false);
            if (when == When.RUNNING && busy(file)) {
                logger.info("{} changed {} times in 24 hours. Until that slows down it is only recorded at startup"
                        + " and shutdown. If it is data, add it to exclude in config.yml.",
                        file, settings.maxChangesPerDay());
            }
        }
        if (age >= SETTLE) {
            stamps.put(file, stamp);
        }
    }

    synchronized Version restore(int id) throws IOException {
        Version target = byId.get(id);
        if (target == null) {
            throw new NoSuchElementException();
        }
        String file = target.file();
        Path path = safe(file);
        byte[] wanted = read(target);
        byte[] current = Files.exists(path, LinkOption.NOFOLLOW_LINKS) ? Files.readAllBytes(path) : null;
        if (Arrays.equals(wanted, current)) {
            return null;
        }
        Version undo = latest(file);
        if (!Arrays.equals(read(undo), current)) {
            undo = add(file, current, When.RUNNING, true);
        }
        if (wanted == null) {
            Files.delete(path);
        } else {
            Files.createDirectories(path.getParent());
            Set<PosixFilePermission> permissions =
                    current != null && posix(path) ? Files.getPosixFilePermissions(path) : null;
            write(path, wanted, permissions, true);
        }
        stamps.remove(file);
        try {
            add(file, wanted, When.RESTORE, true);
        } catch (IOException e) {
            logger.warn("Cannot record the restored {}: {}", file, e.toString());
        }
        attempt(file, () -> prune(file));
        return undo;
    }

    Path safe(String file) throws IOException {
        Path path = root.resolve(file).normalize();
        if (!path.startsWith(root) || !tracked(root.relativize(path).toString().replace('\\', '/'))) {
            throw new IOException(file + " is not a config file in the server folder");
        }
        for (Path part = path; !part.equals(root); part = part.getParent()) {
            if (Files.isSymbolicLink(part)) {
                throw new IOException(file + " leads through a symbolic link");
            }
        }
        if (Files.exists(path) && !Files.isRegularFile(path)) {
            throw new IOException(file + " is not a file");
        }
        return path;
    }

    static boolean tracked(String file) {
        return SERVER_FILES.contains(file) || TRACKED.matcher(file).matches();
    }

    static List<Version> expired(List<Version> versions, int keepVersions, int keepDays, LocalDateTime now) {
        List<Version> expired = new ArrayList<>();
        for (int i = 0; i < versions.size() - 1; i++) {
            if (i < versions.size() - keepVersions
                    || keepDays > 0 && versions.get(i + 1).time().isBefore(now.minusDays(keepDays))) {
                expired.add(versions.get(i));
            }
        }
        return expired;
    }

    private void prune(String file) throws IOException {
        List<Version> versions = byFile.get(file);
        for (Version version : expired(versions, settings.keepVersions(), settings.keepDays(), LocalDateTime.now())) {
            Files.deleteIfExists(version.stored());
            versions.remove(version);
            byId.remove(version.id());
        }
    }

    private Version add(String file, byte[] content, When when, boolean sync) throws IOException {
        int id = byId.isEmpty() ? 1 : byId.lastKey() + 1;
        LocalDateTime time = LocalDateTime.now().withNano(0);
        String extension = content == null ? ".deleted" : file.substring(file.lastIndexOf('.'));
        Path folder = Files.createDirectories(store.resolve(file));
        Path stored = folder.resolve("%06d_%s_%s%s".formatted(id, TIME.format(time), when.id(), extension));
        write(stored, content == null ? new byte[0] : content, null, sync);
        Version version = new Version(id, time, when, file, content == null, stored);
        index(version);
        return version;
    }

    private void index(Version version) {
        byFile.computeIfAbsent(version.file(), key -> new ArrayList<>()).add(version);
        byId.put(version.id(), version);
    }

    private Version latest(String file) {
        List<Version> versions = byFile.get(file);
        return versions == null ? null : versions.getLast();
    }

    private static void write(Path path, byte[] content, Set<PosixFilePermission> permissions, boolean sync)
            throws IOException {
        Path temporary = Files.createTempFile(path.getParent(), ".confighistory", ".tmp");
        try {
            Files.write(temporary, content);
            if (permissions != null) {
                Files.setPosixFilePermissions(temporary, permissions);
            }
            if (sync) {
                try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                    channel.force(true);
                }
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static boolean sameConfig(String file, byte[] a, byte[] b) {
        return Arrays.equals(a, b)
                || file.endsWith(".properties") && withoutDate(a).equals(withoutDate(b));
    }

    private static String withoutDate(byte[] content) {
        return PROPERTIES_DATE.matcher(new String(content, StandardCharsets.ISO_8859_1)).replaceFirst("");
    }

    private boolean excluded(Path path) {
        Path relative = root.relativize(path);
        return excluded.stream().anyMatch(matcher -> matcher.matches(relative));
    }

    private static boolean posix(Path path) throws IOException {
        return Files.getFileStore(path).supportsFileAttributeView("posix");
    }

    private interface Action {
        void run() throws IOException;
    }

    private void attempt(String file, Action action) {
        try {
            action.run();
        } catch (IOException e) {
            if (warned.add(file)) {
                logger.warn("Cannot record {}: {}", file, e.toString());
            }
        }
    }
}
