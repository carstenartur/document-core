// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.desktop.PageComparison.Box;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PreflightTest {
    private static PrintJob.Side sample() {
        return new PrintJob.Side(1,2,2,new PrintJob.Resources(1,0,0,0,0,List.of()),
                new PrintJob.Coverage(PrintJob.Appearance.COLOR,.5,.25,Map.of("Cyan",.25),"RGB_ESTIMATE"),
                0,0,List.of());
    }

    @Test void tracksBoundsAndThresholdAcrossReusedStrips() {
        var region=new ColorReview.Region();
        region.add(0,2,1,new int[]{-1,0xff121212,0xffff0000});
        assertNull(region.bounds());
        region.add(1,2,1,new int[]{-1,0xff001111});
        region.add(2,2,1,new int[]{0xff111112,0xff000000});
        assertEquals(new ColorReview.Bounds(0,1,2,2),region.bounds());
        var job=new PrintJob(List.of(sample()));
        assertEquals(List.of(new ColorReview.Candidate(1,.25)),ColorReview.candidates(job,.25));
        assertTrue(ColorReview.candidates(job,.24).isEmpty());
        assertThrows(IllegalArgumentException.class,()->ColorReview.candidates(job,Double.NaN));
    }

    @Test void evenOnlyPermitsBlankBacksAndFlagsBlankFronts() {
        var config=new Properties();
        config.setProperty("blank","even-only");
        var blank=new PrintJob.Coverage(PrintJob.Appearance.BLANK,0,0,Map.of(),"RGB_ESTIMATE");
        for (int page:List.of(1,2)) {
            var check=new Preflight(config,72);
            check.beginSide(2,2);
            check.metrics(new PageMetrics(0,0,0,List.of(),false,false));
            check.strip(0,2,new int[]{-1,-1,-1,-1});
            check.accept(new PrintJob.Side(page,2,2,new PrintJob.Resources(0,0,0,0,0,List.of()),
                    blank,0,0,List.of()));
            assertEquals(page==1,check.failed());
            assertEquals(page==1,check.json().contains("\"BLANK\""));
        }
    }

    @Test void flagsDeviceAndContentRulesAndReportsInk() {
        var config=new Properties();
        config.putAll(Map.of("minFontPt","6","minStrokePt",".2","minImagePpi","200","widthPt","612",
                "maxInkPercent","180","addressPixels","0,0,1,1","allowedSpots","Blue","maxMarkedPercent","25",
                "gramsPerSquareMetre","10","traceColorPercent","25"));
        var check=new Preflight(config,72);
        feed(check);
        assertTrue(check.failed());
        String json=check.json();
        for (String code:List.of("FONT_SIZE","STROKE_WIDTH","RESOLUTION","INK_LIMIT","ADDRESS","SPOT","PAPER","MARKED_AREA"))
            assertTrue(json.contains("\""+code+"\""),code);
        assertTrue(json.contains("\"peakInkPercent\":200.0"));
        assertTrue(json.contains("\"candidates\":1"));
        assertFalse(json.contains("\"grams\":null"));
        var empty=new Preflight(new Properties(),72);
        feed(empty);
        assertFalse(empty.failed());
        config.setProperty("minFontPt","NaN");
        assertThrows(IllegalArgumentException.class,()->new Preflight(config,72));
        var unknown=new Properties();
        unknown.setProperty("typo","1");
        assertThrows(IllegalArgumentException.class,()->new Preflight(unknown,72));
    }
    private static void feed(Preflight check) {
        check.beginSide(2,2);
        check.metrics(new PageMetrics(5,.1,150,List.of("Red"),false,false));
        check.strip(0,2,new int[]{-1,-1,0xffff0000,0xff000000});
        check.accept(sample());
    }
    @Test void manifestUsesWhiteRgbaAndRejectsOffPageMasks() throws IOException,NoSuchAlgorithmException {
        DocumentJob.Source source=receiver->receiver.accept(new Page(){
            public double width() { return 2; }
            public double height() { return 1; }
            public void replay(Canvas out) {
                out.path(p->{p.move(0,0);p.line(2,0);p.line(2,1);p.line(0,1);p.close();},false,0xffff0000,null,null);
            }
        });
        String manifest=ComparisonManifest.create(source,"afp",2,1,List.of(new Box(0,0,1,1)));
        byte[] rgba={-1,-1,-1,-1,-1,0,0,-1};
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(rgba));
        assertTrue(manifest.contains(hash),manifest);
        assertThrows(IllegalArgumentException.class,()->ComparisonManifest.create(source,"afp",2,1,List.of(new Box(1,0,2,1))));
    }
}
