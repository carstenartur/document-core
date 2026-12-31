// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.font;

import static org.junit.jupiter.api.Assertions.*;

import io.github.carstenartur.document.MemoryBudget;
import java.nio.ByteBuffer;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class FontTablesTest {
    private static byte[] hex(String s) {
        return HexFormat.of().parseHex(s.replace(" ", ""));
    }

    @Test void typeOneNumbersAtEachEncodingBoundaryAndEscapedOperators() {
        var data = hex("20 8b f6 f700 faff fb00 feff ff80000000 0c10 0e");
        var tokens = new Type1CharStringReader(data, data.length);
        data[0] = 14; // caller can reuse its input
        for (int n : new int[]{-107, 0, 107, 108, 1131, -108, -1131, Integer.MIN_VALUE}) {
            assertEquals(new Type1CharStringReader.Token(true, n), tokens.next());
        }
        assertEquals(new Type1CharStringReader.Token(false, 0x0c10), tokens.next());
        assertTrue(tokens.advance());
        assertFalse(tokens.number());
        assertEquals(14, tokens.value());
        assertNull(tokens.next());
        assertThrows(IllegalArgumentException.class, () -> new Type1CharStringReader(data, data.length - 1));
        for (String code : new String[]{"0c", "f7", "fc", "ff010203"}) {
            var broken = new Type1CharStringReader(hex(code), 4);
            assertThrows(IllegalArgumentException.class, broken::advance);
        }
    }

    // One axis. Region 0 peaks at 0.5, region 1 has a zero peak and always contributes.
    private static final String STORE = "0001 0000000c 0001 0000001c "
            + "0001 0002 0000 2000 4000 0000 0000 0000 ";

    @Test void cffBlendWeightsFollowSlopeAndRequestedRegionOrder() {
        byte[] store = hex(STORE + "0000 0000 0002 0001 0000");
        for (double axis : new double[]{-1, 0, 0.25, 0.5, 0.75, 1}) {
            var blend = new VariationStore(store, new double[]{axis}, false);
            double contribution = Math.max(0, 1 - 2 * Math.abs(axis - 0.5));
            assertArrayEquals(new double[]{1, contribution}, blend.blendWeights(0));
            assertThrows(IllegalArgumentException.class, () -> blend.blendWeights(1));
            assertThrows(IllegalArgumentException.class, () -> blend.delta(0));
        }
    }

    @Test void signedVariationDeltasAndLastMapEntryAreReused() {
        // Two items with a 16-bit and an 8-bit delta, then a reversed glyph map.
        byte[] mapped = hex("00010000 00000014 00000040 00000000 00000000 " + STORE
                + "0002 0001 0002 0000 0001 00c8fd ff3805 0000 0002 01 00");
        var metrics = new VariationStore(mapped, new double[]{0.75}, true);
        mapped[63] = 0;
        assertEquals(-95, metrics.delta(0)); // -200 / 2 + 5
        assertEquals(97, metrics.delta(1));  //  200 / 2 - 3
        assertEquals(97, metrics.delta(500));
        assertThrows(IllegalArgumentException.class, () -> metrics.blendWeights(0));

        var wide = new VariationStore(hex(STORE + "0001 8001 0002 0000 0001 00010000 fffe"),
                new double[]{0.5}, false);
        assertEquals(65534, wide.delta(0));
        assertThrows(IllegalArgumentException.class, () -> wide.delta(1));
    }

    @Test void invalidAxisRegionOrTruncatedItemCannotContributeADelta() {
        byte[] table = hex(STORE + "0001 0000 0001 0000 01");
        assertThrows(IllegalArgumentException.class, () -> new VariationStore(table, new double[0], false));
        var truncated = new VariationStore(java.util.Arrays.copyOf(table, table.length - 1),
                new double[]{0}, false);
        assertThrows(IllegalArgumentException.class, () -> truncated.delta(0));
        table[16] = 0x41; // 2.14 coordinate above +1
        assertThrows(IllegalArgumentException.class, () -> new VariationStore(table, new double[]{0}, false));
    }

    private static final String CMAP = "0000 0001 0003 000a 0000000c ";

    @Test void rangeOffsetsDeltaAndMissingGlyphAreDistinctInFormatFour() {
        // Two segments for U+0041..43 and the U+FFFF sentinel. Delta applies only to nonzero IDs.
        byte[] data = hex(CMAP + "0004 0026 0000 0004 0004 0001 0000 0043 ffff 0000 "
                + "0041 ffff 0002 0001 0004 0000 0005 0000 0007");
        int[] glyphs = new int[256];
        UnicodeCmap.decodeBytes(data, glyphs);
        assertEquals(7, glyphs['A']);
        assertEquals(0, glyphs['B']);
        assertEquals(9, glyphs['C']);
        data[41] = 3; // odd idRangeOffset
        assertThrows(IllegalArgumentException.class, () -> UnicodeCmap.decodeBytes(data, glyphs));
    }

    @Test void supplementaryBlocksConsumeAndReturnTheirExactBudget() {
        byte[] data = hex(CMAP + "000a0000 00000018 00000000 0001f6ff 00000002 0001 0002");
        long table = 8 * 0x1100L;
        var memory = new MemoryBudget(table + 2 * 512);
        var map = new UnicodeCmap(data, memory);
        try (map) {
            assertEquals(table + 1024, memory.used());
            assertEquals(1, map.glyph(0x1f6ff));
            assertEquals(2, map.glyph(0x1f700));
            assertEquals(0, map.glyph(65));
            assertEquals(0, map.glyph(0x110000));
        }
        assertEquals(0, memory.used());
        assertThrows(IllegalStateException.class, () -> map.glyph(65));
        try (var caller = memory.lease()) {
            caller.require(1);
            assertThrows(IllegalStateException.class, () -> new UnicodeCmap(data, memory));
            assertEquals(1, memory.used());
        }
    }

    @Test void compactCmapsSupportTrimmedSingleByteAndManyToOneMappings() {
        var bytes = ByteBuffer.allocate(12 + 262);
        bytes.put(hex(CMAP + "0000 0106 0000"));
        bytes.put(18 + 255, (byte)254);
        try (var map = new UnicodeCmap(bytes.array())) {
            assertEquals(254, map.glyph(255));
        }
        try (var map = new UnicodeCmap(hex(CMAP + "0006 000e 0000 0041 0002 1234 0607"))) {
            assertEquals(0x1234, map.glyph('A'));
            assertEquals(0x607, map.glyph('B'));
            assertEquals(0, map.glyph('C'));
        }
        try (var map = new UnicodeCmap(hex(CMAP + "000d0000 0000001c 00000000 00000001 "
                + "00010000 000100ff 00000015"))) {
            assertEquals(21, map.glyph(0x10000));
            assertEquals(21, map.glyph(0x100ff));
        }
    }
}
