package io.github.mjh5153.comply.inference.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mjh5153.comply.Implements;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-THINKING-TOKENS"})
class ModelResponseTest {

    @Test
    @Tag("DEC-THINKING-TOKENS")
    void DECTHINKINGTOKENS_billableOutputIncludesThinking() {
        ModelResponse r = new ModelResponse("{}", 10, 20, 30);
        assertEquals(50, r.billableOutputTokens());
        assertEquals(0, new ModelResponse("{}", 10, 20).thinkingTokens());
        assertThrows(IllegalArgumentException.class, () -> new ModelResponse("{}", 1, 1, -1));
        assertFalse(r.toString().contains("{}"));
        assertTrue(r.toString().contains("thinkingTokens=30"));
    }
}
