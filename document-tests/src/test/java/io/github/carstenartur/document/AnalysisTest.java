// SPDX-License-Identifier: MIT
package io.github.carstenartur.document;

import io.github.carstenartur.document.analysis.*;
import io.github.carstenartur.document.desktop.PageComparison.Box;
import io.github.carstenartur.document.structure.Structure;
import io.github.carstenartur.document.raster.RasterPage;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AnalysisTest {
    private static Page sample(String text, int color, int width) {
        return new Page() {
            public double width() { return width; }
            public double height() { return 100; }
            public Structure structure() { return Structure.mapped(List.of(text)); }
            public void replay(Canvas canvas) {
                canvas.path(p->{p.move(0,0);p.line(2,0);p.line(2,100);p.line(0,100);p.close();},
                        false,color,null,null);
            }
        };
    }

    @Test void previewAndCoverageShareOneRasterReplay() throws IOException {
        var visits=new int[2];
        var page=new Page() {
            public double width() { return 7; }
            public double height() { return 401; }
            public void replay(Canvas canvas) throws IOException {
                visits[canvas.inventory() ? 0 : 1]++;
                canvas.glyph(p->{p.move(0,0);p.line(2,0);p.line(2,100);p.line(0,100);p.close();},
                        false,0xffff0000);
            }
        };
        int[] words=new int[7*401];
        int[] written={0};
        var result=JobAnalyzer.preview(page,1,7,401,(offset,count,a,b,c,d,e,f,g,h)->{
            assertEquals(written[0],offset);
            System.arraycopy(new int[]{a,b,c,d,e,f,g,h},0,words,offset,count);
            written[0]+=count;
        });
        assertArrayEquals(new int[]{1,1},visits);
        assertEquals(words.length,written[0]);
        for (int i=0;i<words.length;i++) assertEquals(i<700 && i%7<2 ? 0xff0000ff : 0xffffffff,words[i]);
        assertEquals(200.0/words.length,result.coverage().colored());
        assertEquals(result.coverage(),JobAnalyzer.inspect(page,1,7,401,0).coverage());
    }

    @Test void adaptiveRowsRespectByteBudgetAndDeepClips() {
        assertEquals(16384,RasterPage.bandRows(10,20000,4_000_000,0));
        assertEquals(842,RasterPage.bandRows(595,842,4_000_000,2));
        assertEquals(3,RasterPage.bandRows(595,842,595*4*3+1,2));
        assertTrue(RasterPage.bandRows(5000,7100,16_000_000,65)*5000L*66*2<=32_000_000);
        assertThrows(IllegalArgumentException.class,()->RasterPage.bandRows(100,50,399,0));
    }

    @Test void originSensitivePaintKeepsItsPreviewAndAnalysisGrids() throws IOException {
        var tops=new ArrayList<Integer>();
        var page=new Page() {
            public double width() { return 100; }
            public double height() { return 385; }
            public void replay(Canvas canvas) {
                if(canvas.band()!=null) tops.add(canvas.band().top());
                canvas.graphic(p->{p.move(0,0);p.line(2,0);p.line(2,385);p.close();},
                        false,0xff000000,null,null);
            }
        };
        JobAnalyzer.preview(page,1,100,385,(offset,n,a,b,c,d,e,f,g,h)->{});
        assertEquals(List.of(0,96,192,288,384),tops);
        tops.clear();
        JobAnalyzer.inspect(page,1,100,385,0);
        assertEquals(List.of(0,192,384),tops);
    }

    @Test void boundedStripsHaveNoEffectOnMetrics() throws IOException {
        var job=new ArrayList<PrintJob.Side>();
        var input=sample("do not disclose",0xffff0000,4);
        var usage=JobAnalyzer.scan(sink->sink.accept(input),new DocumentJob.Limits(1,10000,0,16),4,100,job::add);
        assertEquals(1,usage.pages());
        var side=job.getFirst();
        assertEquals(1,side.resources().paths());
        assertEquals(.5,side.coverage().colored());
        assertEquals(.5,side.coverage().plates().get("Magenta"));
        assertEquals(JobAnalyzer.inspect(input,1,4,100,0).coverage(),side.coverage());
        assertThrows(IOException.class,()->JobAnalyzer.scan(sink->sink.accept(input),
                new DocumentJob.Limits(1,10000,0,12),4,100,job::add));
        var result=new PrintJob(job);
        var price=Estimate.price(result,2,new BigDecimal(".01"),new BigDecimal(".05"));
        assertEquals(2,price.color());
        assertEquals(price.areaCm2()/2,price.equivalentCm2().get("Magenta"),1e-8);
        for (var format:PrintReports.Format.values())
            assertFalse(PrintReports.analysis(result,72,price,format).contains("do not disclose"));
    }

    @Test void comparisonOptionsSnapshotMutableMasks() {
        var region=new PixelRegion() {
            int left=1;
            public int x() { return left; }
            public int y() { return 2; }
            public int width() { return 3; }
            public int height() { return 4; }
        };
        var masks=new ArrayList<PixelRegion>();
        masks.add(region);
        var options=new JobComparison.Options(72,masks,false,false);
        region.left=99;
        masks.clear();
        assertEquals(List.of(new PixelRegion.Box(1,2,3,4)),options.ignore());
        assertThrows(UnsupportedOperationException.class,()->options.ignore().clear());
    }

    @Test void masksAreAppliedToPixelsOnly() throws IOException {
        DocumentJob.Source a=s->s.accept(sample("a",0xff000000,4));
        DocumentJob.Source b=s->s.accept(sample("b",0xffff0000,4));
        var ignore=List.of(new Box(0,0,2,100));
        assertFalse(JobComparison.compare(a,b,72).identical());
        assertTrue(JobComparison.compare(a,b,new JobComparison.Options(72,ignore,false,false)).identical());
        assertFalse(JobComparison.compare(a,b,new JobComparison.Options(72,ignore,true,false)).identical());
        assertFalse(JobComparison.compare(a,s->s.accept(sample("a",0xff000000,5)),72).identical());
    }

    @Test void invalidMetricsAndDangerousLabels() {
        assertThrows(IllegalArgumentException.class,()->new PrintJob.Coverage(PrintJob.Appearance.GRAY,0,1,Map.of(),"test"));
        var result=new PrintJob(List.of(new PrintJob.Side(1,100,100,
                new PrintJob.Resources(1,2,3,4,5,List.of("=1+1","</td><script>x()</script>")),
                new PrintJob.Coverage(PrintJob.Appearance.GRAY,.2,0,Map.of("Black",.2),"test"),
                50,60,List.of())));
        var price=Estimate.price(result,1,BigDecimal.ZERO,BigDecimal.ZERO);
        assertTrue(PrintReports.analysis(result,72,price,PrintReports.Format.CSV).contains("'=1+1"));
        assertFalse(PrintReports.analysis(result,72,price,PrintReports.Format.HTML).contains("<script>"));
        assertFalse(PrintReports.analysis(result,72,price,PrintReports.Format.JSON).contains("<script>"));
    }
}
