# Release Document Core

The [Maven Release Plugin](https://maven.apache.org/maven-release/maven-release-plugin/)
manages the parent, BOM, eleven libraries and test module together. Only the
parent, BOM and libraries go into the [Maven repository](https://github.com/carstenartur/document-core/tree/maven).
A consumer can keep its pinned BOM while development continues on a snapshot.

Use the [coordinated workflow](maven-central.md) for stable releases.
The instructions below describe local rehearsal and the legacy Maven branch.

## Check a development build

Use JDK 21, Maven 3.9, Git, Bash, Python 3.9 or newer and a path without
spaces. Start from the root of a clean checkout.

```sh
python3 -m unittest discover -s scripts
python3 scripts/release_check.py
mvn -B -ntp -Pquality,distribution clean install
python3 scripts/metrics.py
python3 scripts/stage.py --allow-snapshot
python3 scripts/sbom.py
bash scripts/check-consumer.sh
```

On snapshots the [release check](../scripts/release_check.py) runs
`release:prepare -DdryRun=true` on a temporary, local copy of the reactor
POMs. It checks every generated release and development descriptor and the
SCM tags. The rehearsal increments the final numeric component. For an
actual release the maintainer selects the versions. On a release checkout
the check requires a matching `v<version>` SCM tag in the parent POM.

The full build runs the tests and [code quality checks](metrics.md).
Staging validates class ownership, API compatibility, plugin registration,
licenses and archive contents. It creates `target/repository/` and checksums
for each POM, binary, source archive and Javadoc archive. The
[software bill of materials](sbom.md) records the binary hashes.
The consumer check uses a fresh cache and enables snapshot resolution only
for a local snapshot fixture. CI also [runs the writer](../examples/external-writer/README.md#browser-targets)
on JavaScript and Wasm GC with Node 24.

## Prepare and perform locally

Use a **disposable clone** with a clean worktree, Git author identity and
a branch based on the reviewed main commit. Inspect the POM and choose
unused versions before running the following example. The example creates
two local commits and an annotated tag. It changes the local Maven cache.

```sh
mvn -B -ntp release:prepare -Dresume=false \
  -DreleaseVersion=0.1.0 \
  -DdevelopmentVersion=0.1.1-SNAPSHOT
mvn -B -ntp release:perform
cd target/checkout
python3 scripts/release_check.py
python3 scripts/stage.py
python3 scripts/sbom.py
bash scripts/check-consumer.sh
```

`release:prepare` verifies the reactor, tags the release commit locally
and advances the branch to the next snapshot. The [parent POM](../pom.xml)
sets `pushChanges=false`. With `localCheckout=true`, `release:perform`
checks out the local tag and runs `clean install` with the distribution
profile. Neither goal deploys binaries or pushes a Git ref. Discard the
clone after a rehearsal.

## Publish a reviewed version

1. Confirm the new version is unused on the Maven branch and there is no
   conflicting Git tag. Review release notes, attribution, the module graph
   and compatibility with AFP and JavaPostScript.
2. Open a release PR from a branch pointing at the **release commit**,
   for example `git branch release/0.1.0 'v0.1.0^{commit}'`.
   Push just this branch for review. Keep the next development commit
   separate and keep the tag local. Review the PR's verification reports.
3. A merge of the release POMs triggers the [main workflow](../.github/workflows/ci.yml).
   After verification it downloads that run's staged tree and
   [appends the version](../scripts/publish.sh) to the Maven branch.
   Snapshots cannot run this job. The publisher independently rejects
   snapshot directories and never overwrites a version.
4. Check the publication job, compare the remote files to the staged
   checksums and [resolve the BOM from an empty Maven cache](../README.md#use-maven).
   An existing version can cause publication to skip. Check the files before
   announcing availability. Only publish a tag matching the verified source
   tree. A squash merge may have changed the commit ID.
5. Apply the plugin's next development commit on a branch off the merged
   main, update the public version examples and changelog, and submit that
   snapshot in a follow-up PR. Update each downstream BOM independently.

For a correction, prepare a new version. Never replace artifacts behind a
version that consumers can already resolve.
