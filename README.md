# Document Core

AFP, JavaPostScript and Document Core share the same release number. The next target is **0.1.0**. Development builds use `-SNAPSHOT`. Download links below identify previously published builds. [Release process](docs/maven-central.md)

**Java 21 libraries for streaming document pages, rendering and printing**

[![Build](https://github.com/carstenartur/document-core/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/carstenartur/document-core/actions/workflows/ci.yml)
[![Java 21](https://img.shields.io/badge/Java-21-27516d)](#build-from-source)
[![Maven BOM](https://img.shields.io/badge/Maven_BOM-0.1.0--alpha.3-27516d)](#use-maven)
[![License](https://img.shields.io/badge/license-MIT-147369)](LICENSE)
[![SBOM](https://img.shields.io/badge/SBOM-CycloneDX_1.6-27516d)](docs/sbom.md)
[![Cite](https://img.shields.io/badge/Cite-CFF_1.2.0-27516d)](CITATION.cff)

[![JUnit tests](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fcarstenartur%2Fdocument-core%2Fmetrics%2Ftests.json)](docs/metrics.md)
[![Line coverage](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fcarstenartur%2Fdocument-core%2Fmetrics%2Flines.json)](docs/metrics.md)
[![Branch coverage](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fcarstenartur%2Fdocument-core%2Fmetrics%2Fbranches.json)](docs/metrics.md)
[![CPD groups](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fcarstenartur%2Fdocument-core%2Fmetrics%2Fcpd.json)](docs/metrics.md)
[![SpotBugs](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fcarstenartur%2Fdocument-core%2Fmetrics%2Fspotbugs.json)](docs/metrics.md)

Document Core connects page sources to output plugins. A host
can stream pages from [AFP](https://github.com/carstenartur/afp) or
[JavaPostScript](https://github.com/carstenartur/JavaPostScript), generate
its own pages, or add a format in a separate JAR. A program that only writes
SVG needs two libraries, `document-core` and `document-svg`.

[Maven setup](#use-maven) · [Write a page](#write-a-page) · [Module map](#choose-modules) ·
[Plugin example](examples/external-writer/README.md) · [Migration](MIGRATION.md) · [Changelog](CHANGELOG.md)

## Build from source

Use JDK 21 or newer and Maven 3.9. Run `mvn -B clean verify` from this
checkout to build and test the modules. Run `mvn -B clean install` to make
the current version available to a local application. Both commands work
without either interpreter checkout. The build targets Java 21.

## Use Maven

The example uses the published [`0.1.0-alpha.3` BOM](https://github.com/carstenartur/document-core/tree/maven/io/github/carstenartur/document-bom/0.1.0-alpha.3).
For a local development build, install the checkout and substitute the
version from the [parent POM](pom.xml). The example configures the public,
credential-free repository, imports the
[bill of materials](document-bom/pom.xml) and selects the two libraries
for the example. Merge these sections into the application's POM.

```xml
<repositories>
  <repository>
    <id>document-core-releases</id>
    <url>https://raw.githubusercontent.com/carstenartur/document-core/maven/</url>
    <releases><checksumPolicy>fail</checksumPolicy></releases>
    <snapshots><enabled>false</enabled></snapshots>
  </repository>
</repositories>
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>io.github.carstenartur</groupId>
      <artifactId>document-bom</artifactId>
      <version>0.1.0-alpha.3</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>
<dependencies>
  <dependency>
    <groupId>io.github.carstenartur</groupId>
    <artifactId>document-core</artifactId>
  </dependency>
  <dependency>
    <groupId>io.github.carstenartur</groupId>
    <artifactId>document-svg</artifactId>
  </dependency>
</dependencies>
```

The BOM manages versions. Only the dependencies you select and their
transitive dependencies enter the application. To verify remote resolution
after publication, run the following in a fresh consumer project. The
temporary Maven cache keeps previously installed artifacts out of this check.

```sh
cache=$(mktemp -d)
mvn -B -C -Dmaven.repo.local="$cache" \
  org.apache.maven.plugins:maven-dependency-plugin:3.11.0:tree \
  -Dincludes=io.github.carstenartur
```

Check the downloaded repository URLs and the two library versions. Maven
checksums detect transfer errors. For an independently pinned build, also
compare the resolved files with checksums from a reviewed release commit.

## Write a page

This example uses a fixed set of providers. Run it with the two libraries
above to write a single SVG to standard output. Page coordinates are in
points, measured from the top left.

```java
import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.spi.PluginCatalog;
import io.github.carstenartur.document.svg.SvgOutput;
import java.io.IOException;
import java.util.List;

public class HelloSvg {
    public static void main(String[] args) throws IOException {
        var catalog = PluginCatalog.of(List.of(), List.of(new SvgOutput()));
        var page = new Page() {
            public double width() { return 144; }
            public double height() { return 48; }
            public void replay(Canvas canvas) throws IOException {
                canvas.text("sans-serif", "Hello, SVG", 18, 12, 30, 0xFF174673);
            }
        };
        var writer = catalog.output("svg");
        DocumentJob.run(sink -> sink.accept(page), writer.target(System.out),
                DocumentJob.Limits.DEFAULT);
    }
}
```

[DocumentJob](document-core/src/main/java/io/github/carstenartur/document/DocumentJob.java)
runs synchronously. The source emits pages once. A target can replay a
borrowed page during its callback, for example to render several strips.
Consume borrowed buffers immediately. Create a fresh target per job.
The caller closes streams and discards partial output on failure. For
file delivery, write to a temporary file and publish it only after success.

Limits cover page count, replay operations, image pixel visits and the
destination strip buffer. Replays consume the same job budget. Parsers,
codecs, fonts, caches and any output the host retains need their own limits.

## Choose modules

Each row names a Maven artifact in `io.github.carstenartur`. The base JAR
compiles against `java.base` alone and registers no format.

| Artifact | Responsibility | Integration choice |
| --- | --- | --- |
| [document-core](document-core) | Pages, replay, logical structure, jobs, budgets and provider interfaces | Implement a page source or target in your own module |
| [document-render](document-render) | Font utilities, codecs, rasterization and strip rendering | Supply text and image callbacks as needed |
| [document-analysis](document-analysis) | Resource inspection, coverage, cost estimates and job comparisons | Choose render settings and tariffs |
| [document-svg](document-svg) | `svg` output | One page per stream, or use `SvgTarget` for a callback per page |
| [document-pdf](document-pdf) | `pdf` output, PDF objects and raster export | Supply a trusted embeddable font for text and configure print profiles explicitly |
| [document-fo](document-fo) | `xsl-fo` output | The default provider needs logical reading order |
| [document-print](document-print) | Sheet planning | Decide sheet boundaries and media |
| [document-pcl](document-pcl) | PCL 5e | Construct `PclOutput` with a sheet plan, resolution, tray mapping and raster session supplier |
| [document-pwg](document-pwg) | `pwg-raster` encoding | The default is 300 dpi sRGB and requires a raster service |
| [document-ipp](document-ipp) | IPP transport | Authorize and invoke printer submission separately |
| [document-desktop](document-desktop) | Java2D, ICC, ImageIO support and a JVM raster service | Requires `java.desktop`. Format-specific ImageIO plugins live with their hosts |

Keep parsing, execution, resource scopes and native rewriting with each
format owner. A page replay describes visible marks. Logical structure
and production decisions such as recipient boundaries and duplex rules
need explicit data. Use a native path when the source stream itself
must survive, for example for an AFP reprint.

## Add or select a plugin

Implement [DocumentInput](document-core/src/main/java/io/github/carstenartur/document/spi/DocumentInput.java)
or [DocumentOutput](document-core/src/main/java/io/github/carstenartur/document/spi/DocumentOutput.java)
in a separate module. Each factory creates fresh job state. Use typed
constructors when settings such as font data or tray mappings vary by job.

- For fixed applications and TeaVM builds, use `PluginCatalog.of(inputs, outputs)`
  with explicit instances. The [example writer](examples/external-writer/README.md)
  exercises the same factory on the JVM, JavaScript and Wasm GC.
- On a trusted JVM class path, opt into `PluginCatalog.discover(loader)`.
  It loads factories from `META-INF/services` using the qualified name of
  the corresponding interface. Discovery runs provider constructors.
  Keep untrusted JARs outside the process. A class loader provides no sandbox.
- Select by direction, format, profile, optional ID and allowed effects.
  For example, `catalog.output("svg", "default", "svg", java.util.Set.of())`
  requests a specific passive writer. Duplicate IDs within a direction fail
  at registration. Missing, incompatible or ambiguous selections fail before
  a provider opens a document. Class path order cannot break a tie.

The default descriptor uses the format as its ID and declares no effects.
Override it for additional profiles, a distinct ID or any use of code
execution, external resources or networking. The short selectors grant
none of these effects. Declarations rely on trusted implementations.
Grant PostScript execution deliberately. Separate host mechanisms such as
ImageIO discovery and PPML decoders require their own controls. Isolate
untrusted programs in a restricted process with memory and time limits.

### Require fidelity

A writer's format alone cannot promise searchable text or press colors.
Before writing a header, use `writer.target(stream, policy, requirements)`
to check the required `ConversionPolicy.Feature` values. The one-argument
overload skips this check. `ConversionPolicy.strict()` accepts only declared
preservation. An application can approve an exact change such as rendering
vectors as pixels for a proof. Unknown handling always fails a required check.

The [policy](document-core/src/main/java/io/github/carstenartur/document/spi/ConversionPolicy.java)
relies on supplied requirements and provider declarations. It cannot infer
them from arbitrary page content. Check later discoveries with `policy.check`
before applying a conversion and propagate rejections. Per-job counts
and bounded diagnostic samples record decisions without document text.

## Quality and contributions

[Code metrics](docs/metrics.md) cover all eleven libraries and include
cross-module tests. The badges reflect the most recent successful
`main` measurement. For raw counters and the measured commit, see
[summary.json](https://github.com/carstenartur/document-core/blob/metrics/summary.json).

```sh
python3 -m unittest discover -s scripts
mvn -B -ntp -Pquality clean verify
python3 scripts/architecture.py
python3 scripts/metrics.py
```

[Contributing](CONTRIBUTING.md) · [Security](SECURITY.md) ·
[Source history](PROVENANCE.md) · [Citation](CITATION.cff) · [MIT license](LICENSE)

## Release process

The [release guide](docs/releasing.md) covers Maven Release Plugin
preparation, a local tag checkout, isolated consumer tests and publication.
Development snapshots stay local or in CI artifacts. A verified release on
`main` supplies the exact staged files for the [Maven branch](https://github.com/carstenartur/document-core/tree/maven).
The [CycloneDX inventory](docs/sbom.md) lists the binary checksums and
dependencies for the build.
