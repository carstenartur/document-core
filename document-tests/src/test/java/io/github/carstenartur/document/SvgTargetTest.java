package io.github.carstenartur.document;

import io.github.carstenartur.document.raster.RasterTarget;
import io.github.carstenartur.document.svg.Png;
import io.github.carstenartur.document.svg.SvgTarget;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SvgTargetTest {
    @FunctionalInterface interface Draw { void draw(Page.Canvas c) throws IOException; }
    private static DocumentJob.Source input(Draw draw) {
        return sink->sink.accept(new Page(){
            public double width(){return 10;}
            public double height(){return 10;}
            public void replay(Canvas c)throws IOException{draw.draw(c);}
        });
    }
    private static String render(Draw draw)throws IOException {
        var pages=new ArrayList<String>();
        DocumentJob.run(input(draw),new SvgTarget((n,s)->pages.add(s)),DocumentJob.Limits.DEFAULT);
        return pages.getFirst();
    }
    @Test void xmlEscapingClipsAndSharedGlyphs()throws Exception {
        String name="O'Neil\"><script>", value="  A&B <x> 🚀";
        String svg=render(c->{
            c.save();
            c.transform(2,0,0,3,7,8);
            c.clip(p->{p.move(0,0);p.line(1,1);p.close();},true);
            c.transform(1,0,0,1,1,1);
            Object key=new Object();
            c.symbol(key,1,p->p.move(0,0),true,0xff00ff00);
            c.symbol(key,1,p->fail("Retraced"),true,0xff0000ff);
            c.restore();
            c.text(name,value,10,0,8,0x80000000);
        });
        var xml=DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(svg.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertEquals(2,xml.getElementsByTagName("use").getLength());
        assertEquals("matrix(2 0 0 3 9 11)",xml.getElementsByTagName("use").item(0)
                .getAttributes().getNamedItem("transform").getNodeValue());
        assertEquals(value,xml.getElementsByTagName("text").item(0).getTextContent());
        assertEquals(0,xml.getElementsByTagName("script").getLength());
    }
    @Test void storedBlockBoundaryAndAlpha()throws IOException {
        byte[] png=Png.encode(256,128,i->0x80000000|i);
        var decoded=ImageIO.read(new ByteArrayInputStream(png));
        assertEquals(0x80007fff,decoded.getRGB(255,127));
        assertEquals(0x80000000,decoded.getRGB(0,0));
    }
    @Test void gradientsAndRejections()throws IOException {
        var stops=List.of(new Page.Stop(0,0,0,0),new Page.Stop(1,1,0,0));
        var coords=List.of(0d,0d,10d,0d);
        assertTrue(render(c->c.shade(new Page.Gradient(coords,stops,true,true))).contains("linearGradient"));
        assertThrows(IOException.class,()->render(c->c.shade(new Page.Gradient(coords,stops,false,true))));
        assertThrows(IllegalStateException.class,()->render(Page.Canvas::save));
        assertThrows(IllegalArgumentException.class,()->render(c->c.text("f","\0",10,0,0,0)));
    }
    @Test void sharedBudgetRejectsBeforeSamplingAndReleasesOnFailure() {
        var memory=new MemoryBudget(4096);
        var target=new SvgTarget(memory,(n,s)->fail("Partial output"));
        try(var other=memory.lease()) {
            other.require(2048);
            assertFalse(other.resize(Long.MAX_VALUE));
            assertThrows(IllegalStateException.class,()->DocumentJob.run(
                    input(c->c.samples(100,100,i->fail("Sampled"),false)),target,DocumentJob.Limits.DEFAULT));
            assertEquals(2048,memory.used());
        }
        assertEquals(0,memory.used());
        assertThrows(IOException.class,()->DocumentJob.run(input(c->{}),
                new SvgTarget(memory,(n,s)->{throw new IOException();}),DocumentJob.Limits.DEFAULT));
        assertEquals(0,memory.used());
    }
    @Test void stripsAndDecodedImagesCompeteForOneAllowance() throws IOException {
        var memory=new MemoryBudget(480);
        var target=new RasterTarget(72,(data,w,h)->new int[w*h],null,
                (page,w,h,top,count,pixels)->assertEquals(480,memory.used()),memory);
        Object key=new Object();
        DocumentJob.run(input(c->c.jpeg(key,5,4,()->new byte[0])),target,DocumentJob.Limits.DEFAULT);
        assertEquals(480,memory.peak());
        assertThrows(IOException.class,()->DocumentJob.run(input(c->c.jpeg(key,6,4,()->fail("Decoded"))),
                target,DocumentJob.Limits.DEFAULT));
        assertEquals(0,memory.used());
    }
}
