// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import io.github.carstenartur.document.Page;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.junit.jupiter.api.Assertions.*;

/** Read the traditional xref and streams written by these tests, including binary data. */
final class PdfFixture {
    @FunctionalInterface interface Draw { void paint(Page.Canvas canvas) throws IOException; }

    record Sheet(double width, double height, Draw draw) implements Page {
        Sheet(Draw draw) { this(120, 80, draw); }
        @Override public void replay(Canvas canvas) throws IOException { draw.paint(canvas); }
    }

    static final Page BLANK = new Sheet(c -> {});

    static final Page.Stroke DASH = new Page.Stroke(2.5, 1, 2, 4, List.of(3., 1.), .25);

    // Only the marker scan and payload identity are under test. No JPEG decoder is involved.
    static byte[] jpegHeader() {
        return new byte[]{-1,-40, -1,-32,0,2, -1,-64,0,11,8,0,1,0,2,1,1,17,0, -1,-39};
    }

    // Structural fixtures only. No test uses an installed color profile or performs color management.
    static byte[] rgb() {
        var b = ByteBuffer.allocate(132);
        b.putInt(132).put(8, (byte) 2);
        b.position(12).put("mntrRGB XYZ ".getBytes(ISO_8859_1));
        b.position(36).put("acsp".getBytes(ISO_8859_1));
        return b.array();
    }

    private final List<String> objects = new ArrayList<>();
    final String data;

    PdfFixture(ByteArrayOutputStream out) {
        data = out.toString(ISO_8859_1);
        var trailer = Pattern.compile("startxref\n(\\d+)\n%%EOF\n\\z").matcher(data);
        assertTrue(trailer.find(), "Missing PDF trailer");
        int xref = Integer.parseInt(trailer.group(1));
        String[] index = data.substring(xref).split("\n");
        assertEquals("xref", index[0]);
        assertEquals("0000000000 65535 f ", index[2]);
        int size = Integer.parseInt(index[1].substring(2));
        objects.add("");
        for (int id = 1; id < size; id++) {
            String entry = index[id + 2];
            assertTrue(entry.endsWith(" 00000 n "));
            int offset = Integer.parseInt(entry.substring(0, 10));
            String prefix = id + " 0 obj\n";
            assertTrue(data.startsWith(prefix, offset), "Wrong xref offset for " + id);
            objects.add(data.substring(offset + prefix.length(), data.indexOf("\nendobj", offset)));
        }
        assertEquals("trailer", index[size + 2]);
        assertTrue(index[size + 3].contains("/Size " + size + " /Root 1 0 R"));
        assertTrue(objects.get(1).contains("/Type /Catalog"));
    }

    String object(int id) { return objects.get(id); }

    int find(String marker) {
        for (int id = 1; id < objects.size(); id++)
            if (object(id).contains(marker)) return id;
        return fail("Missing PDF object containing " + marker);
    }

    static int reference(String body, String key) {
        var ref = Pattern.compile(Pattern.quote(key) + "(\\d+) 0 R").matcher(body);
        assertTrue(ref.find(), "Missing reference " + key);
        return Integer.parseInt(ref.group(1));
    }

    byte[] stream(int id) {
        String body = object(id);
        var length = Pattern.compile("/Length (\\d+)( 0 R)? >>\nstream\n").matcher(body);
        assertTrue(length.find(), "Missing stream in object " + id);
        int n = Integer.parseInt(length.group(1));
        if (length.group(2) != null) n = Integer.parseInt(object(n));
        assertEquals("\nendstream", body.substring(length.end() + n));
        return body.substring(length.end(), length.end() + n).getBytes(ISO_8859_1);
    }
}
