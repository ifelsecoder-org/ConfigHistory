package dev.skewlith.confighistory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class DiffTest {
    private static List<String> show(String before, String after) {
        return Diff.rows(before.lines().toList(), after.lines().toList()).stream()
                .map(row -> row.type() + "" + row.line() + " " + row.text()).toList();
    }

    @Test
    void showsLinesContextAndSection() {
        String before = "top: 1\nchat:\n  format:\n    a: 1\n    b: 2\n    c: 3\n    d: 4\n    e: 5\nend: 1\n";
        String after = before.replace("d: 4", "d: 40");
        assertEquals(List.of("@7 chat > format", " 5     b: 2", " 6     c: 3", "-7     d: 4", "+7     d: 40",
                " 8     e: 5", " 9 end: 1"), show(before, after));
        assertEquals("@9 ", show(before, before.replace("end: 1", "end: 2")).getFirst());
    }

    @Test
    void emptySides() {
        assertEquals(List.of(), show("a", "a"));
        assertEquals(List.of("@1 ", "+1 a"), show("", "a"));
        assertEquals(List.of("@1 ", "-1 a"), show("a", ""));
    }

    @Test
    void everyDiffRebuildsBothTexts() {
        Random random = new Random(1);
        for (int run = 0; run < 3000; run++) {
            List<String> before = random(random);
            List<String> after = random(random);
            List<Diff.Row> rows = Diff.rows(before, after);
            if (rows.stream().filter(row -> row.type() == '@').count() > 1
                    || Diff.count(rows, ' ') + Diff.count(rows, '-') < before.size()) {
                rows.stream().filter(row -> row.type() == '-')
                        .forEach(row -> assertEquals(before.get(row.line() - 1), row.text()));
                rows.stream().filter(row -> row.type() == '+' || row.type() == ' ')
                        .forEach(row -> assertEquals(after.get(row.line() - 1), row.text()));
                assertEquals(after.size() - before.size(), Diff.count(rows, '+') - Diff.count(rows, '-'));
                continue;
            }
            assertEquals(before, rows.stream().filter(row -> " -".indexOf(row.type()) >= 0).map(Diff.Row::text).toList());
            assertEquals(after, rows.stream().filter(row -> " +".indexOf(row.type()) >= 0).map(Diff.Row::text).toList());
        }
    }

    private static List<String> random(Random random) {
        List<String> lines = new ArrayList<>();
        for (int i = random.nextInt(12); i > 0; i--) {
            lines.add("line " + random.nextInt(4));
        }
        return lines;
    }

    @Test
    void hugeRewriteFallsBack() {
        List<String> before = IntStream.range(0, 9000).mapToObj(i -> "a" + i).toList();
        List<String> after = IntStream.range(0, 9000).mapToObj(i -> "b" + i).toList();
        List<Diff.Row> rows = Diff.rows(before, after);
        assertEquals(9000, Diff.count(rows, '-'));
        assertEquals(9000, Diff.count(rows, '+'));
    }

    @Test
    void secretsAreHiddenInDiffs() {
        String all = show("db:\n  password: old-hunter2\n  x: 1\n", "db:\n  password: new-hunter2\n  x: 2\n").toString();
        assertFalse(all.contains("hunter2"), all);
    }
}
