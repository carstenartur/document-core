// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.fo;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.spi.DocumentOutput;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

/** Strict logical-order XSL-FO. The caller retains stream ownership. */
public final class FoOutput implements DocumentOutput {
    @Override public String format() { return "xsl-fo"; }
    @Override public DocumentJob.Target target(OutputStream out) {
        var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        var target = new FoTarget(writer);
        return new DocumentJob.Target() {
            @Override public void begin(DocumentJob.Limits limits) throws IOException { target.begin(limits); }
            @Override public void accept(io.github.carstenartur.document.Page page) throws IOException {
                target.accept(page);
            }
            @Override public void abort() throws IOException { target.abort(); }
            @Override public void finish() throws IOException { target.finish(); writer.flush(); }
        };
    }
}
