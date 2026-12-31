// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.analysis.PrintJob.Appearance;
import io.github.carstenartur.document.analysis.PrintJob.Coverage;
import io.github.carstenartur.document.analysis.PrintJob.Finding;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InventoryBoundsTest {
    private static final Coverage GRAY = new Coverage(Appearance.GRAY, .5, 0, Map.of(), "RGB");

    @Test void glyphOnlyPagesUseLargerStripsUntilAnOriginSensitiveOperation() {
        List<Consumer<PageInventory>> operations = List.of(
                inv -> inv.text("Body", "A", 10, 0, 0, 0xff000000),
                inv -> inv.clip(p -> {}, false),
                PageInventory::shadingResource,
                inv -> inv.samples(100, 100, i -> fail("Unexpected decoding"), false));
        for (var operation : operations) {
            var inv = new PageInventory();
            inv.glyph(p -> {}, false, 0xff000000);
            assertEquals(300, inv.bandRows(10, 300, 12000, true));
            operation.accept(inv);
            assertEquals(96, inv.bandRows(10, 300, 12000, true));
            assertEquals(192, inv.bandRows(10, 300, 12000, false));
            assertEquals(1, inv.bandRows(10, 300, 40, false));
        }
    }

    @Test void inventoryDistinguishesPaintFromVisibleTraceAndIgnoresDegenerateMeasurements() {
        var inv = new PageInventory();
        inv.text("Body", "", 1, 0, 0, 0xff000000);
        inv.resource("font-size-pt", "-1");
        assertTrue(Double.isInfinite(inv.metrics().fontPt()));
        inv.resource("font-size-pt", "9");
        inv.resource("has-substitution", "true");
        inv.printPaint(false, null);
        inv.path(p -> {}, false, 0xff0000ff, 0xff000000, new Page.Stroke(.25, 0, 0, 2, List.of(), 0));
        inv.path(p -> {}, false, null, 0xffff0000, null);
        inv.transform(0, 0, 0, 0, 0, 0);
        inv.samples(1, 1, i -> fail("Read collapsed image"), false);
        assertEquals(new PageMetrics(9, .25, Double.POSITIVE_INFINITY, List.of(), false, true), inv.metrics());
        var trace = new Coverage(Appearance.COLOR, .5, .004, Map.of(), "RGB");
        assertEquals(List.of("COLOR_PAINT", "TRACE_COLOR"), inv.report(trace).stream().map(Finding::code).toList());
    }

    @Test void spotSettingsAndFindingsHaveIndependentCaps() {
        var inv = new PageInventory();
        inv.resource("spot", "X".repeat(129));
        assertTrue(inv.metrics().truncated());
        assertTrue(inv.metrics().spots().isEmpty());
        for (int i = 0; i < 65; i++) inv.resource("spot", "Ink" + i);
        inv.resource("spot", "Ink0");
        for (int i = 0; i < 300; i++) inv.resource("vendor", "setting" + i);
        assertEquals(64, inv.metrics().spots().size());
        assertEquals("Ink63", inv.metrics().spots().getLast());
        assertEquals(256, inv.settings().size());
        var findings = inv.report(GRAY);
        assertEquals(64, findings.size());
        assertEquals("TRUNCATED", findings.getLast().code());
    }

    @Test void fontLimitWarnsOnlyForAnAdditionalDistinctName() {
        var inv = new PageInventory();
        for (int i = 0; i < 128; i++) inv.resource("font", "Face" + i);
        inv.resource("font", "Face0");
        assertTrue(inv.report(GRAY).isEmpty());
        inv.resource("font", "Extra");
        assertEquals(128, inv.resources(0).fonts().size());
        assertEquals(List.of("FONT_LIMIT"), inv.report(GRAY).stream().map(Finding::code).toList());
    }

    @Test void auditCountsMultipleRunsOncePerPageAndBoundsSubstitutionLabels() {
        var audit = new ResourceAudit();
        assertThrows(IllegalArgumentException.class, () -> audit.font("A", false, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> audit.font("A", false, 0, -1));
        assertThrows(IllegalArgumentException.class, () -> audit.image(0, 10));
        assertThrows(IllegalArgumentException.class, () -> audit.image(5, 0));
        audit.font("A", false, 10, 0);
        audit.font("A", true, 2, 1);
        audit.page(4);
        audit.font("A", false, 3, 0);
        assertTrue(audit.json().contains("\"pages\":2,\"first\":1,\"last\":4,\"runs\":3,\"mapped\":15,\"missing\":1"));
        for (int i = 0; i < 256; i++) audit.substitution("replacement" + i);
        audit.substitution("replacement0");
        assertTrue(audit.json().contains("\"truncated\":false"));
        audit.substitution("extra");
        assertTrue(audit.json().contains("\"truncated\":true"));
        assertFalse(audit.json().contains("extra"));

        var labels = new ResourceAudit();
        labels.font("A".repeat(192) + "suffix", false, 1, 0);
        assertFalse(labels.json().contains("suffix"));
        assertTrue(labels.json().contains("\"truncated\":true"));
        var symbols = new ResourceAudit();
        symbols.symbol(false, false);
        assertTrue(symbols.json().contains("\"truncated\":true"));
    }
}
