package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.normalization.application.port.ArtifactParser;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.DocumentBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The source-adapter contract every parser and builder pair meets (TEST-05). A static helper, not an abstract test:
 * tagged tests in an abstract base never count as verified. Each parser has one tagged test that calls it.
 */
@Implements({"TEST-05"})
public final class ParserContract {
    private ParserContract() {
    }

    /**
     * Parses and builds {@code valid} twice and checks: same parser id on both sides; identical canonical output
     * (determinism); every unit valid against the canonical schemas; unique locators; each parent before its
     * children; ordinals 1, 2, 3... per parent in document order; only kinds this parser may emit.
     */
    public static NormalizedDocument assertValid(ArtifactParser parser, DocumentBuilder builder, BuildContext context,
            byte[] valid) throws NormalizationException {
        assertThat(builder.id()).isEqualTo(parser.id());
        NormalizedDocument first = parseAndBuild(parser, builder, context, valid);
        NormalizedDocument second = parseAndBuild(parser, builder, context, valid);
        assertThat(CanonicalJson.compact(CanonicalJson.document(parser.id(), second)))
                .as("two runs over the same bytes give the same canonical output")
                .isEqualTo(CanonicalJson.compact(CanonicalJson.document(parser.id(), first)));
        new NetworkntCanonicalValidator().validate(parser.id(), first);

        Set<String> seen = new HashSet<>();
        Map<String, Integer> nextOrdinal = new HashMap<>();
        for (NormalizedUnit unit : first.units()) {
            assertThat(seen.add(unit.locator())).as("locator %s is unique", unit.locator()).isTrue();
            String parent = unit.parentLocator();
            if (parent != null) {
                assertThat(seen).as("parent of %s appears before it", unit.locator()).contains(parent);
            }
            int expected = nextOrdinal.merge(parent == null ? "" : parent, 1, Integer::sum);
            assertThat(unit.ordinal()).as("ordinal of %s", unit.locator()).isEqualTo(expected);
            assertThat(unit.kind().emittedBy(parser.id())).as("kind of %s", unit.locator()).isTrue();
        }
        return first;
    }

    /** Malformed input fails with exactly {@code expected}, from the parser or the builder. */
    public static void assertRejects(ArtifactParser parser, DocumentBuilder builder, BuildContext context,
            byte[] input, NormalizationFailure expected) {
        NormalizationException e = catchThrowableOfType(NormalizationException.class,
                () -> parseAndBuild(parser, builder, context, input));
        assertThat(e).as("malformed input must fail").isNotNull();
        assertThat(e.failure()).isEqualTo(expected);
    }

    private static NormalizedDocument parseAndBuild(ArtifactParser parser, DocumentBuilder builder,
            BuildContext context, byte[] input) throws NormalizationException {
        return builder.build(parser.parse(new ByteArrayInputStream(input)), context);
    }
}
