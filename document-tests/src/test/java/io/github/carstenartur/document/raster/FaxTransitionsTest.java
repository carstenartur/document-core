// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.raster;

import static org.junit.jupiter.api.Assertions.*;

import io.github.carstenartur.document.MemoryBudget;
import io.github.carstenartur.document.raster.FaxDecoder.Mode;
import java.io.IOException;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class FaxTransitionsTest {
    private static final String EOL = "000000000001";
    private static final int W = 0xffffffff, B = 0xff000000;

    private static byte[] pack(String... codes) {
        String bits = String.join("", codes);
        var data = new byte[(bits.length() + 7) / 8];
        for (int i = 0; i < bits.length(); i++) {
            if (bits.charAt(i) == '1') data[i / 8] |= (byte)(128 >> (i % 8));
        }
        return data;
    }

    @Test void groupThreeCombinesMakeupAndTerminalRuns() throws IOException {
        var pixels = new FaxDecoder(Mode.GROUP3).decode(pack(EOL, "11011", "0111", "11"), 68, 1, 68);
        int[] expected = new int[68];
        Arrays.fill(expected, W);
        expected[66] = expected[67] = B;
        assertArrayEquals(expected, pixels);
    }

    @Test void mixedRowsCanShiftOrPassAReferenceRun() throws IOException {
        byte[] mixed = pack(EOL, "1", "0111", "11", "1011", // white 2, black 2, white 4
                            EOL, "0", "011", "011", "1", // shift both transitions one right
                            EOL, "0", "0001", "1");      // pass the black run
        assertArrayEquals(new int[]{
            W,W,B,B,W,W,W,W,
            W,W,W,B,B,W,W,W,
            W,W,W,W,W,W,W,W
        }, new FaxDecoder(Mode.MIXED).decode(mixed, 8, 3, 24));
    }

    @Test void groupFourUsesHorizontalAndVerticalCodesAcrossRows() throws IOException {
        byte[] group4 = pack("001", "1011", "10", "1", // first horizontal pair, then right edge
                             "000010", "000011", "1",   // shift left and right by two
                             "0000011", "0000010", "1"); // shrink by three on either side
        int[] pixels = new FaxDecoder(Mode.GROUP4).decode(group4, 10, 3, 30);
        assertArrayEquals(new int[]{
            W,W,W,W,B,B,B,W,W,W,
            W,W,B,B,B,B,B,B,B,W,
            W,W,W,W,W,B,W,W,W,W
        }, pixels);
    }

    @Test void invalidTransitionsAndMissingMarkersReleaseTheLease() {
        var memory = new MemoryBudget(76);
        var decoder = new FaxDecoder(Mode.GROUP4, memory);
        for (byte[] bad : new byte[][]{pack("011"), pack("000000"), pack("001", "10100"),
                pack("001", "00110101", "0000110111")}) {
            assertThrows(IOException.class, () -> decoder.decode(bad, 8, 1, 8));
            assertEquals(0, memory.used());
        }
        assertThrows(IOException.class, () -> decoder.decode(pack("11"), 8, 2, 16));
        assertThrows(IOException.class, () -> new FaxDecoder(Mode.MIXED).decode(pack(EOL, "0"), 8, 1, 8));
        assertThrows(IOException.class, () -> new FaxDecoder(Mode.GROUP3).decode(pack("1"), 8, 1, 8));
    }
}
