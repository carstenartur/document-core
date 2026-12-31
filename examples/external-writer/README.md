# An independent page summary writer

This standalone Maven project depends only on `document-core`. It counts calls for paths, text, images and gradients per page. It does not evaluate pixel suppliers, retain borrowed pages or include document text in its output. Counts describe the marks emitted by the selected reader, so text converted to outlines can contribute paths instead of text runs.

## JVM

Use JDK 21 or newer. After running `mvn clean install`, run from the root of this checkout. The paths below use Python 3 and a POSIX shell.

```sh
version=$(python3 -c 'import xml.etree.ElementTree as ET; print(ET.parse("pom.xml").findtext("{*}version"))')
mvn -B -f examples/external-writer/pom.xml -Ddocument.version="$version" package
core="document-core/target/document-core-$version.jar"
writer=examples/external-writer/target/external-writer-1.0.jar
java -cp "$writer:$core" com.example.summary.Check
```

The check passes a single-use source to a directly constructed writer and then to a provider selected through `META-INF/services`. It also verifies that a failing input cannot produce the final page-count record. Discard partial output on any failure.

To exercise two installed input providers, set `readers` to a trusted class path containing their thin JARs and runtime dependencies. Use JDK 25 for AFP and JavaPostScript. Each group of arguments supplies a format, local file and fallback width and height in points. The `--allow-code` switch explicitly authorizes providers that execute document code. Only use it with trusted inputs. The host rejects readers requesting network or external resources.

```sh
java -cp "$core:$writer:$readers" com.example.summary.Check --allow-code \
  afp sample.afp 612 792 ps sample.ps 612 792
```

The host loads trusted provider factories during discovery. It filters their declared effects before opening any document. A provider with an incompatible API version cannot be selected. If more than one eligible provider advertises the same profile the host must specify the provider ID. Reordering the class path cannot resolve ambiguity.

## Browser targets

`BrowserCheck` composes the same writer through `PluginCatalog.of` with no class path scan. The commands below compile both JavaScript and Wasm GC with TeaVM 0.14.1 and execute each fixture in Node 24. They require Python 3 and Bash.

```sh
mvn -B -f examples/teavm.xml org.apache.maven.plugins:maven-dependency-plugin:3.11.0:build-classpath \
  -Dmdep.outputFile="$PWD/target/toolchain"
bash examples/external-writer/check-browser.sh "$core" "$writer" "$(cat target/toolchain)"
```

The expected output includes `SUMMARY_OK` once for each runtime. This checks explicit composition and the summary writer. Each application needs separate tests for its input formats and host callbacks.
