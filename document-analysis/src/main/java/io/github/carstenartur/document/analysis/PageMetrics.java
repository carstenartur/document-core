// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.List;

/** Minima in page space. Infinite means the producer supplied no applicable measurement. */
public record PageMetrics(double fontPt,double strokePt,double imagePpi,List<String> spots,boolean truncated,boolean substitution) {
    public PageMetrics { spots=List.copyOf(spots); }
    private static String value(double v) { return Double.isFinite(v) ? Double.toString(v) : "null"; }
    public String json() {
        var items=new StringBuilder("[");
        for (String name:spots) {
            if (items.length()>1) items.append(',');
            items.append(JobReports.quote(name));
        }
        return "{\"fontPt\":"+value(fontPt)+",\"strokePt\":"+value(strokePt)+",\"imagePpi\":"+value(imagePpi)
                +",\"spots\":"+items+"],\"truncated\":"+truncated+",\"substitution\":"+substitution+"}";
    }
}
