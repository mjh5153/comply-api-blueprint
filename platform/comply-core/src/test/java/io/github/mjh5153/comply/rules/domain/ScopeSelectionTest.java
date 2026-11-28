package io.github.mjh5153.comply.rules.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-SCOPE-SEL"})
class ScopeSelectionTest {
    @Test
    @Tag("DEC-SCOPE-SEL")
    void DECSCOPESEL_aLocatorIsSelectedByAnIncludedPrefixAndNoExcludedPrefix() {
        ScopeSelection s = new ScopeSelection(List.of("hipaa", "nist-800-53r5:ac-"),
                List.of("hipaa:164.502(b)"));
        assertThat(s.selects("hipaa")).isTrue();
        assertThat(s.selects("hipaa:164.502")).isTrue();
        assertThat(s.selects("hipaa.privacy")).isTrue();
        assertThat(s.selects("hipaa/164")).isTrue();
        assertThat(s.selects("hipaa-2013")).isTrue();
        assertThat(s.selects("hipaa(a)")).isTrue();
        assertThat(s.selects("hipaax:1")).isFalse();
        assertThat(s.selects("nist-800-53r5:ac-2")).isTrue();
        assertThat(s.selects("nist-800-53r5:au-2")).isFalse();
        assertThat(s.selects("hipaa:164.502(b)")).isFalse();
        assertThat(s.selects("hipaa:164.502(b)(1)")).isFalse();
        assertThat(s.selects("hipaa:164.502(a)")).isTrue();
        assertThat(new ScopeSelection(List.of(), List.of()).selects("hipaa")).isFalse();
    }
}
