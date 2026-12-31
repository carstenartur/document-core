# Document Core

Document Core connects page sources to output writers in Java 21. A host
can stream pages from [AFP](https://github.com/carstenartur/afp) or
[JavaPostScript](https://github.com/carstenartur/JavaPostScript), generate
its own pages, or add a format in a separate JAR. A program that only writes
SVG needs two libraries, `document-core` and `document-svg`.

[MIT license](LICENSE) · [Source history](PROVENANCE.md) ·
[Migration from embedded copies](MIGRATION.md) · [Independent writer](examples/external-writer/README.md)

## Build from source

Use JDK 21 or newer and Maven 3.9. Run `mvn -B clean verify` from this
checkout to build and test the modules. Run `mvn -B clean install` to make
the current version available to a local application. Both commands work
without either interpreter checkout. The build targets Java 21.

## Use Maven

This checkout targets `0.1.0-alpha.3`. For a local build, install it as
above. For remote resolution, first check that the requested version has
passed [publication](#release-process) on the `maven` branch. The example
below configures that public, credential-free repository, imports the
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

## Release process

Use the following checks from a fresh checkout for a distribution candidate.
They require a Bash shell, Python 3 and a checkout path without spaces.

```sh
python3 scripts/test_architecture.py
mvn -B -ntp -Pdistribution clean install
python3 scripts/stage.py
bash scripts/check-consumer.sh
```

[Staging](scripts/stage.py) validates the [module boundaries](scripts/architecture.py),
service entries, MIT notices and archives. It writes the parent, BOM and
library POMs, binaries, sources and Javadoc with SHA-1, SHA-256 and SHA-512
checksums to `target/repository`. The internal `document-tests` module
stays out of the release. The [consumer check](scripts/check-consumer.sh)
resolves the staged files in an empty Maven cache, runs an external writer
and checks that an SVG consumer resolves exactly the expected two JARs.

The [workflow](.github/workflows/ci.yml) also runs the browser example
with Node 24. Pull requests verify the candidate. A successful push build
on the upstream `main` branch supplies the verified artifact tree to the
[publisher](scripts/publish.sh). It appends a new version to `maven`
without rebuilding. Existing versions are skipped. To ship a correction,
choose a new version for the parent, BOM and all modules, update the example
and test the consumers against it. Check the publication job and verify
remote resolution before updating downstream projects.
