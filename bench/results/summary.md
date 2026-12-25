# Benchmark

Product pages from one catalog-service instance while pricing-service takes 200 ms per call. 30 s per run, 3 rounds, virtual and platform measured alternately; each cell is the median round (range of the rounds in brackets). 2026-12-25, Darwin arm64.

| Clients | Threads | Pages/s | p50 ms | p95 ms | p99 ms | Degraded or failed pages |
|---:|---|---:|---:|---:|---:|---:|
| 100 | virtual | 488 (486–490) | 206 | 221 | 233 | 0 of 43306 |
| 100 | platform (200) | 487 (487–488) | 206 | 221 | 235 | 0 of 43274 |
| 400 | virtual | 1978 (1973–1980) | 202 | 213 | 229 | 0 of 176059 |
| 400 | platform (200) | 984 (984–984) | 412 | 485 | 579 | 0 of 88360 |
| 800 | virtual | 3762 (3714–4411) | 206 | 255 | 352 | 54880 of 352796 |
| 800 | platform (200) | 985 (982–986) | 823 | 926 | 972 | 0 of 89406 |
| 1600 | virtual | 7476 (5867–9152) | 85 | 1033 | 1611 | 567898 of 666855 |
| 1600 | platform (200) | 983 (981–990) | 1658 | 1829 | 1863 | 0 of 91539 |

Peak number of platform threads in the JVM over the whole benchmark: 111 with virtual threads, 291 with the platform-thread pool.
