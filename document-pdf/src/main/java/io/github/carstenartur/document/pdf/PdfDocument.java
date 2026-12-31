package io.github.carstenartur.document.pdf;

// Adapted from JavaPostScript PdfRenderer and PdfArchive, MIT, Copyright (c) 2026 Carsten Hammer.
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.DocumentJob;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Streaming PDF 1.7 output. Discard partial output on failure. The caller owns the stream. */
public final class PdfDocument implements DocumentJob.Target {
    private static final int MAX_OBJECTS = 500000;
    /** Maximum length of the optional XMP description, in UTF-16 code units. */
    public static final int MAX_DESCRIPTION_CHARS = PdfObjects.MAX_DESCRIPTION_CHARS;
    private final PdfObjects objects;
    final boolean archival;
    final PressPdf.Job press;
    private boolean finished;
    private final PdfFont font;
    private final IdentityHashMap<Object, Integer> photos = new IdentityHashMap<>();
    private record Symbol(int id, int fill, Integer cmyk) {}
    private final IdentityHashMap<Object, Symbol> symbols = new IdentityHashMap<>();
    private int symbolCost;
    private boolean failed;
    private int fontId;

    public PdfDocument(OutputStream output, byte[] fontData) throws IOException {
        this(output, fontData, null, null, 128L << 20);
    }

    /**
     * The host supplies a trusted embeddable TrueType font and (for PDF/A-2b) a verified sRGB
     * profile and new 16-byte ID.
     */
    public PdfDocument(OutputStream output, byte[] fontData, byte[] profile, byte[] id, long limit)
            throws IOException {
        this(output, fontData, profile, id, limit, null);
    }

    /**
     * Optionally include a document-level XMP description. Supply plain text suitable
     * for XML 1.0, or null to omit the description. This text is visible to recipients.
     */
    public PdfDocument(OutputStream output, byte[] fontData, byte[] profile, byte[] id, long limit,
                       String description) throws IOException {
        font = fontData == null ? null : new PdfFont(fontData);
        archival = profile != null;
        press = null;
        objects = new PdfObjects(output, profile, id, limit, MAX_OBJECTS, false, description);
    }

    PdfDocument(OutputStream output, byte[] fontData, PressPdf.Job press, long limit) throws IOException {
        font = fontData == null ? null : new PdfFont(fontData);
        archival = false;
        this.press = press;
        objects = new PdfObjects(output, null, null, limit, MAX_OBJECTS, false, null, press);
    }

    int reserve() { return objects.reserve(); }
    int stream(String dict, byte[] data) throws IOException { return objects.stream(dict, data); }
    void object(int id, String body) throws IOException { objects.object(id, body); }

    /**
     * Add an initially open, local bookmark in preorder before finishing the PDF.
     * The destination can refer to an output page yet to be written. Its existence
     * is checked at finish. Titles are visible to recipients.
     *
     * @param depth zero for a top-level entry, up to 65, without skipped levels
     * @param title nonblank Unicode text without control characters, up to 256 UTF-16
     *              units per entry and 4,194,304 units across up to 100,000 entries
     * @param page one-based page number in the output PDF
     */
    public void bookmark(int depth, String title, int page) {
        if (finished || failed) throw new IllegalStateException("Closed or failed PDF");
        objects.bookmark(depth, title, page);
    }

    static String num(double x) {
        if (!Double.isFinite(x) || Math.abs(x) > 100000000)
            throw new IllegalArgumentException("PDF coordinate out of range");
        long n = Math.round(Math.abs(x) * 1000000);
        String sign = x < 0 && n != 0 ? "-" : "";
        if (n % 1000000 == 0) return sign + (n / 1000000);
        String fraction = Long.toString(1000000 + n % 1000000);
        int end = 7;
        while (fraction.charAt(end - 1) == '0') end--;
        return sign + (n / 1000000) + "." + fraction.substring(1, end);
    }

    @Override
    public void accept(Page page) throws IOException {
        if (finished || failed) throw new IllegalStateException("Closed or failed PDF");
        failed = true;
        double w = page.width(), h = page.height();
        if (!(w >= 1 && h >= 1 && w <= 14400 && h <= 14400))
            throw new IOException("PDF page outside 1..14400 pt");
        String extras = press == null ? "" : press.settings.geometry(w, h);
        if (press != null && press.parts != null) extras += press.parts.page(objects);
        var c = new PdfCanvas(this);
        c.transform(1, 0, 0, -1, 0, h);
        page.replay(c);
        int content = stream("", c.content());
        int pageId = reserve();
        object(
                pageId,
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 "
                        + num(w)
                        + " "
                        + num(h)
                        + "]" + extras + " /Resources << "
                        + c.resources()
                        + " >> /Contents "
                        + content
                        + " 0 R >>");
        objects.page(pageId);
        failed = false;
    }

    int symbol(Object key, int cost, Page.Shape shape, boolean evenOdd, int fill, Integer cmyk)
            throws IOException {
        Symbol old = symbols.get(key);
        if (old != null) return old.fill == fill && Objects.equals(old.cmyk,cmyk) ? old.id : 0;
        if (cost < 1 || cost > 100000 - symbolCost || symbols.size() >= 2048) return 0;
        var form = new PdfCanvas(this);
        form.path(shape, evenOdd, fill, null, null, cmyk, null);
        int id =
                stream(
                        "/Type /XObject /Subtype /Form /Resources << >> /BBox " + form.bounds(),
                        form.content());
        symbols.put(key, new Symbol(id,fill,cmyk));
        symbolCost += cost;
        return id;
    }

    int cmykImage(String dict, PdfObjects.Writer writer) throws IOException {
        return objects.stream(dict + " /Filter /FlateDecode", target -> {
            try (var compressed = new java.util.zip.DeflaterOutputStream(target)) {
                writer.write(compressed);
            }
        });
    }

    int photo(Object key, int w, int h, java.util.function.Supplier<byte[]> source)
            throws IOException {
        Integer old = photos.get(key);
        if (old != null) return old;
        byte[] bytes = source.get();
        int channels = jpegChannels(bytes, w, h);
        String dict = "/Type /XObject /Subtype /Image /Width " + w + " /Height " + h
                + " /BitsPerComponent 8 /ColorSpace ";
        int id = press == null
                ? stream(dict + (channels == 1 ? "/DeviceGray" : "/DeviceRGB") + " /Filter /DCTDecode", bytes)
                : cmykImage(dict + "/DeviceCMYK", dest -> press.colors.jpeg(bytes, w, h, dest));
        if (photos.size() < 256) photos.put(key, id);
        return id;
    }

    private static int jpegChannels(byte[] b, int w, int h) throws IOException {
        if (b.length < 4 || b[0] != -1 || b[1] != (byte) 0xd8)
            throw new IOException("JPEG signature");
        for (int p = 2; p < b.length - 3; ) {
            if (b[p++] != -1) break;
            while (p < b.length && b[p] == -1) p++;
            if (p > b.length - 3) break;
            int marker = b[p++] & 255;
            int len = (b[p] & 255) * 256 + (b[p + 1] & 255);
            if (len < 2 || len > b.length - p || marker == 218) break;
            if (marker >= 192 && marker <= 194 && len >= 8 && b[p + 2] == 8) {
                int n = b[p + 7] & 255;
                if ((n == 1 || n == 3)
                        && len == 8 + 3 * n
                        && h == (b[p + 3] & 255) * 256 + (b[p + 4] & 255)
                        && w == (b[p + 5] & 255) * 256 + (b[p + 6] & 255)) return n;
                break;
            }
            p += len;
        }
        throw new IOException("Unsupported JPEG or mismatched dimensions");
    }

    int fontId() throws IOException {
        if (font == null) throw new IOException("Text requires an embeddable TrueType font");
        if (fontId == 0) fontId = reserve();
        return fontId;
    }

    String encode(String text) throws IOException {
        return font.encode(text);
    }

    @Override public DocumentJob.Capabilities capabilities() {
        return new DocumentJob.Capabilities(font != null, true, !archival, true, false);
    }

    @Override public void abort() {
        failed = true;
        photos.clear();
        symbols.clear();
    }

    @Override public void finish() throws IOException {
        if (finished || failed) throw new IllegalStateException("PDF finished");
        if (!objects.hasPages()) throw new IllegalStateException("PDF without pages");
        finished = true;
        if (fontId != 0) font.write(this, fontId);
        objects.finish(null);
    }
}
