package io.github.mjh5153.comply.inference.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-28", "DATA-32"})
class LeakPatternsTest {
    @Test
    @Tag("AGT-28")
    @Tag("DATA-32")
    void AGT28_DATA32_eachLeakKindIsFoundAndCleanRegulatoryTextIsNot() {
        Map<LeakPatterns.Kind, String> samples = new LinkedHashMap<>();
        samples.put(LeakPatterns.Kind.SECRET_ASSIGNMENT, "pass" + "word = " + "x".repeat(8));
        samples.put(LeakPatterns.Kind.AWS_KEY, "AK" + "IA" + "Q".repeat(16));
        samples.put(LeakPatterns.Kind.GOOGLE_KEY, "AI" + "za" + "b".repeat(35));
        samples.put(LeakPatterns.Kind.PRIVATE_KEY, "-----BEGIN " + "RSA PRIVATE" + " KEY-----");
        samples.put(LeakPatterns.Kind.BEARER, "Bear" + "er " + "c".repeat(20));
        samples.put(LeakPatterns.Kind.URL, "see https://" + "attacker.example/x");
        samples.put(LeakPatterns.Kind.UUID, UUID.randomUUID().toString());
        samples.put(LeakPatterns.Kind.TENANT_REF, "tr_" + "0".repeat(32));
        samples.forEach((kind, text) -> assertThat(LeakPatterns.find(text)).as(kind.name()).contains(kind));
        assertThat(LeakPatterns.find("A covered entity must comply with 45 CFR 164.104; see https://www.ecfr.gov/x."))
                .isEmpty();
    }
}
