// SPDX-License-Identifier: MIT
package io.github.carstenartur.document;

import io.github.carstenartur.document.desktop.PrintRaster;
import io.github.carstenartur.document.pcl5e.PclOutput;
import io.github.carstenartur.document.print.SheetPlan;
import io.github.carstenartur.document.pwg.PwgOutput;
import io.github.carstenartur.document.pwg.PwgRaster;
import io.github.carstenartur.document.raster.RasterSource;
import io.github.carstenartur.document.spi.ConversionPolicy;
import io.github.carstenartur.document.spi.ConversionPolicy.Feature;
import io.github.carstenartur.document.spi.ConversionPolicy.Handling;
import io.github.carstenartur.document.spi.PluginCatalog;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OutputModulesTest {
    @Test void onlySelfContainedTargetsAreDiscovered() {
        var catalog = PluginCatalog.discover(getClass().getClassLoader());
        for (String id : List.of("pdf", "svg", "xsl-fo", "pwg-raster"))
            assertEquals(id, catalog.output(id).format());
        assertThrows(IllegalArgumentException.class, () -> catalog.output("ipp"));
        assertThrows(IllegalArgumentException.class, () -> catalog.output("pcl5e"));
        assertNotSame(RasterSource.require(), RasterSource.require());
    }

    @Test void preflightPrecedesRasterAllocationAndOutput() throws IOException {
        var bytes = new ByteArrayOutputStream();
        var output = new PwgOutput(300, PwgRaster.Color.SRGB, () -> fail("No session before approval"));
        assertThrows(IOException.class, () -> output.target(bytes, ConversionPolicy.strict(), Set.of(Feature.VECTORS)));
        assertEquals(0, bytes.size());
        var policy = new ConversionPolicy(Map.of(Feature.VECTORS, Handling.RASTERIZE));
        var target = new PwgOutput().target(bytes, policy, Set.of(Feature.VECTORS));
        assertEquals(1L, policy.counts().get(Feature.VECTORS));
        target.begin(DocumentJob.Limits.DEFAULT);
        assertEquals(4, bytes.size());
        target.abort();
    }

    @Test void duplexPairsOnlyExactlyMatchingPaperSizes() {
        var plan = new SheetPlan.Builder();
        var media = new SheetPlan.Media(SheetPlan.Sides.DUPLEX, 0, 1);
        assertEquals(new SheetPlan.Position(1, false), plan.place(media, 612, 792));
        assertEquals(new SheetPlan.Position(2, false), plan.place(media, Math.nextUp(612.0), 792));
        assertEquals(new SheetPlan.Position(3, false), plan.place(media, Math.nextUp(612.0), 793));
        assertEquals(new SheetPlan.Position(3, true), plan.place(media, Math.nextUp(612.0), 793));
        assertEquals(3, plan.build().physicalSheets());
    }

    @Test void pclNeedsApplicationSuppliedDeviceSettings() throws IOException {
        var plan = new SheetPlan(List.of(new SheetPlan.Sheet(1,0,SheetPlan.Sides.SIMPLEX,5,1)));
        var output = new PclOutput(plan, 300, Map.of(), PrintRaster.Session::new);
        var catalog = PluginCatalog.of(List.of(), List.of(output));
        var bytes = new ByteArrayOutputStream();
        var target = catalog.output("pcl5e").target(bytes);
        assertThrows(IOException.class, () -> target.begin(DocumentJob.Limits.DEFAULT));
        assertEquals(0, bytes.size());
    }
}
