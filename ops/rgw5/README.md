# RGW-5 dev checks

Scripts for the RGW-5 dev steps (plan `docs/superpowers/plans/2026-12-07-rgw-5-hosting-and-dev-journey.md`). Each
one runs only inside a step a human has approved. They use the standard library and the P5b helpers in
`ops/p5b/common.py`, and read the same private config file (mode 0600, kept in the scratchpad, never committed), with
one more key: `"web"`, the comply-web origin from `terraform output web_uri`.

| Script | Step | What it does |
|---|---|---|
| `web_check.py <config>` | after Apply 1 | Checks comply-web's headers, `/config.json` and the API's CORS answer, without signing in. |
| `ai_run.py <config> <draftId>` | after Apply 2 | Starts the one AI run on the sample draft as `operator-reviewer`. Never retries. Exits 0 with proposals, 3 when the run staged none (`NO_PROPOSALS`), 1 otherwise. |
| `cost_table.py` | after the UI journey | Reads the bootstrap job's `ai-usage` lines on stdin and prints the evidence's cost table. |

Results go to the config's `results` directory as JSON. No script prints or records a token, password or key: the
web API key is compared, and only whether it matched is kept.

Offline tests (no network beyond 127.0.0.1):

```sh
python3 -I -B -m unittest discover -s ops/rgw5 -p 'test_*.py'
```
