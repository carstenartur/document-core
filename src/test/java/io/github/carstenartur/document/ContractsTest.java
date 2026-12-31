package io.github.carstenartur.document;

import io.github.carstenartur.document.font.UnicodeCmap;
import io.github.carstenartur.document.pdf.PdfObjects;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ContractsTest {
    @Test void fullAndByteCmapsAgreeAndRespectSupplementaryPlanes() {
        byte[] cmap=ByteBuffer.allocate(52).putInt(1).putInt(0x0003000a).putInt(12)
                .putInt(12<<16).putInt(40).putInt(0).putInt(2)
                .putInt(65).putInt(67).putInt(5)
                .putInt(0x1f680).putInt(0x1f681).putInt(12).array();
        int[] bytes=new int[256];
        UnicodeCmap.decodeBytes(cmap,bytes);
        var memory=new MemoryBudget(8*0x1100+1024);
        assertThrows(IllegalStateException.class,()->new UnicodeCmap(cmap,new MemoryBudget(8*0x1100+512)));
        var unicode=new UnicodeCmap(cmap,memory);
        assertEquals(0,memory.available());
        for(int i=0;i<256;i++) assertEquals(bytes[i],unicode.glyph(i));
        assertEquals(7,bytes[67]);
        assertEquals(13,unicode.glyph(0x1f681));
        unicode.close();
        assertEquals(0,memory.used());
        assertThrows(IllegalStateException.class,()->unicode.glyph(65));
        cmap[51]=(byte)255;
        cmap[50]=(byte)255;
        assertThrows(IllegalArgumentException.class,()->new UnicodeCmap(cmap));
    }

    @Test void oversizedJpegCannotWrapTheSampleBudget() {
        var decoder = new io.github.carstenartur.document.raster.PortableJpegDecoder();
        var error=assertThrows(IllegalArgumentException.class, () ->
                decoder.decode(new byte[0],Integer.MAX_VALUE,Integer.MAX_VALUE,4,-1));
        assertTrue(error.getMessage().contains("limitcheck"));
    }

    @Test void incompletePdfCannotBeFinishedOrExtended() throws Exception {
        var writer=new PdfObjects(new ByteArrayOutputStream(),null,null,4096,6,false);
        writer.reserve();
        int page=writer.reserve();
        writer.object(page,"<< /Type /Page /Parent 2 0 R >>");
        writer.page(page);
        assertThrows(IllegalStateException.class,()->writer.finish(null));
        assertThrows(IllegalStateException.class,writer::reserve);
        assertThrows(IllegalStateException.class,()->writer.finish(null));
    }

    @Test void decoderScratchIsReturnedEvenOnFailure() throws Exception {
        var budget=new MemoryBudget(76);
        var fax=new io.github.carstenartur.document.raster.FaxDecoder(
                io.github.carstenartur.document.raster.FaxDecoder.Mode.GROUP4,budget);
        assertEquals(8,fax.decode(new byte[]{(byte)128},8,1,16).length);
        assertEquals(76,budget.peak());
        assertThrows(java.io.IOException.class,()->fax.decode(new byte[0],8,1,16));
        assertThrows(java.io.IOException.class,()->fax.decode(new byte[0],9,1,16));
        assertEquals(0,budget.used());
        var jpeg=new io.github.carstenartur.document.raster.PortableJpegDecoder(budget);
        assertThrows(IllegalStateException.class,()->jpeg.decode(new byte[0],1,1,3,-1));
        assertEquals(0,budget.used());
        var large=new MemoryBudget(100000);
        var invalid=new io.github.carstenartur.document.raster.PortableJpegDecoder(large);
        assertThrows(IllegalArgumentException.class,()->invalid.decode(new byte[0],1,1,3,-1));
        assertEquals(0,large.used());
    }
}
