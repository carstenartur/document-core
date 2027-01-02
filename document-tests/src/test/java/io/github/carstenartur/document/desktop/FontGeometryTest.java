// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import static org.junit.jupiter.api.Assertions.*;

import io.github.carstenartur.document.Page;
import java.awt.geom.Path2D;
import java.util.List;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class FontGeometryTest {
    @Test void matrixAppliesTranslationAndFlipsOnlyY() {
        var matrix = FontGeometry.matrix(List.of(1, 2, 3, 4, 5, 6), 2, 3);
        double[] values = new double[6];
        matrix.getMatrix(values);
        assertArrayEquals(new double[]{2,-6,6,-12,10,-18}, values);
        assertThrows(IllegalArgumentException.class, () -> FontGeometry.matrix(List.of(1), 2, 3));
        assertThrows(IllegalArgumentException.class,
                () -> FontGeometry.matrix(List.of(1,0,0,Double.NaN,0,0), 2, 3));
    }

    @Test void closeRestoresStartBeforeQuadratic() {
        var path = new Path2D.Double();
        path.moveTo(0, 3);
        path.lineTo(9, 0);
        path.closePath();
        path.quadTo(3, 6, 6, 3);
        path.curveTo(1, 2, 3, 4, 5, 6);
        var seen = new java.util.ArrayList<List<Double>>();
        FontGeometry.trace(path.getPathIterator(null), new Page.Pen() {
            public void move(double x,double y) { seen.add(List.of(x,y)); }
            public void line(double x,double y) { seen.add(List.of(x,y)); }
            public void close() { seen.add(List.of()); }
            public void curve(double a,double b,double c,double d,double x,double y) {
                seen.add(List.of(a,b,c,d,x,y));
            }
        });
        assertEquals(List.of(List.of(0d,3d),List.of(9d,0d),List.of(),List.of(2d,5d,4d,5d,6d,3d),
                List.of(1d,2d,3d,4d,5d,6d)),seen);
    }

    @Test void objectIdentifierUsesUnsignedComponents() {
        assertEquals("060c2b1200040105008100000000",
                FontObjectId.encode(new byte[16], 128));
        assertEquals(FontObjectId.encode(HexFormat.of().parseHex("d41d8cd98f00b204e9800998ecf8427e"),0),
                FontObjectId.of(new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> FontObjectId.encode(new byte[1], 0));
        assertThrows(IllegalArgumentException.class, () -> FontObjectId.encode(new byte[16], -1));
    }
}
