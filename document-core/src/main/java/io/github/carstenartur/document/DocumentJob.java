package io.github.carstenartur.document;

import java.io.IOException;
import java.util.Objects;

/** Synchronous, single-threaded conversion. The caller owns all streams. */
public final class DocumentJob {
    private DocumentJob() {}

    @FunctionalInterface
    public interface Source {
        void emit(Page.Sink receiver) throws IOException;
    }

    /** Available operations. A particular resource may still be invalid. */
    public record Capabilities(boolean text, boolean jpeg, boolean interpolation,
                               boolean gradients, boolean printPreview) {
        public static final Capabilities BASIC = new Capabilities(false,false,false,false,false);
    }

    @FunctionalInterface
    public interface Target extends Page.Sink {
        default Capabilities capabilities() { return Capabilities.BASIC; }
        default void begin(Limits limits) throws IOException {}
        default void finish() throws IOException {}
        default void abort() throws IOException {}
    }

    /** Operations and image pixel visits are cumulative, including repeated band replays.
     * Band bytes bound the destination ARGB array. Input parsers retain their own limits. */
    public record Limits(int pages, long operations, long imagePixels, int bandBytes) {
        public static final Limits DEFAULT = new Limits(100_000, 500_000_000L, 8_000_000_000L, 16_000_000);
        public Limits {
            if (pages < 1 || operations < 1 || imagePixels < 0 || bandBytes < 4)
                throw new IllegalArgumentException("Invalid document limits");
        }
    }

    public record Usage(int pages, long operations, long imagePixels) {}

    public static Usage run(Source source, Target target, Limits limits) throws IOException {
        Objects.requireNonNull(source);
        Objects.requireNonNull(target);
        Objects.requireNonNull(limits);
        var delivery = new Delivery(target, limits);
        try {
            target.begin(limits);
            source.emit(delivery);
            delivery.open = false;
            if (delivery.failed) throw new IOException("Page delivery failed");
            target.finish();
            return new Usage(delivery.pages, delivery.operations, delivery.pixels);
        } catch (IOException | RuntimeException | Error failure) {
            delivery.open = false;
            try {
                target.abort();
            } catch (IOException | RuntimeException | Error cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    static final class Delivery implements Page.Sink {
        final Target target;
        final Limits limits;
        int pages;
        long operations;
        long pixels;
        boolean open = true;
        boolean failed;
        boolean busy;

        Delivery(Target target, Limits limits) {
            this.target = target;
            this.limits = limits;
        }

        void spend(long amount) {
            if (failed || amount < 0 || amount > limits.operations() - operations) {
                failed = true;
                throw new IllegalStateException("Replay budget exceeded on page " + pages);
            }
            operations += amount;
        }

        void image(int w, int h) throws IOException {
            spend(1);
            long count = (long) w*h;
            if (w < 1 || h < 1 || count > limits.imagePixels() - pixels) {
                failed = true;
                throw new IOException("Image budget exceeded on page " + pages);
            }
            pixels += count;
        }

        @Override public void accept(Page page) throws IOException {
            if (!open || failed || busy || pages >= limits.pages()) {
                failed = true;
                throw new IOException("Closed, recursive or over-budget document");
            }
            busy = true;
            int number = ++pages;
            try {
                target.accept(new Page() {
                    private void check() {
                        if (!busy || pages != number || failed) throw new IllegalStateException("Expired page");
                    }
                    public io.github.carstenartur.document.structure.Structure structure() {
                        check();
                        var value=page.structure();
                        spend(value.units());
                        return value;
                    }
                    public double width() { check(); return page.width(); }
                    public double height() { check(); return page.height(); }
                    public void replay(Canvas canvas) throws IOException {
                        check();
                        page.replay(new BudgetCanvas(canvas, Delivery.this, target.capabilities()));
                    }
                });
            } catch (IOException | RuntimeException | Error failure) {
                failed = true;
                throw failure;
            } finally {
                busy = false;
            }
        }
    }
}
