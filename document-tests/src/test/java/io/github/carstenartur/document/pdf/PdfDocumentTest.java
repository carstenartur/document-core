// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import io.github.carstenartur.document.Page;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import static java.nio.charset.StandardCharsets.UTF_8;
import org.junit.jupiter.api.Test;
import static io.github.carstenartur.document.pdf.PdfFixture.*;
import static org.junit.jupiter.api.Assertions.*;

class PdfDocumentTest {
    private static final Page.Shape FIGURE = p -> {
        p.move(1, 2);
        p.line(5, 6);
        p.curve(7, 8, 9, 10, 11, 12);
        p.close();
    };

    @Test void pathsAndReusableFormsRespectPaintAndBudget() throws IOException {
        var out = new ByteArrayOutputStream();
        var doc = new PdfDocument(out, null);
        var key = new Object();
        doc.accept(new Sheet(c -> {
            c.save();
            c.clip(FIGURE, true);
            c.path(FIGURE, true, 0xffff0000, 0xff0000ff, DASH);
            c.restore();
            c.symbol(key, 1, FIGURE, false, 0xffff0000);
            c.symbol(key, 1, FIGURE, false, 0xff00ff00);
            c.symbol(new Object(), 100000, FIGURE, false, 0xff0000ff);
        }));
        doc.accept(new Sheet(c -> c.symbol(key, 1, FIGURE, false, 0xffff0000)));
        doc.finish();
        var pdf = new PdfFixture(out);
        int form = pdf.find("/Subtype /Form");
        assertTrue(pdf.object(form).contains("/BBox [0 1 12 13]"));
        assertEquals(1, pdf.data.lines().filter(line -> line.contains("/Subtype /Form")).count());
        assertEquals(2, pdf.data.lines().filter(line -> line.equals("/I" + form + " Do")).count());
        assertTrue(pdf.data.contains("W* n\n1 0 0 rg\n0 0 1 RG\n2.5 w\n1 J\n2 j\n4 M\n[3 1 ] 0.25 d"));
        assertTrue(pdf.data.contains("7 8 9 10 11 12 c\nh\nB*\nQ"));
        assertTrue(pdf.data.contains("0 1 0 rg\n1 2 m"));
        assertTrue(pdf.data.contains("0 0 1 rg\n1 2 m"));
    }

    @Test void outlineLinksResolveToPagesEvenForForwardReferences() throws IOException {
        var out = new ByteArrayOutputStream();
        var doc = new PdfDocument(out, null);
        assertThrows(IllegalArgumentException.class, () -> doc.bookmark(1, "Orphan", 1));
        for (String invalid : List.of(" ", "title\n", "x".repeat(257), "\ud800"))
            assertThrows(IllegalArgumentException.class, () -> doc.bookmark(0, invalid, 1));
        doc.bookmark(0, "A", 2);
        doc.bookmark(1, "Ä", 1);
        doc.bookmark(1, "B", 2);
        doc.bookmark(0, "C", 1);
        doc.accept(BLANK);
        doc.accept(BLANK);
        doc.finish();
        var pdf = new PdfFixture(out);
        int page1 = reference(pdf.object(2), "/Kids [");
        int page2 = reference(pdf.object(2), "/Kids [" + page1 + " 0 R ");
        int root = reference(pdf.object(1), "/Outlines ");
        int a = reference(pdf.object(root), "/First ");
        int c = reference(pdf.object(root), "/Last ");
        assertTrue(pdf.object(root).contains("/Count 4 "));
        assertTrue(pdf.object(a).contains("/Count 2 /Dest [" + page2 + " 0 R /Fit]"));
        assertEquals(c, reference(pdf.object(a), "/Next "));
        assertEquals(a, reference(pdf.object(c), "/Prev "));
        int child = reference(pdf.object(a), "/First ");
        assertEquals(a, reference(pdf.object(child), "/Parent "));
        assertTrue(pdf.object(child).contains("/Title <FEFF00C4>"));
        assertTrue(pdf.object(child).contains("/Dest [" + page1 + " 0 R /Fit]"));
        assertThrows(IllegalStateException.class, () -> doc.bookmark(0, "D", 1));
        var dangling = new PdfDocument(new ByteArrayOutputStream(), null);
        dangling.bookmark(0, "A", 2);
        dangling.accept(BLANK);
        assertThrows(IllegalArgumentException.class, dangling::finish);
    }

    @Test void archiveOwnsProfileAndIdAndEscapesMetadata() throws IOException {
        var out = new ByteArrayOutputStream();
        byte[] profile = rgb();
        byte[] id = new byte[16];
        var doc = new PdfDocument(out, null, profile, id, 10000, "A<&>\rCafé");
        assertFalse(doc.capabilities().interpolation());
        profile[0] = id[0] = 9;
        doc.accept(BLANK);
        doc.finish();
        var pdf = new PdfFixture(out);
        int metadata = reference(pdf.object(1), "/Metadata ");
        String xmp = new String(pdf.stream(metadata), UTF_8);
        assertTrue(xmp.contains("pdfaid:part=\"2\" pdfaid:conformance=\"B\""));
        assertTrue(xmp.contains("A&lt;&amp;&gt;&#13;Café"));
        int intent = reference(pdf.object(1), "/OutputIntents [");
        assertTrue(pdf.object(intent).contains("/S /GTS_PDFA1"));
        assertArrayEquals(rgb(), pdf.stream(reference(pdf.object(intent), "/DestOutputProfile ")));
        assertTrue(pdf.data.contains("/ID [" + ("<" + "0".repeat(32) + ">").repeat(2) + "]"));
        assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, null, profile, id, 10000));
        assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, null, rgb(), new byte[8], 10000));
        assertThrows(IllegalArgumentException.class, () -> new PdfDocument(out, null, null, null, 10000, "bad\u0001"));
        var archive = new PdfDocument(out, null, rgb(), id, 10000);
        assertThrows(IOException.class, () -> archive.accept(new Sheet(c -> c.pixels(1, 1, new int[1], true))));
    }

    @Test void rawObjectsEnforceBudgetsAndCrossReferenceIntegrity() throws IOException {
        var out = new ByteArrayOutputStream();
        var objects = new PdfObjects(out, null, null, 1024, 3, true);
        var temporary = new ByteArrayOutputStream();
        var buffer = objects.streamBuffer(temporary);
        buffer.write('A');
        buffer.write(new byte[1024 - (int)objects.count() - 1]);
        assertThrows(IllegalArgumentException.class, () -> buffer.write('B'));
        assertEquals(1024, temporary.size() + out.size());
        int page = objects.reserve();
        assertThrows(IllegalArgumentException.class, objects::reserve);
        assertThrows(IllegalStateException.class, () -> objects.page(page));
        objects.object(page, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 1 1] >>");
        assertThrows(IllegalStateException.class, () -> objects.object(page, "<< >>"));
        objects.page(page);
        objects.finish(PdfObjects.Duplex.DuplexFlipLongEdge);
        assertEquals(out.size(), objects.count());
        var pdf = new PdfFixture(out);
        assertTrue(pdf.data.startsWith("%PDF-1.4"));
        assertTrue(pdf.object(1).contains("/Version /1.7 /ViewerPreferences << /Duplex /DuplexFlipLongEdge"));
        assertThrows(IllegalStateException.class, objects::reserve);
        assertThrows(IllegalStateException.class, () -> objects.finish(null));
    }

    @Test void invalidOperationsPreventPartialPageDelivery() throws IOException {
        for (Draw broken : List.<Draw>of(Page.Canvas::restore, Page.Canvas::save,
                c -> { for (int i = 0; i < 29; i++) c.save(); },
                c -> c.transform(0, 0, 0, 0, Double.NaN, 0),
                c -> c.path(FIGURE, false, 0x7f000000, null, null))) {
            var out = new ByteArrayOutputStream();
            var doc = new PdfDocument(out, null);
            assertThrows(IllegalArgumentException.class, () -> doc.accept(new Sheet(broken)));
            assertThrows(IllegalStateException.class, () -> doc.accept(BLANK));
            assertThrows(IllegalStateException.class, doc::finish);
            assertFalse(out.toString(UTF_8).contains("%%EOF"));
        }
    }

    @Test void jpegPayloadIsReusedAndRasterMaskIsIndependentOfRgb() throws IOException {
        var out = new ByteArrayOutputStream();
        var doc = new PdfDocument(out, null);
        byte[] payload = jpegHeader();
        var key = new Object();
        doc.accept(new Sheet(c -> {
            c.jpeg(key, 2, 1, () -> payload);
            c.jpeg(key, 2, 1, () -> fail("JPEG was already read"));
            c.pixels(2, 1, new int[]{0xff010203, 0x40040506}, true);
        }));
        doc.finish();
        var pdf = new PdfFixture(out);
        assertArrayEquals(payload, pdf.stream(pdf.find("/Filter /DCTDecode")));
        int rgb = pdf.find("/DeviceRGB /SMask");
        assertTrue(pdf.object(rgb).contains("/Interpolate true"));
        assertArrayEquals(new byte[]{1,2,3,4,5,6}, pdf.stream(rgb));
        assertArrayEquals(new byte[]{-1,64}, pdf.stream(reference(pdf.object(rgb), "/SMask ")));
        for (byte[] invalid : List.of(new byte[3], payload)) {
            var rejected = new PdfDocument(out, null);
            assertThrows(IOException.class, () -> rejected.accept(new Sheet(c -> c.jpeg(key, 1, 1, () -> invalid))));
        }
    }
}
