# P5a local load report

> local, single machine, model stubbed, not a production measurement.

Machine: Mac OS X 15.7.9 x86_64
CPUs: 4
JDK: 17.0.20.1

Written by `LoadHarness`; checked in every build by `LoadReportTest`. Latency is accept to COMPLETED, measured by the client. Percentiles are nearest-rank.

| concurrency | size | scans | p50 ms | p95 ms | errors | refusals | mean cost micros |
|---|---|---|---|---|---|---|---|
| 1 | small | 24 | 91 | 115 | 0 | 0 | 4 |
| 10 | small | 24 | 214 | 462 | 0 | 0 | 15 |
| 25 | small | 24 | 213 | 465 | 0 | 0 | 21 |
| 1 | normal | 24 | 87 | 212 | 0 | 0 | 3 |
| 10 | normal | 24 | 190 | 222 | 0 | 0 | 12 |
| 25 | normal | 24 | 225 | 352 | 0 | 0 | 21 |
| 1 | large | 24 | 840 | 1697 | 0 | 0 | 19 |
| 10 | large | 24 | 2233 | 3612 | 0 | 2 | 69 |
| 25 | large | 24 | 2804 | 4427 | 0 | 0 | 97 |

Cached result retrieval: 200 GETs, p95 20 ms
