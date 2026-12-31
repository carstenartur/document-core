// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.spi.DocumentOutput;
import java.io.IOException;
import java.io.OutputStream;

/** Standard PDF. Explicitly supply a trusted, embeddable font when text is needed. */
public final class PdfOutput implements DocumentOutput {
    private final byte[] font;

    public PdfOutput() { font = null; }
    public PdfOutput(byte[] font) { this.font = font.clone(); }

    @Override public String format() { return "pdf"; }
    @Override public DocumentJob.Target target(OutputStream out) throws IOException {
        return new PdfDocument(out, font);
    }
}
