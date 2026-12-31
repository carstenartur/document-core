// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.PixelRegion;
import io.github.carstenartur.document.raster.RasterSource;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.StringJoiner;

/** Browser comparison interchange at a fixed 72 dpi viewport. No page content in the report. */
public final class ComparisonManifest implements StudySink {
    private final MessageDigest digest;
    private final List<? extends PixelRegion> ignore;
    private final StringJoiner hashes=new StringJoiner(",","[","]");
    private byte[] row;

    private ComparisonManifest(List<? extends PixelRegion> boxes) {
        ignore=boxes.stream().map(PixelRegion::copyOf).toList();
        try {
            digest=MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String create(DocumentJob.Source input,String format,int width,int height,List<? extends PixelRegion> boxes)
            throws IOException {
        return create(input,format,width,height,boxes,RasterSource.require());
    }

    public static String create(DocumentJob.Source input,String format,int width,int height,
            List<? extends PixelRegion> boxes,RasterSource raster) throws IOException {
        if (width<1 || height<1 || width>8192 || height>8192 || boxes.size()>32)
            throw new IllegalArgumentException("Invalid viewport or mask count");
        var masks=new StringJoiner(",","[","]");
        var result=new ComparisonManifest(boxes);
        for (var b:result.ignore) {
            if (b.x()>width-b.width() || b.y()>height-b.height())
                throw new IllegalArgumentException("Mask outside viewport");
            masks.add("["+b.x()+","+b.y()+","+b.width()+","+b.height()+"]");
        }
        var usage=JobAnalyzer.scan(input,DocumentJob.Limits.DEFAULT,width,height,0,raster,result);
        if (usage.pages()==0 || usage.pages()>10000) throw new IOException("Invalid page count");
        return "{\"version\":1,\"format\":"+JobReports.quote(format)+",\"dpi\":72,\"width\":"+width
                +",\"height\":"+height+",\"ignore\":"+masks+",\"sha256\":"+result.hashes+"}";
    }

    // Match browser copyRasterBand origins, including text-only jobs.
    @Override public int maximumRows() { return 96; }
    @Override public void beginSide(int width,int height) { row=new byte[4*width]; }
    @Override public void strip(int top,int rows,int[] pixels) {
        int i=0;
        for (int y=top;y<top+rows;y++) {
            for (int x=0;x<row.length;) {
                int rgb=pixels[i++];
                row[x++]=(byte)(rgb>>>16);
                row[x++]=(byte)(rgb>>>8);
                row[x++]=(byte)rgb;
                row[x++]=(byte)255;
            }
            for (var box:ignore)
                if (y>=box.y() && y-box.y()<box.height())
                    java.util.Arrays.fill(row,box.x()*4,(box.x()+box.width())*4,(byte)255);
            digest.update(row);
        }
    }
    @Override public void accept(PrintJob.Side side) {
        hashes.add(JobReports.quote(HexFormat.of().formatHex(digest.digest())));
    }
}
