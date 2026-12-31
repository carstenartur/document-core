package io.github.carstenartur.document;

import io.github.carstenartur.document.raster.RasterPage;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PortablePaintTest {
    private static Page page(int width,int height,java.util.function.Consumer<Page.Canvas> draw){
        return new Page(){
            public double width(){return width;}
            public double height(){return height;}
            public void replay(Canvas canvas){draw.accept(canvas);}
        };
    }

    private static Page.Shape rectangle(int height){
        return p->{p.move(0,0);p.line(2,0);p.line(2,height);p.line(0,height);p.close();};
    }

    @Test void packedTransferMatchesBinaryRgbaAtEveryBlockBoundary()throws IOException{
        for(int w=1;w<=17;w++){
            var model=page(w,3,c->c.path(rectangle(2),false,0xff123456,null,null));
            var reader=new RasterPage.BandReader(model,w,3,2);
            for(int row=0;row<3;row+=2){
                int rows=Math.min(2,3-row);
                String expected=reader.read(row,rows);
                var actual=new StringBuilder();
                reader.packed(row,rows,(offset,n,a,b,c,d,e,f,g,h)->{
                    assertEquals(actual.length(),4*offset);
                    assertEquals(Math.min(8,expected.length()/4-offset),n);
                    int[] words={a,b,c,d,e,f,g,h};
                    for(int j=0;j<n;j++)
                        for(int shift=0;shift<32;shift+=8)actual.append((char)((words[j]>>>shift)&255));
                });
                assertEquals(expected,actual.toString());
            }
            assertThrows(IllegalArgumentException.class,()->reader.packed(0,3,null));
        }
    }

    @Test void rectangularClipCannotReopenEmptyContourInAnotherBand()throws IOException{
        var page=page(2,8,c->{
            c.clip(p->{p.move(0,0);p.line(2,0);p.line(1,2);p.close();},false);
            c.clip(rectangle(8),false);
            c.path(rectangle(8),false,0xff000000,null,null);
        });
        int[] full=RasterPage.render(page,2,8);
        RasterPage.renderBands(page,2,8,2,(top,n,pixels)->{
            for(int i=0;i<n*2;i++)assertEquals(full[top*2+i],pixels[i]);
        });
    }

    @Test void denseEvenOddAndWindingContoursGrowWithoutLosingHoles()throws IOException{
        var page=page(240,240,c->{
            c.path(p->{
                for(int y=0;y<240;y+=3)for(int x=0;x<240;x+=3){
                    p.move(x,y);p.line(x+2,y);p.line(x+2,y+2);p.line(x,y+2);p.close();
                }
            },true,0xff123456,null,null);
        });
        var result=RasterPage.render(page,240,240);
        for(int i=0;i<result.length;i++)
            assertEquals(i%3==2 || i/240%3==2?-1:0xff123456,result[i]);
    }

    @Test void screenPhaseAcrossBandsAndOverprint()throws IOException{
        var screen=new Page.Screen(2,2,new String(new char[]{50,170,170,50}));
        var page=page(2,5,c->{
            c.path(rectangle(5),false,0xff00ffff,null,null);
            c.save();
            try{c.printPaint(true,screen);}catch(IOException e){throw new AssertionError(e);}
            c.path(rectangle(5),false,0xffff80ff,null,null);
            c.restore();
            c.path(rectangle(1),false,0xff111111,null,null);
        });
        int[] expected={0xff111111,0xff111111,0xff00ffff,0xff0000ff,0xff0000ff,0xff00ffff,
                0xff00ffff,0xff0000ff,0xff0000ff,0xff00ffff};
        assertArrayEquals(expected,RasterPage.render(page,2,5));
        RasterPage.renderBands(page,2,5,3,(top,n,pixels)->{
            for(int i=0;i<n*2;i++)assertEquals(expected[top*2+i],pixels[i]);
        });
        assertThrows(IllegalArgumentException.class,()->new Page.Screen(2,2,"bad"));
    }

    @Test void interpolatedTransparentPixelsDoNotLeakRgb()throws IOException{
        var page=page(3,1,c->{
            c.transform(3,0,0,1,0,0);
            try{c.samples(2,1,i->i==0?0xffff0000:0x000000ff,true);}
            catch(IOException e){throw new AssertionError(e);}
        });
        assertArrayEquals(new int[]{0xffff0000,0xffff7f7f,-1},RasterPage.render(page,3,1));
    }

    @Test void reusedStripsPreserveTouchedSubpixelsAndNestedClips()throws IOException{
        var page=page(8,7,c->{
            for(int x=0;x<8;x+=4){
                c.save();
                c.transform(1,0,0,1,x,0);
                c.clip(p->{p.move(0,0);p.line(4,0);p.line(2,7);p.close();},false);
                c.graphic(p->{p.move(2.01,0);p.line(2.05,0);p.line(2.05,7);p.line(2.01,7);p.close();},
                        false,0xff000000,null,null);
                c.restore();
            }
        });
        String all=RasterPage.rgba(page,8,7);
        assertNotEquals(255,all.charAt(8));
        assertEquals(255,all.charAt(12));
        var reader=new RasterPage.BandReader(page,8,7,3);
        assertEquals(all,reader.read(0,3)+reader.read(3,3)+reader.read(6,1));
        assertEquals(all.substring(0,96),reader.read(0,3));
        assertThrows(IllegalArgumentException.class,()->reader.read(0,4));
        assertThrows(IllegalArgumentException.class,()->reader.read(6,2));
    }

    @Test void offBandCubicKeepsWindingAcrossStrip()throws IOException{
        var page=page(8,8,c->c.graphic(p->{
            p.move(-1,-1);p.curve(2,-80,5,-80,9,-1);
            p.line(9,9);p.line(-1,9);p.close();
        },false,0xff123456,null,null));
        for(int pixel:RasterPage.render(page,8,8))assertEquals(0xff123456,pixel);
    }

    @Test void deviceHairlineCoversOneQuarterPixel()throws IOException{
        var preview=page(8,8,c->c.graphic(p->{p.move(0,2.125);p.line(8,2.125);},
                false,null,0xff000000,new Page.Stroke(0,0,0,10,java.util.List.of(),0)));
        var argb=RasterPage.render(preview,8,8);
        assertEquals(0xffbbbbbb,argb[2*8+4]);
        assertEquals(0xffffffff,argb[1*8+4]);
        assertEquals(0xffffffff,argb[3*8+4]);
    }

    @Test void latticeRoundoffDoesNotPaintAnExtraSampleColumn()throws IOException{
        for(double delta:new double[]{0,1e-12,-1e-12}){
            var p=page(4,4,c->c.graphic(pen->{
                pen.move(1+delta,0);pen.line(3+delta,0);
                pen.line(3,4);pen.line(1,4);pen.close();
            },false,0xff000000,null,null));
            var argb=RasterPage.render(p,4,4);
            for(int i=0;i<argb.length;i++)
                assertEquals(i%4==0||i%4==3?0xffffffff:0xff000000,argb[i]);
        }
    }

    @Test void streamCutsAcrossRowsWithoutPaddingOrReordering()throws IOException{
        var p=page(257,105,c->c.path(rectangle(105),false,0xff123456,null,null));
        var reader=new RasterPage.BandReader(p,257,105,90);
        var parts=new java.util.ArrayList<String>();
        reader.stream(0,90,parts::add);
        reader.stream(90,15,parts::add);
        assertEquals(3,parts.size());
        for(String part:parts)assertTrue(part.length()<=65536);
        assertEquals(RasterPage.rgba(p,257,105),String.join("",parts));
    }
}
