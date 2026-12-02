# implements: NFR-01 (P5b measurement: 24-hour uptime window)
"""Usage: gcloud auth print-access-token | python3 -I ops/p5b/uptime_report.py <config.json> <check id> <start> <end>
start and end are ISO UTC. The access token is read from stdin and never printed."""
import os
import sys
import urllib.parse
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402


def main():
    cfg = common.load_config(sys.argv[1])
    check, start, end = sys.argv[2], sys.argv[3], sys.argv[4]
    token = sys.stdin.readline().strip()
    query = {"filter": 'metric.type="monitoring.googleapis.com/uptime_check/check_passed" '
                       'AND metric.labels.check_id="%s"' % check,
             "interval.startTime": start, "interval.endTime": end, "pageSize": "100000"}
    passed = failed = 0
    page = None
    while True:
        if page:
            query["pageToken"] = page
        url = "https://monitoring.googleapis.com/v3/projects/%s/timeSeries?%s" % (
            cfg["project"], urllib.parse.urlencode(query))
        status, body, _ = common.http("GET", url, headers={"Authorization": "Bearer " + token})
        if status != 200:
            sys.exit("monitoring API: HTTP %d" % status)
        for series in (body or {}).get("timeSeries", []):
            for point in series.get("points", []):
                if point["value"].get("boolValue"):
                    passed += 1
                else:
                    failed += 1
        page = (body or {}).get("nextPageToken")
        if not page:
            break
    total = passed + failed
    result = {"checkId": check, "start": start, "end": end, "passed": passed, "failed": failed,
              "ratio": passed / total if total else None}
    print("passed=%d failed=%d ratio=%s" % (passed, failed, result["ratio"]))
    common.write_result(cfg, "uptime", result)


if __name__ == "__main__":
    main()
