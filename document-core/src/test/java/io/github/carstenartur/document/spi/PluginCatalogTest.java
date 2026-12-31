// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.spi;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.spi.ConversionPolicy.Feature;
import io.github.carstenartur.document.spi.ConversionPolicy.Handling;
import io.github.carstenartur.document.spi.Descriptor.Effect;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PluginCatalogTest {
    private record Writer(Descriptor descriptor) implements DocumentOutput {
        @Override public String format() { return descriptor.format(); }
        @Override public DocumentJob.Target target(OutputStream out) throws IOException {
            out.write(1);
            return page -> {};
        }
    }

    private static Writer writer(String id) {
        return new Writer(new Descriptor(id, "format", 1, Set.of("default"), Set.of()));
    }

    @Test void registrationIsLocalAndImmutable() {
        var profiles = new HashSet<>(List.of("Proof"));
        var writer = new Writer(new Descriptor("MY.WRITER", "format", 1, profiles, Set.of()));
        var list = new ArrayList<>(List.of(writer));
        var catalog = PluginCatalog.of(List.of(), list);
        list.clear();
        profiles.clear();
        assertSame(writer, catalog.output("FORMAT", "proof", "my.writer", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> catalog.output("format"));
        assertThrows(UnsupportedOperationException.class, () -> catalog.outputs().clear());
        assertThrows(IllegalArgumentException.class, () -> Descriptor.of("two words"));
    }

    @Test void orderCannotBreakTiesAndIdsAreUnique() {
        var a = writer("a");
        var b = writer("b");
        for (var order : List.of(List.of(a,b), List.of(b,a))) {
            var catalog = PluginCatalog.of(List.of(), order);
            assertEquals(List.of(a.descriptor(),b.descriptor()), catalog.outputs());
            assertThrows(IllegalArgumentException.class, () -> catalog.output("format"));
            assertSame(a, catalog.output("format", "default", "A", Set.of()));
        }
        assertThrows(IllegalArgumentException.class,
                () -> PluginCatalog.of(List.of(), List.of(a, writer("A"))));
    }

    @Test void rejectUnknownProtocolAndDisallowedEffectsBeforeOpeningInput() {
        var input = new DocumentInput() {
            @Override public String format() { return "script"; }
            @Override public Descriptor descriptor() {
                return new Descriptor("code", format(), 1, Set.of("default"),
                        Set.of(Effect.EXECUTE_CODE, Effect.NETWORK));
            }
            @Override public DocumentJob.Source source(InputStream in, double width, double height) {
                throw new AssertionError("Selection opened the input");
            }
        };
        var future = new Writer(new Descriptor("code", "script", 2, Set.of("default"), Set.of()));
        var catalog = PluginCatalog.of(List.of(input), List.of(future));
        assertThrows(IllegalArgumentException.class, () -> catalog.output("script"));
        assertThrows(IllegalArgumentException.class, () -> catalog.input("script"));
        assertThrows(IllegalArgumentException.class,
                () -> catalog.input("script", "default", "code", Set.of(Effect.EXECUTE_CODE)));
        assertSame(input, catalog.input("script", "default", "code", input.descriptor().effects()));
    }

    @Test void defaultsPreserveExistingPassiveInputs() {
        var input = new DocumentInput() {
            @Override public String format() { return "format"; }
            @Override public DocumentJob.Source source(InputStream in, double width, double height) {
                return sink -> {};
            }
        };
        var catalog = PluginCatalog.of(List.of(input), List.of(writer("format")));
        assertSame(input, catalog.input("format"));
        assertEquals(Descriptor.of("format"), input.descriptor());
    }

    @Test void unknownFidelityFailsBeforeWritingHeaders() throws IOException {
        var policy = ConversionPolicy.strict();
        var out = new ByteArrayOutputStream();
        var writer = writer("test");
        assertThrows(IOException.class, () -> writer.target(out, policy, Set.of(Feature.SEARCHABLE_TEXT)));
        assertEquals(0, out.size());
        assertEquals(0, policy.diagnostics().getFirst().page());
        assertThrows(IllegalArgumentException.class,
                () -> new ConversionPolicy(Map.of(Feature.VECTORS, Handling.UNKNOWN)));
        writer.target(out, ConversionPolicy.strict(), Set.of());
        assertEquals(1, out.size());
    }

    @Test void approvalIsExactAndLateRejectionsSurviveSampling() throws IOException {
        var policy = new ConversionPolicy(Map.of(Feature.VECTORS, Handling.RASTERIZE));
        policy.check(0, Feature.TRAY, Handling.PRESERVE);
        for (int p = 1; p <= 500; p++) policy.check(p, Feature.VECTORS, Handling.RASTERIZE);
        assertThrows(IOException.class, () -> policy.check(501, Feature.VECTORS, Handling.OMIT));
        assertEquals(501L, policy.counts().get(Feature.VECTORS));
        assertEquals(33, policy.diagnostics().size());
        assertEquals("DOC-REJECTED", policy.diagnostics().getLast().code());
        assertThrows(IOException.class, () -> policy.check(502, Feature.TRAY, Handling.PRESERVE));
    }
}
