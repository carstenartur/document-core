// SPDX-License-Identifier: MIT
package io.github.carstenartur.document;

import io.github.carstenartur.document.spi.Descriptor;
import io.github.carstenartur.document.spi.DocumentOutput;
import io.github.carstenartur.document.spi.PluginCatalog;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CanvasContractTest {
    private static final Page.Stop BLACK = new Page.Stop(0, 0, 0, 0);
    private static final Page.Stop WHITE = new Page.Stop(1, 1, 1, 1);
    private static final List<Double> AXIS = List.of(0d, 0d, 1d, 1d);

    /** A minimal RGB target that relies on the default preview implementations. */
    private static final class Preview implements Page.Canvas {
        private final List<Integer> fills = new ArrayList<>();
        private final List<String> runs = new ArrayList<>();
        private int[] samples;
        public void save() { fail(); }
        public void restore() { fail(); }
        public void transform(double a, double b, double c, double d, double e, double f) { fail(); }
        public void clip(Page.Shape shape, boolean evenOdd) { fail(); }
        public void jpeg(Object id, int width, int height, Supplier<byte[]> data) { fail(); }
        public void path(Page.Shape shape, boolean evenOdd, Integer fill, Integer ink, Page.Stroke stroke) {
            fills.add(fill);
        }
        public void text(String family, String s, double size, double x, double y, int color) { runs.add(s); }
        public void pixels(int width, int height, int[] data) {
            assertEquals(width * height, data.length);
            samples = data.clone();
        }
    }

    @Test void defaultRgbFallbackPreservesPreviewColorsAndRowOrder() throws IOException {
        var preview = new Preview();
        Page.Shape shape = p -> p.move(0, 0);
        preview.symbol("one", 1, shape, false, 0xff012345, null);
        preview.symbol("two", 1, shape, false, 0xffabcdef, 0x12345678);
        preview.glyph(shape, false, 0xff111111);
        preview.graphic(shape, true, 0xffaaaaaa, null, null);
        assertEquals(List.of(0xff012345, 0xffabcdef, 0xff111111, 0xffaaaaaa), preview.fills);
        preview.text("Serif", "abc", 9, 0, 0, -1, 0);
        assertEquals(List.of("abc"), preview.runs);
        preview.samples(2, 2, i -> 0x80000000 | i, false);
        assertArrayEquals(new int[]{0x80000000, 0x80000001, 0x80000002, 0x80000003}, preview.samples);
        assertThrows(IOException.class, () -> preview.pixels(1, 1, new int[1], true));
        assertThrows(IOException.class, () -> preview.printPaint(true, null));
        assertThrows(IOException.class, () -> preview.shade(new Page.Gradient(AXIS, List.of(BLACK, WHITE), true, true)));
        assertThrows(UnsupportedOperationException.class, preview::shadingResource);
        assertFalse(preview.inventory());
        assertNull(preview.band());
        assertFalse(preview.outsideBand(-1, -1, 0, 0));
    }

    @Test void rejectOversizedSamplesBeforeTouchingBorrowedData() {
        var preview = new Preview();
        for (int[] size : new int[][]{{0,1}, {1,0}, {1001,1000}, {Integer.MAX_VALUE, Integer.MAX_VALUE}}) {
            assertThrows(IOException.class, () -> preview.samples(size[0], size[1], i -> fail("Sampled"), false));
        }
        assertNull(preview.samples);
    }

    @Test void gradientCoordinatesAndStopsMustSpanOneContinuousDomain() {
        var middle = new Page.Stop(.5, .5, .5, .5);
        for (var stops : List.of(List.of(BLACK), List.of(middle, WHITE), List.of(BLACK, middle),
                List.of(BLACK, middle, middle, WHITE), java.util.Collections.nCopies(4097, BLACK))) {
            assertThrows(IllegalArgumentException.class, () -> new Page.Gradient(AXIS, stops, true, true));
        }
        for (var coords : List.of(List.of(0d, 1d), List.of(1d, 0d, 1d, Double.POSITIVE_INFINITY),
                List.of(1d, 0d, -2d, 1d, 1d, 1d))) {
            assertThrows(IllegalArgumentException.class, () ->
                    new Page.Gradient(coords, List.of(BLACK, WHITE), true, true));
        }
        assertThrows(IllegalArgumentException.class, () -> new Page.Stop(0, 0, 0, 1.01));
    }

    @Test void profileIdentityIsStableAcrossCallerEditsAndInvalidScreensAreRejected() {
        byte[] source = new byte[132];
        var profile = new Page.CmykProfile(source);
        source[4] = 1;
        assertFalse(profile.matches(source));
        assertTrue(profile.matches(new byte[132]));
        assertThrows(IllegalArgumentException.class, () -> new Page.CmykProfile(new byte[131]));
        assertThrows(IllegalArgumentException.class, () -> new Page.Screen(0, 1, ""));
        assertThrows(IllegalArgumentException.class, () -> new Page.Screen(1, 0, ""));
        assertThrows(IllegalArgumentException.class, () -> new Page.Screen(2, 2, "abc"));
        for (int[] box : new int[][]{{-1,0,1,1}, {0,-1,1,1}, {0,0,0,1}, {0,0,1,0}})
            assertThrows(IllegalArgumentException.class, () -> new PixelRegion.Box(box[0], box[1], box[2], box[3]));
    }

    @Test void providerMetadataMustBeConsistentBeforeOpeningAnyTarget() {
        var wrong = new DocumentOutput() {
            public String format() { return "svg"; }
            public Descriptor descriptor() { return Descriptor.of("pdf"); }
            public DocumentJob.Target target(OutputStream out) { return fail("Opened target"); }
        };
        assertThrows(IllegalArgumentException.class, () -> PluginCatalog.of(List.of(), List.of(wrong)));
        assertThrows(IllegalArgumentException.class, () -> new Descriptor("id", "svg", 0, Set.of("a"), Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new Descriptor("id", "svg", 1, Set.of(), Set.of()));
        for (String invalid : List.of("", "x".repeat(129), "PS!", "PS@2", "ä"))
            assertThrows(IllegalArgumentException.class, () -> Descriptor.of(invalid));
        assertEquals("pcl5e", Descriptor.of("PCL5e").id());
    }

    @Test void leaseClosureIsIdempotentAndNeverRefundsAnotherLease() {
        assertThrows(IllegalArgumentException.class, () -> new MemoryBudget(-1));
        var memory = new MemoryBudget(40);
        var first = memory.lease();
        first.require(25);
        assertThrows(IllegalStateException.class, () -> first.resize(-1));
        assertEquals(15, memory.available());
        first.close();
        try (var second = memory.lease()) {
            second.require(40);
            first.close();
            assertThrows(IllegalStateException.class, () -> first.resize(1));
            assertEquals(0, memory.available());
        }
        assertEquals(40, memory.available());
    }
}
