// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.desktop;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** MO:DCA AFPC-0004-11 pp. 677–678. Object ID for the entire, unwrapped sfnt.
 * MD5 is the prescribed identifier component, never an authentication decision.
 * The input is a complete font or collection. No host paths are opened. */
public final class FontObjectId {
    private FontObjectId() {}

    public static String of(byte[] bytes) {
        try {
            return encode(MessageDigest.getInstance("MD5").digest(bytes), bytes.length);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Missing font identifier provider", e);
        }
    }

    public static String encode(byte[] fingerprint, int size) {
        if (fingerprint.length != 16 || size < 0) throw new IllegalArgumentException("Invalid font identifier");
        var out = new ByteArrayOutputStream();
        out.writeBytes(HexFormat.of().parseHex("2b1200040105"));
        component(out, new BigInteger(1, fingerprint));
        component(out, BigInteger.valueOf(size));
        out.writeBytes(new byte[3]); // unspecified supplier, customer, reserved
        return "06" + HexFormat.of().toHexDigits((byte) out.size()) + HexFormat.of().formatHex(out.toByteArray());
    }

    private static void component(ByteArrayOutputStream out, BigInteger number) {
        for (int bit = Math.max(0, (number.bitLength() - 1) / 7) * 7; bit >= 0; bit -= 7)
            out.write((number.shiftRight(bit).intValue() & 127) | (bit == 0 ? 0 : 128));
    }
}
