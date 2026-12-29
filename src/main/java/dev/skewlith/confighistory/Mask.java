package dev.skewlith.confighistory;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Mask {
    static final String HIDDEN = "***";

    private static final String WORD = "(?:(?i:password|passwd|passphrase|passcode|pwd|token|secret|key|credential"
            + "|webhook|authorization|(?<![a-z])pass(?![a-z]))|(?<=[a-z])Pass(?![a-z]))";
    private static final Pattern NAME = Pattern.compile(WORD);
    private static final Pattern KEY = Pattern.compile(WORD + "[^:={]*([:={])");
    private static final Pattern HARMLESS = Pattern.compile("(?i)(true|false|null|~|''|\"\"|\\{}|\\[])?\\s*,?");
    private static final Pattern URL_LOGIN = Pattern.compile("://[^\\s\"']*@");
    private static final Pattern WEBHOOK = Pattern.compile("(?i)(/webhooks?/)[^\\s\"']+");
    private static final Pattern SECTION = Pattern.compile("\\[+[^\\[\\]:,]+]+\\s*(#.*)?");

    private Mask() {
    }

    static List<String> lines(List<String> lines) {
        List<String> masked = new ArrayList<>(lines.size());
        String quote = null;
        int depth = 0;
        int block = -1;
        boolean blockList = false;
        boolean section = false;
        boolean pem = false;
        for (String line : lines) {
            String text = line.strip();
            int indent = indent(line);
            boolean comment = text.startsWith("#") || text.startsWith("//");
            boolean hide = false;
            if (text.contains("-----BEGIN")) {
                pem = true;
            }
            if (pem) {
                hide = true;
                pem = !text.contains("-----END");
            } else if (quote != null) {
                hide = true;
                quote = text.contains(quote) ? null : quote;
            } else if (depth > 0) {
                hide = true;
                depth += opens(text) - (text.startsWith("}") || text.startsWith("]") ? 1 : 0);
            } else if (text.isEmpty()) {
                masked.add(line);
                continue;
            } else if (block >= 0 && (indent > block || indent == block && blockList && text.startsWith("-"))) {
                hide = true;
            } else if (SECTION.matcher(text).matches()) {
                block = -1;
                section = NAME.matcher(text).find();
            } else if (section && !comment) {
                hide = true;
            } else if (!comment) {
                block = -1;
            }
            if (hide) {
                masked.add(line.substring(0, line.length() - line.stripLeading().length()) + HIDDEN);
                continue;
            }
            Matcher key = KEY.matcher(line);
            if (!key.find()) {
                masked.add(clean(line));
                continue;
            }
            String value = line.substring(key.end()).strip();
            String opened = key.group(1).equals("{") ? "{" + value : value;
            if (block < 0) {
                block = indent;
                blockList = value.isEmpty() || value.startsWith("#");
            }
            if (!comment) {
                depth = opens(opened);
                for (String mark : List.of("\"\"\"", "'''")) {
                    int at = value.indexOf(mark);
                    if (at >= 0 && value.indexOf(mark, at + 3) < 0) {
                        quote = mark;
                    }
                }
            }
            boolean harmless = HARMLESS.matcher(value).matches() || value.equals("{") || value.equals("[");
            masked.add(harmless ? clean(line) : clean(line.substring(0, key.end())) + " " + HIDDEN);
        }
        return masked;
    }

    private static String clean(String line) {
        String text = URL_LOGIN.matcher(line).replaceAll("://" + HIDDEN + "@");
        return WEBHOOK.matcher(text).replaceAll("$1" + HIDDEN);
    }

    private static int opens(String text) {
        return text.endsWith("{") || text.endsWith("[") ? 1 : 0;
    }

    private static int indent(String line) {
        int i = 0;
        while (i < line.length() && (Character.isWhitespace(line.charAt(i)) || line.charAt(i) == '#')) {
            i++;
        }
        return i;
    }
}
