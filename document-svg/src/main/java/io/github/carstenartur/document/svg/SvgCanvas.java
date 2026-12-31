package io.github.carstenartur.document.svg;

import io.github.carstenartur.document.MemoryBudget;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.PageTransform;
import io.github.carstenartur.document.Page.*;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.IdentityHashMap;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

final class SvgCanvas implements Page.Canvas, Page.Pen {
    private final StringBuilder xml = new StringBuilder();
    private final MemoryBudget memory;
    private final MemoryBudget.Lease text;
    private record State(PageTransform transform, int clips) {}
    private State m=new State(PageTransform.IDENTITY,0);
    private final ArrayDeque<State> stack=new ArrayDeque<>();
    private int id;
    private final IdentityHashMap<Object,Integer> symbols=new IdentityHashMap<>();
    private final IdentityHashMap<Object,Integer> photos=new IdentityHashMap<>();

    SvgCanvas(double w,double h,MemoryBudget memory,MemoryBudget.Lease text) {
        this.memory=memory;
        this.text=text;
        if(!(w>0 && h>0))throw new IllegalArgumentException("Invalid SVG viewport");
        add("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\""+num(w)+"pt\" height=\""+num(h)
                +"pt\" viewBox=\"0 0 "+num(w)+" "+num(h)+"\">");
    }

    private void add(String s) {
        text.require(4L*(xml.length()+(long)s.length()));
        xml.append(s);
    }
    private static String num(double x) {
        if(!Double.isFinite(x))throw new IllegalArgumentException("Invalid SVG coordinate");
        return Math.abs(x)<1e15 && x%1==0 ? Long.toString((long)x) : Double.toString(x);
    }
    private void escape(String s) {
        for(int i=0;i<s.length();) {
            int cp=s.codePointAt(i);
            if(cp==9 || cp==10 || cp==13 || cp>=32 && cp<=0xd7ff || cp>=0xe000 && cp<=0xfffd || cp>=65536) {
                add("&#"+cp+";");
            } else throw new IllegalArgumentException("Invalid XML character");
            i+=Character.charCount(cp);
        }
    }
    private String matrix() {
        var t=m.transform;
        return "matrix("+num(t.a())+" "+num(t.b())+" "+num(t.c())+" "+num(t.d())+" "+num(t.e())+" "+num(t.f())+")";
    }
    String finish() {
        if(!stack.isEmpty())throw new IllegalStateException("Unbalanced SVG state");
        endClips(0);
        add("</svg>");
        return xml.toString();
    }
    private void endClips(int depth) {
        for(int i=m.clips;i>depth;i--)add("</g>");
    }
    public void save() {
        if(stack.size()>=1024)throw new IllegalStateException("SVG state depth");
        stack.push(m);
    }
    public void restore() {
        if(stack.isEmpty())throw new IllegalStateException("Unbalanced SVG restore");
        var old=stack.pop();
        endClips(old.clips);
        m=old;
    }
    public void transform(double a,double b,double c,double d,double e,double f) {
        m=new State(m.transform.concatenate(a,b,c,d,e,f),m.clips);
    }
    public void move(double x,double y){ add("M"+num(x)+" "+num(y)); }
    public void line(double x,double y){ add("L"+num(x)+" "+num(y)); }
    public void curve(double a,double b,double c,double d,double x,double y){
        add("C"+num(a)+" "+num(b)+" "+num(c)+" "+num(d)+" "+num(x)+" "+num(y));
    }
    public void close(){ add("Z"); }
    private void shape(Shape s) {
        add("<path transform=\""+matrix()+"\" d=\"");
        s.trace(this);
        add("\"");
    }
    public void clip(Shape s,boolean evenOdd) {
        if(m.clips>=512)throw new IllegalStateException("SVG clip depth");
        int n=++id;
        add("<defs><clipPath id=\"c"+n+"\">");
        shape(s);
        if(evenOdd)add(" clip-rule=\"evenodd\"");
        add("/></clipPath></defs><g clip-path=\"url(#c"+n+")\">");
        m=new State(m.transform,m.clips+1);
    }
    private void paint(String key,Integer color) {
        if(color==null){ add(" "+key+"=\"none\""); return; }
        String hex=Integer.toHexString((color&0xffffff)|0x1000000).substring(1);
        add(" "+key+"=\"#"+hex+"\"");
        if((color>>>24)!=255)add(" "+key+"-opacity=\""+num((color>>>24)/255.0)+"\"");
    }
    public void path(Shape s,boolean evenOdd,Integer fill,Integer ink,Stroke stroke) {
        shape(s);
        paint("fill",fill);
        if(evenOdd)add(" fill-rule=\"evenodd\"");
        if(ink!=null) {
            paint("stroke",ink);
            double width=stroke.width();
            if(width<0 || stroke.miter()<1)throw new IllegalArgumentException("Invalid SVG stroke");
            if(width==0)add(" vector-effect=\"non-scaling-stroke\"");
            add(" stroke-width=\""+num(width==0?1:width)+"\" stroke-miterlimit=\""+num(stroke.miter())+"\"");
            String cap=switch(stroke.cap()){case 0->"butt";case 1->"round";case 2->"square";
                default->throw new IllegalArgumentException("Invalid cap");};
            String join=switch(stroke.join()){case 0->"miter";case 1->"round";case 2->"bevel";
                default->throw new IllegalArgumentException("Invalid join");};
            add(" stroke-linecap=\""+cap+"\" stroke-linejoin=\""+join+"\"");
            if(!stroke.dash().isEmpty()) {
                add(" stroke-dasharray=\"");
                boolean positive=false;
                for(double length:stroke.dash()){
                    if(length<0)throw new IllegalArgumentException("Negative dash");
                    positive|=length>0;
                    add(num(length)+" ");
                }
                if(!positive)throw new IllegalArgumentException("Zero dash pattern");
                add("\" stroke-dashoffset=\""+num(stroke.phase())+"\"");
            }
        }
        add("/>");
    }
    public void symbol(Object key,int cost,Shape s,boolean evenOdd,int fill,Integer cmyk) {
        symbol(key,cost,s,evenOdd,fill);
    }
    public void symbol(Object key,int cost,Shape s,boolean evenOdd,int fill) {
        Integer ref=symbols.get(key);
        if(ref==null) {
            if(key==null || symbols.size()>=2048) {
                path(s,evenOdd,fill,null,null);
                return;
            }
            ref=++id;
            add("<defs><path id='s"+ref+"' d='");
            s.trace(this);
            add("'/></defs>");
            symbols.put(key,ref);
        }
        add("<use href='#s"+ref+"' transform='"+matrix()+"'");
        if(evenOdd)add(" fill-rule='evenodd'");
        paint("fill",fill);
        add("/>");
    }
    public void text(String family,String value,double size,double x,double y,int color) {
        if(!(size>0))throw new IllegalArgumentException("Invalid SVG font size");
        add("<text xml:space=\"preserve\" transform=\""+matrix()+"\" x=\""+num(x)+"\" y=\""+num(y)
                +"\" font-size=\""+num(size)+"\" font-family=\"");
        escape(family);
        add("\"");
        paint("fill",color);
        add(">");
        escape(value);
        add("</text>");
    }
    public void shade(Gradient g) throws IOException {
        var c=g.coordinates();
        boolean radial=c.size()==6;
        if(!g.extendStart() || !g.extendEnd() || radial && (c.get(2)!=0 || c.get(5)<=0 ||
                Math.hypot(c.get(0)-c.get(3),c.get(1)-c.get(4))>=c.get(5)) ||
                !radial && c.get(0)-c.get(2)==0 && c.get(1)-c.get(3)==0)
            throw new IOException("Unsupported SVG gradient geometry or extension");
        String tag=radial?"radialGradient":"linearGradient";
        String[] keys=radial?new String[]{"fx","fy",null,"cx","cy","r"}:new String[]{"x1","y1","x2","y2"};
        int n=++id;
        add("<defs><"+tag+" id=\"g"+n+"\" gradientUnits=\"userSpaceOnUse\" gradientTransform=\""+matrix()+"\"");
        for(int i=0;i<keys.length;i++)if(keys[i]!=null)add(" "+keys[i]+"=\""+num(c.get(i))+"\"");
        add(">");
        for(Stop stop:g.stops())add("<stop offset=\""+num(stop.offset())+"\" stop-color=\"rgb("
                +num(100*stop.red())+"%,"+num(100*stop.green())+"%,"+num(100*stop.blue())+"%)\"/>");
        add("</"+tag+"></defs><rect width=\"100%\" height=\"100%\" fill=\"url(#g"+n+")\"/>");
    }
    public void jpeg(Object key,int w,int h,Supplier<byte[]> encoded) throws IOException {
        Integer ref=photos.get(key);
        if(ref!=null) {
            add("<use href='#j"+ref+"' transform='"+matrix()+"'/>");
            return;
        }
        byte[] raw=encoded.get();
        if(raw.length<4 || raw[0]!=(byte)255 || raw[1]!=(byte)216)throw new IOException("Invalid JPEG");
        if(key==null || photos.size()>=256)image("jpeg",w,h,raw,true);
        else {
            ref=++id;
            add("<defs><g id='j"+ref+"'>");
            var saved=m;
            m=new State(PageTransform.IDENTITY,0);
            image("jpeg",w,h,raw,true);
            m=saved;
            add("</g></defs><use href='#j"+ref+"' transform='"+matrix()+"'/>");
            photos.put(key,ref);
        }
    }
    private void image(String type,int w,int h,byte[] raw,boolean interpolate) {
        try(var base64=memory.lease()) {
            base64.require(8L*((raw.length+2L)/3));
            add("<image transform=\""+matrix()+"\" width=\""+w+"\" height=\""+h+"\" preserveAspectRatio=\"none\"");
            if(!interpolate)add(" image-rendering=\"pixelated\"");
            add(" href=\"data:image/"+type+";base64,");
            add(Base64.getEncoder().encodeToString(raw));
            add("\"/>");
        }
    }
    public void pixels(int w,int h,int[] argb) { pixels(w,h,argb,false); }
    public void pixels(int w,int h,int[] argb,boolean interpolate) {
        if((long)w*h!=argb.length)throw new IllegalArgumentException("Invalid raster length");
        samples(w,h,i->argb[i],interpolate);
    }
    public void samples(int w,int h,IntUnaryOperator source,boolean interpolate) {
        try(var png=memory.lease()) {
            png.require(Png.size(w,h));
            image("png",1,1,Png.encode(w,h,source),interpolate);
        }
    }
}
