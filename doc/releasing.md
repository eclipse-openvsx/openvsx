# Releasing Open VSX

The repository releases three components independently. Each is released by pushing a tag, which
starts a workflow that builds and publishes it.

| Component | Tag | Workflow | Publishes |
|---|---|---|---|
| `cli` | `cli-X.Y.Z` | [`publish-cli.yml`](../.github/workflows/publish-cli.yml) | [`ovsx`](https://www.npmjs.com/package/ovsx) on npm, GitHub release "CLI vX.Y.Z" |
| `webui` | `webui-X.Y.Z` | [`publish-webui.yml`](../.github/workflows/publish-webui.yml) | [`openvsx-webui`](https://www.npmjs.com/package/openvsx-webui) on npm, GitHub release "Frontend Library vX.Y.Z" |
| `openvsx` (server) | `vX.Y.Z` | [`release.yml`](../.github/workflows/release.yml) | `openvsx-server` and `openvsx-webui` images on ghcr.io with their SBOMs, GitHub release "vX.Y.Z" marked as latest |

The server release always ships the web UI image built from the same commit, so its release notes
are the server and web UI change log sections since the previous `v*` tag
([`scripts/release-notes.sh`](../scripts/release-notes.sh)). The npm releases use their own
component's change log section.

## Releasing a component

Releases of the current version line are made from `main`. Patch releases of an older line are made
from its maintenance branch, such as `1.3.x`.

1. Merge a commit `chore: prepare for <component> X.Y.Z release` that
   - renames `## [next] (unreleased)` in the component's `CHANGELOG.md` to `## [X.Y.Z] - YYYY-MM-DD`,
   - for `cli` and `webui`, sets `version` in its `package.json` to `X.Y.Z`,
   - for `openvsx`, changes every `Unreleased` compatibility in
     [`doc/configuration.md`](configuration.md) to `Since X.Y.Z`.
2. Run `scripts/release.sh <cli|webui|openvsx> X.Y.Z` on that commit, with no uncommitted changes.
   It needs [`gh`](https://cli.github.com), logged in, and permission to push tags and branches.
3. Check that the workflow passed and that the npm package, images and GitHub release are there.
4. Merge the pull request that opens the next development cycle (see below), before other pull
   requests add change log entries.

`release.sh` refuses to release while

- the change log still starts with `[next]`,
- the `package.json` version of `cli` or `webui` differs from `X.Y.Z`,
- for `openvsx`, a dependency override in `server/build.gradle` is behind the Spring Boot BOM
  (`server/scripts/dependency-override-check.sh`; needs [jbang](https://www.jbang.dev)) or
  `doc/configuration.md` marks a property as `Unreleased`,
- there are uncommitted changes, `HEAD` is not a branch, or the tag or the pull request branch
  `release/open-<component>-<next version>` already exists.

It then tags the commit, pushes the tag, and opens a pull request against the release branch with
the commit `chore: open the <component> X.Y+1.0 development cycle` (X.Y.Z+1 on a maintenance
branch), which

- adds an empty `## [next] (unreleased)` section to the change log,
- sets the `cli` or `webui` `package.json` version to `X.Y+1.0-dev.0`, or the server's
  `ovsx.registry.version` in `server/src/dev/resources/application.yml` to `vX.Y+1.0-dev`.

The local branch `release/open-<component>-<next version>` can be deleted once that pull request is
merged.

## Release candidates

A `cli` or `webui` version with an `-rc` suffix, such as `scripts/release.sh cli 1.6.0-rc1`, is
published to npm under the `next` dist-tag, without a GitHub release. The server has no candidates:
any `v*` tag is a full release. The same checks apply, so the `package.json` version must name the
candidate and the change log must not start with `[next]`. The script only tags it: a candidate does
not open a new development cycle.

## After a server release

Every server release is also recorded on the
[Eclipse project page](https://projects.eclipse.org/projects/ecd.openvsx). A project lead can add
the missing ones:

```bash
scripts/eclipse-release-diff.sh           # lists server releases missing there
scripts/eclipse-release-sync.sh           # dry run
scripts/eclipse-release-sync.sh --apply   # creates them
```

The sync script needs the `Cookie` header value of a logged-in browser session (`SSESS...=...`) in
`~/.eclipse-cookie` (mode 600), or in the file `ECLIPSE_COOKIE_FILE` names.
