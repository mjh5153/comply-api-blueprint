package io.github.mjh5153.comply.adapters.normalize.schema;

import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.CanonicalJson;
import io.github.mjh5153.comply.normalization.application.port.CanonicalValidator;
import io.github.mjh5153.comply.normalization.application.port.UnitSchemaCheck;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;

/**
 * Validates every unit and the run metadata against the vendored canonical/1 schemas before anything is written
 * (FR-05). Schema messages can quote unit text, so they are dropped: the only result is UNIT_INVALID (OBS-03).
 */
@Implements({"FR-05", "OBS-03", "NORM-16"})
public final class NetworkntCanonicalValidator implements CanonicalValidator, UnitSchemaCheck {
    private static final String BASE = "comply/schemas/canonical/1/";

    private final JsonSchema nistUnit = OfflineJsonSchemas.classpath(BASE + "nist-unit.schema.json");
    private final JsonSchema hipaaUnit = OfflineJsonSchemas.classpath(BASE + "hipaa-unit.schema.json");
    private final JsonSchema run = OfflineJsonSchemas.classpath(BASE + "run.schema.json");

    @Override
    public void validate(ParserId parser, NormalizedDocument document) throws NormalizationException {
        for (NormalizedUnit unit : document.units()) {
            if (!valid(parser, unit)) {
                throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
            }
        }
        if (!run.validate(CanonicalJson.tree(CanonicalJson.run(parser, document))).isEmpty()) {
            throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
        }
    }

    @Override
    public boolean valid(ParserId parser, NormalizedUnit unit) {
        JsonSchema unitSchema = parser == ParserId.OSCAL_CATALOG_JSON ? nistUnit : hipaaUnit;
        return unit.kind().emittedBy(parser)
                && unitSchema.validate(CanonicalJson.tree(CanonicalJson.unit(unit))).isEmpty();
    }
}
