package io.github.carstenartur.document;

import io.github.carstenartur.document.raster.RasterPage;
import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RasterBandsTest {
    interface Replay { void draw(Page.Canvas c) throws IOException; }
    private static Page page(Replay replay){
        return new Page(){
            public double width(){return 128;}
            public double height(){return 96;}
            public void replay(Canvas c)throws IOException{replay.draw(c);}
        };
    }

    @Test void allCapsAndJoinsAgainstJava2D()throws IOException{
        for(int cap=0;cap<3;cap++)for(int join=0;join<3;join++){
            var style=new Page.Stroke(5,cap,join,3,List.of(18.,4.,8.),3);
            var page=page(c->{
                c.transform(1,.1,.2,.9,1,1);
                c.path(p->{p.move(6,60);p.line(25,12);p.line(35,60);p.curve(50,90,75,10,99,44);},
                        false,null,0xff000000,style);
            });
            var ref=new BufferedImage(128,96,BufferedImage.TYPE_INT_RGB);
            var g=ref.createGraphics();
            try{
                g.setColor(Color.WHITE);
                g.fillRect(0,0,128,96);
                g.setColor(Color.BLACK);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL,RenderingHints.VALUE_STROKE_PURE);
                g.transform(new java.awt.geom.AffineTransform(1,.1,.2,.9,1,1));
                g.setStroke(new BasicStroke(5,cap,join,3,new float[]{18,4,8},3));
                var p=new Path2D.Double();
                p.moveTo(6,60);p.lineTo(25,12);p.lineTo(35,60);p.curveTo(50,90,75,10,99,44);
                g.draw(p);
            }finally{g.dispose();}
            int[] actual=RasterPage.render(page,128,96);
            long error=0;
            for(int i=0;i<actual.length;i++)
                error+=Math.abs((actual[i]&255)-(ref.getRGB(i%128,i/128)&255));
            assertTrue(error<actual.length*2,"cap="+cap+" join="+join+" MAE="+error/12288.);
        }
    }

    @Test void clipHolesAndTranslucentJoinsAcrossReusableBands()throws IOException{
        var page=page(c->{
            c.save();
            c.clip(p->{p.move(0,0);p.line(125,2);p.line(125,94);p.line(1,94);p.close();
                p.move(45,40);p.line(80,40);p.line(80,60);p.line(45,60);p.close();},true);
            c.save();
            c.clip(p->{p.move(10.5,0);p.line(120,0);p.line(120,96);p.line(10.5,96);p.close();},false);
            c.path(p->{p.move(0,50);p.line(30,50);p.line(114,50);},false,null,0x80000000,
                    new Page.Stroke(9,1,1,10,List.of(),0));
            c.restore();
            c.restore();
        });
        int[] full=RasterPage.render(page,128,96);
        assertEquals(127,full[50*128+30]&255);
        assertEquals(-1,full[50*128+66]);
        assertEquals(191,full[50*128+10]&255);
        int[] joined=new int[full.length];
        int[][] borrowed={null};
        RasterPage.renderBands(page,128,96,7,(top,n,pixels)->{
            if(top==0)borrowed[0]=pixels;
            assertSame(borrowed[0],pixels);
            System.arraycopy(pixels,0,joined,128*top,n*128);
        });
        assertArrayEquals(full,joined);
        assertThrows(IllegalArgumentException.class,()->RasterPage.renderBands(page,16384,16384,1,(y,n,b)->{}));
        assertThrows(IllegalArgumentException.class,()->RasterPage.rgbaBand(page,1,10,9,2,null,null));
    }

    @Test void rejectZeroPeriodAndRenderHairlines()throws IOException{
        var line=(Page.Shape)p->{p.move(2,5.5);p.line(50,5.5);};
        var bad=page(c->c.path(line,false,null,-16777216,new Page.Stroke(1,1,1,10,List.of(0.),0)));
        assertThrows(IllegalArgumentException.class,()->RasterPage.render(bad,128,96));
        var fine=page(c->c.path(line,false,null,-16777216,new Page.Stroke(0,0,0,10,List.of(),0)));
        assertEquals(0xff000000,RasterPage.render(fine,128,96)[5*128+4]);
    }
}
