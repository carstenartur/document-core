// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pcl5e;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.print.SheetPlan;
import io.github.carstenartur.document.raster.RasterSource;
import io.github.carstenartur.document.spi.ConversionPolicy.Feature;
import io.github.carstenartur.document.spi.ConversionPolicy.Handling;
import io.github.carstenartur.document.spi.DocumentOutput;
import java.io.OutputStream;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Explicitly configured monochrome writer. Tray selectors are specific to the printer. */
public record PclOutput(SheetPlan plan, int dpi, Map<Integer,Integer> trays,
                        Supplier<? extends RasterSource> sessions) implements DocumentOutput {
    public PclOutput {
        Objects.requireNonNull(plan);
        trays = Map.copyOf(trays);
        Objects.requireNonNull(sessions);
    }

    @Override public String format() { return "pcl5e"; }
    @Override public DocumentJob.Target target(OutputStream out) {
        return new Pcl5e(out, plan, dpi, trays, sessions.get());
    }

    @Override public Handling handling(Feature feature) {
        return switch (feature) {
            case VECTORS, SEARCHABLE_TEXT -> Handling.RASTERIZE;
            case CMYK, SPOT_COLOR, OVERPRINT -> Handling.OMIT;
            default -> Handling.UNKNOWN;
        };
    }
}
