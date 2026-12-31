// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pwg;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.spi.DocumentOutput;
import io.github.carstenartur.document.spi.ConversionPolicy.Feature;
import io.github.carstenartur.document.spi.ConversionPolicy.Handling;
import java.io.OutputStream;
import io.github.carstenartur.document.raster.RasterSource;
import java.util.Objects;
import java.util.function.Supplier;

/** Raster encoding only. IPP transmission requires a separate, explicit action. */
public record PwgOutput(int dpi, PwgRaster.Color color,
                        Supplier<? extends RasterSource> sessions) implements DocumentOutput {
    public PwgOutput() { this(300, PwgRaster.Color.SRGB, RasterSource::require); }
    public PwgOutput {
        Objects.requireNonNull(color);
        Objects.requireNonNull(sessions);
    }
    @Override public String format() { return "pwg-raster"; }
    @Override public DocumentJob.Target target(OutputStream out) {
        return new PwgRaster(out, dpi, color, sessions.get());
    }

    @Override public Handling handling(Feature feature) {
        return switch (feature) {
            case VECTORS, SEARCHABLE_TEXT -> Handling.RASTERIZE;
            case CMYK, SPOT_COLOR, OVERPRINT -> Handling.RGB_PREVIEW;
            default -> Handling.UNKNOWN;
        };
    }
}
