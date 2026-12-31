// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.desktop.PageComparison.Box;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.StringJoiner;

/** Configurable production checks on output sides. Address checks test occupancy, not content. */
public final class Preflight implements StudySink {
    private final FormStudy forms=new FormStudy();
    private final StringJoiner pages=new StringJoiner(",","[","]");
    private final int dpi;
    private final double font,stroke,ppi,limit,marked,paperWidth,paperHeight,rate,trace;
    private final Set<String> allowed;
    private final String blanks;
    private final Box address;
    private final boolean noFallback;
    private int width,height,peak,count,candidates;
    private double grams;
    private PageMetrics metrics;
    private ColorReview.Region region;
    private boolean occupied,failed;

    public Preflight(Properties config,int dpi) {
        this.dpi=dpi;
        var p=new Properties();
        p.putAll(config);
        if (dpi<1 || dpi>1200) throw new IllegalArgumentException("Invalid dpi");
        font=read(p,"minFontPt",0,10000);
        stroke=read(p,"minStrokePt",0,10000);
        ppi=read(p,"minImagePpi",0,100000);
        limit=read(p,"maxInkPercent",200,200);
        marked=read(p,"maxMarkedPercent",100,100);
        paperWidth=read(p,"widthPt",0,100000);
        paperHeight=read(p,"heightPt",0,100000);
        rate=read(p,"gramsPerSquareMetre",0,10000);
        trace=read(p,"traceColorPercent",.5,100);
        String names=(String)p.remove("allowedSpots");
        allowed=names==null ? null : new HashSet<>(Arrays.asList(names.split(",",-1)));
        blanks=(String)p.getOrDefault("blank","allow");
        p.remove("blank");
        if (!List.of("allow","reject","even-only").contains(blanks)) throw new IllegalArgumentException("Invalid blank rule");
        String substitute=(String)p.remove("rejectSubstitution");
        if (substitute!=null && !List.of("true","false").contains(substitute))
            throw new IllegalArgumentException("Invalid substitution rule");
        noFallback="true".equals(substitute);
        String rect=(String)p.remove("addressPixels");
        if (rect==null) address=null;
        else {
            var a=Arrays.stream(rect.split(",",-1)).mapToInt(Integer::parseInt).toArray();
            if (a.length!=4) throw new IllegalArgumentException("Invalid address rectangle");
            address=new Box(a[0],a[1],a[2],a[3]);
        }
        if (!p.isEmpty()) throw new IllegalArgumentException("Unknown profile keys "+p.keySet());
    }
    private static double read(Properties p,String key,double fallback,double max) {
        String value=(String)p.remove(key);
        if (value==null) return fallback;
        double v=Double.parseDouble(value);
        if (!(v>=0 && v<=max)) throw new IllegalArgumentException("Invalid "+key);
        return v;
    }
    @Override public void beginSide(int w,int h) {
        forms.beginSide(w,h);
        region=new ColorReview.Region();
        width=w;
        height=h;
        peak=0;
        occupied=false;
    }
    @Override public void metrics(PageMetrics value) { metrics=value; }
    @Override public void strip(int top,int rows,int[] pixels) {
        forms.strip(top,rows,pixels);
        region.add(top,width,rows,pixels);
        for (int i=0;i<rows*width;i++) {
            int p=pixels[i];
            if ((p&0xffffff)==0xffffff) continue;
            int r=p>>16&255,g=p>>8&255,b=p&255;
            peak=Math.max(peak,255+2*Math.max(r,Math.max(g,b))-r-g-b);
            if (address!=null && !occupied) {
                int x=i%width-address.x(),y=top+i/width-address.y();
                occupied=x>=0 && x<address.width() && y>=0 && y<address.height();
            }
        }
    }
    @Override public void accept(PrintJob.Side side) {
        var errors=new StringJoiner(",","[","]");
        var c=side.coverage();
        if (metrics.fontPt()<font) errors.add("\"FONT_SIZE\"");
        if (metrics.strokePt()<stroke) errors.add("\"STROKE_WIDTH\"");
        if (metrics.imagePpi()<ppi) errors.add("\"RESOLUTION\"");
        if (peak*100.0/255>limit) errors.add("\"INK_LIMIT\"");
        if (c.marked()*100>marked) errors.add("\"MARKED_AREA\"");
        if (paperWidth>0 && Math.abs(side.width()-paperWidth)>.5
                || paperHeight>0 && Math.abs(side.height()-paperHeight)>.5) errors.add("\"PAPER\"");
        if (allowed!=null && (metrics.truncated() || !allowed.containsAll(metrics.spots()))) errors.add("\"SPOT\"");
        if (c.appearance()==PrintJob.Appearance.BLANK && (blanks.equals("reject")
                || blanks.equals("even-only") && side.number()%2==1)) errors.add("\"BLANK\"");
        if (address!=null && (!occupied || address.x()>width-address.width() || address.y()>height-address.height()))
            errors.add("\"ADDRESS\"");
        if (noFallback && metrics.substitution()) errors.add("\"SUBSTITUTION\"");
        failed|=errors.length()>2;
        boolean candidate=c.colored()>0 && c.colored()*100<=trace;
        if (candidate) candidates++;
        var bounds=region.bounds();
        String box=bounds==null ? "null" : "["+bounds.x()+","+bounds.y()+","+bounds.width()+","+bounds.height()+"]";
        double area=side.width()*side.height()*(.0254/72)*(.0254/72);
        double mass=c.plates().values().stream().mapToDouble(Double::doubleValue).sum()*area*rate;
        grams+=mass;
        forms.finishSide(side.number());
        pages.add("{\"page\":"+side.number()+",\"metrics\":"+metrics.json()+",\"peakInkPercent\":"+peak*100.0/255
                +",\"grams\":"+(rate>0 ? Double.toString(mass) : "null")+",\"colorBounds\":"+box
                +",\"colorPercent\":"+100*c.colored()+",\"candidate\":"+candidate+",\"violations\":"+errors
                +",\"interpretationNanos\":"+side.interpretationNanos()+",\"rasterNanos\":"+side.rasterNanos()+"}");
        if (++count>10000 || pages.length()>32_000_000) throw new IllegalArgumentException("Review report too large");
    }
    public boolean failed() { return failed; }
    public String json() {
        if (count==0) throw new IllegalStateException("Empty job");
        return "{\"dpi\":"+dpi+",\"method\":\"RGB_ESTIMATE\",\"failed\":"+failed+",\"candidates\":"+candidates
                +",\"grams\":"+(rate>0 ? Double.toString(grams) : "null")+",\"pages\":"+pages+",\"forms\":"+forms.json()+"}";
    }
}
