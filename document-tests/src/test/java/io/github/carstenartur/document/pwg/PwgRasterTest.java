// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pwg;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.raster.RasterPage;
import io.github.carstenartur.document.spi.ConversionPolicy.Feature;
import io.github.carstenartur.document.spi.ConversionPolicy.Handling;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static io.github.carstenartur.document.pwg.PwgRaster.Color.*;
import static org.junit.jupiter.api.Assertions.*;

class PwgRasterTest {
    private static final int PAYLOAD = 4 + 1796;
    private static final int RED = 0xffff0000, GREEN = 0xff00ff00, BLUE = 0xff0000ff;

    private record Stripes(double width, double height, int... colors) implements Page {
        @Override public void replay(Canvas canvas) throws IOException {
            canvas.transform(width, 0, 0, height, 0, 0);
            canvas.pixels(colors.length, 1, colors);
        }
    }

    private static byte[] encode(PwgRaster.Color color, Page page, int budget) throws IOException {
        var output = new ByteArrayOutputStream();
        var plugin = new PwgOutput(72, color, () -> RasterPage.BandReader::new);
        var limits = new DocumentJob.Limits(1, 1000, 1_000_000, budget);
        var target = plugin.target(output);
        DocumentJob.run(s -> s.accept(page), target, limits);
        assertThrows(IOException.class, target::finish);
        assertThrows(IOException.class, () -> target.accept(page));
        return output.toByteArray();
    }

    @Test void repeatedRowsCrossBandsAndSplitAfter256Lines() throws IOException {
        var stripes = new Stripes(4, 257, RED, GREEN, BLUE, BLUE);
        byte[] bytes = encode(SRGB, stripes, 4 * 4 * 16);
        assertArrayEquals(bytes, encode(SRGB, stripes, 4 * 4 * 128));
        var header = ByteBuffer.wrap(bytes);
        assertEquals(0x52615332, header.getInt(0));
        assertEquals(72, header.getInt(4 + 276));
        assertEquals(257, header.getInt(4 + 376));
        assertEquals(12, header.getInt(4 + 392));
        assertEquals(19, header.getInt(4 + 400));
        // Two literal RGB pixels followed by one two-pixel run. The same row starts a new packet at 257.
        assertArrayEquals(new byte[] {
                -1, -1, -1, 0, 0, 0, -1, 0, 1, 0, 0, -1,
                 0, -1, -1, 0, 0, 0, -1, 0, 1, 0, 0, -1
        }, Arrays.copyOfRange(bytes, PAYLOAD, bytes.length));
        assertEquals(new PwgRaster.Profile(72, SRGB), PwgRaster.inspect(new ByteArrayInputStream(bytes)));
    }

    @Test void grayUsesLinearLuminanceAndKeepsNeutralSamplesExact() throws IOException {
        byte[] gray = encode(SGRAY, new Stripes(4, 1, RED, GREEN, BLUE, 0xff808080), 16);
        assertEquals(18, ByteBuffer.wrap(gray).getInt(4 + 400));
        assertArrayEquals(new byte[] {0, (byte) 253, 127, (byte) 220, 76, (byte) 128},
                Arrays.copyOfRange(gray, PAYLOAD, gray.length));
        assertEquals(new PwgRaster.Profile(72, SGRAY), PwgRaster.inspect(new ByteArrayInputStream(gray)));
        byte[] run = encode(SGRAY, new Stripes(129, 1, 0xff000000), 1024);
        assertArrayEquals(new byte[] {0, 127, 0, 0, 0}, Arrays.copyOfRange(run, PAYLOAD, run.length));
    }

    @Test void inspectRejectsCorruptHeadersPacketsAndMixedProfiles() throws IOException {
        var page = new Stripes(4, 2, RED);
        byte[] bytes = encode(SRGB, page, 32);
        reject(new byte[4]);
        reject(Arrays.copyOf(bytes, 4));
        reject(Arrays.copyOf(bytes, bytes.length - 1));
        for (int field : new int[]{276, 372, 376, 400}) {
            byte[] copy = bytes.clone();
            ByteBuffer.wrap(copy).putInt(4 + field, 0);
            reject(copy);
        }
        byte[] invalid = bytes.clone();
        invalid[PAYLOAD] = 2;
        reject(invalid);
        for (int op : new int[]{4, 128, 252}) {
            invalid = bytes.clone();
            invalid[PAYLOAD + 1] = (byte) op;
            reject(invalid);
        }
        var multi = new ByteArrayOutputStream();
        multi.write(bytes);
        multi.write(bytes, 4, bytes.length - 4);
        assertEquals(SRGB, PwgRaster.inspect(new ByteArrayInputStream(multi.toByteArray())).color());
        byte[] gray = encode(SGRAY, page, 32);
        multi.write(gray, 4, gray.length - 4);
        reject(multi.toByteArray());
    }

    private static void reject(byte[] data) {
        assertThrows(IOException.class, () -> PwgRaster.inspect(new ByteArrayInputStream(data)));
    }

    @Test void requiresAnOpenJobAndEnoughSpaceForOneRow() throws IOException {
        var out = new ByteArrayOutputStream();
        assertThrows(IllegalArgumentException.class, () -> new PwgRaster(out, 1201, SGRAY));
        var writer = new PwgRaster(out, 72, SGRAY);
        var page = new Stripes(2, 1, RED);
        assertThrows(IOException.class, () -> writer.accept(page));
        writer.begin(new DocumentJob.Limits(1, 1, 1, 4));
        assertThrows(IOException.class, () -> writer.begin(DocumentJob.Limits.DEFAULT));
        assertThrows(IOException.class, () -> writer.accept(page));
        assertEquals(4, out.size());
        assertThrows(IOException.class, writer::finish);
        writer.abort();
        assertThrows(IOException.class, () -> writer.begin(DocumentJob.Limits.DEFAULT));
        assertEquals(Handling.RGB_PREVIEW, new PwgOutput().handling(Feature.CMYK));
        assertEquals(Handling.UNKNOWN, new PwgOutput().handling(Feature.DUPLEX));
    }
}
