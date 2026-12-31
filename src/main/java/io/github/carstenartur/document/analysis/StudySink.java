// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.function.Consumer;

/** Opt-in measurements on the very strips used for the scan. Never retain the borrowed pixels. */
public interface StudySink extends Consumer<PrintJob.Side> {
    void beginSide(int width,int height);
    default int maximumRows() { return Integer.MAX_VALUE; }
    default void metrics(PageMetrics metrics) {}
    void strip(int top,int rows,int[] pixels);
}
