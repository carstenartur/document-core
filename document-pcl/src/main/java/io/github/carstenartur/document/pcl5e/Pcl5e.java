// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pcl5e;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.raster.RasterSource;
import io.github.carstenartur.document.print.SheetPlan;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;

/**
 * Monochrome PCL 5e, portrait and actual size. The caller supplies tray mappings for one
 * specific printer. Stage the stream locally and discard it if the job fails.
 * HP PCL 5 Printer Language Technical Reference, Table 2-1 and chapters 4, 5 and 15.
 */
public final class Pcl5e implements DocumentJob.Target {
    private final OutputStream out;
    private final SheetPlan plan;
    private final int dpi;
    private final Map<Integer,Integer> trays;
    private int page, index, budget;
    private Paper front;
    private boolean open;

    private enum Paper {
        LETTER(2,2550,3300,75), LEGAL(3,2550,4200,75), A4(26,2480,3507,71);
        final int code, width, height, side;
        Paper(int code, int width, int height, int side) {
            this.code=code; this.width=width; this.height=height; this.side=side;
        }
        static Paper match(Page page) throws IOException {
            for (var paper : values())
                if (Math.abs(page.width()*300/72-paper.width)<=2 &&
                        Math.abs(page.height()*300/72-paper.height)<=2) return paper;
            throw new IOException("PCL requires portrait A4, Letter or Legal at actual size");
        }
    }

    private final RasterSource raster;

    public Pcl5e(OutputStream output, SheetPlan plan, int dpi, Map<Integer,Integer> trays) {
        this(output, plan, dpi, trays, RasterSource.require());
    }

    public Pcl5e(OutputStream output, SheetPlan plan, int dpi, Map<Integer,Integer> trays, RasterSource raster) {
        this.raster = java.util.Objects.requireNonNull(raster);
        this.out = new java.io.DataOutputStream(Objects.requireNonNull(output));
        this.plan = Objects.requireNonNull(plan);
        if (dpi != 300 && dpi != 600) throw new IllegalArgumentException("Expected 300 or 600 dpi");
        this.dpi = dpi;
        this.trays = Map.copyOf(trays);
        for (var entry : this.trays.entrySet())
            if (entry.getKey()<1 || entry.getValue()<1 || entry.getValue()>255)
                throw new IllegalArgumentException("Invalid tray mapping");
    }

    @Override public DocumentJob.Capabilities capabilities() {
        return new DocumentJob.Capabilities(true,true,true,true,false);
    }

    @Override public void begin(DocumentJob.Limits limits) throws IOException {
        if (open || page!=0 || plan.pages()==0 || plan.pages()>limits.pages())
            throw new IOException("Invalid PCL page count or target already used");
        for (var sheet : plan.sheets()) {
            if (sheet.tray()!=0 && !trays.containsKey(sheet.tray()))
                throw new IOException("Missing PCL tray mapping for selector "+sheet.tray());
            if (sheet.copies()>999) throw new IOException("PCL copy count exceeds 999");
        }
        budget = limits.bandBytes();
        open = true;
        command("E");
    }

    private void command(String value) throws IOException {
        out.write(27);
        out.write(value.getBytes(StandardCharsets.US_ASCII));
    }

    @Override public void accept(Page value) throws IOException {
        if (!open || index >= plan.sheets().size()) throw new IOException("Unexpected PCL page");
        var sheet = plan.sheets().get(index);
        var paper = Paper.match(value);
        if (++page == sheet.front()) {
            front = paper;
            // Each sheet starts after a reset, so a previous explicit tray cannot bleed through.
            command("&l"+paper.code+"A");
            if (sheet.tray()!=0) command("&l"+trays.get(sheet.tray())+"H");
            command("&l"+switch (sheet.sides()) {
                case SIMPLEX -> 0;
                case DUPLEX -> 1;
                case TUMBLE -> 2;
            }+"S");
            command("&l"+sheet.copies()+"X");
            command("&l0O");
            command("&l0E");
            command("&l0L");
        } else if (sheet.back()!=page || front!=paper) {
            throw new IOException("Mismatched duplex media at page "+page);
        }
        raster(value,paper);
        out.write(12);
        if (sheet.back()==0 || sheet.back()==page) {
            if (sheet.back()==0 && sheet.sides()!=SheetPlan.Sides.SIMPLEX) out.write(12);
            command("E");
            index++;
        }
    }

    private void raster(Page value, Paper paper) throws IOException {
        int factor = dpi/300, side = paper.side*factor, edge = 50*factor;
        int w = paper.width*factor, h = paper.height*factor, logical = w-2*side;
        int rows = Math.min(128,budget/(4*w));
        if (rows==0) throw new IOException("PCL row exceeds band budget");
        var bands = raster.bands(value,w,h,rows);
        byte[] line = new byte[(logical+7)/8];
        byte[] encoded = new byte[line.length*2];
        command("*p0X");
        command("*p0Y");
        command("*t"+dpi+"R");
        command("*r"+logical+"S");
        command("*r"+h+"T");
        command("*r1A");
        command("*b2M");
        for (int y=0;y<h;y+=rows) {
            bands.readArgb(y,Math.min(rows,h-y),(top,count,pixels) -> {
                for (int row=0; row<count; row++) {
                    Arrays.fill(line,(byte)0);
                    for (int x=0;x<w;x++) {
                        int rgb = pixels[row*w+x];
                        int luma = 54*(rgb>>16&255)+183*(rgb>>8&255)+19*(rgb&255);
                        if (luma >= 128*256) continue;
                        if (x<side || x>=w-side || top+row<edge || top+row>=h-edge)
                            throw new IOException("Ink outside PCL printable area on page "+page);
                        int bit = x-side;
                        line[bit/8] |= (byte)(128 >>> (bit%8));
                    }
                    int length = pack(line,encoded);
                    command("*b"+length+"W");
                    out.write(encoded,0,length);
                }
            });
        }
        command("*rC");
    }

    // Mode 2. Positive headers carry n+1 literal octets, negative headers repeat one octet 1-n times.
    private static int pack(byte[] row, byte[] result) {
        int i=0, size=0;
        while (i<row.length) {
            int start=i++;
            while (i<row.length && i-start<128 && row[i]==row[start]) i++;
            if (i-start>1) {
                result[size++]=(byte)(1-(i-start));
                result[size++]=row[start];
            } else {
                while (i<row.length && i-start<128 && (i+1==row.length || row[i]!=row[i+1])) i++;
                result[size++]=(byte)(i-start-1);
                System.arraycopy(row,start,result,size,i-start);
                size+=i-start;
            }
        }
        return size;
    }

    @Override public void finish() throws IOException {
        if (!open || index!=plan.sheets().size()) throw new IOException("Incomplete PCL sheet plan");
        open = false;
    }

    @Override public void abort() { open = false; }
}
