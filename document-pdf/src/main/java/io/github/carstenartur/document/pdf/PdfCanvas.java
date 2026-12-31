package io.github.carstenartur.document.pdf;

import static io.github.carstenartur.document.pdf.PdfDocument.num;

import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.Page.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;

final class PdfCanvas implements Page.Canvas, Page.Pen {
    private final PdfDocument doc;
    private final StringBuilder code = new StringBuilder();
    private final LinkedHashSet<Integer> images = new LinkedHashSet<>();
    private final LinkedHashSet<Integer> shades = new LinkedHashSet<>();
    private int font, depth;
    private double minX = Double.POSITIVE_INFINITY, minY = minX, maxX = -minX, maxY = -minX;

    private void include(double x, double y) {
        minX = Math.min(minX, x);
        minY = Math.min(minY, y);
        maxX = Math.max(maxX, x);
        maxY = Math.max(maxY, y);
    }

    String bounds() {
        return "["
                + num(minX - 1)
                + " "
                + num(minY - 1)
                + " "
                + num(maxX + 1)
                + " "
                + num(maxY + 1)
                + "]";
    }

    @Override
    public void symbol(Object key, int cost, Shape shape, boolean evenOdd, int fill)
            throws IOException {
        symbol(key,cost,shape,evenOdd,fill,null);
    }

    @Override public void symbol(Object key,int cost,Shape shape,boolean evenOdd,int fill,Integer cmyk)
            throws IOException {
        int id = doc.symbol(key, cost, shape, evenOdd, fill, doc.press == null ? null : cmyk);
        if (id == 0) path(shape,evenOdd,fill,null,null,cmyk,null);
        else {
            images.add(id);
            op("/I" + id + " Do");
        }
    }

    PdfCanvas(PdfDocument doc) {
        this.doc = doc;
    }

    private void op(String op, double... values) {
        for (double v : values) code.append(num(v)).append(' ');
        code.append(op).append('\n');
        if (code.length() > 16777216) throw new IllegalArgumentException("PDF page content limit");
    }

    @Override
    public void save() {
        if (++depth > 28) throw new IllegalArgumentException("Graphics stack limit");
        op("q");
    }

    @Override
    public void restore() {
        if (--depth < 0) throw new IllegalArgumentException("Graphics stack underflow");
        op("Q");
    }

    @Override
    public void transform(double a, double b, double c, double d, double e, double f) {
        op("cm", a, b, c, d, e, f);
    }

    @Override
    public void move(double x, double y) {
        include(x, y);
        op("m", x, y);
    }

    @Override
    public void line(double x, double y) {
        include(x, y);
        op("l", x, y);
    }

    @Override
    public void curve(double a, double b, double c, double d, double x, double y) {
        include(a, b);
        include(c, d);
        include(x, y);
        op("c", a, b, c, d, x, y);
    }

    @Override
    public void close() {
        op("h");
    }

    @Override
    public void clip(Shape shape, boolean evenOdd) {
        shape.trace(this);
        op(evenOdd ? "W* n" : "W n");
    }

    private void paint(String op, int color, Integer cmyk) {
        if ((color >>> 24) != 255)
            throw new IllegalArgumentException("Translucent vector paint unsupported");
        if (doc.press == null) {
            op(op, ((color >> 16) & 255) / 255., ((color >> 8) & 255) / 255., (color & 255) / 255.);
        } else {
            int ink = cmyk == null ? doc.press.colors.convert(color) : cmyk;
            op(op.equals("rg") ? "k" : "K", (ink >>> 24) / 255., ((ink >>> 16) & 255) / 255.,
                    ((ink >>> 8) & 255) / 255., (ink & 255) / 255.);
        }
    }

    @Override
    public void path(Shape shape, boolean evenOdd, Integer fill, Integer ink, Stroke stroke) {
        path(shape,evenOdd,fill,ink,stroke,null,null);
    }

    @Override public void path(Shape shape, boolean evenOdd, Integer fill, Integer ink, Stroke stroke,
                               Integer fillCmyk, Integer strokeCmyk) {
        if (fill != null) paint("rg", fill, fillCmyk);
        if (ink != null) {
            paint("RG", ink, strokeCmyk);
            op("w", stroke.width());
            op("J", stroke.cap());
            op("j", stroke.join());
            op("M", stroke.miter());
            code.append('[');
            for (double d : stroke.dash()) code.append(num(d)).append(' ');
            code.append("] ");
            op("d", stroke.phase());
        }
        shape.trace(this);
        op(fill == null ? "S" : (ink == null ? "f" : "B") + (evenOdd ? "*" : ""));
    }

    @Override
    public void text(String family, String text, double size, double x, double y, int color)
            throws IOException {
        text(family,text,size,x,y,color,null);
    }

    @Override public void text(String family,String text,double size,double x,double y,int color,Integer cmyk)
            throws IOException {
        if (text.isEmpty()) return;
        if (family.startsWith("AFPEmbedded") || family.startsWith("Vertical"))
            throw new IOException("Unresolved embedded font");
        font = doc.fontId();
        paint("rg", color, cmyk);
        code.append("BT /F ");
        op("Tf", size);
        op("Tm", 1, 0, 0, -1, x, y);
        // A PDF 1.6 string holds at most 32767 bytes. Preserve the running text position.
        String encoded = doc.encode(text);
        int part = 16383 * 4;
        for (int i = 0; i < encoded.length(); ) {
            int end = i + Math.min(encoded.length() - i, part);
            code.append('<').append(encoded,i,end).append("> Tj ");
            i = end;
        }
        code.append("ET\n");
    }

    private void image(int id, int w, int h) {
        images.add(id);
        save();
        transform(w, 0, 0, -h, 0, h);
        op("/I" + id + " Do");
        restore();
    }

    @Override
    public void jpeg(Object key, int w, int h, java.util.function.Supplier<byte[]> source)
            throws IOException {
        image(doc.photo(key, w, h, source), w, h);
    }

    @Override
    public void pixels(int w, int h, int[] argb) throws IOException {
        pixels(w,h,argb,false);
    }

    @Override public void shade(Page.Gradient gradient) throws IOException {
        int id=doc.reserve();
        String space = "/DeviceRGB";
        if (doc.press != null) {
            boolean process = gradient.stops().getFirst().cmyk() != null;
            for (Page.Stop stop : gradient.stops())
                if (process != (stop.cmyk() != null)) throw new IOException("Mixed gradient color spaces");
            space = process ? "/DeviceCMYK" : doc.press.gradientSpace(doc);
        }
        doc.object(id, PdfShading.gradient(gradient, space));
        shades.add(id);
        op("/Sh"+id+" sh");
    }

    @Override public void pixels(int w,int h,int[] argb,boolean interpolate) throws IOException {
        if (interpolate && doc.archival) throw new IOException("PDF/A requires interpolation off");
        if ((long) w * h != argb.length) throw new IOException("Invalid PDF raster length");
        raster(w,h,argb,null,interpolate);
    }

    @Override public void processPixels(ProcessImage source) throws IOException {
        if (doc.press == null) {
            Page.Canvas.super.processPixels(source);
            return;
        }
        doc.press.requireMatchingProfile(source.sourceProfile());
        raster(source.pixelWidth(),source.pixelHeight(),null,source,false);
    }

    private static void writeInks(ProcessImage image,int count,java.io.OutputStream dest) throws IOException {
        byte[] buffer = new byte[4 * Math.min(count, 16384)];
        int pos = 0;
        for (int i = 0; i < count; i++) {
            int ink = image.ink(i);
            buffer[pos++] = (byte)(ink >>> 24);
            buffer[pos++] = (byte)(ink >>> 16);
            buffer[pos++] = (byte)(ink >>> 8);
            buffer[pos++] = (byte)ink;
            if (pos == buffer.length) {
                dest.write(buffer);
                pos = 0;
            }
        }
        if (pos > 0) dest.write(buffer,0,pos);
    }

    private void raster(int w,int h,int[] argb,ProcessImage source,boolean interpolate) throws IOException {
        if (w < 1 || h < 1 || (long) w * h > 16000000) throw new IOException("Invalid PDF raster");
        String dict =
                "/Type /XObject /Subtype /Image /Width "
                        + w
                        + " /Height "
                        + h
                        + (interpolate ? " /Interpolate true" : "")
                        + " /BitsPerComponent 8 /ColorSpace ";
        String mask = "";
        byte[] coverage = null;
        for (int i=0;i<w*h;i++) {
            int alpha = source == null ? argb[i] >>> 24 : source.alpha(i);
            if (alpha == 255) continue;
            if (alpha < 0 || alpha > 255) throw new IOException("Invalid raster alpha");
            if (coverage == null) {
                coverage = new byte[w*h];
                java.util.Arrays.fill(coverage,(byte)255);
            }
            coverage[i] = (byte)alpha;
        }
        if (coverage != null) mask = " /SMask " + doc.stream(dict + "/DeviceGray", coverage) + " 0 R";
        if (doc.press != null) {
            image(doc.cmykImage(dict + "/DeviceCMYK" + mask, out -> {
                if (source == null) doc.press.colors.pixels(argb, out);
                else writeInks(source,w*h,out);
            }), 1, 1);
            return;
        }
        byte[] rgb = new byte[3 * argb.length];
        int i = 0;
        for (int p : argb) {
            rgb[i++] = (byte) (p >>> 16);
            rgb[i++] = (byte) (p >>> 8);
            rgb[i++] = (byte) p;
        }
        image(doc.stream(dict + "/DeviceRGB" + mask, rgb), 1, 1);
    }

    byte[] content() {
        if (depth != 0) throw new IllegalArgumentException("Unbalanced graphics state");
        return code.toString().getBytes(StandardCharsets.US_ASCII);
    }

    String resources() {
        StringBuilder r = new StringBuilder("/XObject << ");
        for (int id : images) r.append("/I").append(id).append(' ').append(id).append(" 0 R ");
        r.append(">>");
        if(!shades.isEmpty()){
            r.append(" /Shading << ");
            for(int id:shades)r.append("/Sh").append(id).append(' ').append(id).append(" 0 R ");
            r.append(">>");
        }
        if (font != 0) r.append(" /Font << /F ").append(font).append(" 0 R >>");
        return r.toString();
    }
}
