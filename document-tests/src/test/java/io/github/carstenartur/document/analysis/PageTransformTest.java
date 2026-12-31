// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.PageTransform;
import io.github.carstenartur.document.raster.RasterPage;
import io.github.carstenartur.document.svg.SvgTarget;
import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PageTransformTest {
    @Test void compositionMatchesJava2dForRotatedSkewedAndSingularFrames() {
        var reference = new AffineTransform();
        var actual = PageTransform.IDENTITY;
        for (double[] t : new double[][] {
                {0, 1, -1, 0, 8, 3}, {2, .5, -.25, -3, 5, 2}, {1, 2, 2, 4, -7, 0}}) {
            reference.concatenate(new AffineTransform(t));
            actual = actual.concatenate(t[0], t[1], t[2], t[3], t[4], t[5]);
            double[] points = {0, 0, 1, 0, 0, 1, -23.5, 5};
            double[] expected = new double[points.length];
            reference.transform(points, 0, expected, 0, points.length / 2);
            for (int i = 0; i < points.length; i += 2) {
                assertEquals(expected[i], actual.x(points[i], points[i + 1]));
                assertEquals(expected[i + 1], actual.y(points[i], points[i + 1]));
            }
            assertEquals(reference.getDeterminant(), actual.determinant());
        }
        assertEquals(0, actual.determinant(), 0);
    }

    private static final Page.Shape SQUARE = pen -> {
        pen.move(0, 0);
        pen.line(1, 0);
        pen.line(1, 1);
        pen.line(0, 1);
        pen.close();
    };

    @Test void nestedTransformsAffectPixelsClipAndSvgInTheSameOrder() throws IOException {
        var page = new Page() {
            public double width() { return 6; }
            public double height() { return 6; }
            public void replay(Canvas c) {
                c.save();
                c.transform(0, 1, -1, 0, 5, 1);
                c.transform(2, 0, 0, 3, 1, 1);
                c.clip(SQUARE, false);
                c.transform(4, 0, 0, 4, 0, 0);
                c.path(SQUARE, false, 0xff00ff00, null, null);
                c.restore();
                c.path(SQUARE, false, 0xff0000ff, null, null);
            }
        };
        int[] pixels = RasterPage.render(page, 6, 6);
        for (int y = 0; y < 6; y++) {
            for (int x = 0; x < 6; x++) {
                int expected = x == 0 && y == 0 ? 0xff0000ff
                        : x >= 1 && x < 4 && y >= 2 && y < 4 ? 0xff00ff00 : 0xffffffff;
                assertEquals(expected, pixels[y * 6 + x], x + "," + y);
            }
        }
        var result = new ArrayList<String>();
        DocumentJob.run(s -> s.accept(page), new SvgTarget((n, svg) -> result.add(svg)), DocumentJob.Limits.DEFAULT);
        String svg = result.getFirst();
        assertTrue(svg.contains("matrix(0 2 -3 0 4 2)"));
        assertTrue(svg.contains("matrix(0 8 -12 0 4 2)"));
        assertTrue(svg.contains("</g><path transform=\"matrix(1 0 0 1 0 0)\""));
    }

    @Test void inventoryUsesTransformedLengthsWithoutDecodingImages() {
        var inventory = new PageInventory();
        inventory.save();
        inventory.transform(0, 1, -1, 0, 5, 1);
        inventory.transform(2, 0, 0, 3, 1, 1);
        inventory.text("Example", "A", 1.5, 0, 0, 0xff000000);
        inventory.path(SQUARE, false, null, 0xff000000, new Page.Stroke(.1, 0, 0, 2, List.of(), 0));
        inventory.samples(8, 3, i -> fail("Read a sample"), false);
        assertEquals(72, inventory.metrics().imagePpi());
        inventory.restore();
        inventory.jpeg("image", 3, 2, () -> fail("Opened JPEG"));
        inventory.glyph(SQUARE, false, 0xff000000);
        inventory.printPaint(true, new Page.Screen(2, 1, "ab"));
        inventory.resource("spot", "Blue");
        inventory.resource("substitution", "Fallback");
        assertEquals(new PageMetrics(4.5, .2, 72, List.of("Blue"), false, true), inventory.metrics());
        assertEquals(new PrintJob.Resources(2, 2, 1, 0, 30, List.of("Example")), inventory.resources(0));
        var coverage = new PrintJob.Coverage(PrintJob.Appearance.GRAY, .1, 0, Map.of(), "RGB");
        var codes = inventory.report(coverage).stream().map(PrintJob.Finding::code).toList();
        assertEquals(List.of("SMALL_TEXT", "HAIRLINE", "LOW_DPI", "LOW_DPI",
                "OVERPRINT", "SCREEN", "SPOT", "FONT_SUBSTITUTION"), codes);
    }
}
