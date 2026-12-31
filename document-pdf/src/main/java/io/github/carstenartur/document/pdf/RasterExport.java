package io.github.carstenartur.document.pdf;

import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.raster.RasterPage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Single-page, white-backed output. Discard partial output on error. The caller owns the stream. */
public record RasterExport(int width,int height,int rows,RasterPage.Jpeg jpeg,RasterPage.TextPainter text) {
    public RasterExport(int width,int height,int rows){this(width,height,rows,null,null);}

    public RasterExport {
        if(width<1 || height<1 || rows<1 || width>16384 || height>16384 ||
                (long)width*height>64_000_000 || (long)width*Math.min(height,rows)>4_000_000)
            throw new IllegalArgumentException("Invalid raster export size");
    }

    private void encode(Page page,OutputStream out,boolean png)throws IOException{
        var compressor=new Deflater(1);
        try {
            var stream=new DeflaterOutputStream(out,compressor,32768);
            var row=new byte[3*width+(png?1:0)];
            RasterPage.renderBands(page,width,height,rows,jpeg,text,(top,count,pixels)->{
                int i=0;
                for(int y=0;y<count;y++){
                    for(int j=png?1:0;j<row.length;){
                        int rgb=pixels[i++];
                        row[j++]=(byte)(rgb>>>16);
                        row[j++]=(byte)(rgb>>>8);
                        row[j++]=(byte)rgb;
                    }
                    stream.write(row);
                }
            });
            stream.finish();
        } finally { compressor.end(); }
    }

    private static void chunk(DataOutputStream out,String name,byte[] buffer,int off,int len)throws IOException{
        var crc=new CRC32();
        var type=name.getBytes(StandardCharsets.US_ASCII);
        crc.update(type,0,4);
        crc.update(buffer,off,len);
        out.writeInt(len);
        out.write(type);
        out.write(buffer,off,len);
        out.writeInt((int)crc.getValue());
    }

    public void png(Page page,OutputStream output)throws IOException {
        var out=new DataOutputStream(output);
        out.writeLong(0x89504e470d0a1a0aL);
        var bytes=new ByteArrayOutputStream();
        var header=new DataOutputStream(bytes);
        header.writeInt(width);
        header.writeInt(height);
        header.write(new byte[]{8,2,0,0,0});
        chunk(out,"IHDR",bytes.toByteArray(),0,13);
        bytes.reset();
        header.writeInt((int)Math.round(width*72/(page.width()*.0254)));
        header.writeInt((int)Math.round(height*72/(page.height()*.0254)));
        header.writeByte(1);
        chunk(out,"pHYs",bytes.toByteArray(),0,9);
        encode(page,new OutputStream(){
            @Override public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
            @Override public void write(byte[] b,int off,int n)throws IOException{
                if(n>0)chunk(out,"IDAT",b,off,n);
            }
        },true);
        chunk(out,"IEND",new byte[0],0,0);
        out.flush();
    }

    public void pdf(Page page,OutputStream output)throws IOException{
        if(!(page.width()>=1 && page.width()<=14400 && page.height()>=1 && page.height()<=14400))
            throw new IOException("Invalid PDF page size");
        var pdf=new PdfObjects(output,null,null,256L<<20,16,false);
        int image=pdf.stream("/Type /XObject /Subtype /Image /ColorSpace /DeviceRGB /BitsPerComponent 8 "+
                "/Filter /FlateDecode /Width "+width+" /Height "+height,stream->encode(page,stream,false));
        String w=PdfDocument.num(page.width()),h=PdfDocument.num(page.height());
        int content=pdf.stream("",("q "+w+" 0 0 "+h+" 0 0 cm /Image Do Q\n").getBytes(StandardCharsets.US_ASCII));
        int id=pdf.reserve();
        pdf.object(id,"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 "+w+" "+h+
                "] /Resources << /XObject << /Image "+image+" 0 R >> >> /Contents "+content+" 0 R >>");
        pdf.page(id);
        pdf.finish(null);
    }
}
