// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import javax.imageio.ImageReadParam;

/** Coordinates, including the source region, use pixels at the requested resolution. */
public class DocumentReadParam extends ImageReadParam {
    private int dpi = 72;

    public final int getDpi() { return dpi; }

    public void setDpi(int value) {
        if (value < 1 || value > 1200) throw new IllegalArgumentException("Expected 1 to 1200 dpi");
        dpi = value;
    }
}
