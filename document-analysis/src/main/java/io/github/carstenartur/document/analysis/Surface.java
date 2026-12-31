// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.analysis.PrintJob.*;
import java.util.Map;

/** Streaming analysis of composited, opaque sRGB. Neutral undercolor is assigned to K. */
final class Surface {
    private long pixels, marked, colored, cyan, magenta, yellow, black;
    void add(int[] argb, int count) {
        pixels += count;
        for (int i=0; i<count; i++) {
            int p = argb[i];
            if ((p&0xffffff)==0xffffff) continue;
            marked++;
            int r=p>>16&255, g=p>>8&255, b=p&255;
            int max=Math.max(r,Math.max(g,b));
            if (r!=g || g!=b) colored++;
            black += 255-max;
            cyan += max-r;
            magenta += max-g;
            yellow += max-b;
        }
    }
    Coverage result() {
        if (pixels==0) throw new IllegalStateException("Empty raster");
        double k = 255.0*pixels;
        var appearance = marked==0 ? Appearance.BLANK : colored==0 ? Appearance.GRAY : Appearance.COLOR;
        return new Coverage(appearance,(double)marked/pixels,(double)colored/pixels,
                Map.of("Cyan",cyan/k,"Magenta",magenta/k,"Yellow",yellow/k,"Black",black/k),"RGB_ESTIMATE");
    }
}
