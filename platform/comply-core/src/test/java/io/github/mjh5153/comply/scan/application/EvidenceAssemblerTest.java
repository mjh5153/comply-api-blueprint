package io.github.mjh5153.comply.scan.application;

import static io.github.mjh5153.comply.scan.application.ScanFakes.CATALOG;
import static io.github.mjh5153.comply.scan.application.ScanFakes.CLOCK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.Predicate;
import io.github.mjh5153.comply.rules.domain.PublishedRule;
import io.github.mjh5153.comply.scan.application.port.EvidenceBundleStore;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-20", "DATA-22", "DEC-LOCALE"})
class EvidenceAssemblerTest {
    private final BodyReader reader = new BodyReader();
    private final MemoryStore store = new MemoryStore();
    private final EvidenceAssembler assembler = new EvidenceAssembler(reader, store, CLOCK);

    private PublishedRule rule(String unit, String... supporting) {
        reader.bodies.put(unit, "{\"unit\": \"" + unit + "\"}");
        for (String s : supporting) {
            reader.bodies.put(s, "{\"unit\": \"" + s + "\"}");
        }
        return new PublishedRule(UUID.randomUUID(), unit, new Predicate.FactEquals("hipaa.covered_entity",
                Boolean.TRUE), ScanFakes.hash(unit), List.of(supporting));
    }

    @Test
    @Tag("ING-20")
    @Tag("DEC-LOCALE")
    void ING20_DECLOCALE_aBundleIsReusedForTheSameCatalogVersionAndRuleSet() {
        PublishedRule a = rule("hipaa:164.104", "hipaa:164.103");
        PublishedRule b = rule("nist:ac-1");

        EvidenceBundle first = assembler.assemble(CATALOG, List.of(a, b));

        assertThat(reader.reads).isEqualTo(1);
        assertThat(store.puts).isEqualTo(1);
        assertThat(store.rows).hasSize(1);

        EvidenceBundle again = assembler.assemble(CATALOG, List.of(b, a));

        assertThat(reader.reads).isEqualTo(1);
        assertThat(store.puts).isEqualTo(1);
        assertThat(again).isEqualTo(first);

        PublishedRule c = rule("nist:ac-2");
        EvidenceBundle bigger = assembler.assemble(CATALOG, List.of(a, b, c));

        assertThat(bigger.ruleSetHash()).isNotEqualTo(first.ruleSetHash());
        assertThat(store.rows).hasSize(2);
        assertThat(reader.reads).isEqualTo(2);

        assertThat(Arrays.stream(EvidenceBundle.class.getRecordComponents()).map(c2 -> c2.getName()).toList())
                .containsExactly("catalog", "ruleSetHash", "bundleHash", "bodies", "createdAt");
        assertThat(Arrays.stream(EvidenceBundle.class.getRecordComponents())
                .anyMatch(c2 -> c2.getName().toLowerCase().contains("locale"))).isFalse();
        List<Method> hashers = Arrays.stream(EvidenceBundle.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("ruleSetHashOf") && Modifier.isStatic(m.getModifiers())).toList();
        assertThat(hashers).hasSize(1);
        assertThat(hashers.get(0).getParameterTypes()).containsExactly(List.class);
        assertThat(EvidenceBundle.ruleSetHashOf(List.of(a.ruleId(), b.ruleId())))
                .isEqualTo(EvidenceBundle.ruleSetHashOf(List.of(b.ruleId(), a.ruleId())))
                .isEqualTo(first.ruleSetHash());
    }

    @Test
    @Tag("DATA-22")
    void DATA22_theResultKeepsLocatorsAndABundleHashThatARebuildReproduces() {
        PublishedRule a = rule("hipaa:164.104", "hipaa:164.103", "hipaa:164.105");
        PublishedRule b = rule("nist:ac-1");

        EvidenceBundle bundle = assembler.assemble(CATALOG, List.of(a, b));

        assertThat(bundle.bodies().keySet())
                .containsExactly("hipaa:164.103", "hipaa:164.104", "hipaa:164.105", "nist:ac-1");
        assertThat(bundle.bodies()).containsEntry("nist:ac-1", "{\"unit\": \"nist:ac-1\"}");
        assertThat(bundle.bundleHash()).isEqualTo(EvidenceBundle.bundleHashOf(CATALOG, bundle.bodies()));

        store.rows.clear();
        EvidenceBundle rebuilt = assembler.assemble(CATALOG, List.of(a, b));

        assertThat(rebuilt.bundleHash()).isEqualTo(bundle.bundleHash());
        assertThat(reader.reads).isEqualTo(2);

        reader.bodies.put("nist:ac-1", "{\"unit\": \"changed\"}");
        store.rows.clear();
        EvidenceBundle changed = assembler.assemble(CATALOG, List.of(a, b));

        assertThat(changed.bundleHash()).isNotEqualTo(bundle.bundleHash());
        assertThat(changed.ruleSetHash()).isEqualTo(bundle.ruleSetHash());

        reader.bodies.remove("hipaa:164.105");
        store.rows.clear();
        assertThatThrownBy(() -> assembler.assemble(CATALOG, List.of(a, b)))
                .isInstanceOfSatisfying(ScanException.class,
                        e -> assertThat(e.error()).isEqualTo(ScanError.PINNED_VERSION_MISSING));
        assertThat(store.rows).isEmpty();
    }

    /** Counts reads of unit bodies; every other port method is unused by the assembler. */
    private static final class BodyReader implements PublishedRulesetReader {
        final Map<String, String> bodies = new HashMap<>();
        int reads;

        @Override
        public Map<String, String> unitBodies(CatalogVersionId catalog, Collection<String> locators) {
            reads++;
            Map<String, String> found = new TreeMap<>();
            for (String locator : locators) {
                if (bodies.containsKey(locator)) {
                    found.put(locator, bodies.get(locator));
                }
            }
            return found;
        }

        @Override
        public Optional<PublishedPointer> current() {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<PublishedRule> rules(RulesetVersionId ruleset) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, FactDefinition> facts() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Set<String> provisionalFacts() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean catalogExists(CatalogVersionId catalog) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class MemoryStore implements EvidenceBundleStore {
        final Map<String, EvidenceBundle> rows = new HashMap<>();
        int puts;

        private static String key(CatalogVersionId catalog, ContentHash ruleSetHash) {
            return catalog.value() + "|" + ruleSetHash.value();
        }

        @Override
        public Optional<EvidenceBundle> find(CatalogVersionId catalog, ContentHash ruleSetHash) {
            return Optional.ofNullable(rows.get(key(catalog, ruleSetHash)));
        }

        @Override
        public void put(EvidenceBundle bundle) {
            puts++;
            rows.putIfAbsent(key(bundle.catalog(), bundle.ruleSetHash()), bundle);
        }
    }
}
