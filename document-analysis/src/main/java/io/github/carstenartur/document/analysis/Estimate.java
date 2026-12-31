// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.math.BigDecimal;
import java.util.Map;
import java.util.TreeMap;

/** Click tariff per emitted side. Source copies already emitted by the reader are included.
 * External sets multiply counts and areas. Blank sides are shown separately and free here. */
public record Estimate(long blank, long gray, long color, BigDecimal cost, BigDecimal grayscaleCost,
                       double areaCm2, Map<String,Double> equivalentCm2) {
    public Estimate { equivalentCm2 = Map.copyOf(equivalentCm2); }
    public static Estimate price(PrintJob job,int sets,BigDecimal mono,BigDecimal chromatic) {
        if (sets<1 || mono.signum()<0 || chromatic.signum()<0) throw new IllegalArgumentException("Invalid tariff");
        long blank=0,gray=0,color=0;
        var totals=new TreeMap<String,Double>();
        double area=0;
        for (var page:job.pages()) {
            switch (page.coverage().appearance()) {
                case BLANK -> blank+=sets;
                case GRAY -> gray+=sets;
                case COLOR -> color+=sets;
            }
            double surface=page.width()*page.height()*sets*(2.54/72)*(2.54/72);
            area+=surface;
            page.coverage().plates().forEach((name,ratio)->totals.merge(name,ratio*surface,Double::sum));
        }
        var cost=mono.multiply(BigDecimal.valueOf(gray)).add(chromatic.multiply(BigDecimal.valueOf(color)));
        return new Estimate(blank,gray,color,cost,mono.multiply(BigDecimal.valueOf(gray+color)),area,totals);
    }
}
