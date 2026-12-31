// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.svg;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.spi.DocumentOutput;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Single SVG per stream. Use SvgTarget.Output for jobs with multiple output files. */
public final class SvgOutput implements DocumentOutput {
    @Override public String format() { return "svg"; }
    @Override public DocumentJob.Target target(OutputStream out) {
        return new SvgTarget((page, text) -> {
            if (page != 1) throw new IOException("Multiple SVG pages require SvgTarget.Output");
            out.write(text.getBytes(StandardCharsets.UTF_8));
        });
    }
}
