-- implements: AC-17, RKG-21
-- Rolls back V16; rehearsed by MigrationRollbackIT. Not a Flyway migration. Run in ONE transaction (psql -1).
-- Refused after the first diff written by a publication (source PUBLISH): roll forward instead. Backfilled diffs can be
-- recomputed and are dropped.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM comply.catalog_diff WHERE source = 'PUBLISH') THEN
        RAISE EXCEPTION 'R16 refused: a publication already stored a catalog diff';
    END IF;
END
$$;
DROP TRIGGER catalog_version_has_diff ON comply.catalog_version;
DROP FUNCTION comply.check_catalog_version_has_diff();
DROP TABLE comply.catalog_diff_run;
DROP TABLE comply.catalog_diff_candidate;
DROP TABLE comply.catalog_diff_rule;
DROP TABLE comply.catalog_diff_unit;
DROP TABLE comply.catalog_diff;
DROP FUNCTION comply.v15_installed_on();
DELETE FROM comply.flyway_schema_history WHERE version = '16';
