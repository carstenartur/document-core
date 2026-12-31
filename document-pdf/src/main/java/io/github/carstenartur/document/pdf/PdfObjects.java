package io.github.carstenartur.document.pdf;

// Adapted from JavaPostScript PdfRenderer and PdfArchive, MIT, Copyright (c) 2026 Carsten Hammer.
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Shared streaming PDF object writer. The embedding adapter owns the stream,
 * validates page content and supplies trusted sRGB data for archival output.
 * Discard all output after a failed write. */
public final class PdfObjects {
    static final int MAX_DESCRIPTION_CHARS = 1_048_576;
    private final int maxObjects;
    private final byte[] archive;
    private final byte[] xmp;
    private final String fileId;
    private final PressPdf.Job press;

    public PdfObjects(OutputStream output, byte[] profile, byte[] id, long limit,
                      int maxObjects, boolean legacy) throws IOException {
        this(output, profile, id, limit, maxObjects, legacy, null);
    }

    PdfObjects(OutputStream output, byte[] profile, byte[] id, long limit,
               int maxObjects, boolean legacy, String description) throws IOException {
        this(output, profile, id, limit, maxObjects, legacy, description, null);
    }

    PdfObjects(OutputStream output, byte[] profile, byte[] id, long limit,
               int maxObjects, boolean legacy, String description, PressPdf.Job press) throws IOException {
        this.press = press;
        this.maxObjects = maxObjects;
        if (limit < 1 || limit > 9999999999L)
            throw new IllegalArgumentException("Invalid PDF size limit");
        if (profile != null
                && (profile.length < 132
                        || profile.length > 16777216
                        || id == null
                        || id.length != 16
                        || !tag(profile, 36, "acsp")
                        || !tag(profile, 16, "RGB ")
                        || !tag(profile, 12, "mntr")
                        || (profile[8] != 2 && profile[8] != 4)
                        || length(profile) != profile.length))
            throw new IllegalArgumentException(
                    "Expected trusted sRGB display profile and 16-byte ID");
        xmp = press != null ? press.metadata : profile == null && description == null ? null : metadata(profile != null, description);
        archive = profile == null ? null : profile.clone();
        fileId = press != null ? press.fileId : profile == null ? "" : hex(id);
        out = new Limited(output, limit);
        offsets.add(0L);
        reserve();
        reserve();
        out.ascii(press != null ? "%PDF-1.6\n%" : legacy && archive == null ? "%PDF-1.4\n%" : "%PDF-1.7\n%");
        out.write(new byte[] {(byte) 0xe2, (byte) 0xe3, (byte) 0xcf, (byte) 0xd3, 10});
    }

    private static int length(byte[] p) {
        return (p[0] & 255) << 24 | (p[1] & 255) << 16 | (p[2] & 255) << 8 | (p[3] & 255);
    }

    private static boolean tag(byte[] p, int i, String s) {
        return s.equals(new String(p, i, 4, StandardCharsets.US_ASCII));
    }

    static String hex(byte[] data) {
        String digits = "0123456789ABCDEF";
        var s = new StringBuilder();
        for (byte b : data) s.append(digits.charAt((b & 255) >> 4)).append(digits.charAt(b & 15));
        return s.toString();
    }

    /** Byte budget shared by the PDF writer and its caller-owned stream encoders. */
    public static final class Limited extends OutputStream {
        final OutputStream target;
        final long limit;
        long count;

        private Limited(OutputStream target, long limit) {
            this.target = Objects.requireNonNull(target);
            this.limit = limit;
        }

        private void space(int n) {
            if (n < 0 || n > limit - count)
                throw new IllegalArgumentException("limitcheck: PDF output bytes");
        }

        @Override
        public void write(int b) throws IOException {
            space(1);
            target.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            Objects.checkFromIndexSize(off, len, b.length);
            space(len);
            target.write(b, off, len);
            count += len;
        }

        public void ascii(String value) throws IOException {
            write(value.getBytes(StandardCharsets.US_ASCII));
        }

        @Override
        public void flush() throws IOException {
            target.flush();
        }
    }

    private final Limited out;
    private final ArrayList<Long> offsets = new ArrayList<>();
    private final ArrayList<Integer> pages = new ArrayList<>();
    private PdfOutline outline;
    private boolean finished;

    public int reserve() {
        if (finished) throw new IllegalStateException("PDF finished");
        if (offsets.size() > maxObjects)
            throw new IllegalArgumentException("limitcheck: PDF objects");
        offsets.add(-1L);
        return offsets.size() - 1;
    }

    private void start(int id) throws IOException {
        if (offsets.get(id) != -1) throw new IllegalStateException("duplicate PDF object");
        if (finished) throw new IllegalStateException("PDF finished");
        offsets.set(id, out.count);
        out.ascii(id + " 0 obj\n");
    }

    private void end() throws IOException {
        out.ascii("\nendobj\n");
    }

    public void object(int id, String body) throws IOException {
        start(id);
        out.ascii(body);
        end();
    }

    public int stream(String dict, byte[] data) throws IOException {
        int id = reserve();
        start(id);
        out.ascii("<< " + dict + " /Length " + data.length + " >>\nstream\n");
        out.write(data);
        out.ascii("\nendstream");
        end();
        return id;
    }

    @FunctionalInterface interface Writer { void write(OutputStream stream) throws IOException; }

    int stream(String dict,Writer writer) throws IOException {
        int id=reserve(),size=reserve();
        start(id);
        out.ascii("<< "+dict+" /Length "+size+" 0 R >>\nstream\n");
        long offset=out.count;
        writer.write(out);
        long bytes=out.count-offset;
        out.ascii("\nendstream");
        end();
        object(size,Long.toString(bytes));
        return id;
    }

    /** Bound a temporary stream to the bytes still available in this document. */
    public Limited streamBuffer(ByteArrayOutputStream data) {
        return new Limited(data, out.limit - out.count);
    }

    public long count() { return out.count; }
    public boolean hasPages() { return !pages.isEmpty(); }
    void bookmark(int depth, String title, int page) {
        if (outline == null) outline = new PdfOutline();
        outline.add(depth, title, page);
    }

    public void page(int id) {
        if (finished || id < 3 || id >= offsets.size() || offsets.get(id) < 0)
            throw new IllegalStateException("Invalid PDF page");
        pages.add(id);
    }

    public enum Duplex { Simplex, DuplexFlipLongEdge, DuplexFlipShortEdge }

    private static byte[] metadata(boolean archival, String description) {
        var packet = new StringBuilder("""
        <?xpacket begin="\uFEFF" id="W5M0MpCehiHzreSzNTczkc9d"?>
        <x:xmpmeta xmlns:x="adobe:ns:meta/">
          <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
        """);
        if (archival) packet.append("""
            <rdf:Description rdf:about="" xmlns:pdfaid="http://www.aiim.org/pdfa/ns/id/"
              pdfaid:part="2" pdfaid:conformance="B"/>
        """);
        if (description != null) {
            if (description.length() > MAX_DESCRIPTION_CHARS)
                throw new IllegalArgumentException("PDF description too long");
            packet.append("    <rdf:Description rdf:about=\"\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">")
                  .append("<dc:description><rdf:Alt><rdf:li xml:lang=\"x-default\">");
            for (int i = 0; i < description.length(); ) {
                int c = description.codePointAt(i);
                i += Character.charCount(c);
                switch (c) {
                    case '&' -> packet.append("&amp;");
                    case '<' -> packet.append("&lt;");
                    case '>' -> packet.append("&gt;");
                    case '\r' -> packet.append("&#13;");
                    default -> {
                        if ((c < 32 && c != '\n' && c != '\t') || (c >= 0xd800 && c <= 0xdfff)
                                || c == 0xfffe || c == 0xffff)
                            throw new IllegalArgumentException("Invalid XML character in PDF description");
                        packet.appendCodePoint(c);
                    }
                }
            }
            packet.append("</rdf:li></rdf:Alt></dc:description></rdf:Description>\n");
        }
        return packet.append("""
          </rdf:RDF>
        </x:xmpmeta>
        <?xpacket end="w"?>
        """).toString().getBytes(StandardCharsets.UTF_8);
    }

    public void finish(Duplex duplex) throws IOException {
        if (finished) throw new IllegalStateException("PDF finished");
        if (pages.isEmpty()) throw new IllegalStateException("PDF without pages");
        try {
            writeTrailer(duplex);
        } finally { finished = true; }
    }

    private void writeTrailer(Duplex duplex) throws IOException {
        var kids = new StringBuilder();
        for (int id : pages) kids.append(id).append(" 0 R ");
        object(2, "<< /Type /Pages /Count " + pages.size() + " /Kids [" + kids + "] >>");
        String catalog = "";
        if (xmp != null) {
            int metadata = stream("/Type /Metadata /Subtype /XML", xmp);
            catalog = " /Metadata " + metadata + " 0 R";
        }
        if (archive != null) {
            int profile = stream("/N 3", archive);
            int intent = reserve();
            object(
                    intent,
                    "<< /Type /OutputIntent /S /GTS_PDFA1 /OutputConditionIdentifier (sRGB)"
                        + " /DestOutputProfile "
                            + profile
                            + " 0 R >>");
            catalog += " /OutputIntents [" + intent + " 0 R]";
        }
        String info = "";
        if (press != null) {
            // Mirror the XMP trapping state for readers consulting only the optional Info dictionary.
            int id = reserve();
            object(id, "<< /Trapped /False >>");
            info = " /Info " + id + " 0 R";
            catalog += press.catalog(this);
            if (press.parts != null) catalog += press.parts.catalog(this, pages);
        }
        if (duplex != null)
            catalog += (archive == null ? " /Version /1.7" : "")
                    + " /ViewerPreferences << /Duplex /" + duplex + " >>";
        if (outline != null) catalog += outline.write(this, pages);
        object(1, "<< /Type /Catalog /Pages 2 0 R" + catalog + " >>");
        long xref = out.count;
        out.ascii("xref\n0 " + offsets.size() + "\n0000000000 65535 f \n");
        for (int i = 1; i < offsets.size(); i++) {
            long offset = offsets.get(i);
            if (offset < 0) throw new IllegalStateException("missing PDF object");
            out.ascii(Long.toString(10000000000L + offset).substring(1) + " 00000 n " + "\n");
        }
        out.ascii(
                "trailer\n<< /Size "
                        + offsets.size()
                        + " /Root 1 0 R" + info
                        + (fileId.isEmpty() ? "" : " /ID [<" + fileId + "><" + fileId + ">]")
                        + " >>\nstartxref\n"
                        + xref
                        + "\n%%EOF\n");
        out.flush();
    }
}
