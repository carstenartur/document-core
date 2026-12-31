// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static io.github.carstenartur.document.pdf.PdfFixture.*;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_16BE;
import static org.junit.jupiter.api.Assertions.*;

class PdfFontTest {
    // Minimal sfnt tables for the embedder. Glyph outlines, checksums and hinting are
    // deliberately absent. U+0041 and U+1F680 share a glyph but need distinct CIDs.
    private static byte[] font(int fsType) {
        var b = ByteBuffer.allocate(1024);
        String[] tags = {"glyf", "loca", "OS/2", "head", "hhea", "hmtx", "maxp", "cmap", "name"};
        b.putInt(0x00010000).putShort((short) tags.length);
        for (int i = 0; i < tags.length; i++) {
            int offset = 256 + i * 80;
            b.position(12 + i * 16).put(tags[i].getBytes(US_ASCII)).putInt(0).putInt(offset).putInt(80);
            switch (tags[i]) {
                case "OS/2" -> b.putShort(offset + 8, (short) fsType);
                case "head" -> {
                    b.putShort(offset + 18, (short) 2000);
                    b.position(offset + 36).putShort((short) -10).putShort((short) -400)
                            .putShort((short) 1200).putShort((short) 1600);
                }
                case "hhea" -> {
                    b.position(offset + 4).putShort((short) 1600).putShort((short) -400);
                    b.putShort(offset + 34, (short) 2);
                }
                case "hmtx" -> b.putShort(offset + 4, (short) 1200);
                case "maxp" -> b.putShort(offset + 4, (short) 3);
                case "cmap" -> {
                    b.position(offset).putInt(1).putShort((short) 3).putShort((short) 10).putInt(12);
                    b.putShort((short) 12).putShort((short) 0).putInt(40).putInt(0).putInt(2);
                    b.putInt('A').putInt('B').putInt(1);
                    b.putInt(0x1f680).putInt(0x1f680).putInt(1);
                }
                case "name" -> {
                    byte[] ps = "TestPS".getBytes(UTF_16BE);
                    b.position(offset).putInt(1).putShort((short) 18);
                    b.putShort((short) 3).putShort((short) 1).putShort((short) 0x409).putShort((short) 6)
                            .putShort((short) ps.length).putShort((short) 0).put(ps);
                }
                default -> { /* Empty glyph tables */ }
            }
        }
        return b.array();
    }

    @Test void distinctUnicodeScalarsSurviveSharedGlyphAndRepeatedText() throws IOException {
        var data = font(0);
        var writer = new PdfOutput(data);
        Arrays.fill(data, (byte) 0);
        var out = new ByteArrayOutputStream();
        var target = writer.target(out);
        assertTrue(target.capabilities().text());
        target.accept(new Sheet(c -> c.text("Fixture", "A🚀BA", 12, 4, 14, 0xff000000)));
        target.finish();
        var pdf = new PdfFixture(out);
        assertTrue(pdf.data.contains("1 0 0 -1 4 14 Tm\n<0001000200030001> Tj"));
        int type0 = pdf.find("/Subtype /Type0 ");
        String mapping = new String(pdf.stream(reference(pdf.object(type0), "/ToUnicode ")), US_ASCII);
        assertTrue(mapping.contains("3 beginbfchar\n<0001> <0041>\n<0002> <d83dde80>\n<0003> <0042>\nendbfchar"));
        int cid = reference(pdf.object(type0), "/DescendantFonts [");
        assertArrayEquals(new byte[]{0,0,0,1,0,1,0,2}, pdf.stream(reference(pdf.object(cid), "/CIDToGIDMap ")));
        assertTrue(pdf.object(cid).contains("/W [1 [600 600 600 ]]"));
        int descriptor = reference(pdf.object(cid), "/FontDescriptor ");
        assertTrue(pdf.object(descriptor).contains("/FontName /TestPS"));
        assertTrue(pdf.object(descriptor).contains("/FontBBox [-5 -200 600 800]"));
        assertArrayEquals(font(0), pdf.stream(reference(pdf.object(descriptor), "/FontFile2 ")));
    }

    @Test void longRunsSplitAtThePdfStringLimitWithoutResettingTextPosition() throws IOException {
        var out = new ByteArrayOutputStream();
        var target = new PdfDocument(out, font(0));
        target.accept(new Sheet(c -> c.text("Fixture", "A".repeat(16383) + "B", 8, 0, 0, 0xff123456)));
        target.finish();
        assertTrue(new PdfFixture(out).data.contains("<" + "0001".repeat(16383) + "> Tj <0002> Tj ET"));
    }

    @Test void invalidTableDirectoryMetricsAndPostScriptNameAreRejected() {
        var out = new ByteArrayOutputStream();
        // Corrupt a single sfnt field per input. The first directory entry describes glyf.
        int head = 256 + 3 * 80;
        int hhea = 256 + 4 * 80;
        int name = 256 + 8 * 80;
        for (int[] field : new int[][]{{12, 0}, {20, -1}, {24, -1}, {20, 1000}}) {
            byte[] data = font(0);
            ByteBuffer.wrap(data).putInt(field[0], field[1]);
            assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, data));
        }
        for (int[] field : new int[][]{{head + 18, 15}, {hhea + 34, 0}, {hhea + 34, 4},
                {name + 6, 0}, {name + 12, 1}, {name + 18, '/'}}) {
            byte[] data = font(0);
            ByteBuffer.wrap(data).putShort(field[0], (short)field[1]);
            assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, data));
        }
        assertEquals(0, out.size());
    }

    @Test void rejectsRestrictedProgramsAndUnresolvedText() throws IOException {
        var out = new ByteArrayOutputStream();
        for (byte[] bytes : Arrays.asList(font(2), font(0x200), new byte[0], new byte[4]))
            assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, bytes));
        var target = new PdfDocument(out, font(0));
        var error = assertThrows(IOException.class, () -> target.accept(
                new Sheet(c -> c.text("Fixture", "C", 10, 0, 0, 0xff000000))));
        assertTrue(error.getMessage().contains("U+43"));
        var embedded = new PdfDocument(out, font(0));
        assertThrows(IOException.class, () -> embedded.accept(
                new Sheet(c -> c.text("AFPEmbedded1", "A", 10, 0, 0, 0xff000000))));
        var plain = new PdfDocument(out, null);
        plain.accept(new Sheet(c -> c.text("Fixture", "", 10, 0, 0, 0xff000000)));
        assertThrows(IOException.class, () -> plain.accept(
                new Sheet(c -> c.text("Fixture", "A", 10, 0, 0, 0xff000000))));
    }
}
