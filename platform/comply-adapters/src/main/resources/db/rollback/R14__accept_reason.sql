-- implements: AC-17
-- Rolls back V14; rehearsed by MigrationRollbackIT. Not a Flyway migration.
-- Restores the V8 constraints as validated constraints, as a fresh V13 has them. Run it in ONE transaction
-- (psql -1 / --single-transaction): otherwise the DROP commits, a later failure leaves the column with no constraint.
-- If any ACCEPT_PROPOSAL row already carries an accept reason, review_decision_reason_check fails to add (the accept
-- codes are not in its list) and the whole script rolls back: the decisions are append-only, so an operator must
-- decide before rolling back past recorded accept reasons.
ALTER TABLE comply.review_decision DROP CONSTRAINT IF EXISTS review_decision_reason_by_action;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_reason_check
    CHECK (reason IN ('SOURCE_DEFECT', 'PARSER_DEFECT', 'SUPERSEDED_BY_NEWER_DRAFT', 'OUT_OF_SCOPE', 'OTHER',
                      'NOT_ENTAILED', 'CITATION_WRONG', 'LOGIC_ERROR'));
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_reason_iff_reject
    CHECK ((action IN ('REJECT', 'REJECT_PROPOSAL')) = (reason IS NOT NULL));
DELETE FROM comply.flyway_schema_history WHERE version = '14';
