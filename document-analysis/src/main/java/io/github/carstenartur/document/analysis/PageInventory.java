// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.analysis.PrintJob.*;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

/** Count display operations once, outside raster strip replay. Coordinates are page points. */
final class PageInventory implements Page.Canvas {
    private record Transform(double a, double b, double c, double d, double x, double y) {
        double sx() { return Math.hypot(a,b); }
        double sy() { return Math.hypot(c,d); }
    }
    private Transform m = new Transform(1,0,0,1,0,0);
    private final ArrayDeque<Transform> stack = new ArrayDeque<>();
    private final Set<String> settings = new LinkedHashSet<>();
    List<String> settings() { return List.copyOf(settings); }
    private final Set<String> fonts = new LinkedHashSet<>();
    private final List<Finding> findings = new ArrayList<>();
    private long imagePixels;
    private int paths, images, text, gradients;
    private boolean color;
    private int clipDepth;
    private int glyphs;
    private double smallestText=Double.POSITIVE_INFINITY, thinnest=Double.POSITIVE_INFINITY,
            lowestResolution=Double.POSITIVE_INFINITY;
    private final Set<String> spots=new LinkedHashSet<>();
    private boolean overflow,substitution;

    PageMetrics metrics() {
        return new PageMetrics(smallestText,thinnest,lowestResolution,List.copyOf(spots),overflow,substitution);
    }

    int bandRows(int width,int height,int bytes,boolean preview) {
        // A change of local origin can change rounding for native text, images
        // and graphics. Keep their established grids. Only grow unmasked glyph
        // pages and empty pages, with at most one million destination pixels.
        boolean simple=paths==glyphs && images==0 && text==0 && gradients==0 && clipDepth==0;
        int rows=io.github.carstenartur.document.raster.RasterPage.bandRows(
                width,height,simple ? Math.min(bytes,4_000_000) : bytes,clipDepth);
        return simple ? rows : Math.min(preview ? 96 : 192,rows);
    }
    @Override public void glyph(Page.Shape shape,boolean evenOdd,int fill) {
        glyphs++;
        path(shape,evenOdd,fill,null,null);
    }

    @Override public boolean inventory() { return true; }
    @Override public void save() { stack.push(m); }
    @Override public void restore() { m = stack.pop(); }
    @Override public void transform(double a,double b,double c,double d,double x,double y) {
        m = new Transform(m.a*a+m.c*b,m.b*a+m.d*b,m.a*c+m.c*d,m.b*c+m.d*d,
                m.a*x+m.c*y+m.x,m.b*x+m.d*y+m.y);
    }
    @Override public void clip(Page.Shape shape, boolean evenOdd) {
        clipDepth=Math.max(clipDepth,Math.min(65,stack.size()+1));
    }
    @Override public void path(Page.Shape shape,boolean evenOdd,Integer fill,Integer ink,Page.Stroke stroke) {
        swatch(fill);
        swatch(ink);
        if (ink!=null && stroke!=null) thinnest=Math.min(thinnest,stroke.width()*Math.min(m.sx(),m.sy()));
        if (ink != null && stroke != null && stroke.width()*Math.min(m.sx(),m.sy()) < .25)
            flag(Severity.WARNING,"HAIRLINE","Stroke below 0.25 pt on a transformed axis");
        paths++;
    }
    @Override public void text(String family,String value,double size,double x,double y,int paint) {
        resource("font",family);
        swatch(paint);
        if (!value.isEmpty()) smallestText=Math.min(smallestText,size*m.sy());
        if (!value.isEmpty() && size*m.sy() < 5) flag(Severity.WARNING,"SMALL_TEXT","Text below 5 pt");
        text++;
    }
    @Override public void resource(String type,String value) {
        if (type.equals("font-size-pt")) {
            double size=Double.parseDouble(value);
            if (size>=0) smallestText=Math.min(smallestText,size);
            return;
        }
        if (type.equals("has-substitution")) {
            substitution=true;
            return;
        }
        if (type.equals("substitution")) substitution=true;
        if (type.equals("spot") && !spots.contains(value)) {
            if (spots.size()<64 && value.length()<=128) spots.add(value);
            else overflow=true;
        }
        if (settings.size()<256 && !type.equals("font"))
            settings.add(type+"="+value.substring(0,Math.min(value.length(),192)));
        switch (type) {
            case "font" -> {
                if (fonts.size()<128) fonts.add(value.substring(0,Math.min(value.length(),128)));
                else if (!fonts.contains(value)) flag(Severity.WARNING,"FONT_LIMIT","Font inventory truncated");
            }
            case "spot" -> flag(Severity.INFO,"SPOT","Check named ink " + value.substring(0,Math.min(value.length(),96)));
            case "substitution" -> flag(Severity.WARNING,"FONT_SUBSTITUTION",value.substring(0,Math.min(value.length(),192)),-1);
            case "duplex" -> flag(Severity.INFO,"DUPLEX",value,-1);
            default -> { /* Unknown producer-specific hint */ }
        }
    }
    @Override public void shade(Page.Gradient gradient) { shadingResource(); }
    @Override public void shadingResource() { gradients++; }
    @Override public void pixels(int w,int h,int[] argb) { image(w,h,m.sx(),m.sy()); }
    @Override public void pixels(int w,int h,int[] argb,boolean interpolate) { pixels(w,h,argb); }
    @Override public void samples(int w,int h,IntUnaryOperator source,boolean interpolate) {
        image(w,h,m.sx(),m.sy());
    }
    @Override public void processPixels(Page.ProcessImage input) {
        image(input.pixelWidth(),input.pixelHeight(),m.sx(),m.sy());
    }
    @Override public void jpeg(Object key,int w,int h,Supplier<byte[]> data) {
        image(w,h,m.sx()*w,m.sy()*h);
    }
    @Override public void printPaint(boolean overprint,Page.Screen screen) {
        if (overprint) {
            resource("overprint","true");
            flag(Severity.INFO,"OVERPRINT","Verify overprinting on the target device");
        }
        if (screen != null) {
            resource("screen",screen.width()+"x"+screen.height());
            flag(Severity.INFO,"SCREEN","Device screening requested");
        }
    }
    private void image(int w,int h,double width,double height) {
        if (width>0) lowestResolution=Math.min(lowestResolution,w*72.0/width);
        if (height>0) lowestResolution=Math.min(lowestResolution,h*72.0/height);
        imagePixels = Math.addExact(imagePixels,(long)w*h);
        if (w*72.0 < width*150 || h*72.0 < height*150)
            flag(Severity.WARNING,"LOW_DPI","Image below 150 ppi on a transformed axis");
        images++;
    }
    private void swatch(Integer value) {
        if (value == null || color) return;
        int r = value>>16&255, g = value>>8&255, b = value&255;
        if (r != g || g != b) {
            flag(Severity.INFO,"COLOR_PAINT","First chromatic paint, possibly clipped or covered");
            color = true;
        }
    }
    private void flag(Severity severity,String code,String message) {
        flag(severity,code,message,paths+images+text+gradients);
    }
    private void flag(Severity severity,String code,String message,int operation) {
        if (findings.size()<63) findings.add(new Finding(severity,code,message,operation));
        else if (findings.size()==63) findings.add(new Finding(Severity.WARNING,"TRUNCATED","Further findings omitted",-1));
    }
    Resources resources(int runs) {
        return new Resources(paths,images,Math.max(text,runs),gradients,imagePixels,List.copyOf(fonts));
    }
    List<Finding> report(Coverage coverage) {
        if (coverage.appearance()==Appearance.BLANK)
            findings.add(new Finding(Severity.INFO,"BLANK","No marks visible at scan resolution",-1));
        else if (coverage.appearance()==Appearance.COLOR && coverage.colored()<.005)
            findings.add(new Finding(Severity.WARNING,"TRACE_COLOR","Visible color on less than 0.5% of the page",-1));
        return List.copyOf(findings);
    }
}
