// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.print;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** RFC 8010 sections 3 and 4, RFC 8011 sections 4.2.1 and 4.2.5. */
final class IppWire {
    private static final String FORMATS = "document-format-supported";
    private static final String RASTER = "pwg-raster-document-type-supported";
    private static final String DPI = "pwg-raster-document-resolution-supported";
    private static final String SIDES = "sides-supported";
    private static final String OPERATIONS = "operations-supported";
    private static final String ACCEPTING = "printer-is-accepting-jobs";

    private IppWire() {}

    static byte[] request(URI printer, int id, IppPrinter.Format format) throws IOException {
        var buffer = new ByteArrayOutputStream();
        var out = new DataOutputStream(buffer);
        out.writeShort(0x0200);
        out.writeShort(format == null ? 0x000b : 0x0002);
        out.writeInt(id);
        out.writeByte(1);
        attribute(out,0x47,"attributes-charset","utf-8");
        attribute(out,0x48,"attributes-natural-language","en");
        attribute(out,0x45,"printer-uri",printer.toASCIIString());
        if (format == null) {
            String name = "requested-attributes";
            for (String value : List.of(FORMATS,RASTER,DPI,SIDES,OPERATIONS,ACCEPTING)) {
                attribute(out,0x44,name,value);
                name = ""; // Further values in the same 1setOf keyword.
            }
        } else {
            attribute(out,0x42,"job-name","Document");
            attribute(out,0x22,"ipp-attribute-fidelity","\1");
            attribute(out,0x49,"document-format",format.mime);
            out.writeByte(2);
            attribute(out,0x44,"sides","one-sided");
            out.writeByte(0x21);
            string(out,"copies");
            out.writeShort(4);
            out.writeInt(1);
        }
        out.writeByte(3);
        return buffer.toByteArray();
    }

    private static void string(DataOutputStream out, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    private static void attribute(DataOutputStream out, int tag, String name, String value) throws IOException {
        out.writeByte(tag);
        string(out,name);
        string(out,value);
    }

    static final class Response {
        int status, jobId, jobState;
        boolean accepts, prints, hasJobUri, hasAccepting;
        final Set<String> formats = new HashSet<>(), types = new HashSet<>(), sides = new HashSet<>();
        final Set<Integer> dpi = new HashSet<>();

        void add(int group, int tag, String name, byte[] value) throws IOException {
            var bytes = ByteBuffer.wrap(value);
            if (group == 4) {
                switch (name) {
                    case FORMATS -> formats.add(ascii(value,tag,0x49).toLowerCase(Locale.ROOT));
                    case RASTER -> types.add(ascii(value,tag,0x44));
                    case SIDES -> sides.add(ascii(value,tag,0x44));
                    case ACCEPTING -> {
                        require(!hasAccepting && tag == 0x22 && value.length == 1 && (value[0] == 0 || value[0] == 1));
                        hasAccepting = true;
                        accepts = value[0] == 1;
                    }
                    case OPERATIONS -> {
                        require(tag == 0x23 && value.length == 4);
                        prints |= bytes.getInt() == 2;
                    }
                    case DPI -> {
                        require(tag == 0x32 && value.length == 9);
                        int x = bytes.getInt(), y = bytes.getInt(), unit = bytes.get();
                        if (x == y && x > 0 && unit == 3) dpi.add(x);
                    }
                    default -> { /* Unrequested attributes do not grant capabilities. */ }
                }
            } else if (group == 2 && name.equals("job-uri")) {
                require(!hasJobUri && tag == 0x45 && value.length > 0);
                hasJobUri = true; // Never follow a URI returned by the printer.
            } else if (group == 2 && name.equals("job-id")) {
                require(tag == 0x21 && value.length == 4 && jobId == 0);
                jobId = bytes.getInt();
                require(jobId > 0);
            } else if (group == 2 && name.equals("job-state")) {
                require(tag == 0x23 && value.length == 4 && jobState == 0);
                jobState = bytes.getInt();
                require(jobState >= 3 && jobState <= 9);
            }
        }
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("Malformed or unexpected IPP response");
    }

    private static String ascii(byte[] bytes, int tag, int expected) throws IOException {
        require(tag == expected);
        return ascii(bytes);
    }

    private static String ascii(byte[] bytes) throws IOException {
        require(bytes.length > 0);
        for (byte b : bytes) require(b >= 32 && b <= 126);
        return new String(bytes,StandardCharsets.US_ASCII);
    }

    private static byte[] part(ByteBuffer in) throws IOException {
        int size = in.getShort();
        require(size >= 0 && size <= in.remaining());
        byte[] data = new byte[size];
        in.get(data);
        return data;
    }

    static Response response(byte[] data, int id, boolean printing) throws IOException {
        var result = new Response();
        var in = ByteBuffer.wrap(data);
        try {
            require(in.getShort() == 0x0200);
            result.status = Short.toUnsignedInt(in.getShort());
            require(in.getInt() == id);
            if (result.status > 2)
                throw new IOException("IPP status 0x" + Integer.toHexString(result.status));
            require(in.get() == 1);
            int group = 1, items = 0, expected = printing ? 2 : 4;
            String name = "";
            for (;;) {
                int tag = Byte.toUnsignedInt(in.get());
                if (tag == 3) break;
                if (tag == 5 || tag == expected) {
                    require(items >= 2 && (group == 1 || group == 5 && tag == expected));
                    group = tag;
                    name = "";
                    continue;
                }
                require(tag >= 0x10 && tag < 0x7f && tag != 0x34 && tag != 0x37 && ++items <= 4096);
                byte[] key = part(in);
                if (key.length != 0) name = ascii(key);
                require(!name.isEmpty() && name.length() <= 255);
                var value = part(in);
                if (items == 1) {
                    require(name.equals("attributes-charset") && ascii(value,tag,0x47).equalsIgnoreCase("utf-8"));
                } else if (items == 2) {
                    require(name.equals("attributes-natural-language") && tag == 0x48 && value.length > 0);
                }
                result.add(group,tag,name,value);
            }
            require(group == expected && !in.hasRemaining());
            if (printing) require(result.hasJobUri && result.jobId > 0 && result.jobState > 0);
            return result;
        } catch (BufferUnderflowException malformed) {
            throw new IOException("Truncated IPP response",malformed);
        }
    }
}
