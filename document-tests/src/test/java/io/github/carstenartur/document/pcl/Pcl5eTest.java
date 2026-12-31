// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pcl;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.pcl5e.Pcl5e;
import io.github.carstenartur.document.pcl5e.PclOutput;
import io.github.carstenartur.document.print.SheetPlan;
import io.github.carstenartur.document.print.SheetPlan.Sheet;
import io.github.carstenartur.document.raster.RasterPage;
import io.github.carstenartur.document.spi.ConversionPolicy.Feature;
import io.github.carstenartur.document.spi.ConversionPolicy.Handling;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static io.github.carstenartur.document.print.SheetPlan.Sides.*;
import static org.junit.jupiter.api.Assertions.*;

class Pcl5eTest {
    private static final String ESC = "\033";
    private static final Page LETTER = new MarkedPage(612, 792, 75, 50);

    private record MarkedPage(double width, double height, int left, int top) implements Page {
        @Override public void replay(Canvas canvas) throws IOException {
            double dot = 72.0 / 300;
            canvas.transform(3 * dot, 0, 0, dot, left * dot, top * dot);
            canvas.pixels(3, 1, new int[]{0xff000000, 0xffffffff, 0xff000000});
        }
    }

    private static SheetPlan plan(Sheet... sheets) {
        return new SheetPlan(List.of(sheets));
    }

    @Test void modeTwoPacketsEncodeExactDotsAndResetTheTrayBetweenSheets() throws IOException {
        var sheets = plan(new Sheet(1, 0, TUMBLE, 3, 2), new Sheet(2, 0, SIMPLEX, 0, 1));
        var plugin = new PclOutput(sheets, 300, Map.of(3, 17), () -> RasterPage.BandReader::new);
        assertEquals(Handling.OMIT, plugin.handling(Feature.SPOT_COLOR));
        assertEquals(Handling.RASTERIZE, plugin.handling(Feature.SEARCHABLE_TEXT));
        assertEquals(Handling.UNKNOWN, plugin.handling(Feature.TRAY));
        var out = new ByteArrayOutputStream();
        var target = plugin.target(out);
        DocumentJob.run(s -> { s.accept(LETTER); s.accept(LETTER); }, target, DocumentJob.Limits.DEFAULT);

        // A 2400-dot row has 300 octets. Three repeat packets cover 128 + 128 + 44.
        String blank = ESC + "*b6W\201\0\201\0\325\0";
        // Leftmost printable marks occupy bits 7 and 5, followed by 299 zero octets.
        String ink = ESC + "*b8W\0\240\201\0\201\0\326\0";
        String raster = ESC + "&l0O" + ESC + "&l0E" + ESC + "&l0L"
                + ESC + "*p0X" + ESC + "*p0Y" + ESC + "*t300R" + ESC + "*r2400S"
                + ESC + "*r3300T" + ESC + "*r1A" + ESC + "*b2M"
                + blank.repeat(50) + ink + blank.repeat(3249) + ESC + "*rC\f";
        String first = ESC + "E" + ESC + "&l2A" + ESC + "&l17H" + ESC + "&l2S" + ESC + "&l2X";
        String second = ESC + "E" + ESC + "&l2A" + ESC + "&l0S" + ESC + "&l1X";
        // The odd tumble front requires a blank reverse before its reset.
        String expected = first + raster + "\f" + second + raster + ESC + "E";
        assertArrayEquals(expected.getBytes(StandardCharsets.ISO_8859_1), out.toByteArray());
        assertThrows(IOException.class, () -> target.begin(DocumentJob.Limits.DEFAULT));
    }

    @Test void duplexMustHaveMatchingMediaAndACompletePlan() throws IOException {
        var out = new ByteArrayOutputStream();
        var sheets = plan(new Sheet(1, 2, DUPLEX, 0, 1));
        var target = new Pcl5e(out, sheets, 300, Map.of(), RasterPage.BandReader::new);
        assertThrows(IOException.class, () -> target.accept(LETTER));
        target.begin(DocumentJob.Limits.DEFAULT);
        target.accept(LETTER);
        assertTrue(out.toString(StandardCharsets.ISO_8859_1).contains(ESC + "&l1S"));
        assertThrows(IOException.class, target::finish);
        var legal = new MarkedPage(612, 1008, 75, 50);
        assertThrows(IOException.class, () -> target.accept(legal));
        target.abort();
        assertThrows(IOException.class, () -> target.accept(LETTER));
    }

    @Test void rejectsInkJustOutsidePrintableAreaAndUnsupportedMedia() throws IOException {
        var sheets = plan(new Sheet(1, 0, SIMPLEX, 0, 1));
        for (Page page : List.of(new MarkedPage(612, 792, 74, 50), new MarkedPage(612, 792, 75, 49),
                new MarkedPage(792, 612, 75, 50))) {
            var out = new ByteArrayOutputStream();
            var target = new Pcl5e(out, sheets, 300, Map.of(), RasterPage.BandReader::new);
            target.begin(DocumentJob.Limits.DEFAULT);
            assertThrows(IOException.class, () -> target.accept(page));
            assertFalse(out.toString(StandardCharsets.ISO_8859_1).contains(ESC + "*rC"));
        }
    }

    @Test void validatesDeviceAndSpoolLimitsBeforeBandAllocation() throws IOException {
        var out = new ByteArrayOutputStream();
        var sheets = plan(new Sheet(1, 0, SIMPLEX, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new Pcl5e(out, sheets, 150, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new Pcl5e(out, sheets, 300, Map.of(2, 256)));
        for (var invalid : List.of(plan(), plan(new Sheet(1, 0, SIMPLEX, 0, 1000)))) {
            var target = new Pcl5e(out, invalid, 300, Map.of());
            assertThrows(IOException.class, () -> target.begin(DocumentJob.Limits.DEFAULT));
        }
        assertEquals(0, out.size());
        var target = new Pcl5e(out, sheets, 600, Map.of(), (p,w,h,n) -> fail("No space for a row"));
        target.begin(new DocumentJob.Limits(1, 10, 10, 20399));
        assertThrows(IOException.class, () -> target.accept(LETTER));
    }
}
