package io.github.mjh5153.comply.adapters.registry;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.AllowRule;
import io.github.mjh5153.comply.ingestion.domain.License;
import io.github.mjh5153.comply.ingestion.domain.RequestKind;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Loads the reviewed source files strictly: unknown or duplicate fields, missing fields, an unknown license, a file
 * name that differs from the source id, or any URI outside the allow rule fails startup (ING-01, SEC-10, NG-04).
 * The registry is read from packaged files only; there is no database copy (DATA-06, DEC-REGISTRY).
 */
@Implements({"ING-01", "SEC-10", "NG-04", "DATA-06", "DEC-REGISTRY"})
public final class SourceRegistryLoader {
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);

    record SourceFile(String sourceId, String authority, Boolean enabled, String owner, String cadence,
            String freshnessPolicy, String license, String parser, Integer maxRequestsPerMinute,
            List<String> mimeTypes, AllowFile allow, List<RequestFile> requests) {
    }

    record AllowFile(String host, Integer port, String pathPrefix, List<String> queries) {
    }

    record RequestFile(String key, String kind, String uri, String contentTemplate) {
    }

    private SourceRegistryLoader() {
    }

    public static SourceRegistry fromClasspath() {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources("classpath*:sources/*.yaml");
            Map<String, String> files = new LinkedHashMap<>();
            for (Resource resource : resources) {
                try (InputStream in = resource.getInputStream()) {
                    addUnique(files, resource.getFilename(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            if (files.isEmpty()) {
                throw new IllegalStateException("no source files found at classpath*:sources/*.yaml");
            }
            return fromYaml(files);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read source registry", e);
        }
    }

    static void addUnique(Map<String, String> files, String name, String content) {
        if (files.containsKey(name)) {
            throw new IllegalStateException("duplicate source file " + name);
        }
        files.put(name, content);
    }

    public static SourceRegistry fromYaml(Map<String, String> yamlByFileName) {
        List<SourceDefinition> definitions = new ArrayList<>();
        for (Map.Entry<String, String> file : yamlByFileName.entrySet()) {
            try {
                SourceDefinition definition = toDefinition(YAML.readValue(file.getValue(), SourceFile.class));
                if (!file.getKey().equals(definition.sourceId().value() + ".yaml")) {
                    throw new IllegalArgumentException("file name must be <sourceId>.yaml");
                }
                definitions.add(definition);
            } catch (IOException | RuntimeException e) {
                throw new IllegalArgumentException("invalid source file " + file.getKey() + ": " + e.getMessage(), e);
            }
        }
        return SourceRegistry.of(definitions);
    }

    private static SourceDefinition toDefinition(SourceFile f) {
        AllowFile a = required("allow", f.allow());
        List<SourceRequest> requests = new ArrayList<>();
        for (RequestFile r : required("requests", f.requests())) {
            requests.add(new SourceRequest(required("key", r.key()), RequestKind.valueOf(required("kind", r.kind())),
                    URI.create(required("uri", r.uri())), r.contentTemplate()));
        }
        return new SourceDefinition(SourceId.of(required("sourceId", f.sourceId())), required("authority", f.authority()),
                required("enabled", f.enabled()), required("owner", f.owner()),
                Duration.parse(required("cadence", f.cadence())),
                Duration.parse(required("freshnessPolicy", f.freshnessPolicy())),
                License.valueOf(required("license", f.license())), required("parser", f.parser()),
                required("maxRequestsPerMinute", f.maxRequestsPerMinute()), required("mimeTypes", f.mimeTypes()),
                new AllowRule(required("allow.host", a.host()), required("allow.port", a.port()),
                        required("allow.pathPrefix", a.pathPrefix()), required("allow.queries", a.queries())),
                requests);
    }

    private static <T> T required(String field, T value) {
        if (value == null) {
            throw new IllegalArgumentException("missing field " + field);
        }
        return value;
    }
}
