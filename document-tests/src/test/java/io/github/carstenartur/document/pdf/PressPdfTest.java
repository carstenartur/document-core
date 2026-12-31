// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.Page.Gradient;
import io.github.carstenartur.document.Page.Stop;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.Test;
import static io.github.carstenartur.document.pdf.PdfFixture.*;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.junit.jupiter.api.Assertions.*;

class PressPdfTest {
    private static final PressPdf.Settings SETTINGS = new PressPdf.Settings("A<&>", "Test", 4, 1);
    private static final int LIMIT = 1 << 20;
    private static final List<Double> AXIS = List.of(0., 0., 10., 20.);

    // Hand-built ICC tag directory and LUT headers for the structural validator.
    // These are not color transforms. The test adapter supplies known output bytes.
    private static byte[] printer(int version) {
        String[] tags = {"desc","cprt","wtpt","A2B0","B2A0","A2B1","B2A1","A2B2","B2A2","gamt"};
        int stride = version == 4 ? 80 : 2048;
        var b = ByteBuffer.allocate(256 + tags.length * stride);
        b.putInt(b.capacity()).put(8, (byte)version);
        b.position(12).put("prtrCMYKLab ".getBytes(US_ASCII));
        b.position(36).put("acsp".getBytes(US_ASCII));
        b.putInt(128, tags.length);
        for (int i = 0; i < tags.length; i++) {
            int p = 256 + i * stride;
            b.position(132 + i * 12).put(tags[i].getBytes(US_ASCII)).putInt(p).putInt(stride);
            if (i < 3) {
                String type = i == 2 ? "XYZ " : version == 4 ? "mluc" : i == 0 ? "desc" : "text";
                b.position(p).put(type.getBytes(US_ASCII));
                continue;
            }
            int in = tags[i].startsWith("A") ? 4 : 3;
            int out = tags[i].startsWith("B") ? 4 : i == 9 ? 1 : 3;
            String type = version == 4 ? (in == 4 ? "mAB " : "mBA ") : (in == 4 ? "mft1" : "mft2");
            b.position(p).put(type.getBytes(US_ASCII));
            b.position(p + 8).put((byte)in).put((byte)out);
            if (version == 4) {
                b.putInt(p + 12, 32);
            } else {
                b.put(p + 10, (byte)2);
                b.position(p + 48).putShort((short)2).putShort((short)2);
            }
        }
        return b.array();
    }

    private static final class TestPress extends PressPdf {
        TestPress(byte[] profile) { super(profile, rgb()); }

        @Override protected int convert(int argb) { return 0xff000000; }

        @Override protected void pixels(int[] argb, OutputStream dest) throws IOException {
            for (int value : argb) dest.write(ByteBuffer.allocate(4).putInt(convert(value)).array());
        }

        @Override protected void jpeg(byte[] bytes, int w, int h, OutputStream dest) throws IOException {
            assertArrayEquals(jpegHeader(), bytes);
            for (int i = 0; i < w * h; i++) dest.write(new byte[]{1, 2, 3, 4});
        }
    }

    @Test void rejectsUnsupportedOrIncompleteOutputConditions() {
        assertDoesNotThrow(() -> new TestPress(printer(2)));
        assertDoesNotThrow(() -> new TestPress(printer(4)));
        assertThrows(IllegalArgumentException.class, () -> new TestPress(new byte[131]));
        assertThrows(IllegalArgumentException.class, () -> new TestPress(rgb()));
        // Version, tag offset, duplicate tag, missing tag, channels and B-curve alignment.
        for (int p : new int[]{9, 139, 144, 132, 256 + 3 * 80 + 8, 256 + 3 * 80 + 15}) {
            byte[] corrupt = printer(4);
            if (p == 144) System.arraycopy(corrupt, 132, corrupt, p, 4);
            else corrupt[p] = 0x41;
            assertThrows(IllegalArgumentException.class, () -> new TestPress(corrupt), "Offset " + p);
        }
        assertThrows(IllegalArgumentException.class, () -> new PressPdf.Settings("a", "b", 1, 2));
        assertThrows(IllegalArgumentException.class, () -> new PressPdf.Settings("", "b", 1, 1));
    }

    @Test void pressGeometryProfileAndGradientsUseTheDeclaredColorSpaces() throws IOException {
        var out = new ByteArrayOutputStream();
        byte[] source = printer(4);
        var press = new TestPress(source);
        source[0] = 1;
        var doc = press.x4(out, null, SETTINGS, LIMIT);
        Gradient axial = new Gradient(AXIS, List.of(new Stop(0, 0, 0, 0),
                new Stop(.25, 1, 0, 0), new Stop(1, 1, 1, 1)), true, false);
        Gradient radial = new Gradient(List.of(0., 0., 0., 1., 1., 2.),
                List.of(new Stop(0, 1, 1, 1, 0), new Stop(1, 0, 0, 0, 255)), false, true);
        doc.accept(new Sheet(c -> {
            c.shade(axial);
            c.shade(axial);
            c.shade(radial);
            c.path(p -> { p.move(0, 0); p.line(8, 9); }, false, 0xff000000, 0xffffffff,
                    DASH, 0x00ff0000, null);
        }));
        doc.finish();
        var pdf = new PdfFixture(out);
        assertTrue(pdf.data.startsWith("%PDF-1.6"));
        assertTrue(pdf.data.contains("/TrimBox [4 4 116 76] /BleedBox [3 3 117 77]"));
        assertTrue(pdf.data.contains("0 1 0 0 k\n1 0 0 0 K"));
        assertTrue(pdf.data.contains("/ShadingType 2 /ColorSpace [/ICCBased "));
        assertTrue(pdf.data.contains("/Extend [true false] /Function << /FunctionType 3"));
        assertTrue(pdf.data.contains("/Bounds [0.25 ] /Encode [0 1 0 1 ]"));
        assertTrue(pdf.data.contains("/ShadingType 3 /ColorSpace /DeviceCMYK"));
        assertTrue(pdf.data.contains("/C0 [0 0 0 0] /C1 [0 0 0 1]"));
        assertEquals(1, pdf.data.lines().filter(line -> line.contains("/N 3 /Length")).count());
        assertTrue(pdf.data.contains("pdfxid:GTS_PDFXVersion=\"PDF/X-4\""));
        assertTrue(pdf.data.contains("A&lt;&amp;&gt;"));
        assertFalse(pdf.data.contains("PDF/VT-1"));
        assertTrue(pdf.data.contains("/Trapped /False"));
        int intent = pdf.find("/Type /OutputIntent /S /GTS_PDFX");
        assertArrayEquals(printer(4), pdf.stream(reference(pdf.object(intent), "/DestOutputProfile ")));
    }

    private record Plates(Page.CmykProfile sourceProfile, int alpha) implements Page.ProcessImage {
        @Override public int pixelWidth() { return 2; }
        @Override public int pixelHeight() { return 1; }
        @Override public int pixel(int i) { return fail("No RGB preview required"); }
        @Override public int[] argb() { return fail("No RGB preview required"); }
        @Override public int ink(int i) { return i == 0 ? 0xdeadbeef : 0x000000ff; }
        @Override public int alpha(int i) { return i == 0 ? 255 : alpha; }
    }

    @Test void nativeInksAndConvertedImagesRemainSeparateFromCoverage() throws IOException {
        var out = new ByteArrayOutputStream();
        var press = new TestPress(printer(4));
        var doc = press.x4(out, null, SETTINGS, LIMIT);
        var image = new Plates(new Page.CmykProfile(printer(4)), 64);
        doc.accept(new Sheet(c -> {
            c.processPixels(image);
            c.processPixels(image);
            c.pixels(1, 1, new int[]{0xff00ffff});
            c.jpeg(new Object(), 2, 1, PdfFixture::jpegHeader);
        }));
        doc.finish();
        var pdf = new PdfFixture(out);
        int nativeImage = pdf.find("/DeviceCMYK /SMask");
        assertArrayEquals(new byte[]{-1,64}, pdf.stream(reference(pdf.object(nativeImage), "/SMask ")));
        assertArrayEquals(new byte[]{-34,-83,-66,-17,0,0,0,-1}, inflate(pdf.stream(nativeImage)));
        int converted = pdf.find("/Width 1 /Height 1 /BitsPerComponent 8 /ColorSpace /DeviceCMYK");
        assertArrayEquals(new byte[]{-1,0,0,0}, inflate(pdf.stream(converted)));
        int photo = pdf.find("/Width 2 /Height 1 /BitsPerComponent 8 /ColorSpace /DeviceCMYK /Filter");
        assertArrayEquals(new byte[]{1,2,3,4,1,2,3,4}, inflate(pdf.stream(photo)));
    }

    private static byte[] inflate(byte[] data) throws IOException {
        try (var in = new InflaterInputStream(new ByteArrayInputStream(data))) {
            return in.readAllBytes();
        }
    }

    @Test void mismatchesCannotSilentlyChangePrintingConditions() throws IOException {
        var press = new TestPress(printer(4));
        for (Page page : List.of(
                new Sheet(8, 80, c -> {}),
                new Sheet(c -> c.processPixels(new Plates(new Page.CmykProfile(printer(2)), 255))),
                new Sheet(c -> c.processPixels(new Plates(null, 256))),
                new Sheet(c -> c.shade(new Gradient(AXIS,
                        List.of(new Stop(0, 0, 0, 0), new Stop(1, 1, 1, 1, 0)), false, false))))) {
            var doc = press.x4(new ByteArrayOutputStream(), null, SETTINGS, LIMIT);
            assertThrows(IOException.class, () -> doc.accept(page));
            assertThrows(IllegalStateException.class, doc::finish);
        }
    }

    @Test void vtRecordsLinkPageRangesToRecipientsAndDocuments() throws IOException {
        var out = new ByteArrayOutputStream();
        var press = new TestPress(printer(2));
        var entry = new PdfRecord(1, 1, 2, Map.of("TEST_B", "B", "TEST_A", "A"));
        assertFalse(entry.toString().contains("TEST_"));
        var records = new ArrayList<>(List.of(entry, new PdfRecord(1, 3, 3, Map.of()),
                new PdfRecord(2, 4, 4, Map.of())));
        var doc = press.vt1(out, null, SETTINGS, LIMIT, records);
        records.clear();
        for (int i = 0; i < 4; i++) doc.accept(BLANK);
        doc.finish();
        var pdf = new PdfFixture(out);
        assertTrue(pdf.data.contains("pdfvtid:GTS_PDFVTVersion=\"PDF/VT-1\""));
        int root = reference(pdf.object(1), "/DPartRoot ");
        assertTrue(pdf.object(root).contains("/NodeNameList [/Job /Document /Recipient] /RecordLevel 2"));
        int job = reference(pdf.object(root), "/DPartRootNode ");
        int document = reference(pdf.object(job), "/DParts [[");
        int leaf = reference(pdf.object(document), "/DParts [[");
        String recipient = pdf.object(leaf);
        assertTrue(recipient.contains("/DPM << /TEST_A <FEFF0041> /TEST_B <FEFF0042>"));
        assertEquals(document, reference(recipient, "/Parent "));
        int start = reference(recipient, "/Start ");
        int end = reference(recipient, "/End ");
        assertNotEquals(start, end);
        assertTrue(pdf.object(2).contains("/Kids [" + start + " 0 R " + end + " 0 R "));
        assertEquals(leaf, reference(pdf.object(start), "/DPart "));
        assertEquals(leaf, reference(pdf.object(end), "/DPart "));
        int next = reference(pdf.object(document), "/DParts [[" + leaf + " 0 R ");
        assertFalse(pdf.object(next).contains("/End "));
        int second = reference(pdf.object(job), "/DParts [[" + document + " 0 R ");
        assertEquals(job, reference(pdf.object(second), "/Parent "));
    }

    @Test void invalidMetadataAndIncompletePartitionsFailClosed() throws IOException {
        assertThrows(IllegalArgumentException.class, () -> new PdfRecord(1, 1, 1, Map.of("Name", "A")));
        assertThrows(IllegalArgumentException.class, () -> new PdfRecord(1, 1, 1, Map.of("TEST_id", "A\nB")));
        assertThrows(IllegalArgumentException.class, () -> new PdfRecord(1, 2, 1, Map.of()));
        var press = new TestPress(printer(4));
        var out = new ByteArrayOutputStream();
        var first = new PdfRecord(1, 1, 1, Map.of());
        var third = new PdfRecord(1, 3, 3, Map.of());
        assertThrows(IllegalArgumentException.class, () -> press.vt1(out, null, SETTINGS, LIMIT, List.of()));
        assertThrows(IllegalArgumentException.class, () -> press.vt1(out, null, SETTINGS, LIMIT, List.of(first, third)));
        var missing = press.vt1(out, null, SETTINGS, LIMIT, List.of(new PdfRecord(1, 1, 2, Map.of())));
        missing.accept(BLANK);
        assertThrows(IOException.class, missing::finish);
        var extra = press.vt1(out, null, SETTINGS, LIMIT, List.of(first));
        extra.accept(BLANK);
        assertThrows(IOException.class, () -> extra.accept(BLANK));
    }
}
