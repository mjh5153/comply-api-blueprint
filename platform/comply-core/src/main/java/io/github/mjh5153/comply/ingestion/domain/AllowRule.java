package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The only place a source may be fetched from: https, the exact host, port 443, under the path prefix, and either no
 * query or exactly one of the listed queries. Checked before every request and after every redirect.
 */
@Implements({"ING-06", "SEC-11", "SEC-12", "ING-02"})
public record AllowRule(String host, int port, String pathPrefix, List<String> allowedQueries) {
    private static final Pattern HOST =
            Pattern.compile("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$");
    private static final Pattern QUERY = Pattern.compile("^[a-z0-9_-]+=[A-Za-z0-9_.-]+$");

    public AllowRule {
        if (host == null || !HOST.matcher(host).matches()) {
            throw new IllegalArgumentException("allow host must be an exact lowercase host name: " + host);
        }
        if (port != 443) {
            throw new IllegalArgumentException("allow port must be 443");
        }
        if (pathPrefix == null || !pathPrefix.startsWith("/") || !pathPrefix.endsWith("/")
                || hasUnsafePathSyntax(pathPrefix)) {
            throw new IllegalArgumentException("allow pathPrefix must start and end with / and be normalized");
        }
        allowedQueries = List.copyOf(Objects.requireNonNull(allowedQueries, "allowedQueries"));
        for (String query : allowedQueries) {
            if (!QUERY.matcher(query).matches()) {
                throw new IllegalArgumentException("allowed query must be a single key=value pair: " + query);
            }
        }
    }

    public boolean permits(URI uri) {
        if (uri == null || !uri.isAbsolute() || uri.isOpaque()) {
            return false;
        }
        if (!"https".equals(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            return false;
        }
        if (uri.getHost() == null || !host.equals(uri.getHost().toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (uri.getPort() != -1 && uri.getPort() != 443) {
            return false;
        }
        String rawPath = uri.getRawPath();
        if (rawPath == null || hasUnsafePathSyntax(rawPath) || !rawPath.startsWith(pathPrefix)) {
            return false;
        }
        String query = uri.getRawQuery();
        return allowedQueries.isEmpty() ? query == null : query != null && allowedQueries.contains(query);
    }

    private static boolean hasUnsafePathSyntax(String rawPath) {
        String lower = rawPath.toLowerCase(Locale.ROOT);
        if (rawPath.indexOf(';') >= 0) {
            return true; // path parameters such as "..;" are stripped by some servers and defeat the prefix
        }
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c") || lower.contains("\\")) {
            return true;
        }
        for (String segment : rawPath.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                return true;
            }
        }
        return false;
    }
}
