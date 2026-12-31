// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pwg;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.raster.RasterSource;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/**
 * Single-use PWG 5102.4-2012 target. One-sided, short-edge feed, one copy.
 * The caller owns the stream and must discard partial output on failure.
 */
public final class PwgRaster implements DocumentJob.Target {
    private static final int MAGIC = 0x52615332;
    private static final int HEADER = 1796;

    public enum Color {
        SRGB(3,19,"srgb_8"), SGRAY(1,18,"sgray_8");
        final int channels;
        final int space;
        final String keyword;
        public String keyword() { return keyword; }
        Color(int channels, int space, String keyword) {
            this.channels = channels;
            this.space = space;
            this.keyword = keyword;
        }
    }

    private final DataOutputStream output;
    private final Profile profile;
    private int budget;
    private int pages;

    private final RasterSource raster;

    public PwgRaster(OutputStream out, int dpi, Color color) {
        this(out, dpi, color, RasterSource.require());
    }

    public PwgRaster(OutputStream out, int dpi, Color color, RasterSource raster) {
        this.raster = java.util.Objects.requireNonNull(raster);
        if (dpi < 1 || dpi > 1200) throw new IllegalArgumentException("Invalid raster resolution");
        output = new DataOutputStream(Objects.requireNonNull(out));
        profile = new Profile(dpi,Objects.requireNonNull(color));
    }

    @Override public DocumentJob.Capabilities capabilities() {
        return new DocumentJob.Capabilities(true,true,true,true,false);
    }

    @Override public void begin(DocumentJob.Limits limits) throws IOException {
        if (budget != 0) throw new IOException("PWG writer already used");
        budget = limits.bandBytes();
        output.writeInt(MAGIC);
    }

    @Override public void accept(Page page) throws IOException {
        if (budget <= 0) throw new IOException("PWG job closed");
        int width = RasterSource.pixels(page.width(),profile.dpi);
        int height = RasterSource.pixels(page.height(),profile.dpi);
        int rows = Math.min(Math.min(height,128), budget / (4 * width));
        if (rows < 1 || (long) width * height > 64_000_000) throw new IOException("PWG raster limit");
        var bands = raster.bands(page,width,height,rows);
        output.write(profile.header(width,height));
        var lines = new Lines(width,profile.color.channels,output);
        for (int top=0; top<height; top+=rows) {
            bands.readArgb(top,Math.min(rows,height-top),lines::append);
        }
        lines.flush();
        pages++;
    }

    @Override public void abort() { budget = -1; }

    @Override public void finish() throws IOException {
        if (budget <= 0 || pages == 0) throw new IOException("No open PWG job with pages");
        budget = -1;
        output.flush();
    }

    public record Profile(int dpi, Color color) {
        // Section 4.3, table 1. Leave reserved fields, unknown total page count and image box zero.
        byte[] header(int width, int height) {
            var h = ByteBuffer.allocate(HEADER);
            h.put("PwgRaster".getBytes(StandardCharsets.US_ASCII));
            h.putInt(276,dpi).putInt(280,dpi);
            h.putInt(340,1);
            h.putInt(352,(int)Math.round(72.0*width/dpi)).putInt(356,(int)Math.round(72.0*height/dpi));
            h.putInt(372,width).putInt(376,height);
            h.putInt(384,8).putInt(388,8*color.channels).putInt(392,width*color.channels);
            h.putInt(400,color.space).putInt(420,color.channels);
            h.putInt(456,1).putInt(460,1);
            return h.array();
        }
    }

    // Before sending a local spool file, check every header and packet against this
    // target's profile. An unrelated PWG variant requires its own negotiation.
    public static Profile inspect(InputStream stream) throws IOException {
        var in = new DataInputStream(stream);
        if (in.readInt() != MAGIC) throw new IOException("Invalid PWG signature");
        Profile profile = null;
        byte[] data = new byte[HEADER];
        int pages = 0;
        for (int first; (first = in.read()) != -1;) {
            data[0] = (byte)first;
            in.readFully(data,1,HEADER-1);
            var h = ByteBuffer.wrap(data);
            int width = h.getInt(372), height = h.getInt(376), dpi = h.getInt(276);
            if (++pages > 100_000 || width < 1 || height < 1 || width > 16384 || height > 16384 ||
                    (long)width * height > 64_000_000 || dpi < 1 || dpi > 1200)
                throw new IOException("Invalid PWG page");
            if (profile == null) profile = new Profile(dpi,h.getInt(400) == 19 ? Color.SRGB : Color.SGRAY);
            if (!Arrays.equals(data,profile.header(width,height)))
                throw new IOException("Unsupported PWG header or mixed raster profile");
            for (int y=0; y<height;) {
                y += 1 + in.readUnsignedByte();
                if (y > height) throw new IOException("Invalid PWG line repeat");
                for (int x=0; x<width;) {
                    int op = in.readUnsignedByte();
                    int run = op < 128 ? op+1 : 257-op;
                    x += run;
                    if (op == 128 || x > width) throw new IOException("Invalid PWG pixel run");
                    in.readFully(data,0,profile.color.channels * (op < 128 ? 1 : run));
                }
            }
        }
        if (profile == null) throw new IOException("Empty PWG file");
        return profile;
    }

    // Convert to linear light before weighting luminance, then reapply the sRGB transfer curve.
    private static final class Gray {
        private static final double[] LINEAR = new double[256];
        private static final byte[] ENCODED = new byte[65536];
        static {
            for (int i=0; i<LINEAR.length; i++) {
                double c = i / 255.0;
                LINEAR[i] = c <= 0.04045 ? c / 12.92 : Math.pow((c+0.055)/1.055,2.4);
            }
            for (int i=0; i<ENCODED.length; i++) {
                double y = i / 65535.0;
                double encoded = y <= 0.0031308 ? 12.92*y : 1.055*Math.pow(y,1.0/2.4) - 0.055;
                ENCODED[i] = (byte)Math.round(255*encoded);
            }
        }
        static byte sample(int r, int g, int b) {
            if (r == g && g == b) return (byte)r;
            double y = 0.2126*LINEAR[r] + 0.7152*LINEAR[g] + 0.0722*LINEAR[b];
            return ENCODED[(int)Math.round(65535*y)];
        }
    }

    // Section 4.4. Compare whole colors, including across band boundaries.
    private static final class Lines {
        private final int width;
        private final int channels;
        private final OutputStream output;
        private byte[] current;
        private byte[] previous;
        private int repeats;

        Lines(int width, int channels, OutputStream output) {
            this.width = width;
            this.channels = channels;
            this.output = output;
            current = new byte[width*channels];
            previous = new byte[width*channels];
        }

        void append(int top, int count, int[] pixels) throws IOException {
            for (int row=0; row<count; row++) {
                for (int x=0, i=0; x<width; x++) {
                    int rgb = pixels[row*width+x];
                    int r = rgb>>16 & 255, g = rgb>>8 & 255, b = rgb & 255;
                    if (channels == 1) {
                        current[i++] = Gray.sample(r,g,b);
                    } else {
                        current[i++] = (byte)r;
                        current[i++] = (byte)g;
                        current[i++] = (byte)b;
                    }
                }
                if (repeats == 256 || !Arrays.equals(previous,current)) flush();
                byte[] temp = previous;
                previous = current;
                current = temp;
                repeats++;
            }
        }

        private boolean same(int a, int b) {
            return Arrays.equals(previous,a*channels,(a+1)*channels,previous,b*channels,(b+1)*channels);
        }

        void flush() throws IOException {
            if (repeats == 0) return;
            output.write(repeats-1);
            for (int x=0; x<width;) {
                int end = Math.min(width,x+128), i = x+1;
                while (i < end && same(x,i)) i++;
                if (i == x+1) {
                    while (i < end && (i+1 == width || !same(i,i+1))) i++;
                    output.write(i == x+1 ? 0 : 257-(i-x));
                    output.write(previous,x*channels,(i-x)*channels);
                } else {
                    output.write(i-x-1);
                    output.write(previous,x*channels,channels);
                }
                x = i;
            }
            repeats = 0;
        }
    }
}
