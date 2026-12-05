-- implements: RGW-API-06
-- The workbench proposal page reads one draft's proposals by unit_locator then proposal_id (spec RGW §5, D3).
CREATE INDEX rule_proposal_by_draft_locator ON comply.rule_proposal (draft_id, unit_locator, proposal_id);
