package io.github.carstenartur.document.pdf;

import io.github.carstenartur.document.font.UnicodeCmap;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Host-supplied static TrueType. One CID per Unicode scalar, even for shared glyphs. */
final class PdfFont {
    private final byte[] data;
    private final int head, hhea, metrics, units, count, glyphs;
    private final UnicodeCmap map;
    private final String name;
    private final Map<Integer, Integer> codes = new LinkedHashMap<>();

    private int u(int i) {
        if (i < 0 || i > data.length - 2) throw new IllegalArgumentException("Invalid font offset");
        return (data[i] & 255) * 256 + (data[i + 1] & 255);
    }

    private int word(int i) {
        return u(i) * 65536 + u(i + 2);
    }

    private int table(String name) { return table(name,false); }

    private int table(String name, boolean end) {
        for (int i = 12; i < 12 + 16 * u(4); i += 16) {
            if (name.equals(new String(data, i, 4, StandardCharsets.US_ASCII))) {
                int pos = word(i + 8), length = word(i + 12);
                if (pos < 0 || length < 0 || pos > data.length - length)
                    throw new IllegalArgumentException("Invalid font table");
                return end ? pos+length : pos;
            }
        }
        throw new IllegalArgumentException("Missing TrueType table " + name);
    }

    PdfFont(byte[] bytes) {
        if (bytes.length > 16777216) throw new IllegalArgumentException("Font too large");
        data = bytes.clone();
        if (word(0) != 65536) throw new IllegalArgumentException("Expected static TrueType");
        table("glyf");
        table("loca");
        if ((u(table("OS/2") + 8) & 0x202) != 0)
            throw new IllegalArgumentException("Embedding restricted");
        head = table("head");
        hhea = table("hhea");
        metrics = table("hmtx");
        units = u(head + 18);
        count = u(hhea + 34);
        glyphs = u(table("maxp") + 4);
        if (units < 16 || count < 1 || count > glyphs)
            throw new IllegalArgumentException("Invalid font metrics");
        map = new UnicodeCmap(java.util.Arrays.copyOfRange(data, table("cmap"), table("cmap",true)));
        int names = table("name");
        String ps = "";
        for (int i = names + 6; i < names + 6 + 12 * u(names + 2); i += 12) {
            if (u(i + 6) != 6 || u(i) != 3) continue;
            int start = names + u(names + 4) + u(i + 10);
            StringBuilder b = new StringBuilder();
            for (int j = 0; j < u(i + 8); j += 2) b.append((char) u(start + j));
            ps = b.toString();
            break;
        }
        if (!ps.matches("[A-Za-z0-9._+-]{1,63}"))
            throw new IllegalArgumentException("Invalid PostScript font name");
        name = "/" + ps;
    }

    private int glyph(int cp) throws IOException {
        int g = map.glyph(cp);
        if (g <= 0 || g >= glyphs) throw new IOException("Font lacks U+" + Integer.toHexString(cp));
        return g;
    }

    private static String hex(int i) {
        return Integer.toHexString(65536 + i).substring(1);
    }

    String encode(String text) throws IOException {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            Integer id = codes.get(cp);
            if (id == null) {
                glyph(cp);
                if (codes.size() >= 65534) throw new IOException("CID limit");
                id = codes.size() + 1;
                codes.put(cp, id);
            }
            s.append(hex(id));
        }
        return s.toString();
    }

    private long metric(int offset) {
        return Math.round((short) u(offset) * 1000.0 / units);
    }

    void write(PdfDocument doc, int id) throws IOException {
        var cmap =
                new StringBuilder(
                        "/CIDInit /ProcSet findresource begin\n"
                            + "12 dict begin\n"
                            + "begincmap\n"
                            + "/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >>"
                            + " def\n"
                            + "/CMapName /Adobe-Identity-UCS def\n"
                            + "/CMapType 2 def\n"
                            + "1 begincodespacerange\n"
                            + "<0000> <FFFF>\n"
                            + "endcodespacerange\n");
        byte[] gids = new byte[2 * (codes.size() + 1)];
        StringBuilder widths = new StringBuilder();
        int i = 0;
        for (int cp : codes.keySet()) {
            if (i % 100 == 0) cmap.append(Math.min(100, codes.size() - i)).append(" beginbfchar\n");
            int g = glyph(cp);
            i++;
            gids[2 * i] = (byte) (g >> 8);
            gids[2 * i + 1] = (byte) g;
            widths.append(Math.round(u(metrics + 4 * Math.min(count - 1, g)) * 1000.0 / units))
                    .append(' ');
            cmap.append('<').append(hex(i)).append("> <");
            for (char c : Character.toChars(cp)) cmap.append(hex(c));
            cmap.append(">\n");
            if (i % 100 == 0 || i == codes.size()) cmap.append("endbfchar\n");
        }
        cmap.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend end\n");
        int unicode = doc.stream("", cmap.toString().getBytes(StandardCharsets.US_ASCII));
        int mapping = doc.stream("", gids);
        int program = doc.stream("/Length1 " + data.length, data);
        int descriptor = doc.reserve(), cid = doc.reserve();
        doc.object(
                descriptor,
                "<< /Type /FontDescriptor /FontName "
                        + name
                        + " /Flags 4 /FontBBox ["
                        + metric(head + 36)
                        + " "
                        + metric(head + 38)
                        + " "
                        + metric(head + 40)
                        + " "
                        + metric(head + 42)
                        + "] /ItalicAngle 0 /Ascent "
                        + metric(hhea + 4)
                        + " /Descent "
                        + metric(hhea + 6)
                        + " /CapHeight "
                        + metric(hhea + 4)
                        + " /StemV 80 /FontFile2 "
                        + program
                        + " 0 R >>");
        doc.object(
                cid,
                "<< /Type /Font /Subtype /CIDFontType2 /BaseFont "
                        + name
                        + " /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0"
                        + " >> /FontDescriptor "
                        + descriptor
                        + " 0 R /CIDToGIDMap "
                        + mapping
                        + " 0 R /W [1 ["
                        + widths
                        + "]] >>");
        doc.object(
                id,
                "<< /Type /Font /Subtype /Type0 /BaseFont "
                        + name
                        + " /Encoding /Identity-H /DescendantFonts ["
                        + cid
                        + " 0 R] /ToUnicode "
                        + unicode
                        + " 0 R >>");
    }
}
