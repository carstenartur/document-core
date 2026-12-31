// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.structure.Structure;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TextIndexTest {
    @Test void positionsAreOptionalAndOffsetsUseUtf16() {
        var builder=new TextIndex.Builder();
        builder.add("A",new TextIndex.Box(0,0,10,10));
        builder.add("BC",new TextIndex.Box(11,0,20,10));
        builder.add("123",new TextIndex.Box(31,0,40,10));
        builder.add("😀",null);
        builder.add("B",new TextIndex.Box(0,15,12,25));
        var index=builder.build();
        assertEquals("ABC 123\n😀\nB",index.text());
        assertEquals("abc #",index.group());
        assertTrue(index.viewerJson(100).contains("[11,12,0,15,12,25]"));
        assertTrue(index.viewerJson(0).contains("\"boxes\":[]"));
    }

    @Test void explicitHeadingAndContentCanBeNested() {
        var heading=new Structure.Node("h",Structure.Role.HEADING,Structure.Origin.EXPLICIT,"Bill 11",List.of());
        var header=new Structure.Node("p",Structure.Role.SECTION,Structure.Origin.EXPLICIT,"ABC",List.of(heading));
        var index=TextIndex.of(new Structure(Structure.Order.READING,List.of(header)));
        assertEquals("ABC\nBill 11",index.text());
        assertEquals("Bill 11",index.heading());
        assertEquals("bill #",index.group());
        assertFalse(index.truncated());
        assertFalse(index.viewerJson(0).contains("\n"));
    }

    @Test void oversizedRunsStopIndexingWithoutFabricatingAdjacency() {
        var index=TextIndex.of(Structure.mapped(List.of("first","x".repeat(65535),"last")));
        assertEquals("first",index.text());
        assertTrue(index.truncated());
        assertEquals("",TextIndex.of(Structure.NONE).heading());
        assertThrows(IllegalArgumentException.class,()->new TextIndex.Box(1,1,1,2));
    }
}
