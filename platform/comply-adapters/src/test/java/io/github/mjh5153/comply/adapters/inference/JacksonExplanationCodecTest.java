package io.github.mjh5153.comply.adapters.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.domain.Explanation;
import io.github.mjh5153.comply.explanation.domain.ExplanationInput;
import io.github.mjh5153.comply.explanation.domain.InvalidExplanationException;
import io.github.mjh5153.comply.explanation.domain.RuleEvidence;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-19", "AGT-20"})
class JacksonExplanationCodecTest {
    private final JacksonExplanationCodec codec = new JacksonExplanationCodec();

    private static String body(String item) {
        return "{\"items\":[" + item + "]}";
    }

    private static String item(String summary, String locators) {
        return "{\"ruleId\":\"R-1\",\"summary\":\"" + summary + "\",\"citedLocators\":[" + locators + "]}";
    }

    private void assertInvalid(String json) {
        assertThatThrownBy(() -> codec.decode(json)).isInstanceOf(InvalidExplanationException.class);
    }

    @Test
    @Tag("AGT-20")
    void AGT20_decodeRejectsAdditionalPropertiesAndLimits() {
        // an extra property at the top level and inside an item
        assertInvalid("{\"items\":[" + item("ok", "\"L-1\"") + "],\"extra\":1}");
        assertInvalid(body("{\"ruleId\":\"R-1\",\"summary\":\"ok\",\"citedLocators\":[],\"extra\":true}"));
        // a summary of 601 characters, and an empty one
        assertInvalid(body(item("a".repeat(601), "")));
        assertInvalid(body(item("", "")));
        // 21 cited locators
        String twentyOne = String.join(",", java.util.Collections.nCopies(21, "\"L-1\""));
        assertInvalid(body(item("ok", twentyOne)));
        // not JSON, no items, trailing tokens, duplicate keys
        assertInvalid("not json");
        assertInvalid("{\"items\":[]}");
        assertInvalid(body(item("ok", "")) + " {}");
        assertInvalid("{\"items\":[" + item("ok", "") + "],\"items\":[]}");

        // the limits themselves are accepted: 600 characters, 20 locators
        String twenty = String.join(",", java.util.Collections.nCopies(20, "\"L-1\""));
        Explanation edge = codec.decode(body(item("a".repeat(600), twenty)));
        assertThat(edge.items().get(0).summary()).hasSize(600);
        assertThat(edge.items().get(0).citedLocators()).hasSize(20);

        Explanation ok = codec.decode(body(item("R-1 applies.", "\"L-1\",\"L-2\"")));
        assertThat(ok.items()).hasSize(1);
        assertThat(ok.items().get(0).ruleId()).isEqualTo("R-1");
        assertThat(ok.items().get(0).citedLocators()).containsExactly("L-1", "L-2");
    }

    @Test
    @Tag("AGT-19")
    void AGT19_encodedInputHasSortedKeysAndOnlyTheInputFields() {
        UUID scan = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        ExplanationInput input = new ExplanationInput(scan, List.of(
                new RuleEvidence("R-1", ApplicabilityStatus.REQUIRES_MORE_INFORMATION, List.of("$:all:UNKNOWN"),
                        List.of("$.of[0]"), List.of("employee_count"), List.of("L-2", "L-1"))),
                Map.of("L-2", "two", "L-1", "one"));
        String json = codec.encodeInput(input);
        assertThat(json).isEqualTo("{\"evidence\":{\"L-1\":\"one\",\"L-2\":\"two\"},\"rules\":[{\"locators\":"
                + "[\"L-2\",\"L-1\"],\"matched\":[\"$.of[0]\"],\"missingFacts\":[\"employee_count\"],\"ruleId\":"
                + "\"R-1\",\"status\":\"REQUIRES_MORE_INFORMATION\",\"trace\":[\"$:all:UNKNOWN\"]}],\"scanId\":"
                + "\"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee\"}");
        assertThat(codec.encodeInput(input)).isEqualTo(json);
    }
}
