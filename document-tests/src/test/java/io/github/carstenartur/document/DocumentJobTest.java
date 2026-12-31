package io.github.carstenartur.document;

import io.github.carstenartur.document.pdf.PdfDocument;
import io.github.carstenartur.document.raster.RasterTarget;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DocumentJobTest {
    @FunctionalInterface interface Replay { void draw(Page.Canvas canvas) throws IOException; }
    private static Page page(Replay replay) {
        return new Page() {
            public double width() { return 12; }
            public double height() { return 5; }
            public void replay(Canvas canvas) throws IOException { replay.draw(canvas); }
        };
    }

    @Test void finishesExactlyOnceAndExpiresBorrowedPages() throws IOException {
        var events = new ArrayList<String>();
        var pages = new ArrayList<Page>();
        var target = new DocumentJob.Target() {
            public void begin(DocumentJob.Limits limits) { events.add("begin"); }
            public void accept(Page value) {
                if (!pages.isEmpty()) assertThrows(IllegalStateException.class, pages.getFirst()::width);
                pages.add(value);
                events.add("page");
            }
            public void finish() { events.add("finish"); }
            public void abort() { fail("Unexpected abort"); }
        };
        var usage = DocumentJob.run(s -> { s.accept(page(c->{})); s.accept(page(c->{})); },
                target,DocumentJob.Limits.DEFAULT);
        assertEquals(2,usage.pages());
        assertEquals(List.of("begin","page","page","finish"),events);
        assertThrows(IllegalStateException.class,pages.getLast()::height);
    }

    @Test void preservesPrimaryErrorAndAbortsOnce() {
        var cause = new IOException("second page");
        var target = new DocumentJob.Target() {
            int calls;
            public void accept(Page value) throws IOException { if (++calls==2) throw cause; }
            public void finish() { fail("Unexpected finish"); }
            public void abort() throws IOException { throw new IOException("cleanup"); }
        };
        assertSame(cause,assertThrows(IOException.class,()->DocumentJob.run(s -> {
            s.accept(page(c->{}));
            s.accept(page(c->{}));
        },target,DocumentJob.Limits.DEFAULT)));
        assertEquals(1,cause.getSuppressed().length);
        assertEquals("cleanup",cause.getSuppressed()[0].getMessage());
    }

    @Test void rejectsUnsupportedOperationsAndInvalidatesPartialPdf() throws IOException {
        var pdf = new PdfDocument(new ByteArrayOutputStream(),null);
        assertFalse(pdf.capabilities().text());
        assertTrue(pdf.capabilities().gradients());
        assertTrue(pdf.capabilities().jpeg());
        assertTrue(pdf.capabilities().interpolation());
        var failure = assertThrows(IOException.class,()->DocumentJob.run(
            s->s.accept(page(c->c.printPaint(true,null))),pdf,DocumentJob.Limits.DEFAULT));
        assertTrue(failure.getMessage().contains("Page 1"));
        assertThrows(IllegalStateException.class,pdf::finish);
    }

    @Test void chargesImageBeforeDecodingAndAcrossPages() throws IOException {
        var touched = new AtomicBoolean();
        var pdf = new PdfDocument(new ByteArrayOutputStream(),null);
        var limits = new DocumentJob.Limits(2,10,5,1000);
        assertThrows(IOException.class,()->DocumentJob.run(s->{
            s.accept(page(c->c.pixels(2,2,new int[4])));
            s.accept(page(c->c.jpeg(this,2,1,()->{ touched.set(true); return new byte[0]; })));
        },pdf,limits));
        assertFalse(touched.get());
    }

    @Test void interpolatesArrayPixelsWhenAdvertised() throws IOException {
        var raster = new RasterTarget(72,null,null,(number,w,h,top,count,data)->{
            assertEquals(0xff336699,data[0]);
        });
        assertTrue(raster.capabilities().interpolation());
        var usage = DocumentJob.run(s->s.accept(page(c->{
            c.transform(12,0,0,5,0,0);
            c.pixels(1,1,new int[]{0xff336699},true);
        })),raster,DocumentJob.Limits.DEFAULT);
        assertEquals(1,usage.imagePixels());
    }

    @Test void limitsPagesAndPathSegments() throws IOException {
        var limits = new DocumentJob.Limits(1,2,0,100);
        assertThrows(IOException.class,()->DocumentJob.run(s->{
            s.accept(page(c->{})); s.accept(page(c->{}));
        },p->{},limits));
        var target = new PdfDocument(new ByteArrayOutputStream(),null);
        assertThrows(IllegalStateException.class,()->DocumentJob.run(
                s->s.accept(page(c->c.path(p->{p.move(0,0);p.line(1,1);},false,0xff000000,null,null))),
                target,limits));
        assertThrows(IllegalStateException.class,target::finish);
    }

    @Test void boundsBandAllocationBeforeWriting() throws IOException {
        var heights = new ArrayList<Integer>();
        var raster = new RasterTarget(72,null,null,(number,w,h,top,count,data)->{
            assertEquals(1,number);
            assertEquals(24,data.length);
            heights.add(count);
        });
        assertFalse(raster.capabilities().jpeg());
        assertTrue(raster.capabilities().printPreview());
        DocumentJob.Source input = s->s.accept(page(c->{}));
        assertThrows(IOException.class,()->DocumentJob.run(input,raster,new DocumentJob.Limits(1,1,0,47)));
        assertTrue(heights.isEmpty());
        DocumentJob.run(input,raster,new DocumentJob.Limits(1,1,0,96));
        assertEquals(List.of(2,2,1),heights);
    }
}
