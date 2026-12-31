// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import io.github.carstenartur.document.Page;
import java.io.IOException;
import java.util.List;

/** Compare two borrowed pages at one resolution. A different page size is never scaled away. */
public final class PageComparison {
    private PageComparison() {}

    /** Half-open pixel rectangle measured from top left. */
    public record Box(int x, int y, int width, int height) implements io.github.carstenartur.document.PixelRegion {
        public Box {
            if (x < 0 || y < 0 || width < 1 || height < 1)
                throw new IllegalArgumentException("Invalid rectangle");
        }
        boolean contains(int u, int v) {
            return u >= x && u-x < width && v >= y && v-y < height;
        }
    }

    public record Options(int dpi, int tolerance, List<Box> ignore) {
        public static final Options DEFAULT = new Options(96,0,List.of());
        public Options {
            ignore = List.copyOf(ignore);
            if (dpi < 1 || dpi > 1200 || tolerance < 0 || tolerance > 255 || ignore.size() > 32)
                throw new IllegalArgumentException("Invalid comparison options");
        }
    }

    /** bounds is null if no pixel exceeded tolerance. Pixel counts are zero for different sizes. */
    public record Difference(boolean sizeChanged, boolean structureChanged,
                             int comparedPixels, int changedPixels, Box bounds) {
        public boolean identical() { return !sizeChanged && !structureChanged && changedPixels == 0; }
    }

    public static Difference compare(Page left, Page right, Options options) throws IOException {
        boolean structure = !left.structure().equals(right.structure());
        if (Double.compare(left.width(),right.width()) != 0 || Double.compare(left.height(),right.height()) != 0)
            return new Difference(true, structure, 0, 0, null);
        int width = PrintRaster.pixels(left.width(),options.dpi());
        int height = PrintRaster.pixels(left.height(),options.dpi());
        int rows = Math.min(128,height);
        var a = PrintRaster.bands(left,width,height,rows);
        var b = PrintRaster.bands(right,width,height,rows);
        var stats = new Stats();
        for (int i=0; i<height; i+=rows) {
            a.readArgb(i,Math.min(rows,height-i),(top,count,p) ->
                    b.readArgb(top,count,(y,n,q) -> stats.strip(options,width,y,n,p,q)));
        }
        return new Difference(false,structure,stats.compared,stats.changed,stats.bounds());
    }

    private static final class Stats {
        int compared, changed, minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX, maxY;
        Box bounds() {
            return changed == 0 ? null : new Box(minX,minY,maxX-minX+1,maxY-minY+1);
        }
        void strip(Options opt, int width, int top, int rows, int[] p, int[] q) {
            pixels: for (int i=0; i<width*rows; i++) {
                int x = i%width, y = top + i/width;
                for (Box mask : opt.ignore()) if (mask.contains(x,y)) continue pixels;
                compared++;
                if (p[i] == q[i]) continue;
                for (int shift=0; shift<=16; shift+=8) {
                    if (Math.abs((p[i]>>shift & 255) - (q[i]>>shift & 255)) <= opt.tolerance()) continue;
                    changed++;
                    minX = Math.min(minX,x);
                    minY = Math.min(minY,y);
                    maxX = Math.max(maxX,x);
                    maxY = Math.max(maxY,y);
                    break;
                }
            }
        }
    }
}
