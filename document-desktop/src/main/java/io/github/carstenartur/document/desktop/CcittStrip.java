package io.github.carstenartur.document.desktop;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Decodes one MSB-first CCITT strip using a minimal synthetic TIFF container. */
public final class CcittStrip {
    private CcittStrip() {}
    public static java.awt.image.BufferedImage read(byte[] encoded,int width,int height,int maxPixels,
            boolean whiteIsZero,int compression,int options) throws IOException {
        if (compression!=3 && compression!=4) throw new IOException("Invalid fax compression");
        if(width<=0 || height<=0 || maxPixels<=0 || (long)width*height>maxPixels || encoded.length==0)
            throw new IOException("Invalid CCITT raster");
        int count=compression==3?11:10;
        int offset=8+2+12*count+4;
        if(encoded.length>Integer.MAX_VALUE-offset) throw new IOException("CCITT input too large");
        var tiff=ByteBuffer.allocate(offset+encoded.length).order(ByteOrder.LITTLE_ENDIAN);
        tiff.put((byte)'I').put((byte)'I').putShort((short)42).putInt(8).putShort((short)count);
        tag(tiff,256,4,width); tag(tiff,257,4,height); tag(tiff,258,3,1);
        tag(tiff,259,3,compression); tag(tiff,262,3,whiteIsZero?0:1); tag(tiff,266,3,1);
        tag(tiff,273,4,offset); tag(tiff,277,3,1); tag(tiff,278,4,height); tag(tiff,279,4,encoded.length);
        if(compression==3) tag(tiff,292,4,options);
        tiff.putInt(0).put(encoded);
        try(var input=new MemoryCacheImageInputStream(new ByteArrayInputStream(tiff.array()))) {
            var readers=ImageIO.getImageReadersByFormatName("TIFF");
            if(!readers.hasNext()) throw new IOException("TIFF reader unavailable");
            var reader=readers.next();
            try {
                reader.setInput(input,true,true);
                if(reader.getWidth(0)!=width || reader.getHeight(0)!=height) throw new IOException("Unexpected TIFF geometry");
                reader.addIIOReadWarningListener((source,warning)->{
                    throw new IllegalArgumentException("Malformed fax");
                });
                return reader.read(0);
            } catch (IllegalArgumentException | IndexOutOfBoundsException ex) {
                throw new IOException("Malformed fax",ex);
            } finally { reader.dispose(); }
        }
    }
    private static void tag(ByteBuffer b,int id,int type,int value) {
        b.putShort((short)id).putShort((short)type).putInt(1).putInt(value);
    }
}
