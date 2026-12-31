// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

/** Single inventory pass, without decoding JPEGs or requesting pixel samples. */
public final class ResourceInspector implements Page.Canvas, DocumentJob.Target {
    private final ResourceAudit audit=new ResourceAudit();
    private final IdentityHashMap<Object,Boolean> symbols=new IdentityHashMap<>();
    private final Supplier<ResourceAudit> nativeFonts;
    private int number;
    private boolean fallback;

    private ResourceInspector(Supplier<ResourceAudit> nativeFonts) { this.nativeFonts=nativeFonts; }

    /** The optional supplier exposes native font usage for the current page only. */
    public static String inspect(DocumentJob.Source source,Supplier<ResourceAudit> nativeFonts) throws IOException {
        var sink=new ResourceInspector(nativeFonts);
        DocumentJob.run(source,sink,DocumentJob.Limits.DEFAULT);
        if (sink.number==0) throw new IOException("Empty job");
        return sink.audit.json();
    }

    @Override public DocumentJob.Capabilities capabilities() {
        return new DocumentJob.Capabilities(true,true,true,true,true);
    }
    @Override public void accept(Page page) throws IOException {
        audit.page(++number);
        fallback=false;
        if (nativeFonts!=null) audit.includeFonts(nativeFonts.get());
        page.replay(this);
        symbols.clear();
    }
    @Override public boolean inventory() { return true; }
    @Override public void resource(String type,String value) {
        if (type.equals("substitution")) {
            audit.substitution(value);
            if (nativeFonts==null) fallback=true;
        }
    }
    @Override public void text(String family,String value,double size,double x,double y,int paint) {
        int missing=0,total=0;
        for (int i=0;i<value.length();) {
            int cp=value.codePointAt(i);
            i+=Character.charCount(cp);
            total++;
            if (cp==0xfffd || cp>=0xd800 && cp<=0xdfff) missing++;
        }
        audit.font(family,fallback,total-missing,missing);
    }
    @Override public void symbol(Object key,int cost,Page.Shape shape,boolean evenOdd,int fill,Integer cmyk) {
        boolean repeated=symbols.containsKey(key);
        boolean tracked=repeated || symbols.size()<4096;
        if (tracked && !repeated) symbols.put(key,true);
        audit.symbol(repeated,tracked);
    }
    @Override public void symbol(Object key,int cost,Page.Shape shape,boolean evenOdd,int fill) {
        symbol(key,cost,shape,evenOdd,fill,null);
    }
    @Override public void pixels(int w,int h,int[] argb) { audit.image(w,h); }
    @Override public void pixels(int w,int h,int[] argb,boolean interpolate) { audit.image(w,h); }
    @Override public void jpeg(Object key,int w,int h,Supplier<byte[]> data) { audit.image(w,h); }
    @Override public void samples(int w,int h,IntUnaryOperator source,boolean interpolate) { audit.image(w,h); }
    @Override public void processPixels(Page.ProcessImage input) { audit.image(input.pixelWidth(),input.pixelHeight()); }
    @Override public void printPaint(boolean overprint,Page.Screen screen) {}
    @Override public void shadingResource() {}
    @Override public void shade(Page.Gradient gradient) {}
    @Override public void save() {}
    @Override public void restore() {}
    @Override public void transform(double a,double b,double c,double d,double e,double f) {}
    @Override public void clip(Page.Shape shape,boolean evenOdd) {}
    @Override public void path(Page.Shape shape,boolean evenOdd,Integer fill,Integer ink,Page.Stroke stroke) {}
}
