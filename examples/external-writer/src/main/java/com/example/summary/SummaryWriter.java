// SPDX-License-Identifier: MIT
package com.example.summary;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.spi.DocumentOutput;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

/** A streaming inventory. Output contains no resource names, image bytes or page text. */
public final class SummaryWriter implements DocumentOutput {
    @Override public String format() { return "summary"; }

    @Override public DocumentJob.Target target(OutputStream out) {
        return new DocumentJob.Target() {
            private int pages;
            private void line(String text) throws IOException {
                out.write((text + "\n").getBytes(StandardCharsets.UTF_8));
            }
            @Override public DocumentJob.Capabilities capabilities() {
                return new DocumentJob.Capabilities(true, true, true, true, true);
            }
            @Override public void accept(Page page) throws IOException {
                var marks = new Counts();
                page.replay(marks);
                line("page=" + (++pages) + " paths=" + marks.paths + " texts=" + marks.texts
                        + " images=" + marks.images + " gradients=" + marks.gradients);
            }
            @Override public void finish() throws IOException { line("pages=" + pages); }
        };
    }

    private static final class Counts implements Page.Canvas {
        private long paths, texts, images, gradients;
        @Override public boolean inventory() { return true; }
        @Override public void save() {}
        @Override public void restore() {}
        @Override public void transform(double a, double b, double c, double d, double e, double f) {}
        @Override public void clip(Page.Shape shape, boolean evenOdd) {}
        @Override public void printPaint(boolean overprint, Page.Screen screen) {}
        @Override public void path(Page.Shape shape, boolean evenOdd, Integer fill, Integer ink,
                                   Page.Stroke stroke) { paths++; }
        @Override public void text(String family, String text, double size, double x, double y,
                                   int color) { texts++; }
        @Override public void jpeg(Object key, int w, int h, Supplier<byte[]> bytes) { images++; }
        @Override public void pixels(int w, int h, int[] argb) { images++; }
        @Override public void pixels(int w, int h, int[] argb, boolean interpolate) { images++; }
        @Override public void samples(int w, int h, IntUnaryOperator source, boolean interpolate) { images++; }
        @Override public void processPixels(Page.ProcessImage image) { images++; }
        @Override public void shade(Page.Gradient value) { gradients++; }
        @Override public void shadingResource() { gradients++; }
    }
}
