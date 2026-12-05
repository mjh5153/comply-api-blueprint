package io.github.mjh5153.comply.runtime.api.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.read.DraftKey;
import io.github.mjh5153.comply.review.application.read.ProposalKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RGW-API-01", "RGW-API-03"})
class ReadCursorTest {
    @Test
    @Tag("RGW-API-01")
    @Tag("RGW-API-03")
    void RGWAPI01_RGWAPI03_cursorsRoundTripAndRejectAnythingElse() {
        DraftKey draft = new DraftKey(Instant.parse("2300-01-01T00:00:01.5Z"), UUID.randomUUID());
        ProposalKey proposal = new ProposalKey("nist:ac-1|odd", UUID.randomUUID());
        String d = ReadCursor.draft(draft);
        String p = ReadCursor.proposal(proposal);

        assertThat(d).matches("[A-Za-z0-9_-]+");
        assertThat(ReadCursor.draftKey(d)).isEqualTo(draft);
        assertThat(ReadCursor.proposalKey(p)).isEqualTo(proposal);
        assertThat(ReadCursor.draftKey(null)).isNull();
        assertThat(ReadCursor.proposalKey(null)).isNull();

        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        List<String> bad = List.of("", "!!!", "a".repeat(1025), "A".repeat(4100), p,
                b64.encodeToString("d1|not-a-time|x".getBytes(StandardCharsets.UTF_8)),
                b64.encodeToString(("d1|2300-01-01T00:00:00Z|" + "1-1-1-1-1").getBytes(StandardCharsets.UTF_8)),
                b64.encodeToString("d1|+10000-01-01T00:00:00Z|00000000-0000-0000-0000-000000000000"
                        .getBytes(StandardCharsets.UTF_8)),
                b64.encodeToString("d1|-0001-12-31T23:59:59Z|00000000-0000-0000-0000-000000000000"
                        .getBytes(StandardCharsets.UTF_8)),
                b64.encodeToString("d2|2300-01-01T00:00:00Z|00000000-0000-0000-0000-000000000000"
                        .getBytes(StandardCharsets.UTF_8)));
        for (String cursor : bad) {
            assertThatThrownBy(() -> ReadCursor.draftKey(cursor)).as(cursor)
                    .isInstanceOf(AdminCatalogDraftController.InvalidRequest.class);
        }
        assertThatThrownBy(() -> ReadCursor.proposalKey(d)).isInstanceOf(AdminCatalogDraftController.InvalidRequest.class);
        assertThatThrownBy(() -> ReadCursor.proposalKey(b64.encodeToString(
                ("p1|" + UUID.randomUUID() + "|").getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(AdminCatalogDraftController.InvalidRequest.class);
        assertThatThrownBy(() -> ReadCursor.proposalKey(b64.encodeToString(
                ("p1|" + UUID.randomUUID() + "|nist:a\u0000b").getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(AdminCatalogDraftController.InvalidRequest.class);

        for (String unit : List.of("😀", "é")) {
            ProposalKey longest = new ProposalKey(unit.repeat(512), UUID.randomUUID());
            String encoded = ReadCursor.proposal(longest);
            assertThat(encoded.length()).as(unit).isLessThanOrEqualTo(2784);
            assertThat(encoded.length()).as(unit).isLessThanOrEqualTo(ReadCursor.MAX_LENGTH);
            assertThat(ReadCursor.proposalKey(encoded)).isEqualTo(longest);
            String tooLong = ReadCursor.proposal(new ProposalKey(unit.repeat(513), UUID.randomUUID()));
            assertThatThrownBy(() -> ReadCursor.proposalKey(tooLong)).as(unit)
                    .isInstanceOf(AdminCatalogDraftController.InvalidRequest.class);
        }
    }

    @Test
    @Tag("RGW-API-01")
    void RGWAPI01_cursorLengthCapIs4096() {
        assertThat(ReadCursor.MAX_LENGTH).isEqualTo(4096);
    }
}
