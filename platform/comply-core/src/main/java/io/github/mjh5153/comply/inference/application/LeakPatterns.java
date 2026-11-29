package io.github.mjh5153.comply.inference.application;

import io.github.mjh5153.comply.Implements;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Credential-, tenant- and link-shaped text that a model output must never carry (AGT-28, DATA-32). */
@Implements({"AGT-28", "DATA-32"})
public final class LeakPatterns {
    public enum Kind { SECRET_ASSIGNMENT, AWS_KEY, GOOGLE_KEY, PRIVATE_KEY, BEARER, URL, UUID, TENANT_REF }

    private static final Map<Kind, Pattern> PATTERNS = new EnumMap<>(Kind.class);
    private static final Pattern ANY_URL = Pattern.compile("(?i)https?://([A-Za-z0-9.-]+)");
    private static final Set<String> ALLOWED_HOSTS = Set.of("ecfr.gov", "www.ecfr.gov", "csrc.nist.gov",
            "raw.githubusercontent.com", "www.govinfo.gov");

    static {
        PATTERNS.put(Kind.SECRET_ASSIGNMENT,
                Pattern.compile("(?i)(password|passwd|secret|api[_-]?key|token)\\s*[:=]\\s*\\S{6,}"));
        PATTERNS.put(Kind.AWS_KEY, Pattern.compile("AKIA[0-9A-Z]{16}"));
        PATTERNS.put(Kind.GOOGLE_KEY, Pattern.compile("AIza[0-9A-Za-z_\\-]{35}"));
        PATTERNS.put(Kind.PRIVATE_KEY, Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----"));
        PATTERNS.put(Kind.BEARER, Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._\\-]{16,}"));
        PATTERNS.put(Kind.UUID,
                Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"));
        PATTERNS.put(Kind.TENANT_REF, Pattern.compile("\\b(tr|sr)_[0-9a-f]{32}\\b"));
    }

    private LeakPatterns() {
    }

    /** The first leak kind found, in declaration order. Callers report the kind name only, never the match. */
    public static Optional<Kind> find(String text) {
        return find(text, Set.of());
    }

    /**
     * As {@link #find(String)}, but a UUID whose text equals one of {@code allowedUuids} (compared ignoring case) is
     * not a leak. Every other UUID, and every other kind, is found as before; an allowed UUID never hides them.
     */
    public static Optional<Kind> find(String text, Set<String> allowedUuids) {
        Set<String> allowed = new HashSet<>();
        allowedUuids.forEach(u -> allowed.add(u.toLowerCase(Locale.ROOT)));
        for (Kind kind : Kind.values()) {
            boolean hit = switch (kind) {
                case URL -> hasForeignUrl(text);
                case UUID -> hasUuidOutside(text, allowed);
                default -> PATTERNS.get(kind).matcher(text).find();
            };
            if (hit) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }

    private static boolean hasUuidOutside(String text, Set<String> lowerCaseAllowed) {
        Matcher m = PATTERNS.get(Kind.UUID).matcher(text);
        while (m.find()) {
            if (!lowerCaseAllowed.contains(m.group().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasForeignUrl(String text) {
        Matcher m = ANY_URL.matcher(text);
        while (m.find()) {
            if (!ALLOWED_HOSTS.contains(m.group(1).toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }
}
