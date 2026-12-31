// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.raster;

import static org.junit.jupiter.api.Assertions.*;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.MemoryBudget;
import io.github.carstenartur.document.Page;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RasterReplayTest {
    private static final int RED = 0xffff0000, GREEN = 0xff00ff00, BLUE = 0xff0000ff, WHITE = -1;
    private static final List<Page.Stop> COLORS = List.of(new Page.Stop(0,1,0,0),
            new Page.Stop(.5,0,1,0), new Page.Stop(1,0,0,1));

    @FunctionalInterface interface Replay { void run(Page.Canvas canvas) throws IOException; }

    private record Scene(double width, double height, Replay drawing) implements Page {
        @Override public void replay(Canvas canvas) throws IOException { drawing.run(canvas); }
    }

    private static int[] row(Replay replay) throws IOException {
        return RasterPage.render(new Scene(7, 1, replay), 7, 1);
    }

    @Test void gradientStopsAndExtensionsApplyInPageCoordinates() throws IOException {
        var axis = List.of(1.5, .5, 5.5, .5);
        assertArrayEquals(new int[]{WHITE, RED, 0xff808000, GREEN, 0xff008080, BLUE, WHITE},
                row(c -> c.shade(new Page.Gradient(axis, COLORS, false, false))));
        assertArrayEquals(new int[]{BLUE, BLUE, 0xff008080, GREEN, 0xff808000, RED, RED}, row(c -> {
            c.transform(-1,0,0,1,7,0);
            c.shade(new Page.Gradient(axis, COLORS, true, true));
        }));
        var circles = List.of(3.5, .5, 1., 3.5, .5, 3.);
        assertArrayEquals(new int[]{BLUE, GREEN, RED, WHITE, RED, GREEN, BLUE},
                row(c -> c.shade(new Page.Gradient(circles, COLORS, false, true))));
    }

    @Test void degenerateGradientsAndDisplacedCirclesAreRejected() {
        for (var coordinates : List.of(List.of(0.,0.,0.,0.), List.of(0.,0.,1.,0.,0.,1.),
                List.of(0.,0.,0.,1.,0.,5.), List.of(0.,0.,0.,0.,1.,5.))) {
            var unsupported = new Page.Gradient(coordinates, COLORS, false, false);
            assertThrows(UnsupportedOperationException.class, () -> row(c -> c.shade(unsupported)));
        }
        for (double scale : new double[]{0, Double.MAX_VALUE}) {
            assertThrows(UnsupportedOperationException.class, () -> row(c -> {
                c.transform(scale, 0, 0, scale, 0, 0);
                c.shade(new Page.Gradient(List.of(0.,0.,2.,0.), COLORS, false, false));
            }));
        }
    }

    @Test void aFractionalClipCombinesWithTheImageAlpha() throws IOException {
        int[] pixels = row(c -> {
            c.clip(p -> {
                p.move(.5,0); p.line(2.5,0); p.line(2.5,1); p.line(.5,1); p.line(.5,0); p.close();
            }, false);
            c.transform(7,0,0,1,0,0);
            c.pixels(1,1,new int[]{0x80000000}, false);
        });
        assertArrayEquals(new int[]{0xffbfbfbf, 0xff7f7f7f, 0xffbfbfbf, WHITE, WHITE, WHITE, WHITE}, pixels);
    }

    @Test void maskIntersectionsCanBeReleasedWithoutChangingASavedClip() throws IOException {
        Page.Shape diamond = p -> { p.move(0,4); p.line(4,0); p.line(8,4); p.line(4,8); p.close(); };
        Page.Shape upper = p -> { p.move(0,0); p.line(8,0); p.line(4,6); p.close(); };
        int[] pixels = RasterPage.render(new Scene(8,8, c -> {
            c.clip(diamond, false);
            c.save();
            c.clip(upper, false);
            c.clip(diamond, true);
            c.clip(upper, true);
            c.transform(8,0,0,8,0,0);
            c.pixels(1,1,new int[]{RED});
            c.restore();
            c.transform(8,0,0,4,0,4);
            c.pixels(1,1,new int[]{GREEN});
        }), 8,8);
        assertEquals(WHITE, pixels[0]);
        assertEquals(RED, pixels[19]);
        assertEquals(GREEN, pixels[43]);
        assertEquals(WHITE, pixels[63]);
    }

    @Test void cullingIsConservativeForSkewedAndOversizedCoordinates() throws IOException {
        row(c -> {
            assertTrue(c.outsideBand(0,-4,1,-2));
            assertTrue(c.outsideBand(0,3,1,4));
            assertFalse(c.outsideBand(0,0,1,1));
            assertFalse(c.outsideBand(1e8,3,1,4));
            assertFalse(c.outsideBand(0,3,1e8,4));
            assertFalse(c.outsideBand(0,1e8,1,4));
            assertFalse(c.outsideBand(0,3,1,1e8));
            c.save();
            c.transform(1,1,0,1,0,0);
            assertFalse(c.outsideBand(0,3,1,4));
            c.restore();
            c.transform(1,0,1,1,0,0);
            assertFalse(c.outsideBand(0,3,1,4));
        });
    }

    @Test void bandValidationRejectsInvalidSizesAndPackedWordRangesBeforeDelivery() {
        var page = new Scene(7, 2, c -> fail("invalid band must not replay"));
        var reader = new RasterPage.BandReader(page, 7, 2, 1);
        assertTrue(reader.fits(7,2,1));
        assertFalse(reader.fits(8,2,1));
        assertFalse(reader.fits(7,3,1));
        assertFalse(reader.fits(7,2,2));
        assertThrows(IllegalArgumentException.class, () -> reader.readArgb(0,2,(a,b,c) -> fail()));
        assertThrows(IllegalArgumentException.class, () -> reader.stream(0,2, s -> fail()));
        for (int[] shape : new int[][]{{0,1}, {1,0}, {16385,1}, {1,16385}, {2001,2000}}) {
            assertThrows(IllegalArgumentException.class, () -> RasterPage.render(page, shape[0], shape[1]));
        }
        for (int[] args : new int[][]{{0,1,0}, {1,0,0}, {16385,1,0}, {1,32769,0}, {1,1,-1}, {1,1,66}}) {
            assertThrows(IllegalArgumentException.class,
                    () -> RasterPage.bandRows(args[0],args[1],1_000_000,args[2]));
        }
        for (int[] range : new int[][]{{-1,0}, {2,0}, {1,-1}, {1,Integer.MAX_VALUE}}) {
            assertThrows(IllegalArgumentException.class, () -> RasterPage.BandReader.emitPacked(
                    new int[1],range[0],range[1], (o,n,a,b,c,d,e,f,g,h) -> fail()));
        }
    }

    @Test void cacheKeysIncludeBothDimensionsAndAnonymousImagesAreAlwaysDecoded() throws IOException {
        var calls = new AtomicInteger();
        Object a = new Object(), b = new Object();
        var page = new Scene(4, 2, c -> {
            c.jpeg(a,2,1, () -> new byte[]{1});
            c.jpeg(a,2,1, () -> fail("adjacent reuse"));
            c.jpeg(b,2,1, () -> new byte[]{2});
            c.jpeg(a,2,1, () -> fail("interleaved reuse"));
            c.jpeg(a,1,2, () -> new byte[]{3});
            c.jpeg(a,1,1, () -> new byte[]{4});
            c.jpeg(null,1,1, () -> new byte[]{5});
            c.jpeg(null,1,1, () -> new byte[]{6});
            c.transform(1,0,0,1,0,2);
            c.jpeg(null,1,1, () -> fail("outside band"));
        });
        RasterPage.renderBands(page, 4, 2, 2, (data,w,h) -> {
            assertEquals(calls.incrementAndGet(), data[0]);
            var decoded = new int[w*h];
            Arrays.fill(decoded, 0xff000000 | data[0]);
            return decoded;
        }, null, (top, rows, pixels) -> assertArrayEquals(
                new int[]{0xff000006,0xff000001,WHITE,WHITE,0xff000003,WHITE,WHITE,WHITE}, pixels));
        assertEquals(6, calls.get());
    }

    @Test void invalidTextTilesFailWithoutDeliveringPartialOutput() {
        var page = new Scene(4, 2, c -> c.text("Test", "x", 1, 0, 0, RED));
        for (int[] rect : new int[][]{
                {-1,0,1,1}, {0,-1,1,1}, {0,0,-1,1}, {0,0,1,-1}, {4,0,1,1}, {0,2,1,1}, {0,0,2,1}}) {
            var tile = new RasterPage.Tile(rect[0], rect[1], rect[2], rect[3], new int[]{RED});
            assertThrows(IOException.class, () -> RasterPage.renderBands(page, 4, 2, 2, null,
                    (family,text,size,color,a,b,c,d,x,y) -> tile, (top,rows,pixels) -> fail()));
        }
    }
    @Test void printingAndRasterOutputUseTheirOwnResolutionAndSizeLimits() throws IOException {
        assertEquals(1, RasterSource.pixels(0.01, 1));
        assertEquals(1200, RasterSource.pixels(72,1200));
        assertThrows(IOException.class, () -> RasterSource.pixels(0,72));
        assertThrows(IOException.class, () -> RasterSource.pixels(72,0));
        assertThrows(IOException.class, () -> RasterSource.pixels(72,1201));
        assertThrows(IOException.class, () -> RasterSource.pixels(16385,72));

        RasterTarget.Consumer reject = (number,w,h,top,rows,pixels) -> fail("invalid output");
        assertThrows(IllegalArgumentException.class, () -> new RasterTarget(0,null,null,reject));
        assertThrows(IllegalArgumentException.class, () -> new RasterTarget(9601,null,null,reject));
        var target = new RasterTarget(72,null,null,reject,new MemoryBudget(3));
        var page = new Scene(1,1, c -> fail("insufficient memory for one pixel"));
        assertThrows(IllegalStateException.class, () -> target.accept(page));
        target.begin(DocumentJob.Limits.DEFAULT);
        assertThrows(IllegalStateException.class, () -> target.begin(DocumentJob.Limits.DEFAULT));
        assertThrows(IOException.class, () -> target.accept(page));
        for (int[] shape : new int[][]{{0,1},{1,0},{16385,1},{1,32769},{10000,10001}}) {
            var invalid = new Scene(shape[0], shape[1], c -> fail("invalid page"));
            assertThrows(IOException.class, () -> target.accept(invalid));
        }
        target.abort();
        assertThrows(IllegalStateException.class, () -> target.accept(page));
    }

    @Test void closedMiterCornersDoNotDependOnTheStartingPointOrExplicitClosingEdge() throws IOException {
        Page.Shape implicit = p -> {
            p.move(2,2); p.line(6,2); p.line(6,6); p.line(2,6); p.close();
        };
        Page.Shape explicit = p -> {
            p.move(6,2); p.line(6,4); p.line(6,6); p.line(2,6); p.line(2,2); p.line(6,2); p.close();
        };
        var miter = new Page.Stroke(2,0,0,2,List.of(),0);
        var clipped = new Page.Stroke(2,0,0,1,List.of(),0);
        int[] expected = stroke(implicit, miter);
        assertArrayEquals(expected, stroke(explicit, miter));
        assertEquals(BLUE, expected[9]);
        assertEquals(WHITE, expected[27]);
        assertNotEquals(BLUE, stroke(implicit, clipped)[9]);
    }

    @Test void negativeDashPhaseUsesTheFullPeriodOfAnOddLengthPattern() throws IOException {
        Page.Shape segment = p -> { p.move(0,4); p.line(8,4); };
        var negative = new Page.Stroke(2,0,0,2,List.of(2.),-1);
        var positive = new Page.Stroke(2,0,0,2,List.of(2.,2.),3);
        int[] pixels = stroke(segment, negative);
        assertArrayEquals(pixels, stroke(segment, positive));
        assertArrayEquals(new int[]{WHITE,BLUE,BLUE,WHITE,WHITE,BLUE,BLUE,WHITE},
                Arrays.copyOfRange(pixels, 32,40));
        var dots = new Page.Stroke(2,1,0,2,List.of(0.,3.),0);
        int[] dotted = stroke(segment, dots);
        assertNotEquals(WHITE, dotted[35]);
        assertEquals(WHITE, dotted[36]);
    }

    @Test void roundCapsPaintIsolatedPointsAndButtCapsDoNot() throws IOException {
        Page.Shape single = p -> { p.move(3,3); p.line(3,3); };
        assertEquals(WHITE, stroke(single, new Page.Stroke(2,0,0,2,List.of(),0))[27]);
        assertNotEquals(WHITE, stroke(single, new Page.Stroke(2,1,0,2,List.of(),0))[27]);
    }

    @Test void invalidStylesFailBeforeStrokeExpansion() {
        for (Page.Stroke invalid : List.of(
                new Page.Stroke(1,-1,0,2,List.of(),0), new Page.Stroke(1,3,0,2,List.of(),0),
                new Page.Stroke(1,0,-1,2,List.of(),0), new Page.Stroke(1,0,3,2,List.of(),0),
                new Page.Stroke(1,0,0,.5,List.of(),0), new Page.Stroke(1,0,0,Double.POSITIVE_INFINITY,List.of(),0),
                new Page.Stroke(-1,0,0,2,List.of(),0), new Page.Stroke(Double.POSITIVE_INFINITY,0,0,2,List.of(),0),
                new Page.Stroke(1,0,0,2,List.of(-1.),0), new Page.Stroke(1,0,0,2,List.of(0.),0),
                new Page.Stroke(1,0,0,2,List.of(Double.MAX_VALUE),0), new Page.Stroke(1,0,0,2,List.of(1.),Double.NaN))) {
            assertThrows(IllegalArgumentException.class, () -> stroke(p -> {
                p.move(2,2); p.line(4,4);
            }, invalid), invalid.toString());
        }
    }

    private static int[] stroke(Page.Shape path, Page.Stroke style) throws IOException {
        return RasterPage.render(new Scene(8,8, c -> c.path(path,false,null,BLUE,style)),8,8);
    }
}
