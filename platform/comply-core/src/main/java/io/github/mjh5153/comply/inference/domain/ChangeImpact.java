package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;

@Implements({"AGT-12"})
public record ChangeImpact(List<UnitImpact> units) {
    public ChangeImpact {
        units = List.copyOf(units);
    }

    /** Locators the rule stage must propose for: NEW or SUBSTANTIVE units only. */
    public List<String> targets() {
        return units.stream().filter(u -> u.impact() == ImpactClass.NEW || u.impact() == ImpactClass.SUBSTANTIVE)
                .map(UnitImpact::locator).toList();
    }
}
