// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.raster.RasterPage;
import java.io.IOException;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PrintRasterSessionTest {
    private static RasterPage.Tile glyph(RasterPage.TextPainter painter,int color,double x) throws IOException {
        return painter.draw("Monospaced","ABC",12,color,1,0,0,1,x,14);
    }

    @Test void exactGlyphKeysAndBoundedLifetime() throws IOException {
        var cache = new PrintRaster.Glyphs();
        var painter = cache.painter(100,20);
        var tile = glyph(painter,0xff000000,1);
        assertTrue(tile.width()>0);
        assertSame(tile,glyph(cache.painter(100,20),0xff000000,1));
        assertNotSame(tile,glyph(cache.painter(10,20),0xff000000,1));
        assertNotSame(tile,glyph(cache.painter(100,12),0xff000000,1));
        assertNotSame(tile,glyph(painter,0xff000000,1.125));
        assertNotSame(tile,glyph(painter,0xff008800,1));
        assertNotSame(tile,glyph(new PrintRaster.Glyphs().painter(100,20),0xff000000,1));
        for (int i=1;i<=512;i++) glyph(painter,0xff000000+i,1);
        var next = glyph(painter,0xff000000,1);
        assertNotSame(tile,next);
        assertArrayEquals(tile.argb(),next.argb());
    }

    private static Page sample(boolean empty) {
        return new Page() {
            @Override public double width() { return 100; }
            @Override public double height() { return 20; }
            @Override public void replay(Canvas out) throws IOException {
                if (!empty) out.text("Monospaced","ABC",12,1,14,0xff000000);
            }
        };
    }

    @Test void sharedDestinationIsClearedAndNeverOverlapsAnotherActiveRead() throws IOException {
        var session = new PrintRaster.Session();
        session.read(sample(false),100,20,20,(row,n,data)->{
            int[] snapshot=data.clone();
            assertTrue(Arrays.stream(snapshot).anyMatch(p->p!=0xffffffff));
            session.read(sample(true),100,20,20,(y,m,empty)->{
                assertNotSame(data,empty);
                assertTrue(Arrays.stream(empty).allMatch(p->p==0xffffffff));
            });
            assertArrayEquals(snapshot,data);
        });
        session.read(sample(true),100,20,20,(y,m,data)->
                assertTrue(Arrays.stream(data).allMatch(p->p==0xffffffff)));
        assertThrows(IllegalArgumentException.class,()->session.read(sample(true),100,10,20,(y,m,p)->fail()));
    }

    @Test void clippedAndPartialBandsMatchSinglePageReader() throws IOException {
        var session = new PrintRaster.Session();
        for (int rows:new int[]{7,20,7}) {
            var page=sample(false);
            var expected=PrintRaster.bands(page,100,20,rows);
            session.read(page,100,20,rows,(y,count,pixels)->
                    expected.readArgb(y,count,(top,n,reference)->assertArrayEquals(reference,pixels)));
        }
    }
}
