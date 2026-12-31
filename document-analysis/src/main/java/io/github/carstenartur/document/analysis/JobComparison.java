// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.raster.RasterSource;
import io.github.carstenartur.document.PixelRegion;
import io.github.carstenartur.document.structure.Structure;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;

/** One pass per input. Retains only geometry and display fingerprints, never borrowed pages. */
public final class JobComparison {
    private JobComparison() {}
    public enum Kind { SAME, MOVED, INSERTED, REMOVED, CHANGED }
    /** One-based numbers. Zero means absent. Repeated images cannot identify a recipient. */
    public record Match(int left,int right,Kind kind,boolean ambiguous) {}
    public record Report(int dpi,List<Match> matches) {
        public Report { matches=List.copyOf(matches); }
        public boolean identical() { return matches.stream().allMatch(m->m.kind()==Kind.SAME); }
    }

    /** Optional checks supplement the display raster. Exclusions apply only to pixels. */
    public record Options(int dpi,List<? extends PixelRegion> ignore,boolean compareText,boolean compareResources) {
        public Options {
            if (dpi<1 || dpi>1200 || ignore.size()>32)
                throw new IllegalArgumentException("Invalid comparison options");
            var boxes=new ArrayList<PixelRegion.Box>(ignore.size());
            for (PixelRegion region:ignore) boxes.add(PixelRegion.copyOf(region));
            ignore=List.copyOf(boxes);
        }
    }

    private record Key(double width,double height,String digest) {}

    private static void string(MessageDigest digest,String value) {
        byte[] encoded=value.getBytes(StandardCharsets.UTF_8);
        for (int i=24;i>=0;i-=8) digest.update((byte)(encoded.length>>>i));
        digest.update(encoded);
    }

    private static void text(MessageDigest digest,List<Structure.Node> nodes) {
        for (var node:nodes) {
            string(digest,node.role().name());
            string(digest,node.text());
            text(digest,node.children());
        }
        digest.update((byte)255);
    }

    private static void details(MessageDigest digest,Page page,Options options) throws IOException {
        if (options.compareText()) {
            var structure=page.structure();
            string(digest,structure.order().name());
            text(digest,structure.nodes());
        }
        if (options.compareResources()) {
            var inventory=new PageInventory();
            page.replay(inventory);
            var resources=inventory.resources(0);
            string(digest,Integer.toString(resources.images()));
            string(digest,Long.toString(resources.imagePixels()));
            for (var font:resources.fonts()) string(digest,font);
            for (var label:inventory.settings()) string(digest,label);
        }
    }

    /** Exact geometry and sRGB raster equality at the chosen resolution. No metadata comparison. */
    public static Report compare(DocumentJob.Source left,DocumentJob.Source right,int dpi) throws IOException {
        return compare(left,right,new Options(dpi,List.of(),false,false));
    }

    public static Report compare(DocumentJob.Source left,DocumentJob.Source right,Options options) throws IOException {
        return compare(left,right,options,RasterSource::require);
    }

    public static Report compare(DocumentJob.Source left,DocumentJob.Source right,Options options,
            java.util.function.Supplier<? extends RasterSource> sessions) throws IOException {
        return align(index(left,options,sessions.get()),index(right,options,sessions.get()),options);
    }

    /** For two independent inputs with their own streams, readers and resources.
     * Each source still delivers pages in order on just one thread. Use compare
     * for thread-confined readers or when the two sources share mutable state. */
    public static Report compareIndependent(DocumentJob.Source left,DocumentJob.Source right,Options options)
            throws IOException {
        var runtime=Runtime.getRuntime();
        if (left==right || runtime.availableProcessors()<2 || runtime.maxMemory()<(256L<<20))
            return compare(left,right,options);
        return parallel(left,right,options);
    }

    static Report parallel(DocumentJob.Source left,DocumentJob.Source right,Options options) throws IOException {
        try (var workers=Executors.newFixedThreadPool(2)) {
            var completed=new ExecutorCompletionService<List<Key>>(workers);
            try {
                var a=completed.submit(()->index(left,options));
                completed.submit(()->index(right,options));
                // Observe a failure from either input promptly. Alignment always uses source order.
                var first=completed.take();
                var x=first.get();
                var y=completed.take().get();
                return first==a ? align(x,y,options) : align(y,x,options);
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Print comparison interrupted");
            } catch (ExecutionException failed) {
                var cause=failed.getCause();
                if (cause instanceof IOException io) throw io;
                if (cause instanceof IllegalArgumentException invalid) throw invalid;
                if (cause instanceof Error error) throw error;
                throw new IOException("Print comparison failed",cause);
            } finally {
                // Interrupt any unfinished peer. ExecutorService.close waits for both
                // workers before the caller can close streams or release resources.
                workers.shutdownNow();
            }
        }
    }

    private static Report align(List<Key> a,List<Key> b,Options options) {
        var matches=new ArrayList<Match>();
        for (var pair:PageAlignment.align(a,b)) {
            matches.add(new Match(pair.left(),pair.right(),Kind.valueOf(pair.kind().name()),pair.ambiguous()));
        }
        return new Report(options.dpi(),matches);
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Print comparison interrupted");
    }

    private static List<Key> index(DocumentJob.Source source,Options options) throws IOException {
        return index(source,options,RasterSource.require());
    }

    private static List<Key> index(DocumentJob.Source source,Options options,RasterSource raster) throws IOException {
        int dpi=options.dpi();
        var keys=new ArrayList<Key>();
        DocumentJob.run(source,new DocumentJob.Target() {
            long remaining=1_000_000_000L;
            @Override public DocumentJob.Capabilities capabilities() {
                return new DocumentJob.Capabilities(true,true,true,true,true);
            }
            @Override public void accept(Page page) throws IOException {
                checkInterrupted();
                int w=RasterSource.pixels(page.width(),dpi), h=RasterSource.pixels(page.height(),dpi);
                int rows=Math.min(128,h);
                if ((remaining-=(long)w*h)<0) throw new IOException("Job comparison pixel limit");
                final MessageDigest digest;
                try { digest=MessageDigest.getInstance("SHA-256"); }
                catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
                byte[] line=new byte[w*3];
                raster.read(page,w,h,rows,(y,count,pixels)->{
                    checkInterrupted();
                    for (int row=0;row<count;row++) {
                        for (int x=0;x<w;x++) {
                            int argb=pixels[row*w+x];
                            line[x*3]=(byte)(argb>>>16);
                            line[x*3+1]=(byte)(argb>>>8);
                            line[x*3+2]=(byte)argb;
                        }
                        for (PixelRegion box:options.ignore()) {
                            int offset=y+row-box.y();
                            if (offset>=0 && offset<box.height() && box.x()<w) {
                                int end=box.x()+Math.min(w-box.x(),box.width());
                                Arrays.fill(line,box.x()*3,end*3,(byte)255);
                            }
                        }
                        digest.update(line);
                    }
                });
                details(digest,page,options);
                keys.add(new Key(page.width(),page.height(),HexFormat.of().formatHex(digest.digest())));
            }
        },DocumentJob.Limits.DEFAULT);
        if (keys.isEmpty()) throw new IOException("Cannot compare empty job");
        return keys;
    }
}
