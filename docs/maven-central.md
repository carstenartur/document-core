# Coordinated release

AFP, JavaPostScript and Document Core share the same stable version.
Use **Actions → Coordinated release** on `main` once per repository.
Start with Document Core. Wait for its BOM and libraries to resolve from
Maven Central before starting AFP and JavaPostScript in either order.
No cross-repository token is needed.

## Before publishing

- Use the release number without a prefix or suffix, for example `0.1.0`
  for a development checkout at `0.1.0-SNAPSHOT`. Review notes, licensing,
  dependency pins, the Central namespace and the availability of the tag.
- Enable the repository in Zenodo. A published GitHub release triggers
  archiving. Check the version DOI there afterwards. The repository supplies
  `.zenodo.json` metadata and a citation file.
- Protect the `release` environment with reviewers and restrict it to main.
  Set `CENTRAL_USERNAME` and `CENTRAL_PASSWORD` from a Central token,
  `MAVEN_GPG_KEY` (armored private key), `MAVEN_GPG_PASSPHRASE` and
  optionally `MAVEN_GPG_FINGERPRINT`. Publish the public key in advance.
  Allow GitHub Actions to create release tags and review branches.

- Run the default **verify** mode. It builds the release checkout and a
  patch for the next snapshot. Nothing is signed, tagged or published.
  Review the workflow artifact and confirm all required main checks passed
  for the selected revision.

## Publish an approved version

Select **publish** and type `publish 0.1.0` for that version. A push, PR or
tag cannot trigger this workflow. The Maven Release Plugin produces release
and next-development POMs in a disposable Git repository. The workflow
checks those versions, synchronizes the remaining metadata and builds a
local commit. The release tag points at that tested commit.

The release includes the parent, BOM and eleven public libraries. The test module stays private. This project has no npm package.

The workflow signs Maven artifacts using the BC signer, creates a single
Central bundle per project and waits for the Portal to report `PUBLISHED`.
Only then does it push the tag and create a GitHub release with SHA-256
checksums.
The last job pushes `dev/after-0.1.0` for review with `0.1.1-SNAPSHOT`
in this example. Open a PR from this branch and review it before merging.
The workflow never pushes directly to main.

If a service fails, check the logged deployment ID, Git tag, GitHub release
and registry state before taking action. Published coordinates are immutable.
Do not start a second publication for an existing version. Use the verified
release files to recover missing steps. The separate **Maven Central from
source** workflow supports manual staging of already tagged components.
Never use both workflows for the same coordinates.
