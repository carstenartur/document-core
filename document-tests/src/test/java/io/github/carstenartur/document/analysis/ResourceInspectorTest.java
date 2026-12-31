// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.Page;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ResourceInspectorTest {
    @Test void countsRepeatedResourcesAndMappingGapsWithoutPixelReads() throws Exception {
        var page=new Page() {
            public double width() { return 100; }
            public double height() { return 100; }
            public void replay(Canvas canvas) throws IOException {
                canvas.jpeg(this,30,20,()->fail("Decoded JPEG"));
                canvas.samples(10,20,i->fail("Read pixel"),false);
                canvas.text("Example","A😀\ufffd",12,0,0,0);
                canvas.symbol(this,1,p->{},false,0);
                canvas.symbol(this,1,p->{},false,0);
            }
        };
        var json=ResourceInspector.inspect(sink->{sink.accept(page);sink.accept(page);},null);
        assertTrue(json.contains("\"mapped\":4,\"missing\":2"));
        assertTrue(json.contains("\"argbBytes\":6400,\"largestArgbBytes\":2400"));
        assertTrue(json.contains("\"symbols\":4,\"reusedSymbols\":2"));
        assertFalse(json.contains("😀"));
    }

    @Test void capsFontLabelsAndCounts() {
        var audit=new ResourceAudit();
        for (int i=0;i<257;i++) audit.font("f"+i,false,0,0);
        assertTrue(audit.json().contains("\"truncated\":true"));
        assertFalse(audit.json().contains("f256"));
    }
}
