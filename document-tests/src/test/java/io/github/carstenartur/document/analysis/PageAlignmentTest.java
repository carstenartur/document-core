// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.List;
import org.junit.jupiter.api.Test;
import static io.github.carstenartur.document.analysis.PageAlignment.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class PageAlignmentTest {
    @Test void insertedSheetDoesNotShiftTheRestOfTheJob() {
        var pairs=PageAlignment.align(List.of("A","B","C"),List.of("A","added","B","C"));
        assertEquals(List.of(SAME,INSERTED,SAME,SAME),pairs.stream().map(PageAlignment.Match::kind).toList());
        assertEquals(new PageAlignment.Match(0,2,INSERTED,false),pairs.get(1));
        assertEquals(new PageAlignment.Match(3,4,SAME,false),pairs.getLast());
    }

    @Test void changedAndRepeatedPagesAreFlaggedAsTentative() {
        var pairs=PageAlignment.align(List.of(1,2,1),List.of(1,3,1));
        assertEquals(List.of(SAME,CHANGED,SAME),pairs.stream().map(PageAlignment.Match::kind).toList());
        assertTrue(pairs.stream().allMatch(PageAlignment.Match::ambiguous));
    }

    @Test void retainExactlyOnePairPerInputSide() {
        var pairs=PageAlignment.align(List.of(1,2,3,4),List.of(3,1,2));
        assertEquals(1,pairs.stream().filter(p->p.kind()==MOVED).count());
        assertEquals(1,pairs.stream().filter(p->p.kind()==REMOVED).count());
        assertEquals(List.of(1,2,3,4),pairs.stream().map(PageAlignment.Match::left).sorted().toList());
        assertEquals(List.of(0,1,2,3),pairs.stream().map(PageAlignment.Match::right).sorted().toList());
    }
}
