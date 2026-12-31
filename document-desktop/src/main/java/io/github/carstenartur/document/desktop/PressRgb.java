// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Self-contained ICC v4.2 matrix display profile for sRGB gradients.
 * ICC.1:2004-10 §§8.4, 9 and 10. Host JDK profiles can omit mandatory tags.
 * The matrix columns are sRGB primaries normalized to D65 (0.3127,0.3290)
 * then Bradford-adapted to the ICC D50 PCS. No external profile is copied. */
final class PressRgb {
    private PressRgb() {}

    private static void fixed(ByteBuffer b,double... values) {
        for (double v : values) b.putInt((int)Math.round(v*65536));
    }

    private static void label(ByteBuffer b,String value) {
        byte[] text = value.getBytes(StandardCharsets.UTF_16BE);
        b.putInt(0x6d6c7563).putInt(0).putInt(1).putInt(12);
        b.putInt(0x656e5553).putInt(text.length).putInt(28).put(text);
    }

    private static void xyz(ByteBuffer b,double x,double y,double z) {
        b.putInt(0x58595a20).putInt(0);
        fixed(b,x,y,z);
    }

    static byte[] profile() {
        var b = ByteBuffer.allocate(1024);
        b.position(8).putInt(0x04200000).putInt(0x6d6e7472).putInt(0x52474220).putInt(0x58595a20);
        b.putShort((short)2026).putShort((short)12).putShort((short)30);
        b.position(36).putInt(0x61637370);
        fixed(b.position(68),.9642,1,.8249);
        String[] tags = {"desc","cprt","wtpt","chad","rXYZ","gXYZ","bXYZ","rTRC","gTRC","bTRC"};
        b.position(128).putInt(tags.length);
        b.position(132+12*tags.length);
        int trc = 0;
        for (int i=0;i<tags.length;i++) {
            int index=132+12*i, start=b.position();
            b.put(index,tags[i].getBytes(StandardCharsets.US_ASCII));
            switch (tags[i]) {
                case "desc" -> label(b,"Document Core sRGB");
                case "cprt" -> label(b,"Copyright (c) 2026 Carsten Hammer. MIT License.");
                case "wtpt" -> xyz(b,.9642,1,.8249);
                case "chad" -> {
                    b.putInt(0x73663332).putInt(0);
                    fixed(b,1.047886,.02291877,-.05021610,
                            .02958178,.99048352,-.01707871,
                            -.00925188,.01507261,.75167813);
                }
                case "rXYZ" -> xyz(b,.43604125,.22248454,.01392019);
                case "gXYZ" -> xyz(b,.38511291,.71690508,.09706724);
                case "bXYZ" -> xyz(b,.14304584,.06061038,.71391257);
                case "rTRC" -> {
                    trc=index;
                    // Parametric curve type 3, sRGB encoded values to linear light.
                    b.putInt(0x70617261).putInt(0).putInt(3<<16);
                    fixed(b,2.4,1/1.055,.055/1.055,1/12.92,.04045);
                }
                default -> {
                    b.putLong(index+4,b.getLong(trc+4));
                    continue;
                }
            }
            b.putInt(index+4,start).putInt(index+8,b.position()-start);
            b.position((b.position()+3)&~3);
        }
        b.putInt(0,b.position());
        return Arrays.copyOf(b.array(),b.position());
    }
}
