// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.desktop.PageComparison.Box;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IndependentComparisonTest {
    private static final JobComparison.Options OPTIONS =
            new JobComparison.Options(72,List.of(new Box(0,0,1,1)),true,true);

    private static Page sample(int width) {
        return new Page() {
            @Override public double width() { return width; }
            @Override public double height() { return 12; }
            @Override public void replay(Canvas out) {
                out.path(p->{p.move(0,0);p.line(2,0);p.line(2,12);p.close();},false,0xff000000,null,null);
            }
        };
    }

    private static void await(CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(5,TimeUnit.SECONDS)) throw new IOException("Timed out waiting for peer");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException(stopped);
        }
    }

    @Test void bothReadersOverlapAndPreserveSerialAlignment() throws IOException {
        DocumentJob.Source left = sink -> sink.accept(sample(10));
        DocumentJob.Source right = sink -> { sink.accept(sample(12)); sink.accept(sample(10)); };
        var baseline=JobComparison.compare(left,right,OPTIONS);
        assertEquals(JobComparison.Kind.INSERTED,baseline.matches().getFirst().kind());
        var started=new CountDownLatch(2);
        var actual=JobComparison.parallel(
                sink->{ started.countDown(); await(started); left.emit(sink); },
                sink->{ started.countDown(); await(started); right.emit(sink); },OPTIONS);
        assertEquals(baseline,actual);
        assertEquals(baseline,JobComparison.compareIndependent(left,right,OPTIONS));
    }

    @Test void failureInterruptsAndJoinsTheOtherReaderBeforeReturning() {
        var started=new CountDownLatch(1);
        var interrupted=new AtomicBoolean();
        var original=new IOException("invalid page");
        DocumentJob.Source slow=sink->{
            started.countDown();
            try { await(new CountDownLatch(1)); }
            finally { interrupted.set(Thread.currentThread().isInterrupted()); }
        };
        DocumentJob.Source broken=sink->{ await(started); throw original; };
        assertSame(original,assertThrows(IOException.class,()->JobComparison.parallel(slow,broken,OPTIONS)));
        assertTrue(interrupted.get());
    }

    @Test void workerKeepsValidationErrorsAndWrapsUnexpectedFailures() {
        DocumentJob.Source right=sink->sink.accept(sample(10));
        var invalid=new IllegalArgumentException("Invalid geometry");
        assertSame(invalid,assertThrows(IllegalArgumentException.class,
                ()->JobComparison.parallel(sink->{ throw invalid; },right,OPTIONS)));
        var unexpected=new IllegalStateException("Reader stopped");
        assertSame(unexpected,assertThrows(IOException.class,
                ()->JobComparison.parallel(sink->{ throw unexpected; },right,OPTIONS)).getCause());
    }

    @Test void oneSharedSourceStaysOnTheCallerThread() throws IOException {
        Thread caller=Thread.currentThread();
        DocumentJob.Source source=sink->{ assertSame(caller,Thread.currentThread()); sink.accept(sample(9)); };
        assertTrue(JobComparison.compareIndependent(source,source,OPTIONS).identical());
    }
}
