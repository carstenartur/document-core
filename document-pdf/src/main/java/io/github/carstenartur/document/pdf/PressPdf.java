// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static io.github.carstenartur.document.pdf.PdfDocument.num;

/**
 * Experimental PDF/X-4 print exchange for a trusted CMYK printing condition.
 * The desktop CmykPress adapter supplies the device transform. Keep the stream
 * private until finish succeeds and a production preflight accepts the result.
 */
public abstract class PressPdf {
    /** All distances in points. The media already contains any bleed artwork. */
    public record Settings(String title, String condition, double trimInset, double bleed) {
        public Settings {
            checkText(title);
            checkText(condition);
            if (!(trimInset >= 0 && trimInset <= 7200 && bleed >= 0 && bleed <= trimInset))
                throw new IllegalArgumentException("Expected 0 <= bleed <= trim inset <= 7200 pt");
        }

        String geometry(double width, double height) throws IOException {
            if (Math.min(width, height) - 2 * trimInset < 1)
                throw new IOException("Trimmed page must be at least one point in each dimension");
            return " /TrimBox " + box(width, height, trimInset)
                    + " /BleedBox " + box(width, height, trimInset - bleed)
                    + " /Group << /Type /Group /S /Transparency /CS /DeviceCMYK >>";
        }

        private static String box(double w, double h, double inset) {
            return "[" + num(inset) + " " + num(inset) + " " + num(w - inset) + " " + num(h - inset) + "]";
        }
    }

    private final byte[] profile;
    private final byte[] rgb;

    /** Supply verified, embeddable output and source profiles matching the actual transform. */
    protected PressPdf(byte[] cmyk, byte[] srgb) {
        this(new Profiles(cmyk, srgb));
    }

    private PressPdf(Profiles profiles) {
        profile = profiles.output;
        rgb = profiles.source;
    }

    // Validate the private copies before invoking the superclass constructor.
    private static final class Profiles {
        final byte[] output;
        final byte[] source;

        Profiles(byte[] cmyk, byte[] srgb) {
            if (cmyk.length > 16_777_216 || srgb.length > 16_777_216)
                throw new IllegalArgumentException("ICC profile too large");
            output = cmyk.clone();
            source = srgb.clone();
            checkVersion(output);
            OutputProfile.check(output);
            checkVersion(source);
        }
    }

    // ISO 15930-7:2010, 6.4.2 and 6.4.3. Apply the same ceiling to ICCBased shadings.
    private static void checkVersion(byte[] profile) {
        if (profile.length < 132 || !((profile[8] == 2 && (profile[9]&255) <= 0x40)
                || (profile[8] == 4 && (profile[9]&255) <= 0x20)))
            throw new IllegalArgumentException("Expected ICC v2 through 2.4 or v4 through 4.2");
    }

    /** Return a packed 8-bit CMYK quadruplet for opaque sRGB input. */
    protected abstract int convert(int argb);

    /** Write exactly four CMYK bytes per input pixel, without closing the destination. */
    protected abstract void pixels(int[] argb, OutputStream dest) throws IOException;

    /** Decode an sRGB or grayscale JPEG of the requested size and write four CMYK bytes per pixel. */
    protected abstract void jpeg(byte[] bytes, int w, int h, OutputStream dest) throws IOException;

    public final PdfDocument x4(OutputStream out, byte[] font, Settings settings, long limit)
            throws IOException {
        return new PdfDocument(out, font, new Job(this, settings, null), limit);
    }

    /** Single-file PDF/VT-1. Records must partition the output pages in order. */
    public final PdfDocument vt1(OutputStream out, byte[] font, Settings settings, long limit,
                                 List<PdfRecord> records) throws IOException {
        return new PdfDocument(out, font, new Job(this, settings, new PdfParts(records)), limit);
    }

    static void checkText(String text) {
        if (text.isBlank() || text.length() > 1024 || text.codePoints().anyMatch(c ->
                Character.isISOControl(c) || c >= 0xd800 && c <= 0xdfff || c == 0xfffe || c == 0xffff))
            throw new IllegalArgumentException("Expected 1..1024 printable characters");
    }

    static String string(String text) {
        return "<FEFF" + PdfObjects.hex(text.getBytes(StandardCharsets.UTF_16BE)) + ">";
    }

    /** Per-writer identity and resource references, even if a transform is reused. */
    static final class Job {
        final PressPdf colors;
        final Settings settings;
        final UUID id = UUID.randomUUID();
        final String fileId = id.toString().replace("-", "");
        final byte[] metadata;
        final PdfParts parts;
        private int rgbId;
        private io.github.carstenartur.document.Page.CmykProfile checked;

        void requireMatchingProfile(io.github.carstenartur.document.Page.CmykProfile source) throws IOException {
            if (source == null || checked == source) return;
            if (!source.matches(colors.profile))
                throw new IOException("CMYK source and output profiles differ. Preserving plates requires the same printing condition");
            checked = source;
        }

        Job(PressPdf colors, Settings settings, PdfParts parts) {
            this.parts = parts;
            this.colors = colors;
            this.settings = Objects.requireNonNull(settings);
            metadata = xmp();
        }

        // ISO 15930-7:2010 clauses 6.10 and 6.11. Info mirrors only pdf:Trapped.
        byte[] xmp() {
            String date = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
            String title = settings.title().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            String vt = parts == null ? "" : """
                        <rdf:Description rdf:about="" xmlns:pdfvtid="http://www.npes.org/pdfvt/ns/id/"
                            pdfvtid:GTS_PDFVTVersion="PDF/VT-1" pdfvtid:GTS_PDFVTModDate="%s"/>
                    """.replace("%s",date);
            return ("""
                    <?xpacket begin="\uFEFF" id="W5M0MpCehiHzreSzNTczkc9d"?>
                    <x:xmpmeta xmlns:x="adobe:ns:meta/">
                      <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                        <rdf:Description rdf:about="" xmlns:dc="http://purl.org/dc/elements/1.1/"
                            xmlns:pdfxid="http://www.npes.org/pdfx/ns/id/" pdfxid:GTS_PDFXVersion="PDF/X-4"
                            xmlns:pdf="http://ns.adobe.com/pdf/1.3/" pdf:Trapped="False" pdf:Producer="Document Core"
                            xmlns:xmp="http://ns.adobe.com/xap/1.0/" xmp:CreatorTool="Document Core"
                            xmp:CreateDate="%1$s" xmp:ModifyDate="%1$s" xmp:MetadataDate="%1$s"
                            xmlns:xmpMM="http://ns.adobe.com/xap/1.0/mm/" xmpMM:DocumentID="uuid:%2$s"
                            xmpMM:VersionID="1" xmpMM:RenditionClass="default">
                          <dc:title><rdf:Alt><rdf:li xml:lang="x-default">%3$s</rdf:li></rdf:Alt></dc:title>
                        </rdf:Description>
                      %4$s</rdf:RDF>
                    </x:xmpmeta>
                    <?xpacket end="w"?>
                    """).replace("%1$s",date).replace("%2$s",id.toString()).replace("%4$s",vt)
                    .replace("%3$s",title).getBytes(StandardCharsets.UTF_8);
        }

        // Interpolate gradients in the declared source space. Converting just the
        // endpoints to CMYK would change all intermediate colors.
        String gradientSpace(PdfDocument doc) throws IOException {
            if (rgbId == 0) rgbId = doc.stream("/N 3", colors.rgb);
            return "[/ICCBased " + rgbId + " 0 R]";
        }

        String catalog(PdfObjects doc) throws IOException {
            int profileId = doc.stream("/N 4", colors.profile);
            int intentId = doc.reserve();
            String condition = string(settings.condition());
            doc.object(intentId, "<< /Type /OutputIntent /S /GTS_PDFX /OutputConditionIdentifier "
                    + condition + " /OutputCondition " + condition + " /Info " + condition
                    + " /DestOutputProfile " + profileId + " 0 R >>");
            return " /OutputIntents [" + intentId + " 0 R]";
        }
    }
}
