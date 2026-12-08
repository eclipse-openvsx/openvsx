# Read-mix stress test: staging origin vs. edge, rerun (2026-12-07)

Rerun of the [2026-11-27](stress-test-2026-11-27.md) comparison, because the 2026-12-04 attempt was
cut short by a staging Postgres outage.

- **origin**: `https://staging.open-vsx.org`
- **edge**: `https://staging-compute.open-vsx.org`

Note: on 2026-11-27 the edge was reached as `https://staging.edgecompute.app`, which enters Fastly
differently from `staging-compute.open-vsx.org` (see finding 1).

## Setup

Same as 2026-11-27: `ReadMixStressSimulation` via `./gradlew perfStressReadMix`, default load profile
(10, 20, 30, 40, 50 req/s, 60 s each, 10 s ramps; 10,200 requests per run). Runs alternated hosts
(origin, edge, edge, origin), first 4 cached, then 4 with `-Dstress.cacheBust=true`. A 5 req/s smoke
run preceded them. The load generator's IP range was set up as a customer (IP CIDR) on origin,
but rate limits were not enforced. All 3 `staging-postgresql-ha-postgresql-*` pods were Running
before and after the test, with no restarts.

## Runs and results (all requests, ms)

Reports are in `server/build/reports/gatling/readmixstresssimulation-<id>/`.

| Report id           | Host   | Cache-bust | p50 | p75 | p95  | p99  | Mean | KO % |
|---------------------|--------|------------|----:|----:|-----:|-----:|-----:|-----:|
| `20261207124057904` | edge   | no         |   - |   - |    - |    - |    - |    - |
| `20261207124108156` | origin | no         | 151 | 261 |  563 | 1003 |  206 | 6.98 |
| `20261207124655404` | edge   | no         | 142 | 241 |  495 |  838 |  183 | 7.13 |
| `20261207125241011` | edge   | no         | 147 | 286 |  576 | 1009 |  207 | 7.04 |
| `20261207125827370` | origin | no         | 201 | 366 |  760 | 1321 |  271 | 7.06 |
| `20261207130413835` | origin | yes        | 414 | 718 | 1410 | 2226 |  530 | 7.01 |
| `20261207131002389` | edge   | yes        | 329 | 689 | 1895 | 4036 |  600 | 7.08 |
| `20261207131547603` | edge   | yes        | 286 | 466 |  954 | 1555 |  366 | 7.10 |
| `20261207132134974` | origin | yes        | 242 | 410 |  885 | 1519 |  326 | 6.97 |

The first row is the smoke run. The slowest request type in every run is
`VSCodeAdapter.extensionQuery` (cache-bust p50 371-605 ms, p99 up to 5.3 s on edge).

## Findings

1. **Edge and origin now perform about the same.** Cached p50 is 142-147 ms (edge) vs 151-201 ms
   (origin). Cache-busted ranges overlap (edge 286-329 ms, origin 242-414 ms), and the worst tail
   (p99 4.0 s) was on edge. The 5-10x edge advantage measured on 2026-11-27 came from
   the DNS setup, not the edge service: `staging.edgecompute.app` is a CNAME to Fastly's
   `ecp.map.fastly.net`; `staging-compute.open-vsx.org` is set up in Route 53 with A records,
   the same Fastly addresses as `staging.open-vsx.org`.
   Origin and edge now enter Fastly the same way, so the comparison measures the edge service alone.
2. **Origin is faster than on 11-27 and 12-04, but runs vary a lot.** Cached origin p50 was
   151-201 ms today vs 234-241 ms on 11-27 and 369-506 ms on 12-04, with the same load and no known
   change to staging. As on 11-27, compare runs in pairs, not single numbers.
3. **No saturation at 50 req/s, no rate limiting.** No 429 or 5xx in any run. All failures are
   400/404 for `extensions.csv` / `extension-versions.csv` entries that staging does not have, at
   ~7% on both hosts. Staging never removes extensions, so this is a fixed baseline: the CSVs stay
   as they are, and only KO% well above ~7% or any 5xx signals a problem.
4. **The failed 12-04 run was the database outage, not load.** That run (`20261204160022491`, edge,
   cache-busted) reached its 40 req/s step at about 17:04 CET, the same time the
   `staging-postgresql-ha-postgresql-0`/`-2` pods stopped when their spot nodes were reclaimed. It shows 500/502 responses and 49% KO.
   All of today's runs held 40 and 50 req/s without errors.

## Open items

- Staging Postgres failover: on 12-04 two pods stopped together with no failover for ~8 minutes
  (`pgpool` has 0 replicas, the app connects to pod hostnames). Cause: they ran on spot nodes that
  AWS reclaimed, and the cluster does not act on AWS's spot interruption warning, so the pods were
  not drained beforehand.
- Remove the load generator's customer entry and enforce rate limits again once testing is done.
