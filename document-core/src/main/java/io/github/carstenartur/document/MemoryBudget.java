package io.github.carstenartur.document;

/** Shared by cooperating single-threaded consumers. Charges payload bytes, not VM overhead. */
public final class MemoryBudget {
    private final long limit;
    private long used, peak;

    public MemoryBudget(long limit) {
        if (limit < 0) throw new IllegalArgumentException("Negative budget");
        this.limit = limit;
    }

    public long available() { return limit - used; }
    public long used() { return used; }
    public long peak() { return peak; }
    public Lease lease() { return new Lease(); }

    public final class Lease implements AutoCloseable {
        private long bytes;
        private Lease() {}

        /** Atomic replacement of this charge. Optional caches can decline admission. */
        public boolean resize(long size) {
            if (bytes < 0 || size < 0) throw new IllegalStateException("Closed lease or invalid size");
            long change = size - bytes;
            if (change > available()) return false;
            used += change;
            peak = Math.max(peak, used);
            bytes = size;
            return true;
        }

        public void require(long size) {
            if (!resize(size)) throw new IllegalStateException("Document memory budget exceeded");
        }

        @Override public void close() {
            if (bytes >= 0) {
                used -= bytes;
                bytes = -1;
            }
        }
    }
}
