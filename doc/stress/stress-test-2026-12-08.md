# Read-mix stress test: staging origin vs. edge, third round (2026-12-08)

Third round of the [2026-11-27](stress-test-2026-11-27.md) comparison, after the
[2026-12-07](stress-test-2026-12-07.md) rerun.

- **origin**: `https://staging.open-vsx.org`
- **edge**: `https://staging-compute.open-vsx.org`

## Setup

Same as 2026-12-07: `ReadMixStressSimulation` via `./gradlew perfStressReadMix`, default load
profile (10, 20, 30, 40, 50 req/s, 60 s each, 10 s ramps; 10,200 requests per run). Runs
alternated hosts (origin, edge, edge, origin), first 4 cached, then 4 with
`-Dstress.cacheBust=true`, after a 5 req/s smoke run. Runs took place 14:59-15:46 CET.

As on 2026-12-07, the load generator's IP range was set up as a customer (IP CIDR) on origin,
but rate limits were not enforced. Unlike 2026-12-07, the Postgres pods were not checked.

## Runs and results (all requests, ms)

Reports are in `server/build/reports/gatling/readmixstresssimulation-<id>/`.

| Report id           | Host   | Cache-bust | p50 | p75  | p95  | p99  | Mean | KO % |
|---------------------|--------|------------|----:|-----:|-----:|-----:|-----:|-----:|
| `20261208135957033` | edge   | no         |   - |    - |    - |    - |    - |    - |
| `20261208140012906` | origin | no         | 363 |  579 | 1118 | 1919 |  449 | 7.03 |
| `20261208140601059` | edge   | no         | 751 | 1354 | 2472 | 4572 |  977 | 7.09 |
| `20261208141147526` | edge   | no         | 377 |  648 | 1792 | 3536 |  546 | 6.95 |
| `20261208141733827` | origin | no         | 291 |  528 |  996 | 1748 |  442 | 7.12 |
| `20261208142319668` | origin | yes        | 304 |  504 | 1069 | 1821 |  425 | 7.00 |
| `20261208142906586` | edge   | yes        | 327 |  581 | 1266 | 2182 |  462 | 6.98 |
| `20261208143452072` | edge   | yes        | 307 |  545 | 1461 | 2416 |  476 | 7.13 |
| `20261208144038474` | origin | yes        | 227 |  446 | 1482 | 2547 |  429 | 7.06 |

The first row is the smoke run (25 requests). The slowest request type is again
`VSCodeAdapter.extensionQuery` (p50 355-514 ms outside run 2, p99 up to 4.9 s).

## Findings

1. **Caching makes no difference on either host.** Leaving out run 2, every run's p50 is
   227-377 ms, cached or cache-busted, origin or edge. On 2026-12-07 cache-busting roughly doubled
   p50. Origin responses carry `cache-control: no-cache, public` and show `x-cache: MISS` at every
   CDN layer, so the CDN in front of origin answers nothing from cache. The edge adds a layer that
   does hit (`age` ~30 min), yet sampled hits were not faster than origin misses.
2. **Edge has the longer tail.** p99 was 3.5-4.6 s for cached edge vs 1.7-1.9 s for cached origin;
   cache-busted, both are 1.8-2.5 s. The 2026-11-27 edge advantage came from DNS, not the
   edge service: `staging.edgecompute.app` is a CNAME to Fastly's
   `ecp.map.fastly.net`; `staging-compute.open-vsx.org` is set up in Route 53 with A records,
   the same Fastly addresses as `staging.open-vsx.org`.
   Both hosts now enter Fastly the same way, so these runs compare like with like.
3. **Run 2 was slow across the board.** Every request type's p50 roughly doubled for that run only
   (e.g. search 370 -> 752 ms), and run 3 against the same host was back to normal, which points at
   a staging-wide slowdown in that window rather than the edge. Cause unknown; Postgres was not
   checked.
4. **Overall latency is back at the 2026-12-04 level.** Cached origin p50 291-363 ms vs 151-201 ms on
   2026-12-07 and 369-506 ms on 2026-12-04. The 12-07 numbers look like the outlier.
5. **No saturation at 50 req/s.** No 429s (rate limits not enforced). KO stayed at the
   ~7% baseline (400/404 from CSV entries staging does not have); the only other errors were two
   500s on `VSCodeAdapter.extensionQuery` in run 6 (cache-busted edge).

## Open items

- Find out why origin responses are never cached (`cache-control: no-cache` on API responses) and
  whether that is intended.
- Find out why edge cache hits are not faster than origin misses.
- Look up the two `extensionQuery` 500s from run 6 (15:29-15:35 CET) in the server logs.
- Remove the load generator's customer entry and enforce rate limits again once testing is done.
- Get read access to the staging Postgres pods, or have someone check them, for future rounds.
