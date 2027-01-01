# Software bill of materials

The [verification workflow](../.github/workflows/ci.yml) generates
`document-core.cdx.json` in [CycloneDX 1.6 JSON format](https://github.com/CycloneDX/specification/blob/1.6/schema/bom-1.6.schema.json).
Use the file from the workflow run for the commit you built. A snapshot version
can identify several builds, so compare the binary hashes as well.

## Scope

Each library in the staged Maven distribution has a package URL, MIT license
identifier and SHA-256 hash of its binary JAR. The dependency graph records
direct dependencies. For example, `document-ipp` depends on `document-pwg`.
Follow its edges to see the additional libraries needed for IPP.

The inventory covers the whole distribution. Applications can select a subset.
The parent POM and the Maven BOM supply build and version information. Their
package URLs and SHA-256 hashes appear in `metadata.properties`. Test fixtures,
development tools, source archives and generated API documentation are outside
the runtime inventory. The JDK and any providers supplied by an application
belong in that application's inventory.

## Generate locally

Run from the root of a clean checkout with JDK 21, Maven 3.9 and Python 3.

```sh
python3 scripts/test_sbom.py
mvn -B -ntp -Pdistribution clean install
python3 scripts/stage.py --allow-snapshot
python3 scripts/sbom.py
```

Staging runs the [architecture checks](../scripts/architecture.py). The
[generator](../scripts/sbom.py) reads the staged files, checks their SHA-256
sidecars and compares the POM dependencies with the approved module graph.
It writes `target/document-core.cdx.json` alongside `target/repository/`.
Generation uses only the Python standard library and local files. The Maven
build may need to download build tools or test dependencies.

For a release, omit `--allow-snapshot`. Staging a snapshot locally does not
publish it. To verify a downloaded JAR, run `sha256sum path/to/library.jar`
or `shasum -a 256 path/to/library.jar` and compare the result with
`hashes[].content` for the matching Maven package URL.

## Release checks

Both coordinated release modes fetch the official CycloneDX 1.6 and SPDX
schemas over HTTPS and verify pinned SHA-256 digests before validation with
jsonschema 4.23.0. Review upstream changes before updating the digests in
`scripts/validate-sbom.py`. The bundle check reconstructs the inventory,
compares every payload with staging, recalculates its checksums and checks
its detached signature against the configured fingerprint. Download
`document-core.cdx.json` and `SHA256SUMS` from the same GitHub release.
