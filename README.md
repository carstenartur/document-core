# Document Core

`io.github.carstenartur:document-core:0.1.0-alpha.2-SNAPSHOT` is a standalone MIT Java 21
library with no runtime Maven dependencies. It can be built from this directory
alone with `mvn verify` or installed locally with `mvn install`. The sources
originate in AFP and JavaPostScript (including revision ec052966 of the latter).
Each interpreter owns its input, resource scopes and print policy.
The [ImageIO providers](../docs/imageio.md) share `DocumentReadParam` for resolution
and `DocumentImageReader` for region, sampling and destination bounds.
The [optional PPML module](../docs/ppml.md) also uses this core through
AFP. It adds a page source, reusable object placement and proof conversion
without introducing an XML or PDFBox dependency into Document Core.

## Building the consumers

Use JDK 25 for both interpreters. Check out the projects as sibling
directories named `afp` and `JavaPostScript`. A known matching pair is
[AFP b65267e](https://github.com/carstenartur/afp/commit/b65267e88ff97806ad738f5ec3b91cc612360792)
and [JavaPostScript cb4344e](https://github.com/carstenartur/JavaPostScript/commit/cb4344ec3ebebe5aa3d7e2a1c8130dea74169ae3).
For another pair, verify the sources before building.

Run the commands below from `afp`. The Python script resolves its argument
from the current directory. Maven resolves the module path from
`integration/pom.xml`.

```sh
python3 integration/check-core.py ../JavaPostScript
mvn -f integration/pom.xml -Ddocument.core.jar -Dpostscript.dir=../../JavaPostScript verify
```

This reactor builds one copy of the core and uses that artifact for both
interpreters. For separate thin builds first run `mvn -f document-core/pom.xml install`
here, then `mvn -Ddocument.core.jar clean verify` in each consumer.
The coordinate is a local development snapshot. No package registry is required.

Each standalone build compiles a copy of the core. Use the reactor when
combining the libraries so only one copy of the shared classes is loaded.
The source of record is this repository. When synchronizing JavaPostScript,
compare the Git tree for document-core/src/main/java in both checkouts,
including its font, raster, desktop and PDF packages. Keep its MIT notice.
AFP preview and JavaPostScript TeaVM consume only reachable portable code.

See [portable document jobs](../docs/document-jobs.md) for the synchronous driver, target capabilities and limits.

### Adding PPML

The [PPML reactor](../ppml/reactor.xml) builds AFP and PPML together.
It is separate from the JavaPostScript integration reactor. For a
standalone PPML build, [run the PPML checks](../docs/developer-guide.md#verify-the-ppml-module)
from the AFP root. For [PostScript artwork in PPML](../docs/ppml.md#use-javapostscript),
use JavaPostScript classes from a matching thin build with the core
already supplied by the standalone AFP JAR. PostScript execution is opt-in.

## Ownership and limits

| Package | Shared behavior | Consumer responsibility |
|---|---|---|
| document | Page replay, paths, strokes, clipping, images and text | Interpret coordinates and resolve resources |
| analysis | [Page coverage, cost estimates and reports](../docs/document-jobs.md#analyze-a-print-job), [AFP and PostScript comparison](../docs/document-jobs.md#compare-afp-and-postscript) | Register the input providers, choose resolution and tariffs, review fallback fonts and ambiguous page matches |
| structure and fo | Logical nodes, provenance and [XSL-FO text output](../docs/document-jobs.md#additional-channels) | Supply the reading order or explicitly allow source order |
| svg | [Per-page SVG](../docs/document-jobs.md#portable-svg-pages) and a payload budget | Store the page and review font substitution |
| font | Unicode cmap formats 0, 4, 6, 10, 12 and 13, Type 1 charstring tokens, fixed-instance variation metrics and bounded TrueType fitting | FOCA mappings, PostScript font dictionaries, shaping, font embedding permissions |
| raster | MSB-first T.4/T.6, sequential/progressive JPEG, 4×4 polygon scan conversion and page rasterization | Choose codecs and enforce document budgets. The portable JPEG decoder caps input and output samples at one million each |
| desktop | ImageIO JPEG, CCITT strip reader, sRGB checks and AWT adapters | Supply trusted color profiles, RGB or straight ARGB surfaces and fallbacks |
| desktop | [Page comparison and raster callbacks](../docs/production.md), [CMYK production profiles](../docs/production-pdf.md) | Supply trusted local fonts and ICC data, verify press conditions |
| print | [SheetPlan](../docs/production-sheets.md), [PCL 5e](../docs/production.md), [PWG Raster and explicit IPP](../docs/production-ipp.md) | Decide sheet boundaries, map trays and authorize any queue submission |
| pdf | PdfDocument for neutral pages, PdfObjects for both native and portable output, shared XMP, output intent, file ID, page tree and xref | Supply fresh identifiers, validate color policy and discard partial output on exceptions |

Use one mutable writer and scan converter per stream or destination. Polygon
coordinates increase upward. Unsupported paths return false before drawing.
AFP exposes this path through Java2DRenderer.renderRgb for opaque fills. The
ordinary Graphics2D path still handles transparency, patterns and transformed marks.
The desktop package requires java.desktop. ScanConverter and RasterPage use
java.base and also compile with TeaVM. RasterPage replays filled contours,
cubic curves, affine strokes with caps, joins, miter limits and dash phase,
nested winding or even-odd clips, sRGB gradients
and transformed images onto up to four million white-backed pixels.
Desktop callers keep the 64-vertex fast path with Java2D fallback.
The portable page sink admits up to 3,456 path commands and 3,072 flattened
vertices. Sparse contours use an edge-count preflight to bound scanline sorting.
Use the host callbacks for text and JPEG. Unsupported operations abort the page.

### High-resolution replay

Use `RasterPage.renderBands(page,4960,7015,128,sink)` on an immutable,
repeatable page. The sink receives the first output row, the number of valid
rows and a borrowed ARGB array. Consume it synchronously. Discard partial
output after an exception. Each strip replays the page with a translated
viewport. Choose the surface size for the API that consumes it.

| API | Maximum width × height | Pixels per page | Pixels per strip |
| --- | --- | ---: | ---: |
| [`RasterPage.render`](src/main/java/io/github/carstenartur/document/raster/RasterPage.java) | 16,384 × 16,384 | 4,000,000 | Full page |
| `RasterPage.renderBands` and [`RasterTarget`](src/main/java/io/github/carstenartur/document/raster/RasterTarget.java) | 16,384 × 32,768 | 100,000,000 | 4,000,000 |
| [`RasterExport`](src/main/java/io/github/carstenartur/document/pdf/RasterExport.java) and [browser bands and files](../docs/browser-rendering.md#raster-output) | 16,384 × 16,384 | 64,000,000 | 4,000,000 |

All limits apply together. A strip may contain at most 16,384 rows. For
example, at 4,960 pixels wide, 806 rows fit and 807 exceed the pixel budget.
A [job budget](../docs/document-jobs.md#memory-accounting) may be tighter.

For very narrow pages taller than 16,384 pixels, `RasterTarget` can choose
too many rows with the default byte budget. Set `DocumentJob.Limits.bandBytes`
for the output width to at most `min(16_000_000, 4L * width * 16_384)`
and allow at least one full row. For example, a 1 × 32,768 page fails with
the default budget and succeeds in two strips with 65,536 bytes. For mixed
page widths the budget must also fit a row of the widest page.

The 4×4 sample mask uses two bytes per pixel for strokes. Clip masks have a
separate 32 MB budget. Text and JPEG host callbacks are available through
`rgbaBand`. Embedded resources, host buffers and output retained by the
consumer add to working memory.

For direct file output instantiate `io.github.carstenartur.document.pdf.RasterExport`
with width, height and strip height, then call `png(page,output)` or
`pdf(page,output)`. Pass JPEG and text callbacks to the five-argument
constructor for pages needing host resources. RGB rows are compressed as one
zlib stream. PNG uses multiple IDAT chunks. The single-image PDF uses an
indirect length so that the writer needs no image-sized buffer or seek.
Use PdfDocument for vector PDF and PDF/A. See [600 dpi verification](../docs/raster-600.md).

From the AFP checkout after the joint build, run the following with JDK 25
and adjust the path to the sibling checkout as needed.

```sh
java -Xmx64m -cp 'target/classes:document-core/target/classes:../JavaPostScript/target/classes' tools/MeasureRaster.java 128 512
```

The probe measures equivalent AFP and PostScript display lists with 24 dashed
cubic strokes, 4,960 × 7,015 pixels at 600 dpi. Three warm-ups precede five
measurements. Medians include a grayscale checksum and exclude parsing.
The full-page control used the same code in a local test build with the
four-million-pixel strip guard raised to 64 million. All runs used the same
512 MiB heap ceiling. Both adapters also passed with 64 MiB in strip mode.

| Rows | AFP ms | PostScript ms | AFP allocated MiB | PostScript allocated MiB |
| ---: | ---: | ---: | ---: | ---: |
| 7015 | 163 | 159 | 199.48 | 199.48 |
| 512 | 153 | 143 | 14.95 | 15.01 |
| 128 | 152 | 162 | 4.09 | 4.29 |

All grayscale CRC32 values were 99783234. Allocations are per-thread totals
from ThreadMXBean. Peak process memory and end-to-end throughput on other
workloads can differ. These timings are local observations.

Run tools/teavm/test_raster.py after building the AFP consumer. The optional
tools/teavm/check_raster_corpus.py takes AFP paths and a --pdf-dir with matching
files named input.afp.pdf. It reports direct coverage, SVG fallback, blank pages
and the mean absolute RGB channel difference against MuPDF at 600 × 800.
The comparison uses the JVM export as a consistency check. Both outputs share
the AFP interpreter, so this check cannot establish fidelity to a printer.

PDF/A-2b is an output target. Validate each final file independently, especially
when using a custom profile or new content producer. See the [AFP PDF guide](../docs/pdf.md#reproduction) for reproducible checks.
For CMYK print output, use the [JVM press target](../docs/production-pdf.md)
and review its [separation checks](../tools/press-check/plates.md).

The [document job guide](../docs/document-jobs.md#portable-svg-pages)
covers standalone SVG pages, the single-array PNG encoder, and shared
memory accounting for cooperating targets. The Java 21 core remains
independent of AFP, PPML, PostScript and browser packages.
