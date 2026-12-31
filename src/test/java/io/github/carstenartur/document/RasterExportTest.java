package io.github.carstenartur.document;

import io.github.carstenartur.document.pdf.RasterExport;
import io.github.carstenartur.document.raster.RasterPage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.InflaterInputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RasterExportTest {
    private static final Page PAGE=new Page(){
        public double width(){return 31;}
        public double height(){return 21;}
        public void replay(Canvas c)throws IOException{
            c.path(p->{p.move(1,0);p.line(25,2);p.line(26,20);p.close();},false,0xffbb7711,null,null);
        }
    };

    @Test void bothOutputsKeepRgbRowsAndPartialLastBand()throws IOException{
        var output=new ByteArrayOutputStream();
        var encoder=new RasterExport(310,210,41);
        var expected=RasterPage.render(PAGE,310,210);
        encoder.png(PAGE,output);
        var image=ImageIO.read(new ByteArrayInputStream(output.toByteArray()));
        assertArrayEquals(expected,image.getRGB(0,0,310,210,null,0,310));
        output.reset();
        encoder.pdf(PAGE,output);
        byte[] pdf=output.toByteArray();
        String text=new String(pdf,StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("/MediaBox [0 0 31 21]"));
        int start=text.indexOf("stream\n")+7;
        assertTrue(start>6);
        try(var data=new InflaterInputStream(new ByteArrayInputStream(pdf,start,pdf.length-start))){
            byte[] raw=data.readAllBytes();
            assertEquals(expected.length*3,raw.length);
            for(int i=0;i<expected.length;i++)
                assertEquals(expected[i],0xff000000|(raw[3*i]&255)<<16|(raw[3*i+1]&255)<<8|(raw[3*i+2]&255));
        }
    }

    @Test void failureStopsReplayAndDoesNotCloseCallerStream(){
        var encoder=new RasterExport(310,210,41);
        var broken=new OutputStream(){
            @Override public void write(int v)throws IOException{throw new IOException("closed pipe");}
            @Override public void close(){fail("caller owns stream");}
        };
        assertThrows(IOException.class,()->encoder.png(PAGE,broken));
        assertThrows(IOException.class,()->encoder.pdf(PAGE,broken));
        assertThrows(IllegalArgumentException.class,()->new RasterExport(8000,8001,128));
    }

    @Test void jpegMinificationAndDecoderReuseAcrossBands()throws IOException{
        var page=new Page(){
            public double width(){return 2;}
            public double height(){return 4;}
            public void replay(Canvas c)throws IOException{c.jpeg(this,2,4,()->new byte[0]);}
        };
        int[] calls={0};
        RasterPage.renderBands(page,1,2,1,(data,w,h)->{
            calls[0]++;
            return new int[]{-1,0xff000000,-1,0xff000000,-1,0xff000000,-1,0xff000000};
        },null,(y,n,pixels)->assertEquals(0xff808080,pixels[0]));
        assertEquals(1,calls[0]);
    }

    @Test void adjacentPhotosDecodeOnceEachAcrossBands()throws IOException{
        var page=new Page(){
            public double width(){return 2;}
            public double height(){return 4;}
            private final Object[] keys={new Object(),new Object()};
            public void replay(Canvas c)throws IOException{
                for(int x=0;x<2;x++){
                    int slot=x;
                    c.save();
                    c.transform(1,0,0,1,x,0);
                    c.jpeg(keys[x],1,4,()->new byte[]{(byte)slot});
                    c.restore();
                }
            }
        };
        int[] calls={0};
        RasterPage.renderBands(page,2,4,1,(bytes,w,h)->{
            calls[0]++;
            int[] data=new int[w*h];
            java.util.Arrays.fill(data,0xff000000|bytes[0]);
            return data;
        },null,(y,n,pixels)->{
            assertEquals(0xff000000,pixels[0]);
            assertEquals(0xff000001,pixels[1]);
        });
        assertEquals(2,calls[0]);
    }
}
