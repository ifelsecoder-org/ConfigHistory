package dev.skewlith.confighistory;

import dev.skewlith.confighistory.History.Version;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

final class HistoryCommand implements BasicCommand {
    private static final String RESTORE = "confighistory.restore";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final int MAX_LINE = 160;

    private final ConfigHistory plugin;
    private final History history;
    private final Messages messages;

    HistoryCommand(ConfigHistory plugin, History history, Messages messages) {
        this.plugin = plugin;
        this.history = history;
        this.messages = messages;
    }

    @Override
    public String permission() {
        return "confighistory.use";
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        String action = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        int number = args.length < 2 ? 0 : number(args[1]);
        boolean valid = switch (action) {
            case "list" -> true;
            case "diff" -> number > 0;
            case "restore" -> number > 0 && args.length == 2 && sender.hasPermission(RESTORE);
            default -> false;
        };
        if (!valid) {
            sender.sendMessage(messages.get("usage"));
            return;
        }
        plugin.getServer().getAsyncScheduler().runNow(plugin, task -> {
            try {
                switch (action) {
                    case "list" -> list(sender, Arrays.asList(args).subList(Math.min(1, args.length), args.length));
                    case "diff" -> diff(sender, number, args.length > 2 ? number(args[2]) : 1);
                    default -> restore(sender, number);
                }
            } catch (NoSuchElementException e) {
                sender.sendMessage(messages.get("unknown", text("id", number)));
            } catch (IOException e) {
                sender.sendMessage(messages.get("failed", text("reason", e)));
            }
        });
    }

    private void list(CommandSender sender, List<String> args) throws IOException {
        int page = args.isEmpty() ? 0 : number(args.getLast());
        String filter = String.join(" ", page > 0 ? args.subList(0, args.size() - 1) : args).toLowerCase(Locale.ROOT);
        if (page <= 1) {
            history.scan(History.When.RUNNING);
        }
        List<Version> found = new ArrayList<>();
        List<String> busy = new ArrayList<>();
        for (Version version : history.newestFirst()) {
            if (!filter.isEmpty()) {
                if (version.file().toLowerCase(Locale.ROOT).contains(filter)) {
                    found.add(version);
                }
            } else if (history.previous(version) != null && !busy.contains(version.file())) {
                found.add(version);
                if (history.busy(version.file())) {
                    busy.add(version.file());
                }
            }
        }
        if (found.isEmpty()) {
            sender.sendMessage(messages.get(filter.isEmpty() ? "list-empty" : "list-no-match",
                    text("files", history.watched()), text("filter", filter)));
            return;
        }
        int size = sender instanceof Player ? 10 : 50;
        int pages = pages(found.size(), size);
        page = Math.clamp(page, 1, pages);
        sender.sendMessage(messages.get("list-header", text("page", page), text("pages", pages),
                text("files", history.watched())));
        for (Version version : page(found, page, size)) {
            Version previous = history.previous(version);
            List<Diff.Row> rows = previous == null ? List.of() : Diff.rows(lines(previous), lines(version));
            sender.sendMessage(messages.get("list-row", text("id", version.id()), text("time", TIME.format(version.time())),
                            text("file", clean(version.file())), text("added", Diff.count(rows, '+')),
                            text("removed", Diff.count(rows, '-')), when(version))
                    .hoverEvent(messages.get("hover-diff"))
                    .clickEvent(ClickEvent.runCommand("/confighistory diff " + version.id())));
        }
        if (page < pages) {
            sender.sendMessage(next("/confighistory list " + (filter.isEmpty() ? "" : filter + " ") + (page + 1)));
        }
        sender.sendMessage(messages.get("list-hint"));
    }

    private void diff(CommandSender sender, int id, int page) throws IOException {
        Version version = find(id);
        Version previous = history.previous(version);
        List<Diff.Row> rows = Diff.rows(previous == null ? List.of() : lines(previous), lines(version));
        int size = sender instanceof Player ? 15 : 200;
        int pages = pages(rows.size(), size);
        page = Math.clamp(page, 1, pages);
        sender.sendMessage(messages.get("diff-header", text("id", id), text("file", clean(version.file())),
                text("time", TIME.format(version.time())), when(version), text("page", page), text("pages", pages)));
        if (previous == null) {
            sender.sendMessage(messages.get("diff-first"));
        } else if (rows.isEmpty()) {
            sender.sendMessage(messages.get("diff-same"));
        }
        for (Diff.Row row : page(rows, page, size)) {
            sender.sendMessage(switch (row.type()) {
                case '@' -> Component.text(("... " + clean(row.text())).strip(), NamedTextColor.AQUA);
                case '+' -> Component.text("+ " + row.line() + " | " + clean(row.text()), NamedTextColor.GREEN);
                case '-' -> Component.text("- " + row.line() + " | " + clean(row.text()), NamedTextColor.RED);
                default -> Component.text("  " + row.line() + " | " + clean(row.text()), NamedTextColor.GRAY);
            });
        }
        if (page < pages) {
            sender.sendMessage(next("/confighistory diff " + id + " " + (page + 1)));
        }
        if (sender.hasPermission(RESTORE)) {
            if (previous != null) {
                sender.sendMessage(restoreButton("restore-old", previous.id()));
            }
            sender.sendMessage(restoreButton("restore-new", id));
        }
    }

    private void restore(CommandSender sender, int id) throws IOException {
        Version version = find(id);
        Version undo = history.restore(id);
        if (undo == null) {
            sender.sendMessage(messages.get("unchanged", text("file", clean(version.file())), text("id", id)));
            return;
        }
        plugin.getComponentLogger().info("{} restored {} to version #{}. The content before that is version #{}.",
                sender.getName(), clean(version.file()), id, undo.id());
        sender.sendMessage(messages.get("restored", text("file", clean(version.file())), text("id", id)));
        sender.sendMessage(restoreButton("undo", undo.id()));
    }

    private Component restoreButton(String message, int id) {
        return messages.get(message, text("id", id))
                .clickEvent(ClickEvent.suggestCommand("/confighistory restore " + id));
    }

    private Component next(String command) {
        return messages.get("next-page").hoverEvent(Component.text(command)).clickEvent(ClickEvent.runCommand(command));
    }

    private Version find(int id) {
        Version version = history.get(id);
        if (version == null) {
            throw new NoSuchElementException();
        }
        return version;
    }

    private TagResolver when(Version version) {
        Component when = messages.get("when." + version.when().id());
        if (history.previous(version) == null) {
            when = when.append(Component.text(", ")).append(messages.get("first-version"));
        }
        if (version.deleted()) {
            when = when.append(Component.text(", ")).append(messages.get("deleted"));
        }
        return Placeholder.component("when", when);
    }

    private List<String> lines(Version version) throws IOException {
        byte[] content = history.read(version);
        return content == null ? List.of() : new String(content, StandardCharsets.UTF_8).lines().toList();
    }

    static String clean(String text) {
        String shown = text.replace("\t", "    ").replace("\u00A7", "\\u00A7").replaceAll("\\p{Cntrl}", "?");
        return shown.length() > MAX_LINE ? shown.substring(0, MAX_LINE) + "..." : shown;
    }

    private static TagResolver text(String key, Object value) {
        return Placeholder.unparsed(key, value.toString());
    }

    private static int pages(int count, int size) {
        return Math.max(1, (count + size - 1) / size);
    }

    private static <T> List<T> page(List<T> all, int page, int size) {
        return all.subList((page - 1) * size, Math.min(all.size(), page * size));
    }

    private static int number(String text) {
        try {
            return Math.max(0, Integer.parseInt(text.startsWith("#") ? text.substring(1) : text));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        boolean canRestore = source.getSender().hasPermission(RESTORE);
        if (args.length <= 1) {
            String typed = args.length == 0 ? "" : args[0];
            return List.of("list", "diff", "restore").stream()
                    .filter(name -> name.startsWith(typed) && (canRestore || !name.equals("restore"))).toList();
        }
        if (args.length > 2) {
            return List.of();
        }
        String typed = args[1].toLowerCase(Locale.ROOT);
        return switch (args[0]) {
            case "list" -> history.newestFirst().stream().map(Version::file).distinct()
                    .filter(file -> file.toLowerCase(Locale.ROOT).contains(typed)).limit(50).toList();
            case "diff", "restore" -> history.newestFirst().stream().map(version -> String.valueOf(version.id()))
                    .filter(id -> id.startsWith(typed)).limit(20).toList();
            default -> List.of();
        };
    }
}
