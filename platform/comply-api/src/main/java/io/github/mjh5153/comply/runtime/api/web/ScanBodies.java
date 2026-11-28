package io.github.mjh5153.comply.runtime.api.web;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.runtime.api.dto.ContextRequest;
import io.github.mjh5153.comply.runtime.api.dto.ScanRequest;
import io.github.mjh5153.comply.runtime.api.dto.ScopeRequest;
import io.github.mjh5153.comply.scan.application.AssertionDraft;
import io.github.mjh5153.comply.scan.application.ContextDraft;
import io.github.mjh5153.comply.scan.application.AcceptRequest;
import io.github.mjh5153.comply.scan.application.ScopeDraft;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.scan.domain.ScanOptions;
import io.github.mjh5153.comply.scan.domain.ScopeItem;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Parses scan request bodies strictly (CTX-06, DATA-31): unknown and duplicate members, scalar coercions, numeric enum
 * ordinals and trailing tokens are refused, and numbers stay exact. Every failure is the same INVALID_REQUEST that
 * carries nothing of the input.
 */
@Implements({"CTX-06", "DATA-31", "SCAN-01"})
final class ScanBodies {
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            // Jackson still coerces numbers and booleans to String members; a string member takes only a string.
            // The fact value member is a JsonNode, so a boolean, number or string there is unaffected.
            .withCoercionConfig(LogicalType.Textual, c -> c.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();

    private ScanBodies() {
    }

    static ContextDraft context(byte[] body) {
        ContextRequest request = read(body, ContextRequest.class);
        if (request.assertions() == null) {
            throw invalid();
        }
        try {
            List<AssertionDraft> assertions = new ArrayList<>();
            for (ContextRequest.AssertionRequest a : request.assertions()) {
                assertions.add(assertion(a));
            }
            return new ContextDraft(request.supersedes(), assertions);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw invalid();
        }
    }

    static ScopeDraft scope(byte[] body) {
        ScopeRequest request = read(body, ScopeRequest.class);
        if (request.contextVersionId() == null || request.regulations() == null) {
            throw invalid();
        }
        try {
            List<ScopeItem> items = new ArrayList<>();
            if (request.items() != null) {
                for (ScopeRequest.Item item : request.items()) {
                    if (item == null || item.kind() == null || item.included() == null) {
                        throw invalid();
                    }
                    items.add(new ScopeItem(item.kind(), item.ref(), item.included(), item.reason()));
                }
            }
            return new ScopeDraft(request.contextVersionId(), request.supersedes(),
                    orEmpty(request.regulations().include()), orEmpty(request.regulations().exclude()), items);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw invalid();
        }
    }

    /** options must be absent or an empty object: P4a has no scan options (SCAN-11). */
    static AcceptRequest scan(byte[] body, String idempotencyKey) {
        ScanRequest request = read(body, ScanRequest.class);
        if (request.contextVersionId() == null || request.scopeVersionId() == null) {
            throw invalid();
        }
        JsonNode options = request.options();
        if (options != null && !(options.isObject() && options.isEmpty())) {
            throw invalid();
        }
        return new AcceptRequest(idempotencyKey, request.contextVersionId(), request.scopeVersionId(),
                ScanOptions.none());
    }

    private static AssertionDraft assertion(ContextRequest.AssertionRequest a) {
        if (a == null || a.factId() == null || a.factVersion() == null || a.subject() == null || a.value() == null
                || a.source() == null || a.method() == null || a.observedAt() == null || a.verification() == null) {
            throw invalid();
        }
        Instant observedAt;
        try {
            observedAt = Instant.parse(a.observedAt());
        } catch (DateTimeParseException e) {
            throw invalid();
        }
        return new AssertionDraft(a.factId(), a.factVersion(), a.subject(), value(a.value()), a.source(), a.method(),
                observedAt, a.verification(), a.verifierRef(), a.evidenceRef());
    }

    private static FactValue value(ContextRequest.ValueRequest value) {
        boolean hasValue = value.value() != null && !value.value().isNull();
        String state = value.state();
        if ("UNKNOWN".equals(state) && !hasValue) {
            return FactValue.UNKNOWN;
        }
        if ("ABSENT".equals(state) && !hasValue) {
            return FactValue.ABSENT;
        }
        if (!"KNOWN".equals(state) || !hasValue) {
            throw invalid();
        }
        JsonNode node = value.value();
        if (node.isBoolean()) {
            return FactValue.known(node.booleanValue());
        }
        if (node.isNumber()) {
            BigDecimal number = node.decimalValue();
            return FactValue.known(number);
        }
        if (node.isTextual()) {
            return FactValue.known(node.textValue());
        }
        throw invalid();
    }

    private static List<String> orEmpty(List<String> list) {
        return list == null ? List.of() : list;
    }

    private static <T> T read(byte[] body, Class<T> type) {
        try {
            T value = MAPPER.readValue(body, type);
            if (value == null) {
                throw invalid();
            }
            return value;
        } catch (IOException e) {
            throw invalid();
        }
    }

    private static ScanException invalid() {
        return new ScanException(ScanError.INVALID_REQUEST);
    }
}
