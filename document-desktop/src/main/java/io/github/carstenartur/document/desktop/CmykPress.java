// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import io.github.carstenartur.document.pdf.PressPdf;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.ColorConvertOp;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.function.IntUnaryOperator;

/** Single-threaded JDK ICC transform for one trusted, embeddable printer profile. */
public final class CmykPress extends PressPdf {
    private static final int CAPACITY = 16384;
    private final ColorConvertOp transform;
    private final WritableRaster source = raster(3);
    private final WritableRaster output = raster(4);
    private final byte[] rgb = ((DataBufferByte) source.getDataBuffer()).getData();
    private final byte[] cmyk = ((DataBufferByte) output.getDataBuffer()).getData();

    public CmykPress(byte[] data) {
        this(data,PressRgb.profile());
    }

    private CmykPress(byte[] data,byte[] srgb) {
        super(checked(data), srgb);
        try {
            var profile = ICC_Profile.getInstance(data);
            if (profile.getProfileClass() != ICC_Profile.CLASS_OUTPUT
                    || profile.getColorSpaceType() != ColorSpace.TYPE_CMYK
                    || !(profile.getPCSType() == ColorSpace.TYPE_Lab || profile.getPCSType() == ColorSpace.TYPE_XYZ)
                    || !(profile.getMajorVersion() == 2 || profile.getMajorVersion() == 4))
                throw new IllegalArgumentException("Required ICC v2/v4 CMYK output device profile");
            transform = new ColorConvertOp(new ICC_Profile[] {
                    ICC_Profile.getInstance(srgb), profile}, null);
            convert(0xff808080); // Exercise the return transform before writing a PDF header.
        } catch (java.awt.color.CMMException | java.awt.color.ProfileDataException e) {
            throw new IllegalArgumentException("Unusable CMYK output transform", e);
        }
    }

    private static byte[] checked(byte[] data) {
        if (data.length < 132 || data.length > SrgbProfile.MAX_PROFILE || ByteBuffer.wrap(data).getInt() != data.length)
            throw new IllegalArgumentException("Invalid printer profile length");
        return data;
    }

    private static WritableRaster raster(int bands) {
        return Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, CAPACITY, 1, bands, null);
    }

    private void batch(int count) {
        if (count == CAPACITY) transform.filter(source, output);
        else transform.filter(source.createChild(0, 0, count, 1, 0, 0, null),
                              output.createWritableChild(0, 0, count, 1, 0, 0, null));
    }

    private void put(int index, int color) {
        rgb[index] = (byte) (color >> 16);
        rgb[index + 1] = (byte) (color >> 8);
        rgb[index + 2] = (byte) color;
    }

    @Override protected int convert(int color) {
        put(0, color);
        batch(1);
        return (cmyk[0] << 24) | ((cmyk[1] & 255) << 16) | ((cmyk[2] & 255) << 8) | (cmyk[3] & 255);
    }

    private void encode(int length, IntUnaryOperator sourcePixel, OutputStream dest) throws IOException {
        for (int first = 0; first < length; first += CAPACITY) {
            int count = Math.min(CAPACITY, length - first);
            for (int i = 0; i < count; i++) put(3 * i, sourcePixel.applyAsInt(first + i));
            batch(count);
            dest.write(cmyk, 0, 4 * count);
        }
    }

    @Override protected void pixels(int[] argb, OutputStream dest) throws IOException {
        encode(argb.length, i -> argb[i], dest);
    }

    @Override protected void jpeg(byte[] bytes, int w, int h, OutputStream dest) throws IOException {
        var image = Jpeg.image(bytes, w, h, 16_000_000);
        encode(w * h, i -> image.getRGB(i % w, i / w), dest);
    }
}
