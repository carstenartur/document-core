# Move from embedded Document Core sources

This guide covers the move from copies bundled with
[AFP and JavaPostScript](PROVENANCE.md) to the modular
`io.github.carstenartur:document-bom:0.1.0` build. The shared
libraries target Java 21. Use JDK 25 to build the interpreters.

## Replace the dependency set

1. Inventory the application, plugin folders and shared class loaders.
   Older interpreter and plugin JARs may contain classes under
   `io/github/carstenartur/document/`. Archive the complete working
   installation so you can restore it as a unit.
2. Choose compatible thin versions of both interpreters if they share a
   process. Verify the desired BOM version is available or install this
   checkout locally. Apply the [Maven configuration](README.md#use-maven)
   and declare the modules used directly by your application. Use matching stable versions across all three projects. The BOM manages the Document Core modules only.
3. Remove copied sources, extra source roots, local snapshot overrides,
   hand-built class paths and the old `-Ddocument.core.jar` switch. Rebuild
   from a clean output directory. A normal consumer build needs no sibling
   checkout and no source comparison.
4. Update the imports below and recompile callers. Deploy the application,
   its host plugins and one copy of each resolved shared module together.
   Keep older self-contained downloads in separate installations.

A Maven exclusion cannot remove classes embedded inside another JAR.
Mixing a bundled interpreter with the new modules can make behavior
depend on class path order or cause linkage errors. This also applies
to ImageJ and Fiji plugin directories.

## Update imports

Names in this table are relative to `io.github.carstenartur.document`.
The moves give each package a single owner. They break binary references
to the old qualified names, including nested classes. Update reflection
strings, generated sources and service configurations as well as imports.

| Previous name | New name | Artifact |
| --- | --- | --- |
| `print.Pcl5e` | `pcl5e.Pcl5e` | `document-pcl` |
| `print.PwgRaster` | `pwg.PwgRaster` | `document-pwg` |
| `print.IppPrinter` | `ipp.IppPrinter` | `document-ipp` |
| `pdf.PdfSource` | `input.pdf.PdfSource` | `pdf-input` in [AFP](https://github.com/carstenartur/afp/tree/main/pdf-input) |

`print.SheetPlan` stays in `document-print`. `pdf.PdfDocument` stays in
`document-pdf`. The optional PDFBox reader belongs to the AFP project
and has its own version outside this BOM. The PDF writer works without
the reader. `Page`, `DocumentJob` and `structure.Structure` keep their
names in the smaller `document-core` JAR. Use the
[module list](README.md#choose-modules) to locate other packages.

## Adapt runtime wiring

- **Rendering.** Pass a per-job `raster.RasterSource` for analysis, PCL
  and PWG output when selecting your own renderer. Convenience paths
  using `RasterSource.require()` need exactly one JVM service. The
  `document-desktop` module supplies one. Browser builds supply callbacks
  explicitly. The existing `analysis.JobAnalyzer.Raster` callback extends
  `RasterSource`.
- **Format selection.** `analysis.PrintInput` extends `spi.DocumentInput`.
  Existing analysis clients can continue calling their typed APIs.
  Register providers under the new service interface for
  [catalog discovery](README.md#add-or-select-a-plugin). Java service
  registrations for a subinterface are separate. Preserve every required
  `META-INF/services` entry when packaging an application.
- **Execution and printing.** A PostScript provider needs an explicit
  `EXECUTE_CODE` grant from the catalog host. Review other entry points
  separately, including automatic ImageIO reader selection and embedded
  PPML programs. Authorize sending a print job independently of encoding
  its bytes. Old entry points do not acquire a catalog policy automatically.

## Check the upgrade

Run these commands in each Maven consumer. Review the dependency tree
for one compatible set of shared versions. Optional modules used directly
by your code must be present even if an interpreter no longer brings
them in transitively.

```sh
mvn -B clean verify
mvn -B org.apache.maven.plugins:maven-dependency-plugin:3.11.0:tree \
  -Dincludes=io.github.carstenartur -Dverbose
```

Inspect the packaged JARs as well. A thin interpreter must contain no
shared classes under `io/github/carstenartur/document/`. Run the
[independent writer](examples/external-writer/README.md) with a trusted
fixture from each installed reader. Repeat with the two interpreter JARs
in the opposite order and compare the results. Test the actual host's
provider discovery, resource limits and failure handling. Compare
rendered output at identical dimensions, resolution, fonts and color
settings. Check structure, recipient boundaries and sheet choices
separately where the job requires them.

For later upgrades change the BOM version in each consumer independently.
Check the resolved tree and rerun that consumer's tests before shipping.
If an upgrade fails, restore the previous tested dependency set together
with its matching application and plugins. Published coordinates are
immutable. Fixes use a new version.
