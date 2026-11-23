# Ingestion test fixtures

These are small synthetic documents shaped like the upstream responses: the eCFR versioner
`versions` JSON and `full` XML for 45 CFR part 164, and an OSCAL catalog. They are not excerpts:
no live authority was contacted to build them, and no test contacts one (TEST-16, PRE-06).
Only the fields the code reads are realistic: `meta.latest_amendment_date` in the versions
JSON, and `catalog.metadata.last-modified` in the OSCAL catalog. Everything else is filler.
