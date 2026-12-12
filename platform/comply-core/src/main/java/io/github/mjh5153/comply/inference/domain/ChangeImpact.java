package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.Set;

@Implements({"AGT-12"})
public record ChangeImpact(List<UnitImpact> units) {
    public ChangeImpact {
        units = List.copyOf(units);
    }

    /**
     * A unit with no published body is NEW whatever the model said (RGW-5: a live model called a never-published
     * unit UNCHANGED). Published units keep the model's class.
     */
    public ChangeImpact withUnpublishedAsNew(Set<String> published) {
        return new ChangeImpact(units.stream()
                .map(u -> published.contains(u.locator()) ? u : new UnitImpact(u.locator(), ImpactClass.NEW))
                .toList());
    }

    /** Locators the rule stage must propose for: NEW or SUBSTANTIVE units only. */
    public List<String> targets() {
        return units.stream().filter(u -> u.impact() == ImpactClass.NEW || u.impact() == ImpactClass.SUBSTANTIVE)
                .map(UnitImpact::locator).toList();
    }
}
