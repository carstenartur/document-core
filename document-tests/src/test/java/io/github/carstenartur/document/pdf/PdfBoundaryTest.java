// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.Page.Stop;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import static io.github.carstenartur.document.pdf.PdfFixture.*;
import static org.junit.jupiter.api.Assertions.*;

class PdfBoundaryTest {
    @Test void vectorAndRasterExportsRejectOutOfRangeMediaBeforeReplay() throws IOException {
        var raster = new RasterExport(1, 1, 1);
        for (double[] size : new double[][]{{.99, 1}, {1, 0}, {14401, 1}, {1, 14401}}) {
            var sheet = new Sheet(size[0], size[1], c -> fail("Invalid size reached replay"));
            var out = new ByteArrayOutputStream();
            assertThrows(IOException.class, () -> raster.pdf(sheet, out));
            assertEquals(0, out.size());
            var pdf = new PdfDocument(out, null);
            assertThrows(IOException.class, () -> pdf.accept(sheet));
            assertThrows(IllegalStateException.class, () -> pdf.bookmark(0, "Failed", 1));
        }
        var out = new ByteArrayOutputStream();
        var pdf = new PdfDocument(out, null);
        assertThrows(IllegalStateException.class, pdf::finish);
        pdf.accept(new Sheet(1, 14400, c -> {}));
        pdf.finish();
        assertTrue(new PdfFixture(out).data.contains("/MediaBox [0 0 1 14400]"));
        assertThrows(IllegalStateException.class, () -> pdf.accept(BLANK));
    }

    @Test void rasterDimensionsAndBandAreaAreBoundedBeforeAllocation() {
        for (int[] size : new int[][]{{0,1,1}, {1,0,1}, {1,1,0}, {16385,1,1}, {1,16385,1},
                {8000,8001,1}, {8000,8000,501}}) {
            assertThrows(IllegalArgumentException.class, () -> new RasterExport(size[0], size[1], size[2]));
        }
        assertDoesNotThrow(() -> new RasterExport(8000, 8000, 500));
    }

    @Test void malformedJpegHeadersAndPixelCountsNeverProduceAPage() throws IOException {
        var bad = List.of(
                new byte[]{0,0,0,0}, new byte[]{-1,0,0,0}, new byte[]{-1,-40,1,2,3,4},
                new byte[]{-1,-40,-1,-1,-1,-1}, new byte[]{-1,-40,-1,-32,0,1},
                new byte[]{-1,-40,-1,-32,0,3}, new byte[]{-1,-40,-1,-38,0,2},
                new byte[]{-1,-40,-1,-64,0,2}, new byte[]{-1,-40,-1,-37,0,2});
        for (byte[] bytes : bad) {
            var doc = new PdfDocument(new ByteArrayOutputStream(), null);
            assertThrows(IOException.class, () -> doc.accept(new Sheet(c -> c.jpeg(bytes, 2, 1, () -> bytes))));
            assertThrows(IllegalStateException.class, doc::finish);
        }
        for (int[] size : new int[][]{{1,0}, {0,1}, {1,1}}) {
            var doc = new PdfDocument(new ByteArrayOutputStream(), null);
            assertThrows(IOException.class, () -> doc.accept(new Sheet(c -> c.pixels(size[0], size[1], new int[0]))));
        }
    }

    @Test void archivalInputsAreValidatedBeforeWritingTheHeader() {
        var out = new ByteArrayOutputStream();
        var id = new byte[16];
        for (int offset : new int[]{8, 12, 16, 36}) {
            byte[] profile = rgb();
            profile[offset] = 0;
            assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, null, profile, id, 1000));
        }
        assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, null, new byte[131], id, 1000));
        assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, null, rgb(), null, 1000));
        for (long limit : new long[]{0, 10_000_000_000L})
            assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, null, rgb(), id, limit));
        for (String desc : List.of("\ud800", "\ufffe", "\uffff", "x".repeat(PdfDocument.MAX_DESCRIPTION_CHARS + 1)))
            assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, null, rgb(), id, 1000, desc));
        assertEquals(0, out.size());
    }

    @Test void stopOffsetsMustRemainDistinctAtPdfPrecision() throws IOException {
        var start = new Stop(0, 0, 0, 0);
        var end = new Stop(1, 1, 1, 1);
        var axis = List.of(-.0000001, 0., 1., 1.);
        var doc = new PdfDocument(new ByteArrayOutputStream(), null);
        var collapsed = new Page.Gradient(axis, List.of(start, new Stop(.0000001, 1, 0, 0), end), true, true);
        assertThrows(IllegalArgumentException.class, () -> doc.accept(new Sheet(c -> c.shade(collapsed))));
        var distinct = new Page.Gradient(axis, List.of(start, new Stop(.000001, 1, 0, 0), end), true, true);
        var out = new ByteArrayOutputStream();
        var exact = new PdfDocument(out, null);
        exact.accept(new Sheet(c -> c.shade(distinct)));
        exact.finish();
        var pdf = new PdfFixture(out);
        assertTrue(pdf.data.contains("/ColorSpace /DeviceRGB /Coords [0 0 1 1 ]"));
        assertTrue(pdf.data.contains("/Bounds [0.000001 ]"));
    }
}
