// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.analysis.PrintJob.Appearance;
import io.github.carstenartur.document.analysis.PrintJob.Coverage;
import io.github.carstenartur.document.analysis.PrintJob.Resources;
import io.github.carstenartur.document.analysis.PrintJob.Side;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProductionRulesTest {
    private static final Resources EMPTY = new Resources(0, 0, 0, 0, 0, List.of());
    private static final Coverage GRAY = new Coverage(Appearance.GRAY, 1, 0, Map.of("Black", 1.0), "RGB");
    private static final Coverage BLANK = new Coverage(Appearance.BLANK, 0, 0, Map.of(), "RGB");

    private static Side side(int n, Coverage coverage) {
        return new Side(n, 72, 72, EMPTY, coverage, 0, 0, List.of());
    }

    private static Properties profile(String key, String value) {
        var properties = new Properties();
        properties.setProperty(key, value);
        return properties;
    }

    @Test void invalidRulesFailBeforeReadingAnySides() {
        for (var config : List.of(profile("blank", "sometimes"), profile("rejectSubstitution", "yes"),
                profile("maxInkPercent", "201"), profile("addressPixels", "0,0,1"))) {
            assertThrows(IllegalArgumentException.class, () -> new Preflight(config, 72));
        }
        for (int dpi : List.of(0, 1201)) {
            assertThrows(IllegalArgumentException.class, () -> new Preflight(new Properties(), dpi));
        }
        assertThrows(IllegalStateException.class, new Preflight(new Properties(), 72)::json);
    }

    private static Preflight review(Properties profile, PageMetrics metrics, Coverage coverage) {
        var review = new Preflight(profile, 3);
        review.beginSide(3, 3);
        review.metrics(metrics);
        int pixel = coverage.appearance() == Appearance.BLANK ? -1 : 0xff000000;
        for (int y = 0; y < 3; y++) review.strip(y, 1, new int[]{pixel, pixel, pixel});
        review.accept(side(1, coverage));
        return review;
    }

    @Test void addressMustBeOccupiedAndEntirelyWithinTheOutput() {
        var metrics = new PageMetrics(12, 1, 300, List.of(), false, false);
        for (String rect : List.of("1,1,1,1", "2,2,1,1", "0,0,3,3")) {
            assertFalse(review(profile("addressPixels", rect), metrics, GRAY).failed(), rect);
        }
        for (String rect : List.of("2,1,2,1", "1,2,1,2", "0,3,1,1")) {
            assertTrue(review(profile("addressPixels", rect), metrics, GRAY).json().contains("\"ADDRESS\""), rect);
        }
        assertTrue(review(profile("blank", "reject"), metrics, BLANK).failed());
        assertFalse(review(profile("blank", "allow"), metrics, BLANK).failed());
    }

    @Test void spotAllowListRequiresCompleteInventoryAndChecksSubstitutionSeparately() {
        var p = profile("allowedSpots", "Blue,Gold");
        p.setProperty("rejectSubstitution", "true");
        p.setProperty("widthPt", "71.5");
        p.setProperty("heightPt", "72.5");
        var inks = List.of("Blue", "Gold");
        var metrics = new PageMetrics(9, 1, 300, inks, false, false);
        assertFalse(review(p, metrics, GRAY).failed());
        var incomplete = new PageMetrics(9, 1, 300, inks, true, false);
        assertTrue(review(p, incomplete, GRAY).json().contains("\"violations\":[\"SPOT\"]"));
        var fallback = new PageMetrics(9, 1, 300, inks, false, true);
        assertTrue(review(p, fallback, GRAY).json().contains("\"violations\":[\"SUBSTITUTION\"]"));
        p.setProperty("heightPt", "72.51");
        assertTrue(review(p, metrics, GRAY).json().contains("\"violations\":[\"PAPER\"]"));
    }

    @Test void tariffCountsBlankSidesButDoesNotChargeForThem() {
        var tint = new Coverage(Appearance.COLOR, .5, .01, Map.of("Cyan", .5), "RGB");
        var job = new PrintJob(List.of(side(1, BLANK), side(2, GRAY), side(3, tint)));
        var mono = new BigDecimal("0.12");
        var color = new BigDecimal("0.35");
        var price = Estimate.price(job, 2, mono, color);
        assertEquals(2, price.blank());
        assertEquals(2, price.gray());
        assertEquals(2, price.color());
        assertEquals(new BigDecimal("0.94"), price.cost());
        assertEquals(new BigDecimal("0.48"), price.grayscaleCost());
        assertEquals(6 * 2.54 * 2.54, price.areaCm2(), 1e-10);
        assertEquals(2.54 * 2.54, price.equivalentCm2().get("Cyan"), 1e-10);
        assertEquals(List.of(new ColorReview.Candidate(3, .01)), ColorReview.candidates(job, .01));
        assertThrows(IllegalArgumentException.class, () -> ColorReview.candidates(job, 1.1));
        assertThrows(IllegalArgumentException.class, () -> Estimate.price(job, 0, mono, color));
        assertThrows(IllegalArgumentException.class, () -> Estimate.price(job, 1, mono.negate(), color));
        assertThrows(IllegalArgumentException.class, () -> Estimate.price(job, 1, mono, color.negate()));
    }
}
