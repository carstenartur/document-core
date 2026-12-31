// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.print;

import io.github.carstenartur.document.print.SheetPlan.Media;
import io.github.carstenartur.document.print.SheetPlan.Sheet;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static io.github.carstenartur.document.print.SheetPlan.Sides.*;
import static org.junit.jupiter.api.Assertions.*;

class SheetPlanTest {
    @Test void auditCountsCopiesWithoutExpandingAndFlagsRecipientOnBack() throws IOException {
        var builder = new SheetPlan.Builder();
        var duplex = new Media(DUPLEX, 5, 3);
        builder.page(duplex);
        builder.page(duplex);
        builder.page(new Media(TUMBLE, 2, 1));
        builder.page(Media.DEFAULT);
        var plan = builder.build();
        assertEquals(4, plan.pages());
        assertEquals(5, plan.physicalSheets());

        var csv = new StringBuilder();
        plan.writeCsv(csv, Set.of(1, 2, 3));
        assertEquals("""
                firstPhysicalSheet,front,back,sides,tray,copies,reverse,warning
                1,1,2,DUPLEX,5,3,PAGE,RECIPIENT_ON_BACK
                4,3,0,TUMBLE,2,1,BLANK,
                5,4,0,SIMPLEX,0,1,UNUSED,
                """, csv.toString());
        var invalid = new StringBuilder();
        assertThrows(IllegalArgumentException.class, () -> plan.writeCsv(invalid, Set.of(5)));
        assertTrue(invalid.isEmpty());
    }

    @Test void explicitBoundaryAndUnspecifiedDimensionsClosePendingFronts() {
        var builder = new SheetPlan.Builder();
        assertEquals(0, builder.build().pages());
        var media = new Media(DUPLEX, 0, Integer.MAX_VALUE);
        builder.place(media, 612, 792);
        builder.page(media);
        builder.eject();
        builder.page(media);
        var plan = builder.build();
        assertEquals(3L * Integer.MAX_VALUE, plan.physicalSheets());
        assertEquals(List.of(1, 2, 3), plan.sheets().stream().map(Sheet::front).toList());
        assertTrue(plan.sheets().stream().allMatch(s -> s.back() == 0));
    }

    @Test void invalidDescriptorsCannotCreateGapsOrImpossibleBacks() {
        assertThrows(IllegalArgumentException.class, () -> new Media(SIMPLEX, -1, 1));
        assertThrows(IllegalArgumentException.class, () -> new Media(SIMPLEX, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Sheet(1, 2, SIMPLEX, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new Sheet(1, 3, TUMBLE, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new SheetPlan(List.of(new Sheet(2, 0, DUPLEX, 1, 1))));
        var builder = new SheetPlan.Builder();
        assertThrows(IllegalArgumentException.class, () -> builder.place(Media.DEFAULT, 1, Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> builder.place(Media.DEFAULT, Double.NaN, 1));
        assertEquals(0, builder.build().pages());
    }
}
