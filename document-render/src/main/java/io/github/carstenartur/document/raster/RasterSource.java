// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.raster;

import io.github.carstenartur.document.Page;
import java.io.IOException;
import java.util.ServiceLoader;

/** A host-supplied renderer for one job. Hosts without JVM discovery pass an instance directly. */
@FunctionalInterface
public interface RasterSource {
    RasterPage.BandReader bands(Page page,int width,int height,int rows);

    default void read(Page page,int width,int height,int rows,RasterPage.BandSink sink) throws IOException {
        var strips=bands(page,width,height,rows);
        for (int top=0; top<height; top+=rows)
            strips.readArgb(top,Math.min(rows,height-top),sink);
    }

    static int pixels(double points, int dpi) throws IOException {
        double n = points * dpi / 72;
        if (!(points > 0 && dpi >= 1 && dpi <= 1200 && n <= 16384))
            throw new IOException("Invalid or oversized print dimension");
        return Math.max(1, (int) Math.round(n));
    }

    /** Reject ambiguous installations. Each job gets a fresh session. */
    static RasterSource require() {
        var providers = ServiceLoader.load(RasterSource.class).stream().iterator();
        if (!providers.hasNext()) throw new IllegalStateException("No raster provider installed");
        var selected = providers.next();
        if (providers.hasNext()) throw new IllegalStateException("Multiple raster providers, select one explicitly");
        return selected.get();
    }
}
