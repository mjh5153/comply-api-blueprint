package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** CFR paragraph designators: reading them (rules R9, R10) and placing them in the paragraph tree (NORM-08). */
@Implements({"NORM-08"})
public final class EcfrDesignators {
    public static final int ALPHA = 1;
    public static final int NUMERIC = 2;
    public static final int ROMAN = 3;
    public static final int UPPER = 4;
    public static final int ITALIC_NUMERIC = 5;
    public static final int ITALIC_ROMAN = 6;

    private static final String TOKEN = "([a-z]{1,4}|[A-Z]{1,2}|[0-9]{1,3})";
    private static final Pattern LEADING = Pattern.compile("^\\(" + TOKEN + "\\)");
    private static final Pattern EMBEDDED = Pattern.compile("^(.{1,200}?)(?:—|:)\\s?\\(" + TOKEN + "\\)\\s+(.+)$",
            Pattern.DOTALL);
    private static final Pattern DIGITS = Pattern.compile("^[0-9]+$");
    private static final Pattern UPPERS = Pattern.compile("^[A-Z]+$");
    private static final Pattern ROMANS = Pattern.compile("^[ivxl]+$");

    private EcfrDesignators() {
    }

    public record Leading(List<String> tokens, String rest) {
        public Leading {
            tokens = List.copyOf(tokens);
        }
    }

    public record Embedded(String head, String token, String tail) {
    }

    public record Entry(String token, int level, String locator) {
    }

    public record Placement(int level, Entry parent) {
    }

    public static Leading leading(String text) {
        List<String> tokens = new ArrayList<>();
        String rest = text;
        Matcher matcher = LEADING.matcher(rest);
        while (matcher.find()) {
            tokens.add(matcher.group(1));
            rest = rest.substring(matcher.end());
            matcher = LEADING.matcher(rest);
        }
        return new Leading(tokens, tokens.isEmpty() ? text : rest.strip());
    }

    public static Optional<Embedded> embedded(String text) {
        Matcher matcher = EMBEDDED.matcher(text);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new Embedded(matcher.group(1).strip(), matcher.group(2), matcher.group(3).strip()));
    }

    /** The open designators of one section or definition, deepest last. */
    public static final class Path {
        private final Deque<Entry> stack = new ArrayDeque<>();

        public int levelOf(String token) {
            Entry top = stack.peek();
            if (DIGITS.matcher(token).matches()) {
                boolean firstUnderUpper = top != null && top.level() == UPPER && token.equals("1");
                return firstUnderUpper || isOpen(ITALIC_NUMERIC) ? ITALIC_NUMERIC : NUMERIC;
            }
            if (UPPERS.matcher(token).matches()) {
                return UPPER;
            }
            if (ROMANS.matcher(token).matches() && deepest() >= NUMERIC && !token.equals(nextLetter())) {
                return isOpen(ITALIC_NUMERIC) ? ITALIC_ROMAN : ROMAN;
            }
            return ALPHA;
        }

        /** Closes every open designator at the token's level or deeper and returns where the token goes. */
        public Placement place(String token) {
            int level = levelOf(token);
            while (!stack.isEmpty() && stack.peek().level() >= level) {
                stack.pop();
            }
            return new Placement(level, stack.peek());
        }

        public void push(String token, int level, String locator) {
            stack.push(new Entry(token, level, locator));
        }

        private boolean isOpen(int level) {
            for (Entry entry : stack) {
                if (entry.level() == level) {
                    return true;
                }
            }
            return false;
        }

        private int deepest() {
            int deepest = 0;
            for (Entry entry : stack) {
                deepest = Math.max(deepest, entry.level());
            }
            return deepest;
        }

        private String nextLetter() {
            for (Entry entry : stack) {
                if (entry.level() == ALPHA && entry.token().length() == 1) {
                    return String.valueOf((char) (entry.token().charAt(0) + 1));
                }
            }
            return null;
        }
    }
}
