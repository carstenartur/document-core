// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.spi;

import io.github.carstenartur.document.DocumentJob;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Set;

/** Creates a fresh job target. The host owns the stream and discards partial output on failure. */
public interface DocumentOutput extends DocumentProvider {
    DocumentJob.Target target(OutputStream output) throws IOException;

    /** Unknown capabilities must never silently pass a strict preflight. */
    default ConversionPolicy.Handling handling(ConversionPolicy.Feature feature) {
        return ConversionPolicy.Handling.UNKNOWN;
    }

    /** Check known job requirements before allowing a target constructor to write a header. */
    default DocumentJob.Target target(OutputStream output, ConversionPolicy policy,
                                      Set<ConversionPolicy.Feature> requirements) throws IOException {
        for (var feature : ConversionPolicy.Feature.values()) {
            if (requirements.contains(feature)) policy.check(0, feature, handling(feature));
        }
        return target(output);
    }
}
