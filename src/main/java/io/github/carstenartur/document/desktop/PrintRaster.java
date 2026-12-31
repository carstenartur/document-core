// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.analysis.JobAnalyzer;
import io.github.carstenartur.document.raster.RasterPage;
import java.awt.Color;
import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.LinkedHashMap;

/** JVM host callbacks for bounded, white-backed sRGB comparison and print strips. */
public final class PrintRaster {
    private PrintRaster() {}

    public static int pixels(double points, int dpi) throws IOException {
        double n = points * dpi / 72;
        if (!(points > 0 && dpi >= 1 && dpi <= 1200 && n <= 16384))
            throw new IOException("Invalid or oversized print dimension");
        return Math.max(1, (int) Math.round(n));
    }

    private static final RasterPage.Jpeg JPEG =
            (data,w,h) -> Jpeg.image(data,w,h,4_000_000).getRGB(0,0,w,h,null,0,w);

    public static RasterPage.BandReader bands(Page page, int width, int height, int rows) {
        return new RasterPage.BandReader(page,width,height,rows,JPEG,new Glyphs().painter(width,rows));
    }

    /** One session per input. The ordered read path reuses its destination and text
     * resources. Standalone readers always own independent, page-scoped buffers. */
    public static final class Session implements JobAnalyzer.Raster {
        private final RasterPage.BandBuffer buffer = new RasterPage.BandBuffer();
        private final Glyphs glyphs = new Glyphs();

        @Override public RasterPage.BandReader bands(Page page,int width,int height,int rows) {
            return PrintRaster.bands(page,width,height,rows);
        }

        @Override public void read(Page page,int width,int height,int rows,RasterPage.BandSink sink)
                throws IOException {
            buffer.read(page,width,height,rows,JPEG,glyphs.painter(width,rows),sink);
        }
    }

    // Cache the shaped run as a unit. Splitting a run into individual characters
    // would change kerning, bidirectional layout and combining marks.
    static final class Glyphs {
        private record Face(String family,float size) {}
        private record Key(Face face,String text,int color,int width,int rows,
                           double a,double b,double c,double d,double x,double y) {}
        private static final FontRenderContext CONTEXT = new FontRenderContext(null,true,true);
        private static final RasterPage.Tile EMPTY = new RasterPage.Tile(0,0,0,0,new int[0]);
        private final LinkedHashMap<Face,Font> fonts = new LinkedHashMap<>(16,.75f,true);
        private final LinkedHashMap<Key,RasterPage.Tile> tiles = new LinkedHashMap<>(16,.75f,true);
        private int pixels;

        RasterPage.TextPainter painter(int width,int rows) {
            return (family,text,size,color,a,b,c,d,x,y) -> {
                if (text.isEmpty()) return EMPTY;
                if (!(size > 0 && size <= 4096) || text.length() > 65536)
                    throw new IOException("Text raster limit");
                var face = new Face(family,(float)size);
                boolean shortName = family == null || family.length() <= 128;
                var key = shortName && text.length() <= 256
                        ? new Key(face,text,color,width,rows,a,b,c,d,x,y) : null;
                if (key != null) {
                    var hit = tiles.get(key);
                    if (hit != null) return hit;
                }
                var font = fonts.get(face);
                if (font == null) {
                    font = new Font(family,Font.PLAIN,1).deriveFont(face.size());
                    if (shortName) {
                        if (fonts.size() == 32) fonts.pollFirstEntry();
                        fonts.put(face,font);
                    }
                }
                var tile = draw(font,text,color,width,rows,new AffineTransform(a,b,c,d,x,y));
                int area = tile.width()*tile.height();
                if (key != null && area <= 16_384) {
                    // One MiB of tile pixels. Bound keys separately, including empty tiles.
                    while (tiles.size() >= 512 || pixels + area > 262_144) {
                        var old = tiles.pollFirstEntry().getValue();
                        pixels -= old.width()*old.height();
                    }
                    tiles.put(key,tile);
                    pixels += area;
                }
                return tile;
            };
        }

        private static RasterPage.Tile draw(Font font,String text,int color,int width,int rows,
                                             AffineTransform transform) throws IOException {
            if (font.canDisplayUpTo(text) != -1) throw new IOException("Missing glyph for raster output");
            var outline = new TextLayout(text,font,CONTEXT).getOutline(transform);
            var box = outline.getBounds2D();
            if (!box.intersects(new Rectangle2D.Double(0,0,width,rows))) return EMPTY;
            int left = (int)Math.max(0,Math.floor(box.getMinX()));
            int top = (int)Math.max(0,Math.floor(box.getMinY()));
            int w = (int)Math.min(width,Math.ceil(box.getMaxX())) - left;
            int h = (int)Math.min(rows,Math.ceil(box.getMaxY())) - top;
            if (w <= 0 || h <= 0) return EMPTY;
            var image = new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
            var graphics = image.createGraphics();
            try {
                graphics.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                        java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                graphics.translate(-left,-top);
                graphics.setColor(new Color(color,true));
                graphics.fill(outline);
            } finally {
                graphics.dispose();
            }
            return new RasterPage.Tile(left,top,w,h,image.getRGB(0,0,w,h,null,0,w));
        }
    }
}
