// SPDX-License-Identifier: MIT
package com.example.summary;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.spi.Descriptor.Effect;
import io.github.carstenartur.document.spi.PluginCatalog;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

public final class Check {
    private Check() {}

    public static void main(String[] args) throws IOException {
        var catalog = PluginCatalog.discover(Check.class.getClassLoader());
        var writer = catalog.output("summary");
        if (args.length == 0) {
            BrowserCheck.check(new SummaryWriter());
            BrowserCheck.check(writer);
            var out = new ByteArrayOutputStream();
            var failure = new IOException("Aborted fixture");
            try {
                DocumentJob.run(sink -> {
                    BrowserCheck.fixture().emit(sink);
                    throw failure;
                }, writer.target(out), DocumentJob.Limits.DEFAULT);
                throw new AssertionError("Unexpected success");
            } catch (IOException expected) {
                if (expected != failure || out.toString(StandardCharsets.UTF_8).contains("pages="))
                    throw new AssertionError("Partial output finalized", expected);
            }
            System.out.println("SUMMARY_OK");
            return;
        }

        boolean allow = args[0].equals("--allow-code");
        int first = allow ? 1 : 0;
        if (first == args.length || (args.length - first) % 4 != 0)
            throw new IllegalArgumentException("[--allow-code] (format file width height)+");
        Set<Effect> grants = allow ? Set.of(Effect.EXECUTE_CODE) : Set.of();
        for (int i = first; i < args.length; i += 4) {
            var reader = catalog.input(args[i], "default", null, grants);
            double width = points(args[i + 2]);
            double height = points(args[i + 3]);
            try (var in = Files.newInputStream(Path.of(args[i + 1]))) {
                DocumentJob.run(reader.source(in, width, height), writer.target(System.out),
                        DocumentJob.Limits.DEFAULT);
            }
        }
    }

    private static double points(String value) {
        double n = Double.parseDouble(value);
        if (!Double.isFinite(n) || n <= 0) throw new IllegalArgumentException("Invalid dimensions");
        return n;
    }
}
