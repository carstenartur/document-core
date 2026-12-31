// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.spi;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Immutable metadata for one format and direction. Identifiers are case insensitive. */
public record Descriptor(String id, String format, int apiVersion, Set<String> profiles,
                         Set<Effect> effects) {
    public static final int API_VERSION = 1;
    public static final String DEFAULT_PROFILE = "default";

    /** Possible effects of handling a document. The host must authorize each one. */
    public enum Effect { EXECUTE_CODE, EXTERNAL_RESOURCES, NETWORK }

    public Descriptor {
        id = token(id);
        format = token(format);
        if (apiVersion < 1 || profiles.isEmpty()) throw new IllegalArgumentException("Invalid provider metadata");
        var normalized = new HashSet<String>();
        for (String profile : profiles) normalized.add(token(profile));
        profiles = Set.copyOf(normalized);
        effects = Set.copyOf(effects);
    }

    /** Default for a passive provider with a single profile. */
    public static Descriptor of(String format) {
        return new Descriptor(format, format, API_VERSION, Set.of(DEFAULT_PROFILE), Set.of());
    }

    static String token(String text) {
        if (text.isEmpty() || text.length() > 128) throw new IllegalArgumentException("Invalid identifier length");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9'
                    || ".-_+/:".indexOf(c) >= 0)) throw new IllegalArgumentException("Invalid identifier");
        }
        return text.toLowerCase(Locale.ROOT);
    }
}
