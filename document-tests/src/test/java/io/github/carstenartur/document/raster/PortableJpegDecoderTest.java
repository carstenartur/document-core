// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.raster;

import static org.junit.jupiter.api.Assertions.*;

import io.github.carstenartur.document.MemoryBudget;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.junit.jupiter.api.Test;

class PortableJpegDecoderTest {
    private final PortableJpegDecoder decoder = new PortableJpegDecoder();

    /** Use the JDK's encoder as an independent source of Huffman tables and scan scripts. */
    private static byte[] encode(BufferedImage image, boolean progressive) throws IOException {
        var writer = ImageIO.getImageWritersByFormatName("JPEG").next();
        var out = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(out)) {
            var param = writer.getDefaultWriteParam();
            param.setProgressiveMode(progressive ? ImageWriteParam.MODE_DEFAULT : ImageWriteParam.MODE_DISABLED);
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    @Test void progressiveRefinementsMatchSequentialOnPartialBlocks() throws IOException {
        var image = new BufferedImage(35, 29, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, (x * 7 << 16) | (y * 9 << 8) | ((x * y * 31) & 255));
            }
        }
        byte[] baseline = decoder.decode(encode(image, false), 35, 29, 3, -1);
        byte[] progressive = decoder.decode(encode(image, true), 35, 29, 3, 1);
        assertArrayEquals(baseline, progressive);
        assertEquals(35 * 29 * 3, baseline.length);
        assertTrue(Byte.toUnsignedInt(baseline[0]) < 40);
        assertTrue(Byte.toUnsignedInt(baseline[baseline.length - 2]) > 200);
    }

    @Test void uniformColorCanBeReadAsRgbOrRawYCbCr() throws IOException {
        var image = new BufferedImage(17, 7, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 7; y++) {
            for (int x = 0; x < 17; x++) image.setRGB(x, y, 0xff0000);
        }
        byte[] encoded = encode(image, true);
        byte[] rgb = decoder.decode(encoded, 17, 7, 3, -1);
        byte[] raw = decoder.decode(encoded, 17, 7, 3, 0);
        for (int p = 0; p < rgb.length; p += 3) {
            assertEquals(255, Byte.toUnsignedInt(rgb[p]), 2);
            assertEquals(0, Byte.toUnsignedInt(rgb[p + 1]), 2);
            assertEquals(0, Byte.toUnsignedInt(rgb[p + 2]), 2);
            assertEquals(76, Byte.toUnsignedInt(raw[p]), 2);
            assertEquals(85, Byte.toUnsignedInt(raw[p + 1]), 2);
            assertEquals(255, Byte.toUnsignedInt(raw[p + 2]), 2);
        }
    }

    // Two gray blocks, quantized DC difference +8 and AC end-of-block, one MCU per restart.
    private static byte[] restartImage() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeShort(0xffd8);
            out.writeShort(0xffdb);
            out.writeShort(67);
            out.writeByte(0);
            for (int i = 0; i < 64; i++) out.writeByte(8);
            out.writeShort(0xffc0);
            out.writeShort(11);
            out.writeByte(8);
            out.writeShort(8);
            out.writeShort(16);
            out.write(new byte[]{1, 1, 0x11, 0});
            out.writeShort(0xffc4);
            out.writeShort(38);
            for (int kind = 0; kind <= 1; kind++) {
                out.writeByte(kind << 4);
                out.writeByte(1);
                out.write(new byte[15]);
                out.writeByte(kind == 0 ? 4 : 0);
            }
            out.writeShort(0xffdd);
            out.writeShort(4);
            out.writeShort(1);
            out.writeShort(0xffda);
            out.writeShort(8);
            out.write(new byte[]{1, 1, 0, 0, 63, 0});
            out.writeByte(0x43);
            out.writeShort(0xffd0);
            out.writeByte(0x43);
            out.writeShort(0xffd9);
        }
        return bytes.toByteArray();
    }

    @Test void restartResetsPredictionAndHonorsByteLimit() throws IOException {
        byte[] encoded = restartImage();
        byte[] expected = new byte[128];
        Arrays.fill(expected, (byte)136);
        var memory = new MemoryBudget(65536 + 2 * 128);
        var bounded = new PortableJpegDecoder(memory);
        assertArrayEquals(expected, bounded.decode(encoded, 16, 8, 1, 0));
        assertEquals(65536 + 2 * 128, memory.peak());
        assertEquals(0, memory.used());
        try (var caller = memory.lease()) {
            caller.require(1);
            assertThrows(IllegalStateException.class, () -> bounded.decode(encoded, 16, 8, 1, 0));
            assertEquals(1, memory.used());
        }
        encoded[encoded.length - 4] = (byte)0xd1; // RST1 before RST0
        assertThrows(IllegalArgumentException.class, () -> bounded.decode(encoded, 16, 8, 1, 0));
        assertEquals(0, memory.used());
    }

    @Test void everyTruncationIsRejectedWithoutRetainingTheAllocation() throws IOException {
        byte[] encoded = restartImage();
        var memory = new MemoryBudget(100_000);
        var bounded = new PortableJpegDecoder(memory);
        for (int size = 0; size < encoded.length; size++) {
            byte[] truncated = Arrays.copyOf(encoded, size);
            assertThrows(IllegalArgumentException.class, () -> bounded.decode(truncated, 16, 8, 1, 0));
            assertEquals(0, memory.used());
        }
        assertThrows(IllegalArgumentException.class, () -> bounded.decode(encoded, 17, 8, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> bounded.decode(encoded, 16, 8, 2, 0));
        encoded[7] = 0; // zero quantization factor
        assertThrows(IllegalArgumentException.class, () -> bounded.decode(encoded, 16, 8, 1, 0));
    }
}
