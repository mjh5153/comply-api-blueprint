package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * All reviewed sources. The registry lives only in reviewed files, never in the database (DEC-REGISTRY, DATA-06).
 * The hash is SHA-256 over a canonical rendering of the parsed definitions, so key order, comments and whitespace in
 * the files do not change it; every run records it.
 */
@Implements({"DEC-REGISTRY", "DATA-06", "ING-01"})
public record SourceRegistry(List<SourceDefinition> sources, ContentHash hash) {

    public SourceRegistry {
        sources = List.copyOf(sources);
    }

    public static SourceRegistry of(List<SourceDefinition> definitions) {
        Set<String> ids = new HashSet<>();
        for (SourceDefinition definition : definitions) {
            if (!ids.add(definition.sourceId().value())) {
                throw new IllegalArgumentException("duplicate source " + definition.sourceId().value());
            }
        }
        List<SourceDefinition> sorted = definitions.stream()
                .sorted(Comparator.comparing(d -> d.sourceId().value())).toList();
        return new SourceRegistry(sorted, ContentHash.of(canonical(sorted).getBytes(StandardCharsets.UTF_8)));
    }

    public List<SourceDefinition> enabled() {
        return sources.stream().filter(SourceDefinition::enabled).toList();
    }

    private static String canonical(List<SourceDefinition> sorted) {
        StringBuilder out = new StringBuilder();
        for (SourceDefinition d : sorted) {
            out.append("source=").append(d.sourceId().value()).append('\n')
                    .append("authority=").append(d.authority()).append('\n')
                    .append("enabled=").append(d.enabled()).append('\n')
                    .append("owner=").append(d.owner()).append('\n')
                    .append("cadence=").append(d.cadence()).append('\n')
                    .append("freshnessPolicy=").append(d.freshnessPolicy()).append('\n')
                    .append("license=").append(d.license()).append('\n')
                    .append("parser=").append(d.parser()).append('\n')
                    .append("maxRequestsPerMinute=").append(d.maxRequestsPerMinute()).append('\n')
                    .append("mimeTypes=").append(String.join(",", d.mimeTypes().stream().sorted().toList())).append('\n')
                    .append("allow=").append(d.allow().host()).append(':').append(d.allow().port())
                    .append(d.allow().pathPrefix()).append('?')
                    .append(String.join("&", d.allow().allowedQueries().stream().sorted().toList())).append('\n');
            d.requests().stream().sorted(Comparator.comparing(SourceRequest::key)).forEach(r -> out
                    .append("request=").append(r.key()).append('|').append(r.kind()).append('|').append(r.uri())
                    .append('|').append(r.contentTemplate() == null ? "" : r.contentTemplate()).append('\n'));
        }
        return out.toString();
    }
}
