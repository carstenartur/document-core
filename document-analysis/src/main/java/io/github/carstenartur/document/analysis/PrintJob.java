// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Immutable analysis of emitted sides, without references to borrowed page buffers. */
public record PrintJob(List<Side> pages) {
    public PrintJob { pages = List.copyOf(pages); }

    /** Appearance on a white display surface, independent of physical ink separations. */
    public enum Appearance { BLANK, GRAY, COLOR }
    public enum Severity { INFO, WARNING, ERROR }

    /** Zero-based paint index in display order, or -1 for a page-wide finding. */
    public record Finding(Severity severity, String code, String message, int operation) {
        public Finding {
            Objects.requireNonNull(severity);
            Objects.requireNonNull(code);
            Objects.requireNonNull(message);
        }
    }

    /** Ratios in [0,1]. Empty plates mean unavailable, never zero consumption. */
    public record Coverage(Appearance appearance, double marked, double colored,
                           Map<String,Double> plates, String method) {
        public Coverage {
            Objects.requireNonNull(appearance);
            Objects.requireNonNull(method);
            plates = Map.copyOf(plates);
            check(marked);
            check(colored);
            if (colored > marked) throw new IllegalArgumentException("Invalid color ratio");
            plates.values().forEach(Coverage::check);
        }
        private static void check(double ratio) {
            if (!(ratio >= 0 && ratio <= 1)) throw new IllegalArgumentException("Invalid coverage");
        }
    }

    /** Counts describe one replay, irrespective of how many strips were rendered. */
    public record Resources(int paths, int images, int textRuns, int gradients,
                            long imagePixels, List<String> fonts) {
        public Resources { fonts = List.copyOf(fonts); }
    }

    /** Sizes in points. Durations exclude reporting and are local, not printer timings. */
    public record Side(int number, double width, double height, Resources resources, Coverage coverage,
                       long interpretationNanos, long rasterNanos, List<Finding> findings) {
        public Side {
            if (number < 1 || !(width > 0 && height > 0 && Double.isFinite(width + height)))
                throw new IllegalArgumentException("Invalid page geometry or number");
            Objects.requireNonNull(resources);
            Objects.requireNonNull(coverage);
            findings = List.copyOf(findings);
        }
    }
}
