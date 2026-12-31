// SPDX-License-Identifier: MIT
package com.example.summary;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.spi.DocumentOutput;
import io.github.carstenartur.document.spi.PluginCatalog;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Shares the same single-pass contract between a fixed browser build and the JVM. */
public final class BrowserCheck {
    private BrowserCheck() {}

    static DocumentJob.Source fixture() {
        return new DocumentJob.Source() {
            private boolean used;

            @Override public void emit(Page.Sink receiver) throws IOException {
                if (used) throw new IOException("Source reopened");
                used = true;
                receiver.accept(new Page() {
                    @Override public double width() { return 144; }
                    @Override public double height() { return 72; }
                    @Override public void replay(Canvas canvas) throws IOException {
                        canvas.text("sans-serif", "private", 12, 4, 14, 0);
                        canvas.jpeg(this, 1, 1, () -> { throw new AssertionError("JPEG read"); });
                    }
                });
            }
        };
    }

    static void check(DocumentOutput writer) throws IOException {
        var out = new ByteArrayOutputStream();
        var usage = DocumentJob.run(fixture(), writer.target(out), DocumentJob.Limits.DEFAULT);
        String expected = "page=1 paths=0 texts=1 images=1 gradients=0\npages=1\n";
        if (usage.pages() != 1 || !expected.equals(new String(out.toByteArray(), StandardCharsets.UTF_8)))
            throw new AssertionError("Unexpected summary");
    }

    public static void main(String[] args) throws IOException {
        var catalog = PluginCatalog.of(List.of(), List.of(new SummaryWriter()));
        check(catalog.output("summary"));
        System.out.println("SUMMARY_OK");
    }
}
