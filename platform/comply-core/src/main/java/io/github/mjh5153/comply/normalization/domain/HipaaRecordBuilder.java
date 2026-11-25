package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlElement;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlNode;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlText;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * eCFR part tree to units with exact citations (NORM-08) and the fixed classification table R1..R15 (NORM-09), as
 * listed in the P2b plan, Task 3. The amendment date P2a recorded is the as-of date; every run carries the edition
 * note (NORM-10). Changing any rule bumps {@link ParserId#ECFR_FULL_XML}'s version.
 */
@Implements({"NORM-08", "NORM-09", "NORM-10", "FR-04", "ARCH-10", "DOM-01"})
public final class HipaaRecordBuilder implements DocumentBuilder {
    private static final String TITLE = "45";
    private static final Pattern DEFINITIONS = Pattern.compile("(?i)\\bdefinitions?\\.?$");
    private static final Pattern APPLICABILITY = Pattern.compile("(?i)\\bapplicability\\.?$");
    private static final Pattern APPLIES_TO = Pattern.compile("(?i)\\bappl(?:y|ies) to\\b");
    private static final Pattern EXCEPT = Pattern.compile("(?i)^except\\b");
    private static final Pattern EXCEPTION_HEADING = Pattern.compile("(?i)\\bexceptions?\\b");
    private static final Pattern TERM_END = Pattern.compile("[\\s:.,;]+$");
    private static final Pattern NOT_SLUG = Pattern.compile("[^A-Za-z0-9]+");

    @Override
    public ParserId id() {
        return ParserId.ECFR_FULL_XML;
    }

    @Override
    public NormalizedDocument build(ParsedSource source, BuildContext context) throws NormalizationException {
        if (!(source instanceof ParsedSource.XmlDocument xml) || !"DIV5".equals(xml.root().name())
                || !"PART".equals(xml.root().attribute("TYPE"))) {
            throw parseError();
        }
        XmlElement root = xml.root();
        String part = number(root);
        String locator = "ecfr:" + TITLE + "/" + segment(part);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", TITLE);
        body.put("part", part);
        putText(body, "heading", child(root, "HEAD"));
        putText(body, "authority", child(root, "AUTH"));
        putText(body, "source", child(root, "SOURCE"));
        UnitList units = new UnitList();
        units.add(locator, null, UnitKind.PART, body);
        container(units, root, locator);
        return units.document(SourcePublishedTime.unknown("eCFR states no publication time"), effective(context),
                NormalizedDocument.ECFR_EDITION_NOTE);
    }

    private void container(UnitList units, XmlElement container, String base) throws NormalizationException {
        for (XmlElement child : container.elements()) {
            String name = child.name();
            if (name.equals("DIV6")) {
                String subpart = number(child);
                String locator = base + "/" + segment(subpart);
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("subpart", subpart);
                putText(body, "heading", child(child, "HEAD"));
                units.add(locator, base, UnitKind.SUBPART, body);
                container(units, child, locator);
            } else if (name.equals("DIV7")) {
                container(units, child, base);
            } else if (name.equals("DIV8") || name.equals("DIV9")) {
                section(units, child, base);
            }
        }
    }

    private void section(UnitList units, XmlElement element, String base) throws NormalizationException {
        String section = number(element);
        String heading = child(element, "HEAD").map(HipaaRecordBuilder::text).orElse("");
        String sectionLocator = base + "/" + segment(section);
        Section state = new Section(sectionLocator, DEFINITIONS.matcher(heading).find(),
                APPLICABILITY.matcher(heading).find(), sectionLocator, 0);
        EcfrDesignators.Path path = new EcfrDesignators.Path();
        int notes = 0;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("section", section);
        body.put("heading", heading);
        units.add(state.locator, base, UnitKind.SECTION, body);
        for (XmlElement child : element.elements()) {
            String name = child.name();
            if (name.equals("HEAD") || name.equals("XREF")) {
                continue;
            }
            if (name.equals("CITA")) {
                note(units, state, units.unique(state.locator + "(cita)"), child);
            } else if (name.equals("NOTE") || name.equals("EDNOTE")) {
                notes++;
                note(units, state, units.unique(state.locator + "(note" + notes + ")"), child);
            } else if (name.equals("P") || name.equals("FP")) {
                if (startsDefinition(state, child)) {
                    path = new EcfrDesignators.Path();
                }
                state = paragraph(units, state, path, child);
            } else if (name.equals("EXTRACT")) {
                for (XmlElement quoted : child.elements()) {
                    state = undesignated(units, state, text(quoted), italics(quoted));
                }
            } else {
                state = undesignated(units, state, text(child), italics(child));
            }
        }
    }

    /** Returns the section state after this paragraph (a new value when a definition or undesignated text is read). */
    private Section paragraph(UnitList units, Section state, EcfrDesignators.Path path, XmlElement element)
            throws NormalizationException {
        String text = text(element);
        List<String> italics = italics(element);
        EcfrDesignators.Leading leading = EcfrDesignators.leading(text);
        if (!leading.tokens().isEmpty()) {
            designated(units, state, path, leading, italics);
            return state;
        }
        if (startsDefinition(state, element)) {
            return definition(units, state, path, text, italics);
        }
        return undesignated(units, state, text, italics);
    }

    /** R11: in a definitions section, a paragraph with no designators that starts with an italic run. */
    private static boolean startsDefinition(Section state, XmlElement element) {
        String text = text(element);
        List<String> italics = italics(element);
        return state.definitions && EcfrDesignators.leading(text).tokens().isEmpty() && !italics.isEmpty()
                && text.startsWith(italics.get(0));
    }

    private void designated(UnitList units, Section state, EcfrDesignators.Path path,
            EcfrDesignators.Leading leading, List<String> italics)
            throws NormalizationException {
        List<String> tokens = leading.tokens();
        UnitKind kind = classify(state, leading.rest(), heading(leading.rest(), italics));
        for (int i = 0; i < tokens.size() - 1; i++) {
            Map<String, Object> implicit = new LinkedHashMap<>();
            implicit.put("text", "");
            implicit.put("implicit", true);
            designator(units, state, path, tokens.get(i), kind, implicit);
        }
        String last = tokens.get(tokens.size() - 1);
        Optional<EcfrDesignators.Embedded> embedded = EcfrDesignators.embedded(leading.rest());
        if (embedded.isPresent() && splitsBelow(path, last, embedded.get().token())) {
            designator(units, state, path, last, classify(state, embedded.get().head(), heading(embedded.get().head(),
                    italics)), paragraphBody(embedded.get().head(), italics));
            tail(units, state, path, embedded.get(), italics);
        } else {
            designator(units, state, path, last, kind, paragraphBody(leading.rest(), italics));
        }
    }

    private Section definition(UnitList units, Section state, EcfrDesignators.Path path, String text,
            List<String> italics)
            throws NormalizationException {
        String term = TERM_END.matcher(italics.get(0)).replaceAll("");
        String slug = NOT_SLUG.matcher(term).replaceAll("-").replaceAll("^-+|-+$", "");
        String locator = units.unique(state.locator + "(def:" + (slug.isEmpty() ? "term" : slug) + ")");
        Optional<EcfrDesignators.Embedded> embedded = EcfrDesignators.embedded(text);
        Map<String, Object> body = paragraphBody(embedded.map(EcfrDesignators.Embedded::head).orElse(text), italics);
        body.put("term", term);
        units.add(locator, state.locator, UnitKind.DEFINITION, body);
        Section anchored = state.anchoredAt(locator);
        if (embedded.isPresent()) {
            tail(units, anchored, path, embedded.get(), italics);
        }
        return anchored;
    }

    private void tail(UnitList units, Section state, EcfrDesignators.Path path, EcfrDesignators.Embedded embedded,
            List<String> italics)
            throws NormalizationException {
        designator(units, state, path, embedded.token(), classify(state, embedded.tail(), heading(embedded.tail(),
                italics)), paragraphBody(embedded.tail(), italics));
    }

    private Section undesignated(UnitList units, Section state, String text, List<String> italics)
            throws NormalizationException {
        if (text.isEmpty()) {
            return state;
        }
        Section counted = state.withNextUndesignated();
        String locator = units.unique(state.locator + "(u" + counted.undesignated + ")");
        units.add(locator, state.locator, classify(state, text, heading(text, italics)), paragraphBody(text, italics));
        return counted;
    }

    private void designator(UnitList units, Section state, EcfrDesignators.Path path, String token, UnitKind kind,
            Map<String, Object> body)
            throws NormalizationException {
        EcfrDesignators.Placement placement = path.place(token);
        String parent = placement.parent() == null ? state.anchor : placement.parent().locator();
        String locator = units.unique(parent + "(" + token + ")");
        body.put("designator", "(" + token + ")");
        units.add(locator, parent, kind, body);
        path.push(token, placement.level(), locator);
    }

    /** R10 applies only when the embedded designator is one level deeper than the paragraph's own. */
    private static boolean splitsBelow(EcfrDesignators.Path path, String own, String embedded) {
        int ownLevel = path.levelOf(own);
        EcfrDesignators.Path scratch = new EcfrDesignators.Path();
        scratch.push(own, ownLevel, own);
        return scratch.levelOf(embedded) > ownLevel;
    }

    private void note(UnitList units, Section state, String locator, XmlElement element)
            throws NormalizationException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("element", element.name());
        body.put("text", text(element));
        units.add(locator, state.locator, UnitKind.NOTE, body);
    }

    /** R13, first match wins. */
    private static UnitKind classify(Section state, String text, String heading) {
        if (state.definitions) {
            return UnitKind.DEFINITION;
        }
        if (state.applicability || APPLIES_TO.matcher(text).find()) {
            return UnitKind.APPLICABILITY;
        }
        // heading() returns a prefix of text, so the substring below is safe.
        String afterHeading = heading == null ? text : text.substring(heading.length()).strip();
        if (EXCEPT.matcher(afterHeading).find() || (heading != null && EXCEPTION_HEADING.matcher(heading).find())) {
            return UnitKind.EXCEPTION;
        }
        return UnitKind.REQUIREMENT;
    }

    private static Map<String, Object> paragraphBody(String text, List<String> italics) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", text);
        String heading = heading(text, italics);
        if (heading != null) {
            body.put("heading", heading);
        }
        return body;
    }

    /** R14: the first italic run the text starts with. */
    private static String heading(String text, List<String> italics) {
        for (String italic : italics) {
            if (!italic.isEmpty() && text.startsWith(italic)) {
                return italic;
            }
        }
        return null;
    }

    private static List<String> italics(XmlElement element) {
        List<String> result = new ArrayList<>();
        collectItalics(element, result);
        return result;
    }

    private static void collectItalics(XmlElement element, List<String> result) {
        for (XmlElement child : element.elements()) {
            String t = child.attribute("T");
            if (child.name().equals("I") || (child.name().equals("E") && ("03".equals(t) || "04".equals(t)))) {
                result.add(text(child));
            } else {
                collectItalics(child, result);
            }
        }
    }

    /** All descendant text, whitespace collapsed to single spaces, trimmed. */
    static String text(XmlElement element) {
        StringBuilder out = new StringBuilder();
        appendText(element, out);
        return out.toString().replaceAll("\\s+", " ").strip();
    }

    private static void appendText(XmlElement element, StringBuilder out) {
        for (XmlNode node : element.children()) {
            if (node instanceof XmlText text) {
                out.append(text.text());
            } else if (node instanceof XmlElement child) {
                if (!out.isEmpty() && isBlockSeparated(child)) {
                    out.append(' ');
                }
                appendText(child, out);
            }
        }
    }

    /** AUTH and SOURCE hold a HED label and a PSPACE body with no whitespace between them. */
    private static boolean isBlockSeparated(XmlElement element) {
        return element.name().equals("PSPACE") || element.name().equals("P");
    }

    private static Optional<XmlElement> child(XmlElement element, String name) {
        for (XmlElement child : element.elements()) {
            if (child.name().equals(name)) {
                return Optional.of(child);
            }
        }
        return Optional.empty();
    }

    private static void putText(Map<String, Object> body, String key, Optional<XmlElement> element) {
        element.map(HipaaRecordBuilder::text).filter(value -> !value.isEmpty()).ifPresent(value -> body.put(key, value));
    }

    private static String number(XmlElement element) throws NormalizationException {
        String n = element.attribute("N");
        if (n == null || n.isBlank()) {
            throw parseError();
        }
        return n.strip();
    }

    private static String segment(String n) {
        return n.replaceAll("\\s+", "-");
    }

    private static SourceEffectiveTime effective(BuildContext context) {
        if (context.sourceStatedAt().value() instanceof KnownOrUnknown.Known<Instant> known) {
            return SourceEffectiveTime.known(known.value());
        }
        return SourceEffectiveTime.unknown("no amendment date recorded");
    }

    private static NormalizationException parseError() {
        return new NormalizationException(NormalizationFailure.PARSE_ERROR);
    }

    /**
     * Immutable per-section state: the section's classification flags, where designated paragraphs attach and the R12
     * counter. A change makes a new value. The mutable designator path is a local of {@code section}.
     */
    private record Section(String locator, boolean definitions, boolean applicability, String anchor,
            int undesignated) {
        Section anchoredAt(String newAnchor) {
            return new Section(locator, definitions, applicability, newAnchor, undesignated);
        }

        Section withNextUndesignated() {
            return new Section(locator, definitions, applicability, anchor, undesignated + 1);
        }
    }
}
