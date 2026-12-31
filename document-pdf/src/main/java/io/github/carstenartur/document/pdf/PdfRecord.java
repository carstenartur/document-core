// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * One PDF/VT recipient in a one-based document, with an inclusive range of
 * absolute output pages. Use only approved, registered second-class DPM keys.
 * The writer checks the restricted spelling, not ownership of a prefix.
 */
public record PdfRecord(int document, int firstPage, int lastPage, Map<String, String> metadata) {
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9]{3}_[A-Za-z][A-Za-z0-9_.-]{0,112}");

    public PdfRecord {
        if (document < 1 || firstPage < 1 || lastPage < firstPage || lastPage > 100_000 || metadata.size() > 128)
            throw new IllegalArgumentException("Invalid document, page range or metadata count");
        metadata = Map.copyOf(metadata);
        for (var entry : metadata.entrySet()) {
            if (!NAME.matcher(entry.getKey()).matches())
                throw new IllegalArgumentException("Expected a prefixed second-class DPM name");
            PressPdf.checkText(entry.getValue());
        }
    }

    @Override public String toString() {
        return "PDF record in document " + document + ", pages " + firstPage + "-" + lastPage;
    }
}
