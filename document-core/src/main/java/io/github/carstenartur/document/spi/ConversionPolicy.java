// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.spi;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Per-job fidelity checks, independent of the canvas capabilities. The host checks known
 * requirements before opening output. A provider checks late discoveries before conversion.
 * Propagate failures to DocumentJob to abort delivery.
 */
public final class ConversionPolicy {
    public enum Feature {
        SEARCHABLE_TEXT, VECTORS, TRANSPARENCY, CMYK, SPOT_COLOR, OVERPRINT,
        RECIPIENTS, DUPLEX, TRAY, REUSABLE_OBJECTS
    }

    public enum Handling { PRESERVE, RASTERIZE, RGB_PREVIEW, OMIT, UNKNOWN }

    /** Page zero denotes job-level preflight. Records carry no document text or filenames. */
    public record Diagnostic(int page, Feature feature, Handling requested, Handling actual, String code) {}

    private final Map<Feature, Handling> approved;
    private final Map<Feature, Long> counts = new EnumMap<>(Feature.class);
    private final List<Diagnostic> samples = new ArrayList<>();
    private boolean failed;

    /** Only the exact deviations approved by the host are allowed. Unknown fidelity always fails. */
    public ConversionPolicy(Map<Feature, Handling> approved) {
        this.approved = Map.copyOf(approved);
        if (this.approved.containsValue(Handling.UNKNOWN))
            throw new IllegalArgumentException("Unknown fidelity cannot be approved");
    }

    public static ConversionPolicy strict() { return new ConversionPolicy(Map.of()); }

    /** Call for every required property. Absence of evidence must be expressed as UNKNOWN. */
    public void check(int page, Feature feature, Handling actual) throws IOException {
        if (failed) throw new IOException("Conversion already rejected");
        Objects.requireNonNull(actual);
        Objects.requireNonNull(feature);
        if (page < 0) throw new IllegalArgumentException("Negative page");
        if (actual == Handling.PRESERVE) return;
        failed = approved.get(feature) != actual;
        String code = failed ? "DOC-REJECTED" : "DOC-CONVERTED";
        counts.merge(feature, 1L, Long::sum);
        // Keep the first rejection even after many approved substitutions.
        if (samples.size() < 32 || failed)
            samples.add(new Diagnostic(page, feature, Handling.PRESERVE, actual, code));
        if (failed) throw new IOException(code + " " + feature + " on page " + page + " (" + actual + ")");
    }

    public Map<Feature, Long> counts() { return Map.copyOf(counts); }
    public List<Diagnostic> diagnostics() { return List.copyOf(samples); }
}
