# P5a local load report

> local, single machine, model stubbed, not a production measurement.

Machine: Mac OS X 15.7.9 x86_64
CPUs: 4
JDK: 17.0.20.1

Written by `LoadHarness`; checked in every build by `LoadReportTest`. Latency is accept to COMPLETED, measured by the client. Percentiles are nearest-rank.

| concurrency | size | scans | p50 ms | p95 ms | errors | refusals | mean cost micros |
|---|---|---|---|---|---|---|---|
| 1 | small | 24 | 97 | 301 | 0 | 0 | 5 |
| 10 | small | 24 | 243 | 309 | 0 | 0 | 17 |
| 25 | small | 24 | 342 | 533 | 0 | 0 | 22 |
| 1 | normal | 24 | 88 | 214 | 0 | 0 | 4 |
| 10 | normal | 24 | 190 | 384 | 0 | 0 | 13 |
| 25 | normal | 24 | 206 | 335 | 0 | 0 | 18 |
| 1 | large | 24 | 849 | 1693 | 0 | 0 | 21 |
| 10 | large | 24 | 1983 | 3461 | 0 | 2 | 60 |
| 25 | large | 24 | 3687 | 5107 | 0 | 0 | 108 |

Cached result retrieval: 200 GETs, p95 26 ms
