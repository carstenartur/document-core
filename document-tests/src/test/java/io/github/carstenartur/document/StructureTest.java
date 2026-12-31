package io.github.carstenartur.document;

import io.github.carstenartur.document.fo.FoTarget;
import io.github.carstenartur.document.structure.Structure;
import io.github.carstenartur.document.structure.Structure.*;
import java.io.IOException;
import java.io.StringWriter;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class StructureTest {
    private record Logical(Structure structure) implements Page {
        public double width(){return 10;}
        public double height(){return 10;}
        public void replay(Canvas canvas){fail("Reflow must not render glyphs");}
    }
    private static String fo(Role role,String text,long limit)throws IOException {
        var node=new Node("a",role,Origin.EXPLICIT,text,List.of());
        var page=new Logical(new Structure(Order.READING,List.of(node)));
        var out=new StringWriter();
        DocumentJob.run(sink->sink.accept(page),new FoTarget(out),new DocumentJob.Limits(1,limit,0,4));
        return out.toString();
    }

    @Test void structuralReflowAndLimits()throws IOException {
        assertTrue(fo(Role.HEADING,"&",3).contains("font-weight='bold'"));
        assertThrows(IllegalStateException.class,()->fo(Role.HEADING,"&",2));
        assertThrows(IOException.class,()->fo(Role.RUN,"\u0001",3));
        assertThrows(IOException.class,()->fo(Role.TABLE,"",3));
        var node=new Node("a",Role.RUN,Origin.EXPLICIT,"A",List.of());
        assertThrows(IllegalArgumentException.class,()->new Structure(Order.READING,List.of(node,node)).units());
    }
}
