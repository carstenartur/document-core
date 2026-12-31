// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.spi;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;

/**
 * Immutable host-local provider selection. No global installation or document-driven loading.
 * Selector arguments are format, profile, optional provider ID and allowed effects.
 * Selection never opens a stream. Use a trusted class path even when effects are restricted.
 */
public final class PluginCatalog {
    private record Entry<T>(Descriptor descriptor, T provider) {}

    private final List<Entry<DocumentInput>> inputs;
    private final List<Entry<DocumentOutput>> outputs;

    /** Explicit composition, also suitable for browser builds. */
    public static PluginCatalog of(List<? extends DocumentInput> inputs, List<? extends DocumentOutput> outputs) {
        return new PluginCatalog(inputs, outputs);
    }

    /** JVM only. Every provider on this class path must be trusted to run its constructor. */
    public static PluginCatalog discover(ClassLoader loader) {
        return of(load(DocumentInput.class, loader), load(DocumentOutput.class, loader));
    }

    private static <T> List<T> load(Class<T> service, ClassLoader loader) {
        var result = new ArrayList<T>();
        ServiceLoader.load(service, Objects.requireNonNull(loader)).forEach(result::add);
        return result;
    }

    private PluginCatalog(List<? extends DocumentInput> inputs, List<? extends DocumentOutput> outputs) {
        this.inputs = index(inputs);
        this.outputs = index(outputs);
    }

    private static <T extends DocumentProvider> List<Entry<T>> index(List<? extends T> providers) {
        var entries = new TreeMap<String, Entry<T>>();
        for (T provider : providers) {
            var descriptor = provider.descriptor();
            if (!Descriptor.token(provider.format()).equals(descriptor.format()))
                throw new IllegalArgumentException("Format mismatch for " + descriptor.id());
            if (entries.putIfAbsent(descriptor.id(), new Entry<>(descriptor, provider)) != null)
                throw new IllegalArgumentException("Duplicate provider ID " + descriptor.id());
        }
        return List.copyOf(entries.values());
    }

    public List<Descriptor> inputs() { return inputs.stream().map(Entry::descriptor).toList(); }
    public List<Descriptor> outputs() { return outputs.stream().map(Entry::descriptor).toList(); }

    /** Select a passive input with the default profile. */
    public DocumentInput input(String format) {
        return input(format, Descriptor.DEFAULT_PROFILE, null, Set.of());
    }

    /** Select a passive output with the default profile. */
    public DocumentOutput output(String format) {
        return output(format, Descriptor.DEFAULT_PROFILE, null, Set.of());
    }

    public DocumentInput input(String format, String profile, String id, Set<Descriptor.Effect> allowed) {
        return select(inputs, format, profile, id, allowed);
    }

    public DocumentOutput output(String format, String profile, String id, Set<Descriptor.Effect> allowed) {
        return select(outputs, format, profile, id, allowed);
    }

    private static <T> T select(List<Entry<T>> entries, String format, String profile,
                                String id, Set<Descriptor.Effect> allowed) {
        format = Descriptor.token(format);
        profile = Descriptor.token(profile);
        if (id != null) id = Descriptor.token(id);
        Objects.requireNonNull(allowed);
        T match = null;
        for (var entry : entries) {
            var d = entry.descriptor();
            if (!format.equals(d.format()) || id != null && !id.equals(d.id())
                    || d.apiVersion() != Descriptor.API_VERSION || !d.profiles().contains(profile)
                    || !allowed.containsAll(d.effects())) continue;
            if (match != null) throw new IllegalArgumentException("Ambiguous " + format + " provider, specify an ID");
            match = entry.provider();
        }
        if (match == null)
            throw new IllegalArgumentException("No permitted compatible provider for " + format + " / " + profile);
        return match;
    }
}
