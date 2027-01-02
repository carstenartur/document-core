// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import io.github.carstenartur.document.Page;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.util.List;

/** Coordinate conversion shared by font readers and page exporters. */
public final class FontGeometry {
    private FontGeometry() {}

    /** Adobe Type 1 Font Format §5, FontMatrix. Convert font coordinates to points, Y down. */
    public static AffineTransform matrix(List<? extends Number> matrix, double width, double height) {
        if (matrix.size() != 6 || !(width > 0 && height > 0) || !Double.isFinite(width + height))
            throw new IllegalArgumentException("Invalid font scale");
        double[] values = new double[6];
        for (int i = 0; i < values.length; i++) {
            values[i] = matrix.get(i).doubleValue() * (i % 2 == 0 ? width : -height);
            if (!Double.isFinite(values[i])) throw new IllegalArgumentException("Invalid font matrix");
        }
        return new AffineTransform(values);
    }

    /** Java2D PathIterator to cubic Page.Pen. Apply any coordinate transform at getPathIterator. */
    public static void trace(PathIterator it, Page.Pen pen) {
        double[] v = new double[6];
        double x = 0, y = 0, startX = 0, startY = 0;
        while (!it.isDone()) {
            switch (it.currentSegment(v)) {
                case PathIterator.SEG_MOVETO -> {
                    startX = x = v[0];
                    startY = y = v[1];
                    pen.move(x, y);
                }
                case PathIterator.SEG_LINETO -> pen.line(x = v[0], y = v[1]);
                case PathIterator.SEG_QUADTO -> {
                    // Exact degree elevation. The two control points lie 2/3 toward the quadratic control.
                    pen.curve((x + 2*v[0])/3, (y + 2*v[1])/3, (v[2] + 2*v[0])/3, (v[3] + 2*v[1])/3, v[2], v[3]);
                    x = v[2];
                    y = v[3];
                }
                case PathIterator.SEG_CUBICTO -> pen.curve(v[0], v[1], v[2], v[3], x = v[4], y = v[5]);
                case PathIterator.SEG_CLOSE -> {
                    x = startX;
                    y = startY;
                    pen.close();
                }
                default -> throw new IllegalArgumentException("Unknown path segment");
            }
            it.next();
        }
    }
}
