// SPDX-License-Identifier: MIT
package io.github.carstenartur.document;

/**
 * Immutable affine map from local coordinates to the current page or device.
 * The coefficients follow the order used by {@link Page.Canvas#transform}.
 * A point maps to (a x + c y + e, b x + d y + f).
 */
public record PageTransform(double a, double b, double c, double d, double e, double f) {
    public static final PageTransform IDENTITY = new PageTransform(1, 0, 0, 1, 0, 0);

    /** Apply the supplied local transform first, then this map. */
    public PageTransform concatenate(double xx, double yx, double xy, double yy, double dx, double dy) {
        return new PageTransform(a * xx + c * yx, b * xx + d * yx,
                                 a * xy + c * yy, b * xy + d * yy,
                                 x(dx, dy), y(dx, dy));
    }

    public double x(double x, double y) { return a * x + c * y + e; }
    public double y(double x, double y) { return b * x + d * y + f; }
    public double xAxisLength() { return Math.hypot(a, b); }
    public double yAxisLength() { return Math.hypot(c, d); }
    public double determinant() { return a * d - b * c; }
}
