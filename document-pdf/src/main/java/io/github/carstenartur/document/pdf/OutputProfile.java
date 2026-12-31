// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Structural checks for a trusted CMYK printer profile before embedding it.
 * ISO 15930-7:2010 §6.4.2, ICC.1:1998-09 §6.3.3.2 and ICC.1:2004-10 §8.5.2.
 * A working conversion for just one rendering intent is insufficient. */
final class OutputProfile {
    private OutputProfile() {}

    private record Tag(int start,int length) {}

    static void check(byte[] data) {
        var b = ByteBuffer.wrap(data);
        int count = b.getInt(128);
        if (b.getInt(0) != data.length || !type(data,36).equals("acsp")
                || !type(data,12).equals("prtr") || !type(data,16).equals("CMYK")
                || !(type(data,20).equals("Lab ") || type(data,20).equals("XYZ "))
                || count < 1 || count > 4096 || 132 + count*12 > data.length)
            throw new IllegalArgumentException("Invalid CMYK printer profile header");
        Map<String,Tag> tags = new HashMap<>();
        for (int i=0;i<count;i++) {
            int p = 132 + i*12;
            String name = type(data,p);
            int start = b.getInt(p+4), size = b.getInt(p+8);
            if (start < 132+count*12 || (start&3) != 0 || size < 8 || start > data.length-size
                    || tags.put(name,new Tag(start,size)) != null)
                throw new IllegalArgumentException("Invalid printer profile tag directory");
        }
        boolean v4 = data[8] == 4;
        for (String name : new String[]{"desc","cprt","wtpt","A2B0","B2A0","A2B1","B2A1","A2B2","B2A2","gamt"}) {
            Tag tag = tags.get(name);
            if (tag == null) throw new IllegalArgumentException("Missing CMYK output profile tag " + name);
            String type = type(data,tag.start);
            boolean valid = switch (name) {
                case "wtpt" -> type.equals("XYZ ") && tag.length >= 20;
                case "desc" -> v4 ? type.equals("mluc") && tag.length >= 16 : type.equals("desc") && tag.length >= 12;
                case "cprt" -> v4 ? type.equals("mluc") && tag.length >= 16 : type.equals("text") && tag.length >= 9;
                default -> lut(b,tag,type,v4,name.startsWith("A") ? 4 : 3,
                        name.startsWith("B") ? 4 : name.equals("gamt") ? 1 : 3);
            };
            if (!valid) throw new IllegalArgumentException("Invalid CMYK output profile tag " + name);
        }
    }

    private static String type(byte[] data,int pos) {
        return new String(data,pos,4,StandardCharsets.ISO_8859_1);
    }

    private static boolean lut(ByteBuffer b,Tag tag,String type,boolean v4,int in,int out) {
        int p = tag.start;
        if (tag.length < 32 || b.get(p+8) != in || b.get(p+9) != out) return false;
        if (v4 && type.equals(in == 4 ? "mAB " : "mBA ")) {
            // B curves are mandatory. The other offset fields may be zero.
            for (int i=12;i<=28;i+=4) {
                int offset = b.getInt(p+i);
                if (offset == 0 && i != 12) continue;
                if (offset < 32 || offset > tag.length-8 || (offset&3) != 0) return false;
            }
            return true;
        }
        int grid = b.get(p+10)&255;
        if (grid < 2) return false;
        long cells = out;
        for (int i=0;i<in;i++) cells *= grid;
        if (type.equals("mft1")) return tag.length >= 48 + 256*(in+out) + cells;
        if (!type.equals("mft2") || tag.length < 52) return false;
        int n = b.getShort(p+48)&65535, m = b.getShort(p+50)&65535;
        return n>=2 && n<=4096 && m>=2 && m<=4096 && tag.length>=52+2*((long)n*in+cells+(long)m*out);
    }
}
