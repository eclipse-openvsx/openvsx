# Read-mix stress test: staging origin vs. edge (2026-11-27)

## Goal

Compare read latency of the same workload against two deployments of the staging registry:

- **origin**: `https://staging.open-vsx.org`
- **edge**: `https://staging.edgecompute.app` (edge/CDN layer in front of the same origin)

## Tooling

New Gatling simulation `ReadMixStressSimulation` with Gradle task `perfStressReadMix`
(commit `55093681`, PR #2477; see `src/gatling/README.md`, section "Stress test").

- Open model, one request per virtual user, shared connections (no per-request TLS handshake).
- Read-only, weighted request mix:

  | Weight | Request                                                         |
  |-------:|-----------------------------------------------------------------|
  |    25% | `POST /vscode/gallery/extensionquery` (VSCodeAdapter.extensionQuery) |
  |    20% | `GET /api/{ns}/{name}` (getExtension)                           |
  |    15% | `GET /api/-/search` (search)                                    |
  |    10% | `GET /api/{ns}/{name}/{version}` (getExtensionVersion)          |
  |    10% | `GET /api/v2/-/query` (getQueryV2)                              |
  |    10% | `GET /vscode/unpkg/.../extension.vsixmanifest` (VSCodeAdapter.browse) |
  |     5% | `GET /api/{ns}/{name}/version-references`                       |
  |     5% | `GET /api/{ns}`                                                 |

- Load profile used for all full runs (defaults): 5 steps of 10, 20, 30, 40, 50 req/s, 60 s each,
  10 s ramps between steps: 340 s, **10,200 requests per run**, ~30 req/s average.
- `-Dstress.cacheBust=true` adds a random `cb` query parameter to every request so no cache layer
  can answer; the run then measures the full path to the origin.
- The load generator was exempted from rate limiting for the duration of the test (otherwise both
  runs measure the limiter).

## Runs

Runs alternated between hosts so neither consistently benefited from the other warming the origin.
Reports are in `server/build/reports/gatling/readmixstresssimulation-<id>/`.

| Report id           | Host   | Cache-bust | Notes                    |
|---------------------|--------|------------|--------------------------|
| `20261127134911040` | origin | no         | 5-request smoke test     |
| `20261127135724440` | origin | no         | full run                 |
| `20261127140310883` | edge   | no         | full run                 |
| `20261127140854789` | edge   | no         | full run                 |
| `20261127141440083` | origin | no         | full run                 |
| `20261127144526090` | edge   | yes        | 10-request smoke test    |
| `20261127144540208` | edge   | yes        | 10-request smoke test    |
| `20261127144604710` | origin | yes        | full run                 |
| `20261127145151189` | edge   | yes        | full run                 |
| `20261127145735112` | edge   | yes        | full run                 |
| `20261127150320702` | origin | yes        | full run                 |

## Results (all requests, ms)

| Run                   | Host   | p50 | p75  | p95  | p99  | Mean | KO %  |
|-----------------------|--------|----:|-----:|-----:|-----:|-----:|------:|
| cached `135724440`    | origin | 234 |  493 | 1117 | 1891 |  361 | 7.02  |
| cached `141440083`    | origin | 241 |  485 | 1007 | 1714 |  348 | 6.93  |
| cached `140310883`    | edge   |  51 |   58 |  117 |  153 |   60 | 7.07  |
| cached `140854789`    | edge   |  50 |   57 |  115 |  152 |   58 | 6.95  |
| cache-bust `144604710`| origin | 324 |  546 | 1117 | 1821 |  427 | 7.04  |
| cache-bust `150320702`| origin | 558 | 1074 | 2368 | 4326 |  838 | 7.11  |
| cache-bust `145151189`| edge   | 122 |  159 |  222 |  288 |  139 | 7.10  |
| cache-bust `145735112`| edge   | 130 |  165 |  239 |  388 |  148 | 6.94  |

Slowest request type in every run is `VSCodeAdapter.extensionQuery` (cache-bust p50: edge ~170 ms,
origin 468 / 799 ms; origin p99 up to 6.3 s).

## Findings

1. **Edge is faster in both modes.** With caches allowed, edge p50 is ~50 ms vs ~240 ms on origin,
   and p99 ~150 ms vs ~1.7-1.9 s. With every cache defeated, edge p50 is ~125 ms vs 324-558 ms on
   origin, and p99 290-390 ms vs 1.8-4.3 s.
2. **The edge advantage is not only caching.** Cache-busted requests still go edge -> origin, yet
   the tail is 5-10x tighter than hitting `staging.open-vsx.org` directly. A 20-request uncached
   spot check earlier showed the same (p50 186 vs 636 ms). The difference is likely in the path in
   front of the origin (routing/proxying of `staging.open-vsx.org`, or the edge's warm connections
   to the origin), not in the application itself; not verified further. Later traced to DNS: see
   the [2026-12-07](stress-test-2026-12-07.md) report, finding 1.
3. **The edge serves stale responses.** Cached GETs came back with `Age` up to 1557 s even though
   the origin sends `no-cache`. Freshness behaviour on the edge needs a decision before it fronts
   production (e.g. a newly published version not being visible for ~25 min).
4. **Origin latency varies a lot between runs.** The two cache-busted origin runs differ by 1.7x at
   p50 and 2.4x at p99 under identical load; compare runs in pairs, not single numbers.
5. **No saturation at 50 req/s.** Neither host produced errors attributable to load; throughput
   tracked the injected rate.
6. **~7% failures are test data, identical on both hosts.** `getExtensionVersion` and
   `VSCodeAdapter.browse` fail ~27% and `getExtension` ~7.6% because `extension-versions.csv` /
   `extensions.csv` reference versions/extensions that no longer exist on staging (404/400). The
   failure counts match across hosts, so they do not affect the comparison, but the CSVs should be
   refreshed from staging data.

## Open items

- Remove the rate-limit exemption for the load generator now that testing is done.
- Refresh the Gatling CSV data so the stress test runs without spurious 404s.
- Decide the edge caching policy (respect origin `Cache-Control`, or set explicit TTLs per endpoint).
- Optionally rerun at a higher `stress.peakRps` to find where either path starts to degrade.
