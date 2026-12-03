# P5b scripts

Small Python 3 scripts (standard library only) for the P5b checks on dev. They are not part of the Maven build or CI,
and no test runs them. Run each with `python3 -I`. The order, and when each runs, is in
`docs/runbooks/operations.md`, "First deployment".

- The config file holds the API URL, project, web API key and test-user passwords. It lives in the session
  scratchpad, mode 0600, and is never committed.
- No script prints a token, password or key. Output is claim names, status codes, timings and counts.
- Each script writes its raw result as JSON to the config's `results` directory. The evidence quotes those files.

| Script | Spec check |
|---|---|
| `token_shape.py` | §5.2 token shape |
| `e2e.py` | §5.3 end-to-end; also used in §5.4 and §5.5 |
| `load.py` | §5.3 load test (25 scans, 13 tenants) |
| `operator_checks.py` | §5.1 operator tenant and wrong audience; amendment 1 publication |
| `restore_compare.py` | §5.5 restore drill comparison |
| `uptime_report.py` | §5.6 uptime ratio |

Offline tests: `python3 -I -m unittest discover -s ops/p5b -p 'test_*.py'`.

## Config file

Every script takes the path of one JSON config file. It lives only in the session scratchpad, is mode 0600 (the
scripts refuse any group or other permission bit), and is never committed. Its shape, with placeholders only:

```json
{
  "api": "https://<api host>",
  "project": "<dev project id>",
  "webApiKey": "<web api key>",
  "results": "<scratchpad>/p5b-results",
  "users": {
    "operator-reviewer":  {"tenantId": "<idp tenant id>", "email": "<user>@example.com", "password": "<pw>"},
    "operator-publisher": {"tenantId": "<idp tenant id>", "email": "<user>@example.com", "password": "<pw>"},
    "load-01":            {"tenantId": "<idp tenant id>", "email": "<user>@example.com", "password": "<pw>"},
    "...": "one entry each for load-02 to load-12",
    "load-13":            {"tenantId": "<idp tenant id>", "email": "<user>@example.com", "password": "<pw>"}
  }
}
```

`tenantId` is the Identity Platform tenant ID (`p5b-operator`'s for both operator users, `p5b-load-NN`'s for
`load-NN`). Create the file with `umask 077` or `chmod 600` it before the first value goes in.
