# Regulatory-intelligence evaluation harness (RKG-0, RKG-1)

Seed cases for ruleset carry-forward and the stored catalog diff, run through the real review, proposal-decision and publication services
against the integration-test PostgreSQL. No network, no model calls.

## Run

```bash
cd platform && ./mvnw -pl comply-adapters -am verify -Dgroups=eval
```

Only the eval IT, faster:

```bash
cd platform && ./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false \
  -Dfailsafe.failIfNoSpecifiedTests=false -Dit.test=RegulatoryIntelligenceEvalIT
```

Any failing dev or regression case fails the build.

## Records

MLflow-shaped, but inputs and expectations live in separate files joined by `caseId`, so that later holdout
expectations can be kept outside the repository.

- `<split>/inputs.jsonl`: `caseId`, `revision`, `split`, `source` {`type`, `author`, `labelStatus`}, `tags`
  {`stage`, `risk`[], optional `significance`}, `inputs` {`predicates` (name → `{"fact", "equals"}`), `steps`
  (ordered script: `run`, `copy`, `propose`, `accept`, `reject`, `decide`, `validate`, `approve`, `publish`, `release`,
  `legacyRelease`, `diff`)}. `tags.significance` (`none`, `editorial` or `substantive`) is the human label each `diff-0NN`
  case carries for later judge calibration; no scorer reads it. `copy` copies the unit `root` and its descendants from the run of draft `from` verbatim
  into a new copy run whose request key `request` is `rgw5-sample` or `demo`, as db-bootstrap's sample and demo steps do.
  A `run` unit may carry `parent` (the scenario locator of another unit in the same step; default the run's root); a
  unit's ordinal is its position in the step, and units are still `CONTROL`, their titles carrying the text. A `run`
  may carry `effective` (an ISO instant), written to the run's `source_effective`. `{"op":"diff","draft":"a2"}` reports
  the stored diff of the catalog version the draft published.
- `<split>/expectations.jsonl`: `caseId`, `revision`, `expectations` {`results` per reported step: `step`,
  `outcome`, `findings`, `error`, optional `rules` and `counts`, optional `diff` {`units`, `rules`, `candidates`};
  optional `forbiddenRules`}.
- `schemas/`: JSON Schemas for inputs, expectations, outputs and result rows. `EvalDatasetFilesTest` validates
  every dataset row; the eval IT validates every output and result row.
- `dataset-manifest.json`: the sha256 of each split file and each case's split and label status. Loading a split
  fails when a hash does not match.

Steps are numbered from 0. `validate`, `publish`, `release`, `legacyRelease`, `decide` and `diff` report a result; a refused
action is `outcome: ERROR` with its error code. A `diff` step reports `units` [{`locator`, `change`, `moved`,
`reordered`, `effectiveFlag`}], `rules` [{`unitLocator`, `change`}] and `candidates` [{`kind`, `removed`, `added`}], this
case's rows only, and `outcome: SUCCEEDED`; a draft with no published version is `ERROR` `DIFF_NOT_FOUND`. Rows with
no effective date on their run report `EFFECTIVE_UNKNOWN`, so every unit row of a case without `effective` carries it.
Candidate `removed`/`added` lists are compared in order; the reporter sorts them. Locators are scenario-form (`nist:ac-1`); the runner prefixes them
per case so cases never share catalog members.

## Splits

- `dev`: 21 cases: the 14 carry cases and `diff-001` .. `diff-007`.
- `regression`: `carry-003` (the rule-loss defect: publishing a second request kept the first one's rules) and
  `carry-013` (earlier rulesets stay byte-identical).

The `diff-0NN` cases stay out of `regression`: it holds the defect and history cases only. The dataset version is
`rkg-1.0`. Validation and holdout splits come later, with holdout expectations outside the repository.

## Scorers

`rules_after_match` (this case's rules after a publication, as a set), `rules_after_match.counts` (the carry-forward
counts, scored separately so a wrong count is reported on its own), `publish_outcome_match` (outcome and error),
`findings_match`, `rule_count_consistent`, `no_forbidden_rules` (absent from the case's final ruleset) and
`history_immutable` (every ruleset published in the case has the same row hash at the end as when it was published)
and `diff_match` (for steps whose expectation has `diff`, the reported `units`, `rules` and `candidates` each equal the
expected ones as sets of rows).
A scorer that throws records an error, which is never a pass.

## Adding a case

1. Append one line to `<split>/inputs.jsonl` and one to `<split>/expectations.jsonl`. Write the expectations from
   the spec, by hand, before running the case.
2. Refresh the manifest (from `platform/`):
   `./mvnw -q -pl comply-adapters -am test -Dtest=ManifestHashesTest -Deval.rewriteManifest=true -Dsurefire.failIfNoSpecifiedTests=false`
   Without the property the same test only checks that the manifest is current.
3. Run the eval.

Never edit an expectation to make a failing run pass. Fix the code or the scenario runner; change an expectation only
when the spec proves it wrong, and say so in the commit message.

## Reports

`platform/comply-adapters/target/eval-reports/<split>-<millis>/{direct,answer-sheet}/`: `manifest.json` (mode, git
SHA, dataset hash, scorer versions, start time), `results.jsonl` (per case: outputs and assessments) and
`summary.json` (passed and total per scorer and per tag).

## Status of the data

All cases are synthetic (`labelStatus: SYNTHETIC_ORACLE_VERIFIED`): hand-written scenarios with hand-written
expectations. They make no legal claim about any control and carry no expert approval.
