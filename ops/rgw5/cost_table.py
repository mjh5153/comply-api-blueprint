# implements: RGW-OPS-01 (RGW-5 tooling)
"""Turns the comply-db-bootstrap job's ai-usage lines into the evidence's cost table.

Usage:
  <ai-usage lines on stdin> | python3 -I ops/rgw5/cost_table.py

Reads the lines the job wrote to its log (draft|, run|, usage|, total|, proposals|) and prints a Markdown table: one row
per model and stage with calls, tokens (output tokens include thinking tokens, as the API records them), recorded cost
in US dollars and the slowest call, then the total. The cost is
what the API recorded from the configured rates, not the bill; the evidence sets the two side by side.
"""
import sys

KINDS = {"draft": 3, "run": 7, "usage": 8, "total": 5, "proposals": 3}


def parse(text):
    """The ai-usage lines by kind. A line's last space-separated word is read, so a log prefix (a timestamp) does
    not matter; other lines are skipped. An ai-usage line with the wrong number of fields is an error."""
    out = {k: [] for k in KINDS}
    for line in text.splitlines():
        words = line.split()
        fields = words[-1].split("|") if words else [""]
        if fields[0] not in KINDS:
            continue
        if len(fields) != KINDS[fields[0]]:
            raise ValueError("malformed %s line: %d fields" % (fields[0], len(fields)))
        out[fields[0]].append(fields[1:])
    if len(out["draft"]) != 1 or len(out["total"]) != 1:
        raise ValueError("expected one draft line and one total line")
    return out


def dollars(micros):
    return "$%.6f" % (int(micros) / 1_000_000)


def table(usage):
    rows = ["| Model | Stage | Calls | Input tokens | Output tokens (with thinking) | Recorded cost | Slowest call |",
            "|---|---|---:|---:|---:|---:|---:|"]
    for model, stage, calls, tokens_in, tokens_out, cost, latency in usage["usage"]:
        rows.append("| %s | %s | %s | %s | %s | %s | %s ms |" % (
            model, stage, calls, tokens_in, tokens_out, dollars(cost), latency))
    calls, tokens_in, tokens_out, cost = usage["total"][0]
    rows.append("| **Total** | | %s | %s | %s | %s | |" % (calls, tokens_in, tokens_out, dollars(cost)))
    draft_id, state = usage["draft"][0]
    lines = ["Draft `%s`, now `%s`." % (draft_id, state), ""]
    for run_id, run_state, reason, iterations, budget, seconds in usage["run"]:
        lines.append("Run `%s`: `%s`, reason `%s`, %s iteration(s), budget `%s`, %s s." % (
            run_id, run_state, reason, iterations, budget, seconds))
    lines.append("Proposals: " + (", ".join("%s %s" % (count, status) for status, count in usage["proposals"])
                                  or "none") + ".")
    return "\n".join(lines + [""] + rows)


if __name__ == "__main__":
    print(table(parse(sys.stdin.read())))
