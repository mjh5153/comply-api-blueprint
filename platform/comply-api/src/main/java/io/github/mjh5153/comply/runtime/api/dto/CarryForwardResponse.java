package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.CarryForwardView;
import io.github.mjh5153.comply.review.application.CarryItem;
import io.github.mjh5153.comply.review.domain.CarryCounts;
import io.github.mjh5153.comply.review.domain.CarryUnit;
import java.util.List;

/** GET carry-forward: the base catalog, the counts if published now, and the pending and decided units. */
@Implements({"RKG-08"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CarryForwardResponse(String baseCatalogVersionId, Counts counts, List<Item> pending, List<Item> decided) {
    public record Counts(int accepted, int carriedIdentical, int carriedByDecision, int retired, int removedWithUnit) {
        public static Counts of(CarryCounts c) {
            return c == null ? null : new Counts(c.accepted(), c.carriedIdentical(), c.carriedByDecision(), c.retired(),
                    c.removedWithUnit());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Item(String unitLocator, String baseRuleId, String changeKind, List<String> changedLocators,
                       String baseHash, JsonNode predicate, JsonNode oldBody, JsonNode newBody,
                       @JsonInclude(JsonInclude.Include.NON_NULL) CarryDecisionResponse decision) {
    }

    public static CarryForwardResponse of(CarryForwardView v, ObjectMapper json) {
        return new CarryForwardResponse(v.baseCatalogVersionId(), Counts.of(v.counts()),
                v.pending().stream().map(i -> item(i, json)).toList(),
                v.decided().stream().map(i -> item(i, json)).toList());
    }

    private static Item item(CarryItem i, ObjectMapper json) {
        CarryUnit u = i.unit();
        return new Item(u.unitLocator(), u.baseRule().ruleId().toString(), u.changeKind().name(), u.changedLocators(),
                u.baseHash().value(), read(json, u.baseRule().predicateJson()), read(json, i.oldBodyJson()),
                read(json, i.newBodyJson()), u.effective() == null ? null : CarryDecisionResponse.of(u.effective()));
    }

    private static JsonNode read(ObjectMapper json, String text) {
        try {
            return text == null ? NullNode.getInstance() : json.readTree(text);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored JSON is unreadable"); // no text in the message (OBS-03)
        }
    }
}
