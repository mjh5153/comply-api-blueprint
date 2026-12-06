package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.OfflineJsonSchemas;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The web review tests (web/e2e) serve a fixed catalog. This test keeps that fixture honest: every proposal is valid
 * rule-proposal/1, and every cited unit is a unit the real normalizer produced, copied unchanged from a golden file.
 */
@Implements({"RGW-UX-02"})
class ReviewCatalogFixtureTest {
    private static final Path FIXTURE = Path.of("..", "..", "web", "e2e", "fixtures", "review-catalog.json");
    private static final Path GOLDEN = Path.of("src/test/resources/fixtures/normalize/golden");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Map<String, JsonNode> goldenUnits() throws Exception {
        Map<String, JsonNode> units = new HashMap<>();
        for (String name : new String[] {"hipaa-part-160.json", "hipaa-part-162.json", "hipaa-part-164.json",
                "nist-catalog-excerpt.json"}) {
            for (JsonNode unit : MAPPER.readTree(GOLDEN.resolve(name).toFile()).get("units")) {
                units.put(unit.get("locator").asText(), unit);
            }
        }
        return units;
    }

    @Test
    @Tag("RGW-UX-02")
    void RGWUX02_theReviewFixtureHoldsValidProposalsAndUnchangedNormalizerUnits() throws Exception {
        JsonSchema proposalSchema = OfflineJsonSchemas.classpath("comply/schemas/rule-proposal/1/rule-proposal.schema.json");
        Map<String, JsonNode> golden = goldenUnits();
        JsonNode drafts = MAPPER.readTree(FIXTURE.toFile()).get("drafts");
        assertThat(drafts).as("drafts").isNotEmpty();

        int proposals = 0;
        int cited = 0;
        for (JsonNode draft : drafts) {
            for (JsonNode item : draft.get("proposals")) {
                String id = item.get("proposalId").asText();
                JsonNode proposal = item.get("proposal");
                assertThat(proposalSchema.validate(proposal)).as("%s against rule-proposal/1", id).isEmpty();
                assertThat(proposal.get("unitLocator").asText()).as("%s unit", id)
                        .isEqualTo(item.get("unitLocator").asText());

                Set<String> supporting = new HashSet<>();
                proposal.get("supportingLocators").forEach(locator -> supporting.add(locator.asText()));
                assertThat(item.get("citedUnits")).as("%s cited units", id).isNotEmpty();
                for (JsonNode unit : item.get("citedUnits")) {
                    String locator = unit.get("locator").asText();
                    assertThat(supporting).as("%s supports %s", id, locator).contains(locator);
                    assertThat(golden).as("%s is a golden unit", locator).containsKey(locator);
                    assertThat(unit.get("kind")).as("%s kind", locator).isEqualTo(golden.get(locator).get("kind"));
                    assertThat(unit.get("body")).as("%s body", locator).isEqualTo(golden.get(locator).get("body"));
                    cited++;
                }
                proposals++;
            }
        }
        assertThat(proposals).isEqualTo(4);
        assertThat(cited).isEqualTo(6);
    }
}
