package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

/** The minimum record types (NORM-01, DOM-01), each emitted by exactly one parser. */
@Implements({"NORM-01", "DOM-01"})
public enum UnitKind {
    CONTROL(ParserId.OSCAL_CATALOG_JSON),
    CONTROL_ENHANCEMENT(ParserId.OSCAL_CATALOG_JSON),
    PARAMETER(ParserId.OSCAL_CATALOG_JSON),
    PART(null),
    SUBPART(ParserId.ECFR_FULL_XML),
    SECTION(ParserId.ECFR_FULL_XML),
    DEFINITION(ParserId.ECFR_FULL_XML),
    APPLICABILITY(ParserId.ECFR_FULL_XML),
    REQUIREMENT(ParserId.ECFR_FULL_XML),
    EXCEPTION(ParserId.ECFR_FULL_XML),
    NOTE(ParserId.ECFR_FULL_XML);

    private final ParserId only;

    UnitKind(ParserId only) {
        this.only = only;
    }

    /** PART is both an OSCAL control part and a CFR part; every other kind belongs to one parser. */
    public boolean emittedBy(ParserId parser) {
        return only == null || only == parser;
    }
}
