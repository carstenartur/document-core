// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DesktopCodecsTest {
    private static byte[] jpeg(int type, int rgb) throws IOException {
        var image = new BufferedImage(8, 8, type);
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++) image.setRGB(x, y, rgb);
        var bytes = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "JPEG", bytes));
        return bytes.toByteArray();
    }

    @Test void rgbSamplesAgreeWithHostDecodeWithinRoundingError() throws IOException {
        var bytes = jpeg(BufferedImage.TYPE_INT_RGB, 0xff912040);
        var picture = Jpeg.image(bytes, 8, 8, 64);
        var decoded = Jpeg.samples(bytes, 8, 8, 3, 1);
        var automatic = Jpeg.samples(bytes, 8, 8, 3, -1);
        var raw = Jpeg.samples(bytes, 8, 8, 3, 0);
        assertEquals(192, decoded.length);
        for (int i = 0; i < decoded.length; i++) {
            int channel = (picture.getRGB(i / 3 % 8, i / 24) >>> (16 - 8 * (i % 3))) & 255;
            assertEquals(channel, automatic[i] & 255);
            assertEquals(channel, decoded[i] & 255, 1);
        }
        // Raw YCbCr for the constant input color has a lower luma than its red channel.
        assertTrue((raw[0] & 255) < (decoded[0] & 255));
    }

    @Test void grayAndMalformedJpegMetadata() throws IOException {
        var gray = jpeg(BufferedImage.TYPE_BYTE_GRAY, 0xffffffff);
        var samples = Jpeg.samples(gray, 8, 8, 1, 0);
        assertEquals(64, samples.length);
        for (byte value : samples) assertEquals(255, value & 255);
        assertThrows(IllegalArgumentException.class, () -> Jpeg.samples(gray, 8, 8, 3, 1));
        assertThrows(IllegalArgumentException.class, () -> Jpeg.samples(gray, 8, 8, 2, 0));
        assertThrows(IOException.class, () -> Jpeg.image(gray, 8, 8, 63));
        assertThrows(IOException.class, () -> Jpeg.image(gray, 4, 16, 64));
        assertThrows(IOException.class, () -> Jpeg.image(new byte[2], 8, 8, 64));
    }

    @Test void ccittSingleLineHonorsPhotometricInterpretationAndPixelLimit() throws IOException {
        // T.6 vertical-0 against the initial all-white reference row, followed by EOFB.
        byte[] strip = {(byte) 0x80, 0x08, 0, (byte) 0x80};
        for (boolean whiteIsZero : new boolean[]{true, false}) {
            var image = CcittStrip.read(strip, 8, 1, 8, whiteIsZero, 4, 0);
            for (int x = 0; x < 8; x++)
                assertEquals(whiteIsZero ? 0xffffffff : 0xff000000, image.getRGB(x, 0));
        }
        assertThrows(IOException.class, () -> CcittStrip.read(strip, 8, 1, 7, true, 4, 0));
        assertThrows(IOException.class, () -> CcittStrip.read(strip, 8, 1, 8, true, 2, 0));
        assertThrows(IOException.class, () -> CcittStrip.read(new byte[0], 8, 1, 8, true, 3, 0));
    }

    @Test void generatedSrgbPassesTheColorGridButCannotServeAsAPrinterProfile() {
        var rgb = PressRgb.profile();
        assertEquals(rgb.length, ByteBuffer.wrap(rgb).getInt());
        var verified = ICC_Profile.getInstance(SrgbProfile.verified(rgb));
        assertEquals(4, verified.getMajorVersion());
        assertEquals(ICC_Profile.CLASS_DISPLAY, verified.getProfileClass());
        assertEquals(ColorSpace.TYPE_RGB, verified.getColorSpaceType());
        var gray = ICC_Profile.getInstance(ColorSpace.CS_GRAY).getData();
        assertThrows(IllegalArgumentException.class, () -> SrgbProfile.verified(gray));
        assertThrows(IllegalArgumentException.class, () -> new CmykPress(rgb));
        assertThrows(IllegalArgumentException.class, () -> new CmykPress(new byte[132]));
    }

    /** Baseline four-channel JPEG, one constant block per channel, all coefficients zero.
     * Each block uses one zero bit for DC and another for end of block. */
    private static byte[] separations(int transform) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var stream = new java.io.DataOutputStream(bytes)) {
            stream.writeShort(0xffd8);
            if (transform >= 0) {
                stream.writeShort(0xffee);
                stream.writeShort(14);
                stream.writeBytes("Adobe");
                stream.writeShort(100);
                stream.writeInt(0);
                stream.writeByte(transform);
            }
            stream.writeShort(0xffdb);
            stream.writeShort(67);
            stream.writeByte(0);
            for (int i = 0; i < 64; i++) stream.writeByte(1);
            stream.writeShort(0xffc0);
            stream.writeShort(20);
            stream.writeByte(8);
            stream.writeShort(8);
            stream.writeShort(8);
            stream.writeByte(4);
            for (int i = 1; i <= 4; i++) {
                stream.writeByte(i);
                stream.writeShort(0x1100);
            }
            stream.writeShort(0xffc4);
            stream.writeShort(38);
            for (int type : new int[]{0, 16}) {
                stream.writeByte(type);
                stream.writeByte(1);
                stream.write(new byte[16]);
            }
            stream.writeShort(0xffda);
            stream.writeShort(14);
            stream.writeByte(4);
            for (int i = 1; i <= 4; i++) stream.writeShort(i << 8);
            stream.write(new byte[]{0, 63, 0, 0});
            stream.writeShort(0xffd9);
        }
        return bytes.toByteArray();
    }

    @Test void app14OverridesCallerTransformButKeepsTheBlackChannel() throws IOException {
        for (int marker : new int[]{-1, 0, 2}) {
            byte[] data = separations(marker);
            for (int hint : new int[]{0, 1}) {
                boolean ycck = marker == 2 || (marker == -1 && hint == 1);
                byte[] inks = Jpeg.samples(data, 8, 8, 4, hint);
                assertEquals(256, inks.length);
                for (int i = 0; i < inks.length; i++) {
                    int component = i % 4;
                    assertEquals(ycck && component < 3 ? 127 : 128, inks[i] & 255,
                            "APP14 " + marker + ", hint " + hint + ", component " + component);
                }
            }
        }
    }

    @Test void invalidGeometryFailsBeforeAnyDecodeAndGrayRunsUseTheExpectedPolarity() throws IOException {
        var rgb = jpeg(BufferedImage.TYPE_INT_RGB, 0xff123456);
        for (int[] shape : new int[][]{{0,1},{1,0},{1,1}}) {
            assertThrows(IOException.class, () -> Jpeg.image(rgb, shape[0], shape[1], 0));
            assertThrows(IOException.class, () -> CcittStrip.read(rgb, shape[0], shape[1], 0, true, 3, 0));
        }
        assertThrows(IOException.class, () -> Jpeg.image(rgb, 8, 9, 72));
        assertThrows(IOException.class, () -> Jpeg.image(new byte[0], 1, 1, 1));
        assertThrows(IOException.class, () -> Jpeg.image(new byte[]{-1, 0}, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new CmykPress(new byte[0]));
        // T.4 EOL + terminating code for a white run of eight pixels, followed by EOL.
        byte[] whiteRun = {0, 0x19, (byte) 0x80, 0, (byte) 0x80};
        var white = CcittStrip.read(whiteRun, 8, 1, 8, true, 3, 0);
        assertEquals(0xffffffff, white.getRGB(7, 0));
    }
}
