package io.github.carstenartur.document.raster;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import java.io.IOException;
import java.util.Objects;
import io.github.carstenartur.document.MemoryBudget;

/** Synchronous top-down ARGB strips borrowed until the consumer returns. */
public final class RasterTarget implements DocumentJob.Target {
    @FunctionalInterface public interface Consumer {
        void band(int page, int width, int height, int top, int rows, int[] pixels) throws IOException;
    }
    private final double dpi;
    private final RasterPage.Jpeg jpeg;
    private final RasterPage.TextPainter text;
    private final Consumer consumer;
    private final MemoryBudget memory;
    private int page;
    private int maxBytes;

    public RasterTarget(double dpi, RasterPage.Jpeg jpeg, RasterPage.TextPainter text, Consumer consumer) {
        this(dpi,jpeg,text,consumer,new MemoryBudget(16_000_000L + (24L<<20)));
    }

    public RasterTarget(double dpi, RasterPage.Jpeg jpeg, RasterPage.TextPainter text, Consumer consumer,
                        MemoryBudget memory) {
        this.memory = Objects.requireNonNull(memory);
        if (!(dpi > 0 && dpi <= 9600)) throw new IllegalArgumentException("Invalid resolution");
        this.dpi = dpi;
        this.jpeg = jpeg;
        this.text = text;
        this.consumer = Objects.requireNonNull(consumer);
    }

    @Override public DocumentJob.Capabilities capabilities() {
        return new DocumentJob.Capabilities(text != null, jpeg != null, true, true, true);
    }
    @Override public void begin(DocumentJob.Limits limits) {
        if (maxBytes != 0) throw new IllegalStateException("Already rendering");
        page = 0;
        maxBytes = limits.bandBytes();
    }
    @Override public void accept(Page value) throws IOException {
        if (maxBytes == 0) throw new IllegalStateException("No active job");
        int w = (int)Math.ceil(value.width()*dpi/72);
        int h = (int)Math.ceil(value.height()*dpi/72);
        if (w < 1 || h < 1 || w > 16384 || h > 32768 || (long)w*h > 100_000_000L)
            throw new IOException("Invalid raster device");
        int rows = (int)Math.min(Math.min(4_000_000,maxBytes/4),memory.available()/4)/w;
        if (rows == 0) throw new IOException("Band budget smaller than one row");
        int number = ++page;
        try (var band = memory.lease(); var photos = memory.lease()) {
            band.require(4L*w*Math.min(rows,h));
            RasterPage.renderBands(value,w,h,rows,jpeg,text,
                    (top,count,data) -> consumer.band(number,w,h,top,count,data), photos);
        }
    }
    @Override public void finish() { maxBytes = 0; }
    @Override public void abort() { maxBytes = 0; }
}
