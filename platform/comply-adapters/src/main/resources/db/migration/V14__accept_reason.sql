-- implements: RGW-API-11
-- An accepted AI proposal records why, from a fixed list (spec RGW-6 §4.4). One constraint now ties the reason to the
-- action: a reject takes a reject code, ACCEPT_PROPOSAL an accept code, every other action none. Accepts recorded
-- before V14 have no reason; review_decision is append-only, so they are not backfilled. The constraint is NOT VALID:
-- PostgreSQL checks it on every new or updated row and skips the rows already there. Nothing validates it later.
ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_reason_check;
ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_reason_iff_reject;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_reason_by_action CHECK (
    CASE
        WHEN action IN ('REJECT', 'REJECT_PROPOSAL') THEN reason IS NOT NULL AND reason IN ('SOURCE_DEFECT',
            'PARSER_DEFECT', 'SUPERSEDED_BY_NEWER_DRAFT', 'OUT_OF_SCOPE', 'OTHER', 'NOT_ENTAILED', 'CITATION_WRONG',
            'LOGIC_ERROR')
        WHEN action = 'ACCEPT_PROPOSAL' THEN reason IS NOT NULL AND reason IN ('ENTAILED_AS_CITED',
            'VERIFIED_AGAINST_SOURCE', 'MINOR_WORDING_ONLY')
        ELSE reason IS NULL
    END) NOT VALID;
