// SPDX-License-Identifier: MIT
package io.github.carstenartur.document;

/** An axis-aligned rectangle in pixel coordinates, with exclusive right and bottom edges. */
public interface PixelRegion {
    int x();
    int y();
    int width();
    int height();

    record Box(int x, int y, int width, int height) implements PixelRegion {
        public Box {
            if (x < 0 || y < 0 || width < 1 || height < 1)
                throw new IllegalArgumentException("Invalid rectangle");
        }
    }

    static Box copyOf(PixelRegion region) {
        return new Box(region.x(), region.y(), region.width(), region.height());
    }
}
