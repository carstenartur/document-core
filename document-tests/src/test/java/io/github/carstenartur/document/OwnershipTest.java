package io.github.carstenartur.document;

import io.github.carstenartur.document.font.TrueTypeControl;
import io.github.carstenartur.document.font.TrueTypeGrid;
import io.github.carstenartur.document.raster.RasterPage;
import io.github.carstenartur.document.raster.ScanConverter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OwnershipTest {
    @Test void glyphAndTileDataRemainStableAfterCallerMutation() {
        int[] values = {21};
        var prepared = new TrueTypeControl.Prepared(values, 0);
        var tile = new RasterPage.Tile(0, 0, 1, 1, values);
        values[0] = 12;
        prepared.values()[0] = 99;
        tile.argb()[0] = 98;
        assertEquals(21, prepared.values()[0]);
        assertEquals(21, tile.argb()[0]);
        double[] x = {7}, y = {9};
        var points = new TrueTypeGrid.Fitted(x, y);
        x[0] = y[0] = 0;
        points.x()[0] = points.y()[0] = 8;
        assertEquals(7, points.x(0));
        assertEquals(9, points.y(0));
    }

    @Test void invalidScanTargetsFailBeforeRasterization() {
        assertThrows(IllegalArgumentException.class, () -> new ScanConverter(new int[0], 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new ScanConverter(new int[1], 1, 2));
    }
}
