// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.font;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class TrueTypeHintingTest {
    private static byte[] code(String sequence) {
        return HexFormat.of().parseHex(sequence.replace(" ", ""));
    }

    private static TrueTypeControl.Prepared prepare(int ppem, String definitions, String program) {
        // Two CVT entries, +100 and -100 font units. The preparation program follows the definitions.
        byte[] bytes = code("0064 ff9c " + definitions + program);
        int prep = 4 + code(definitions).length;
        return TrueTypeControl.prepare(bytes, 0, 2, ppem, 1000, 4, prep - 4, prep, bytes.length - prep);
    }

    @Test void controlValuesAreScaledSignedCopiedAndUpdatedByLocalFunction() {
        // Function 3 reads CVT[0] and adds ppem. The caller stores the result in CVT[1].
        String function = "b0 03 2c b0 00 45 4b 60 2d";
        var controls = prepare(10, function, "b1 01 03 2b 44 b0 48 1d");
        assertNotNull(controls);
        assertArrayEquals(new int[]{64, 74}, controls.values());
        assertEquals(72, controls.cutIn());
        controls.values()[0] = 1000;
        assertEquals(64, controls.values()[0]);
        assertArrayEquals(new int[]{64, -64}, prepare(10, "", "").values());
    }

    @Test void ppemConditionalSkipsNestedInstructionsAndTheirLiteralBytes() {
        // IF ppem < 12 set cut-in to 32 ELSE 64. PUSHW embeds the bytes for ELSE and EIF.
        String branch = "4b b0 0c 50 58 b8 1b59 21 b0 20 1b b0 40 59 1d";
        assertEquals(32, prepare(11, "", branch).cutIn());
        assertEquals(64, prepare(12, "", branch).cutIn());
        // IF ppem >= 12 set cut-in to 48. A nested test checks exact size 12.
        String nested = "4b b0 0c 53 58 b0 30 1d 4b b0 0c 54 58 b0 18 1d 59 59";
        assertEquals(68, prepare(11, "", nested).cutIn());
        assertEquals(24, prepare(12, "", nested).cutIn());
        assertEquals(48, prepare(13, "", nested).cutIn());
    }

    @Test void variableLengthPushAndStackOperationsPreserveWordSigns() {
        // NPUSHW[0, -32], WCVTP. Then copy the lower of two bytes, duplicate and add.
        var controls = prepare(10, "", "41 02 0000 ffe0 44 40 02 10 20 b0 02 25 20 60 1d 23 21 22");
        assertNotNull(controls);
        assertArrayEquals(new int[]{-32, -64}, controls.values());
        assertEquals(32, controls.cutIn());
    }

    @Test void unsupportedProgramsDiscardPartialControlChanges() {
        String write = "b1 00 01 44 ";
        for (String invalid : new String[]{
                "2b",       // CALL without arguments
                "b0 07 2b", // undefined function
                "b0 02 45", // missing CVT entry
                "b8 ffff 1d", // negative cut-in
                "b0 01 58 b0 00 1b", // incomplete conditional
                "b0 02 25", // copy beyond stack
                "b8 00",    // truncated word
                "2c",       // function declaration inside prep
                "ff"}) {
            assertNull(prepare(10, "", write + invalid), invalid);
        }
        assertNull(prepare(10, "b0 00 2c b0 00 2b 2d", "b0 00 2b")); // recursive call
        assertNull(prepare(10, "b0 00 2c", "")); // no ENDF
        assertNull(prepare(10, "", "b0 01 " + "20".repeat(2048))); // exhausted operand stack
        assertNull(prepare(10, "", "00".repeat(8193)));
    }

    private static TrueTypeGrid.Fitted fit(String instructions) {
        byte[] program = code(instructions);
        var controls = new TrueTypeControl.Prepared(new int[]{192}, 68);
        return TrueTypeGrid.fit(program, 0, program.length, controls, 9, 0.125,
                new int[]{2, 10, 18}, new int[]{4, 12, 20}, new int[]{2}, 24);
    }

    @Test void interpolateBetweenTwoTouchesAndTranslateFromOneTouch() {
        // Round both X endpoints, interpolate X, then round the first Y and interpolate Y.
        var result = fit("01 b0 00 2f b0 02 2f 31 00 b0 00 2f 30");
        assertNotNull(result);
        assertArrayEquals(new double[]{0, 8, 16}, java.util.Arrays.copyOf(result.x(), 3));
        assertArrayEquals(new double[]{8, 16, 24}, java.util.Arrays.copyOf(result.y(), 3));
        result.x()[1] = -1;
        result.y()[2] = -1;
        assertEquals(8, result.x(1));
        assertEquals(24, result.y(2));
    }

    @Test void relativeMovesUseControlValueOnlyWithinCutInWhenRounding() {
        // Reference point 0 has X = 2. MIRP targets a 3 pixel distance (24 units).
        assertEquals(26, fit("b0 00 10 b1 02 00 e0").x(2));
        assertEquals(26, fit("b1 02 00 e4").x(2)); // 2 px is within cut-in
        assertEquals(10, fit("b1 01 00 e4").x(1)); // 1 px is too far from the CVT
        assertEquals(2, fit("b0 01 10 b0 00 dc").x(0)); // signed minimum distance
    }

    @Test void explicitReferencePointsControlShiftAlignmentAndInterpolation() {
        // Round point 2 and shift point 0 by the same displacement via reference 2.
        assertEquals(0, fit("b0 02 2f b0 02 12 b0 00 32").x(0));
        // Align points 1 and 2 to point 0 in a single loop.
        var aligned = fit("b0 00 2e b0 02 17 b1 01 02 3c");
        assertEquals(2, aligned.x(1));
        assertEquals(2, aligned.x(2));
        // After rounding point 2 to 16, the halfway point between 2 and 16 is 9.
        assertEquals(9, fit("b0 02 2f b0 00 11 b0 02 12 b0 01 39").x(1));
    }

    @Test void deltasAreSizeSpecificAndProjectionFollowsTheLine() {
        assertEquals(11, fit("b2 08 01 01 5d").x(1)); // +1/8 pixel at 9 ppem
        assertEquals(9, fit("b2 07 01 01 5d").x(1));  // -1/8 pixel
        assertEquals(10, fit("b2 18 01 01 5d").x(1)); // only for size 10
        // Projection and freedom along the same 45-degree diagonal. Align point 1 to 0.
        var diagonal = fit("b1 00 02 06 0e b0 01 3c");
        assertEquals(2, diagonal.x(1));
        assertEquals(4, diagonal.y(1));
        var perpendicular = fit("b1 00 02 07 b1 00 02 09 b0 01 3c");
        assertEquals(10, perpendicular.x(1));
        assertEquals(12, perpendicular.y(1));
    }

    @Test void invalidPointGeometryAndInstructionsFallBackToOriginalOutline() {
        for (String invalid : new String[]{"", "ff", "b0 ff 2f", "b0 00 17", "b1 00 00 06",
                "04 b0 00 2f", "b1 00 02 e0", "b0 01 5d", "b0 00 58", "31".repeat(2100)}) {
            assertNull(fit(invalid), invalid);
        }
        assertNull(fit("00".repeat(4097)));
    }
}
