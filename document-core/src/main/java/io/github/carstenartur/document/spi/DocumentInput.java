// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.spi;

import io.github.carstenartur.document.DocumentJob;
import java.io.IOException;
import java.io.InputStream;

/** Creates a fresh job source. The host owns the stream and supplies fallback dimensions in points. */
public interface DocumentInput extends DocumentProvider {
    DocumentJob.Source source(InputStream input, double width, double height) throws IOException;
}
