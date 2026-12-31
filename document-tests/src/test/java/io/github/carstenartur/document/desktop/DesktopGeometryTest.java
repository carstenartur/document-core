// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.desktop.PageComparison.Box;
import io.github.carstenartur.document.desktop.PageComparison.Options;
import io.github.carstenartur.document.structure.Structure;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;
import javax.imageio.IIOException;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageTypeSpecifier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DesktopGeometryTest {
    private static final ImageTypeSpecifier ARGB =
            ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_ARGB);

    @Test void imageIoComputesSubsamplingAndOffsetBeforeAllocation() throws IOException {
        var param = new DocumentReadParam();
        assertEquals(72, DocumentImageReader.resolution(new ImageReadParam()));
        assertEquals(72, param.getDpi());
        param.setDpi(300);
        assertEquals(300, DocumentImageReader.resolution(param));
        assertThrows(IllegalArgumentException.class, () -> param.setDpi(1201));
        assertThrows(IllegalArgumentException.class, () -> param.setDpi(0));
        param.setSourceRegion(new Rectangle(4, 6, 12, 12));
        param.setSourceSubsampling(2, 3, 1, 0);
        param.setDestinationOffset(new Point(-1, 2));
        var src = new Rectangle();
        var dst = new Rectangle();
        var dim = DocumentImageReader.layout(param, 16, 18, ARGB, 30, src, dst);
        assertEquals(new Rectangle(7, 6, 9, 12), src);
        assertEquals(new Rectangle(0, 2, 5, 4), dst);
        assertEquals(new Dimension(5, 6), dim);
        assertThrows(IIOException.class, () -> DocumentImageReader.layout(param, 16, 18, ARGB, 29, src, dst));
    }

    @Test void imageIoRejectsUnsafeOffsetsAndUnsupportedConversions() {
        var p = new ImageReadParam();
        var src = new Rectangle();
        var dst = new Rectangle();
        p.setDestinationOffset(new Point(Integer.MIN_VALUE, 0));
        assertThrows(IIOException.class, () -> DocumentImageReader.layout(p, 8, 8, ARGB, 64, src, dst));
        p.setDestinationOffset(new Point());
        p.setSourceBands(new int[]{0});
        assertThrows(IIOException.class, () -> DocumentImageReader.layout(p, 8, 8, ARGB, 64, src, dst));
        p.setSourceBands(null);
        p.setDestinationType(ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_BYTE_GRAY));
        assertThrows(IIOException.class, () -> DocumentImageReader.layout(p, 8, 8, ARGB, 64, src, dst));
    }

    @Test void rasterizerRespectsParentStrideAndChildOrigin() {
        var parent = new BufferedImage(10, 9, BufferedImage.TYPE_INT_ARGB);
        var rasterizer = PolygonRasterizer.forImage(parent.getSubimage(3, 2, 4, 4), 1, 0, 4);
        var box = new Path2D.Double();
        box.moveTo(0, 0);
        box.lineTo(4, 0);
        box.lineTo(4, 4);
        box.lineTo(0, 4);
        box.closePath();
        assertTrue(rasterizer.fill(box, 0xff778899));
        assertEquals(0xff778899, parent.getRGB(3, 2));
        assertTrue(rasterizer.sampled(box, 0, 0, 0xff123456));
        for (int y = 0; y < 9; y++) {
            for (int x = 0; x < 10; x++) {
                boolean inside = x >= 3 && x < 7 && y >= 2 && y < 6;
                assertEquals(inside ? 0xff123456 : 0, parent.getRGB(x, y));
            }
        }
        var gray = new BufferedImage(4, 4, BufferedImage.TYPE_BYTE_GRAY);
        assertThrows(IllegalArgumentException.class, () -> PolygonRasterizer.forImage(gray, 1, 0, 0));
    }

    private record Swatch(double width, int color, Structure structure) implements Page {
        public double height() { return 130; }
        public void replay(Canvas c) throws IOException {
            c.transform(2, 0, 0, 3, 1, 127);
            c.pixels(1, 1, new int[]{color});
        }
    }

    @Test void differencesCrossStripBoundaryAndReportHalfOpenPixelBounds() throws IOException {
        var white = new Swatch(4, 0xffffffff, Structure.NONE);
        var gray = new Swatch(4, 0xfffeffff, Structure.NONE);
        var masked = new Options(72, 0, List.of(new Box(1, 128, 1, 1)));
        var result = PageComparison.compare(white, gray, masked);
        assertEquals(519, result.comparedPixels());
        assertEquals(5, result.changedPixels());
        assertEquals(new Box(1, 127, 2, 3), result.bounds());
        assertFalse(result.identical());
        assertTrue(PageComparison.compare(white, gray, new Options(72, 1, List.of())).identical());
        var mapped = new Swatch(4, white.color(), Structure.mapped(List.of("extra")));
        var diff = PageComparison.compare(white, mapped, masked);
        assertTrue(diff.structureChanged());
        assertFalse(diff.identical());
        assertNull(diff.bounds());
        var wide = new Swatch(5, gray.color(), Structure.NONE);
        assertTrue(PageComparison.compare(white, wide, masked).sizeChanged());
        assertThrows(IllegalArgumentException.class, () -> new Options(72, 256, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Box(0, 0, 0, 1));
    }

    @Test void oversizedSubsamplingProductsAreRejectedEvenForTinyDestinations() {
        var src = new Rectangle();
        var dst = new Rectangle();
        for (int[] values : new int[][] {
                {1, 1, 0, -10000}, {2, 1, -1_500_000_000, 0}, {1, 3, 0, -1_500_000_000},
                {Integer.MAX_VALUE, 1, 0, 0}, {1, Integer.MAX_VALUE, 0, 0}}) {
            var p = new DocumentReadParam();
            p.setSourceSubsampling(values[0], values[1], 0, 0);
            p.setDestinationOffset(new Point(values[2], values[3]));
            long limit = values[3] == -10000 ? 64 : Integer.MAX_VALUE;
            assertThrows(IIOException.class, () -> DocumentImageReader.layout(p, 8, 8, ARGB, limit, src, dst));
        }
        var bands = new ImageReadParam();
        bands.setDestinationBands(new int[]{0});
        assertThrows(IIOException.class, () -> DocumentImageReader.layout(bands, 8, 8, ARGB, 64, src, dst));
    }

    @Test void comparisonRequiresValidHalfOpenMasksAndBoundedSampling() {
        var mask = new Box(3, 3, 2, 2);
        assertTrue(mask.contains(3, 3));
        assertFalse(mask.contains(4, 5));
        assertFalse(mask.contains(5, 4));
        for (int[] box : new int[][]{{-1,0,1,1}, {0,-1,1,1}, {0,0,1,0}}) {
            assertThrows(IllegalArgumentException.class, () -> new Box(box[0], box[1], box[2], box[3]));
        }
        for (int[] options : new int[][]{{0,0}, {1201,0}, {72,-1}})
            assertThrows(IllegalArgumentException.class, () -> new Options(options[0], options[1], List.of()));
        var masks = java.util.Collections.nCopies(33, mask);
        assertThrows(IllegalArgumentException.class, () -> new Options(72, 0, masks));
    }

    @Test void clippedAndUncacheableTextStillObeysRasterLimits() throws IOException {
        var painter = new PrintRaster.Glyphs().painter(80, 32);
        for (var size : new double[]{0, 4097, Double.NaN}) {
            assertThrows(IOException.class, () -> painter.draw("Dialog", "A", size, -1, 1,0,0,1,0,16));
        }
        assertThrows(IOException.class, () -> painter.draw("Dialog", "A".repeat(65537), 12, -1, 1,0,0,1,0,16));
        assertEquals(0, painter.draw("Dialog", "", 12, -1, 1,0,0,1,0,16).width());
        assertEquals(0, painter.draw("Dialog", "A", 12, -1, 1,0,0,1,1000,16).width());
        assertTrue(painter.draw(null, "A", 12, -1, 1,0,0,1,0,16).width() > 0);
        var family = "x".repeat(129);
        var first = painter.draw(family, "A", 12, -1, 1,0,0,1,0,16);
        var second = painter.draw(family, "A", 12, -1, 1,0,0,1,0,16);
        assertNotSame(first, second);
        assertArrayEquals(first.argb(), second.argb());
        var longRun = painter.draw("Monospaced", "M".repeat(257), 12, -1, 1,0,0,1,0,16);
        assertTrue(longRun.width() > 0 && longRun.x() + longRun.width() <= 80);
    }
}
