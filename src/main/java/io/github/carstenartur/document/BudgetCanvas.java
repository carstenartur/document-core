package io.github.carstenartur.document;

import java.io.IOException;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

/** Forward optional fast paths as well as ordinary marks. Never flatten unsupported content silently. */
final class BudgetCanvas implements Page.Canvas {
    private final Page.Canvas out;
    private final DocumentJob.Delivery job;
    private final DocumentJob.Capabilities caps;

    BudgetCanvas(Page.Canvas out, DocumentJob.Delivery job, DocumentJob.Capabilities caps) {
        this.out = out;
        this.job = job;
        this.caps = caps;
    }

    private void require(boolean supported, String feature) throws IOException {
        if (!supported) {
            job.failed = true;
            throw new IOException("Page " + job.pages + " requires " + feature);
        }
    }

    private Page.Shape bounded(Page.Shape shape) {
        job.spend(1);
        return pen -> shape.trace(new Page.Pen() {
            public void move(double x,double y) { job.spend(1); pen.move(x,y); }
            public void line(double x,double y) { job.spend(1); pen.line(x,y); }
            public void curve(double a,double b,double c,double d,double x,double y) {
                job.spend(1);
                pen.curve(a,b,c,d,x,y);
            }
            public void close() { job.spend(1); pen.close(); }
        });
    }

    public boolean inventory() { return out.inventory(); }
    public void shadingResource() { job.spend(1); out.shadingResource(); }
    public void resource(String type,String value) { job.spend(1); out.resource(type,value); }
    public Band band() { return out.band(); }
    public boolean outsideBand(double x0,double y0,double x1,double y1) {
        if (!out.outsideBand(x0,y0,x1,y1)) return false;
        job.spend(1);
        return true;
    }
    public void save() { job.spend(1); out.save(); }
    public void restore() { job.spend(1); out.restore(); }
    public void transform(double a,double b,double c,double d,double e,double f) {
        job.spend(1);
        out.transform(a,b,c,d,e,f);
    }
    public void clip(Page.Shape s,boolean evenOdd) { out.clip(bounded(s),evenOdd); }
    public void path(Page.Shape s,boolean evenOdd,Integer fill,Integer ink,Page.Stroke stroke) {
        out.path(bounded(s),evenOdd,fill,ink,stroke);
    }
    public void path(Page.Shape s,boolean evenOdd,Integer fill,Integer ink,Page.Stroke stroke,
                     Integer fillCmyk,Integer strokeCmyk) {
        out.path(bounded(s),evenOdd,fill,ink,stroke,fillCmyk,strokeCmyk);
    }
    public void glyph(Page.Shape s,boolean evenOdd,int fill) {
        out.glyph(bounded(s),evenOdd,fill);
    }
    public void graphic(Page.Shape s,boolean evenOdd,Integer fill,Integer ink,Page.Stroke stroke) {
        out.graphic(bounded(s),evenOdd,fill,ink,stroke);
    }
    public void symbol(Object key,int cost,Page.Shape s,boolean evenOdd,int fill) throws IOException {
        out.symbol(key,cost,bounded(s),evenOdd,fill);
    }
    public void symbol(Object key,int cost,Page.Shape s,boolean evenOdd,int fill,Integer cmyk) throws IOException {
        out.symbol(key,cost,bounded(s),evenOdd,fill,cmyk);
    }
    public void text(String family,String text,double size,double x,double y,int color) throws IOException {
        require(caps.text() || text.isEmpty(),"text");
        job.spend(1L + text.length());
        out.text(family,text,size,x,y,color);
    }
    public void text(String family,String text,double size,double x,double y,int color,Integer cmyk) throws IOException {
        require(caps.text() || text.isEmpty(),"text");
        job.spend(1L + text.length());
        out.text(family,text,size,x,y,color,cmyk);
    }
    public void printPaint(boolean overprint,Page.Screen screen) throws IOException {
        require(caps.printPreview(),"print preview");
        job.spend(1);
        out.printPaint(overprint,screen);
    }
    public void shade(Page.Gradient gradient) throws IOException {
        require(caps.gradients(),"gradient shading");
        job.spend(1L + gradient.stops().size());
        out.shade(gradient);
    }
    public void jpeg(Object key,int w,int h,Supplier<byte[]> data) throws IOException {
        require(caps.jpeg(),"JPEG");
        job.image(w,h);
        out.jpeg(key,w,h,data);
    }
    public void pixels(int w,int h,int[] argb) throws IOException {
        job.image(w,h);
        out.pixels(w,h,argb);
    }
    public void pixels(int w,int h,int[] argb,boolean interpolate) throws IOException {
        require(!interpolate || caps.interpolation(),"interpolation");
        job.image(w,h);
        out.pixels(w,h,argb,interpolate);
    }
    public void processPixels(Page.ProcessImage image) throws IOException {
        job.image(image.pixelWidth(),image.pixelHeight());
        out.processPixels(image);
    }
    public void samples(int w,int h,IntUnaryOperator source,boolean interpolate) throws IOException {
        require(!interpolate || caps.interpolation(),"interpolation");
        job.image(w,h);
        out.samples(w,h,source,interpolate);
    }
}
