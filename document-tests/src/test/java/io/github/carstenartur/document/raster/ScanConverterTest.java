// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.raster;

import static org.junit.jupiter.api.Assertions.*;

import io.github.carstenartur.document.raster.ScanConverter.Segments;
import io.github.carstenartur.document.raster.ScanConverter.Window;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class ScanConverterTest {
    private static final int RED = 0xffff0000;

    private record Command(int kind, double... coordinates) {}
    private static final Command CLOSE = new Command(Segments.CLOSE);

    private static Command move(double x, double y) {
        return new Command(Segments.MOVE, x, -y);
    }

    private static Command line(double x, double y) {
        return new Command(Segments.LINE, x, -y);
    }

    private static Segments path(Command... commands) {
        return new Segments() {
            int index;
            public boolean isDone() { return index == commands.length; }
            public void next() { index++; }
            public int currentSegment(double[] coordinates) {
                var command = commands[index];
                System.arraycopy(command.coordinates(), 0, coordinates, 0, command.coordinates().length);
                return command.kind();
            }
        };
    }

    @Test void samplingHandlesClosureRepeatedVerticesAndBothWindings() {
        var pixels = new int[12];
        var scan = new ScanConverter(pixels, 4, 3);
        assertTrue(scan.sampled(path(move(0,0), line(0,0), line(0,2), line(2,2), line(2,0),
                line(0,0), CLOSE), 1, 1, RED));
        assertArrayEquals(new int[]{0,0,0,0, 0,RED,RED,0, 0,RED,RED,0}, pixels);

        Arrays.fill(pixels, 0);
        assertTrue(scan.sampled(path(move(1,1), line(3,1), line(3,3), line(1,3)), 0, 0, RED));
        assertArrayEquals(new int[]{0,0,0,0, 0,RED,RED,0, 0,RED,RED,0}, pixels);
    }

    @Test void samplingDeclinesNonconvexOrIncompletePathsBeforePainting() {
        var pixels = new int[16];
        var scan = new ScanConverter(pixels, 4, 4);
        for (Segments rejected : new Segments[]{
                path(), path(move(0,0)), path(line(0,0), line(4,4)),
                path(move(0,0), line(1,1), line(3,3)),
                path(move(0,0), line(4,0), line(1,1), line(0,4)),
                path(move(0,0), line(4,0), line(4,3), line(1,4), line(0,3)),
                path(move(1,1), line(3,1), line(3,3), CLOSE, move(2,2)),
                path(move(1,1), line(3,1), new Command(Segments.CUBIC, 1,1,2,2,3,3))}) {
            assertFalse(scan.sampled(rejected, 0, 0, RED));
            assertArrayEquals(new int[16], pixels);
        }
        // A diagonal inside a sample cell should give partial coverage even on a transparent surface.
        assertTrue(scan.sampled(path(move(.25,.125), line(3.75,.125), line(.25,3.75)), 0, 0, RED));
        assertTrue((pixels[0] >>> 24) > 0 && (pixels[0] >>> 24) < 255);
        assertEquals(0, pixels[15]);
    }

    @Test void windowStrideOffsetAndFractionalEdgesAreIndependent() {
        var pixels = new int[12];
        var rows = new Window() {
            @Override public boolean row(int row) { return row == 1; }
        };
        var scan = new ScanConverter(() -> pixels, 3, 2, 5, 1, 1, 0, 0, false, rows);
        assertTrue(scan.fill(path(move(.25,0), line(2.5,0), line(2.5,2), line(.25,2)), false, RED));
        assertArrayEquals(new int[]{0,0,0,0,0,0, 0xbfff0000, RED, 0x80ff0000, 0,0,0}, pixels);
        // A second rectangle lands entirely inside the padding outside the viewport.
        assertTrue(scan.fill(path(move(3,0), line(3,2), line(5,2), line(5,0)), true, RED));
        assertEquals(0, pixels[9]);
        assertEquals(0, pixels[10]);
    }

    @Test void squareCapsExtendTheLineButClippedHairlinesRequestFallback() {
        var pixels = new int[10];
        var scan = new ScanConverter(() -> pixels, 5, 2, 5, 0, 1, 0, 0, true, new Window());
        assertFalse(scan.line(1,-1,1,-1,2,false,true,RED));
        assertFalse(scan.line(1,-1,4,-1,1,true,true,RED));
        assertFalse(scan.line(1,0,1,-2,1,true,false,RED));
        assertArrayEquals(new int[10], pixels);
        assertTrue(scan.line(1,-1,4,-1,2,false,false,RED));
        assertArrayEquals(new int[]{0,RED,RED,RED,0, 0,RED,RED,RED,0}, pixels);
        assertTrue(scan.line(1,-1,4,-1,2,false,true,RED));
        assertTrue(Arrays.stream(pixels).allMatch(pixel -> pixel == RED));
        assertTrue(scan.line(0,0,2,-2,.25,true,false,RED));
        assertTrue(scan.line(1,-1,4,-1,3,true,false,RED));
    }

    @Test void fallbackRejectsTheWholeShapeIncludingEarlierValidContours() {
        var pixels = new int[16];
        var scan = new ScanConverter(() -> pixels, 4, 4, 4, 0, 1, 0, 0, false, new Window());
        var arch = new Command(Segments.CUBIC, 0,-4,4,-4,4,0);
        for (Segments rejected : new Segments[]{
                path(), path(CLOSE), path(line(1,1)), path(move(1,1), CLOSE),
                path(move(1,1), move(2,2)), path(move(1,1), line(2,2)),
                path(move(0,0), line(4,0), line(0,4), CLOSE, move(0,0), line(1,0)),
                path(move(0,0), arch), path(move(0,0), arch, move(1,1)),
                path(move(0,0), line(3,0), line(0,.1)),
                path(move(0,0), line(Double.NaN,0), line(0,4)),
                path(move(0,0), line(4,0), line(0,Double.POSITIVE_INFINITY))}) {
            assertFalse(scan.fill(rejected, false, RED));
            assertArrayEquals(new int[16], pixels);
        }
        assertTrue(scan.fill(path(move(0,0), arch, CLOSE), false, RED));
        assertEquals(RED, pixels[1]);
        assertEquals(0, pixels[13]);
    }

    @Test void unclosedContoursUseTheChosenWindingRule() {
        var pixels = new int[16];
        var scan = new ScanConverter(pixels, 4, 4);
        for (boolean parity : new boolean[]{true, false}) {
            Arrays.fill(pixels, 0);
            assertTrue(scan.fill(path(move(0,0), line(0,0), line(0,4), line(4,4), line(4,0),
                    move(1,1), line(1,3), line(3,3), line(3,1)), parity, RED));
            assertEquals(RED, pixels[0]);
            assertEquals(parity ? 0 : RED, pixels[5]);
        }
    }

    @Test void invalidViewportsAreRejectedBeforeRequestingABuffer() {
        for (double[] viewport : new double[][]{
                {0,1,1,0,0}, {1,0,1,0,0}, {1,1,0,0,0}, {1,1,Double.POSITIVE_INFINITY,0,0},
                {1,1,1,Double.NaN,0}, {1,1,1,0,Double.NaN}}) {
            assertThrows(IllegalArgumentException.class, () -> new ScanConverter(
                    () -> fail("invalid viewport"), (int)viewport[0], (int)viewport[1],
                    1, 0, viewport[2], viewport[3], viewport[4], false, new Window()));
        }
    }
}
