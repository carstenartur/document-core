// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import java.awt.Dimension;
import java.awt.Rectangle;
import javax.imageio.IIOException;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.spi.ImageReaderSpi;

/** Common ImageIO geometry for page descriptions. Each format keeps its own renderer and limits. */
public abstract class DocumentImageReader extends ImageReader {
    protected DocumentImageReader(ImageReaderSpi provider) { super(provider); }

    protected static int resolution(ImageReadParam param) {
        return param instanceof DocumentReadParam document ? document.getDpi() : 72;
    }

    /** Compute clipped source and destination rectangles before allocating the output. */
    protected static Dimension layout(ImageReadParam param, int w, int h, ImageTypeSpecifier type,
                                      long maxPixels, Rectangle src, Rectangle dst) throws IIOException {
        if (param.getSourceBands() != null || param.getDestinationBands() != null)
            throw new IIOException("Band selection unsupported");
        if (param.getDestinationType() != null && !type.equals(param.getDestinationType()))
            throw new IIOException("Unsupported destination type");
        var offset = param.getDestinationOffset();
        if (Math.abs((long) offset.x) > maxPixels || Math.abs((long) offset.y) > maxPixels
                || -(long) offset.x * param.getSourceXSubsampling() > Integer.MAX_VALUE
                || -(long) offset.y * param.getSourceYSubsampling() > Integer.MAX_VALUE
                || param.getSourceXSubsampling() > Integer.MAX_VALUE - w
                || param.getSourceYSubsampling() > Integer.MAX_VALUE - h)
            throw new IIOException("Destination offset or sampling limit");
        computeRegions(param, w, h, param.getDestination(), src, dst);
        long width = (long) dst.x + dst.width, height = (long) dst.y + dst.height;
        if (width <= 0 || height <= 0 || width > Integer.MAX_VALUE || height > Integer.MAX_VALUE
                || width * height > maxPixels) throw new IIOException("Destination limit");
        return new Dimension((int) width, (int) height);
    }
}
