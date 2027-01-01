# Changelog

## Unreleased

## 0.1.0

- First coordinated Maven Central release for Java 21. Import
  `io.github.carstenartur:document-bom:0.1.0` to align the eleven public
  modules. Remove the custom GitHub Maven repository when migrating.
- Published a CycloneDX 1.6 inventory and checksums alongside the distribution.
  The test module remains internal.

- Shared affine composition across raster rendering, SVG and page analysis
  through `PageTransform`. Added tests for transform order and clip restoration.
- Expanded coverage across all eleven libraries. Verification now requires
  80% aggregate line and branch coverage and zero CPD groups.

- Added a Maven quality profile for aggregate coverage, duplication checks
  and static analysis across the shared libraries.
- Configured Maven Release Plugin for local preparation and verification of
  a single version across the reactor. Existing consumer coordinates stay valid.

## 0.1.0-alpha.3

- Moved the shared Java implementation from AFP and JavaPostScript into
  [one repository](PROVENANCE.md). The Maven BOM aligns eleven Java 21
  libraries. Applications can select individual modules.
- Added provider selection by format, profile, ID and allowed effects.
  The [independent writer](examples/external-writer/README.md) demonstrates
  JVM service discovery and explicit composition for JavaScript and Wasm GC.
- Separated PCL, PWG Raster and IPP into dedicated packages. The PDF input
  adapter lives in AFP. See the [migration guide](MIGRATION.md) for changed
  imports and steps to replace bundled classes.
