<!--
Do not describe an undisclosed vulnerability here: report it as described in SECURITY.md.

The title becomes the squash commit on main, so use a Conventional Commit prefix
(feat:, fix:, docs:, chore:, test:, style:, build:, ci:), e.g. `fix(cli): ...`.
Contributors who are not committers sign the Eclipse Contributor Agreement and add a
Signed-off-by line to each commit (see CONTRIBUTING.md).

Remove any section that does not apply.
-->

## Description

<!-- What changes and why, starting with the effect on users, publishers or operators. -->

Fixes #

### Type of change

- [ ] Bug fix
- [ ] New feature
- [ ] Breaking change
- [ ] Documentation only
- [ ] Refactoring or internal change (no change in behavior)
- [ ] Build, CI or dependencies

### Breaking changes

<!-- Who must act (API clients, deployments, consumers of the openvsx-webui library or the ovsx CLI)
and how: configuration, database migration, deploy order. Remove this section otherwise. -->

## Tests

<!-- The tests added or changed. For a bug fix, confirm the new test fails without the fix.
If no test is added, say why. List the checks you ran, e.g. `./gradlew check`, `yarn test`,
`yarn lint`, and any manual testing (e.g. the docker compose setup in doc/development.md). -->

### Screenshots

<!-- For visible web UI changes. Remove this section otherwise. -->

## Checklist

- [ ] Change log entry under `[next]` in each affected component's `CHANGELOG.md` (not needed for tests, CI, docs or refactorings)
- [ ] `doc/configuration.md` updated for a new or changed configuration property
- [ ] Database changes come as a new Flyway migration
- [ ] New source files carry the EPL-2.0 license header
