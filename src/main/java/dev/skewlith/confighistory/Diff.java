package dev.skewlith.confighistory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class Diff {
    record Row(char type, int line, String text) {
    }

    private record Step(char type, int oldLine, int newLine) {
        int line() {
            return type == '-' ? oldLine : newLine;
        }
    }

    private static final int CONTEXT = 2;
    private static final int MAX_EDITS = 2000;

    private Diff() {
    }

    static List<Row> rows(List<String> before, List<String> after) {
        List<Step> steps = steps(before, after);
        List<String> shownBefore = Mask.lines(before);
        List<String> shownAfter = Mask.lines(after);
        boolean[] visible = new boolean[steps.size()];
        for (int i = 0; i < visible.length; i++) {
            if (steps.get(i).type() != ' ') {
                Arrays.fill(visible, Math.max(0, i - CONTEXT), Math.min(visible.length, i + CONTEXT + 1), true);
            }
        }
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < visible.length; i++) {
            if (!visible[i]) {
                continue;
            }
            if (i == 0 || !visible[i - 1]) {
                int changed = i;
                while (steps.get(changed).type() == ' ') {
                    changed++;
                }
                Step first = steps.get(changed);
                rows.add(new Row('@', first.line() + 1,
                        sections(first.type() == '-' ? shownBefore : shownAfter, first.line())));
            }
            Step step = steps.get(i);
            rows.add(new Row(step.type(), step.line() + 1,
                    (step.type() == '-' ? shownBefore : shownAfter).get(step.line())));
        }
        return rows;
    }

    static int count(List<Row> rows, char type) {
        return (int) rows.stream().filter(row -> row.type() == type).count();
    }

    private static String sections(List<String> lines, int line) {
        String path = "";
        int indent = indent(lines.get(line));
        for (int i = line - 1; i >= 0 && indent > 0; i--) {
            String text = lines.get(i).strip();
            if (text.isEmpty() || text.startsWith("#") || text.startsWith("//") || indent(lines.get(i)) >= indent) {
                continue;
            }
            indent = indent(lines.get(i));
            String key = text.split("[:={]", 2)[0].replace("\"", "").strip();
            if (!key.isEmpty()) {
                path = path.isEmpty() ? key : key + " > " + path;
            }
        }
        return path;
    }

    private static int indent(String line) {
        return line.length() - line.stripLeading().length();
    }

    private static List<Step> steps(List<String> a, List<String> b) {
        int start = 0;
        int endA = a.size();
        int endB = b.size();
        while (start < endA && start < endB && a.get(start).equals(b.get(start))) {
            start++;
        }
        while (endA > start && endB > start && a.get(endA - 1).equals(b.get(endB - 1))) {
            endA--;
            endB--;
        }
        List<Step> steps = new ArrayList<>();
        for (int i = 0; i < start; i++) {
            steps.add(new Step(' ', i, i));
        }
        steps.addAll(middle(a.subList(start, endA), b.subList(start, endB), start));
        for (int i = 0; i < a.size() - endA; i++) {
            steps.add(new Step(' ', endA + i, endB + i));
        }
        return steps;
    }

    private static List<Step> middle(List<String> a, List<String> b, int offset) {
        int n = a.size();
        int m = b.size();
        int max = Math.min(n + m, MAX_EDITS);
        int zero = max + 1;
        int[] reach = new int[2 * max + 3];
        List<int[]> trace = new ArrayList<>();
        for (int d = 0; d <= max; d++) {
            trace.add(Arrays.copyOfRange(reach, zero - d - 1, zero + d + 2));
            for (int k = -d; k <= d; k += 2) {
                int x = k == -d || k != d && reach[zero + k - 1] < reach[zero + k + 1]
                        ? reach[zero + k + 1] : reach[zero + k - 1] + 1;
                while (x < n && x - k < m && a.get(x).equals(b.get(x - k))) {
                    x++;
                }
                reach[zero + k] = x;
                if (x >= n && x - k >= m) {
                    return backtrack(trace, n, m, offset);
                }
            }
        }
        List<Step> steps = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            steps.add(new Step('-', offset + i, offset));
        }
        for (int i = 0; i < m; i++) {
            steps.add(new Step('+', offset + n, offset + i));
        }
        return steps;
    }

    private static List<Step> backtrack(List<int[]> trace, int x, int y, int offset) {
        List<Step> steps = new ArrayList<>();
        for (int d = trace.size() - 1; d >= 0; d--) {
            int[] reach = trace.get(d);
            int zero = d + 1;
            int k = x - y;
            int from = k == -d || k != d && reach[zero + k - 1] < reach[zero + k + 1] ? k + 1 : k - 1;
            int fromX = d == 0 ? 0 : reach[zero + from];
            int fromY = d == 0 ? 0 : fromX - from;
            while (x > fromX && y > fromY) {
                steps.add(new Step(' ', offset + --x, offset + --y));
            }
            if (d > 0) {
                steps.add(new Step(x == fromX ? '+' : '-', offset + fromX, offset + fromY));
                x = fromX;
                y = fromY;
            }
        }
        return steps.reversed();
    }
}
