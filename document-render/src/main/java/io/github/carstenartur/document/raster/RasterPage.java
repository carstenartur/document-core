package io.github.carstenartur.document.raster;

import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.PageTransform;
import java.io.IOException;
import io.github.carstenartur.document.MemoryBudget;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.function.Supplier;

/** Bounded, synchronous page replay. Publish pixels only after successful replay. */
public final class RasterPage implements Page.Canvas, Page.Pen, ScanConverter.Segments {
    private final int width, height;
    private final int[] pixels;
    private final ScanConverter scan;
    @FunctionalInterface public interface Jpeg {
        int[] decode(byte[] encoded,int width,int height) throws IOException;
    }
    private Jpeg decoder;
    public record Tile(int x,int y,int width,int height,int[] argb) {
        public Tile { argb=argb.clone(); }
        @Override public int[] argb(){return argb.clone();}
    }
    @FunctionalInterface public interface TextPainter {
        Tile draw(String family,String text,double size,int color,double a,double b,double c,double d,
                  double x,double y) throws IOException;
    }
    private TextPainter painter;
    private final ArrayDeque<State> stack = new ArrayDeque<>();
    private record Clip(int left,int top,int right,int bottom,int ql,int qt,int qr,int qb) {}
    private record Paint(boolean overprint,Page.Screen screen){}
    private record State(PageTransform transform, Clip clip, Paint paint, short[] mask) {}
    private PageTransform m;
    private Clip clip;
    private Paint paint;
    private int firstRow;
    private int pageRows;
    @Override public Band band(){
        return new Band(width,pageRows,firstRow,height,clip.left,clip.right,clip.top,clip.bottom);
    }

    @Override public boolean outsideBand(double x0,double y0,double x1,double y1) {
        // Decline rotated/skewed windows and let point() reject extreme coordinates.
        if (m.b()!=0 || m.c()!=0) return false;
        double a=m.d()*y0+m.f(), b=m.d()*y1+m.f();
        if (!(Math.abs(m.a()*x0+m.e())<1e7 && Math.abs(m.a()*x1+m.e())<1e7
                && Math.abs(a)<1e7 && Math.abs(b)<1e7)) return false;
        return Math.max(a,b)<clip.top-1 || Math.min(a,b)>clip.bottom+1;
    }

    @Override public void printPaint(boolean overprint,Page.Screen screen){
        paint=overprint || screen!=null?new Paint(overprint,screen):null;
    }

    // Composite preview. A threshold applies to each complementary RGB density.
    private int preview(int at,int color){
        if(paint==null)return color;
        var screen=paint.screen;
        int threshold=screen==null?-1:screen.thresholds().charAt(
                ((firstRow+at/width)%screen.height())*screen.width()+(at%width)%screen.width());
        int out=color&0xff000000;
        for(int shift=0;shift<=16;shift+=8){
            int component=color>>shift&255;
            if(screen!=null)component=component<255 && 255-component>=threshold?0:255;
            if(paint.overprint)component=(component*(pixels[at]>>shift&255)+127)/255;
            out|=component<<shift;
        }
        return out;
    }
    private short[] strokeMask,spareClip;
    private final double[] strokeVertices=new double[1024];
    private static final int MASK_BYTES = 32_000_000;
    private long maskBytes;

    private int[] kinds = new int[3456];
    private double[] points = new double[kinds.length*6];
    private int count,index;
    private long remaining = 128_000_000;

    private RasterPage(Page page,int w,int h) {
        this(w,h,allocate(page,w,h));
    }

    private static int[] allocate(Page page,int w,int h) {
        return new int[checkedSize(page,w,h)];
    }

    private static int checkedSize(Page page,int w,int h) {
        if(w<=0 || h<=0 || w>16384 || h>16384 || (long)w*h>4_000_000
                || !(page.width()>0 && page.height()>0))
            throw new IllegalArgumentException("Invalid raster size");
        return w*h;
    }

    private RasterPage(int w,int h,int[] storage) {
        width=w;
        height=h;
        pixels=storage;
        scan=new ScanConverter(pixels,w,h);
    }

    private void replay(Page page,int fullHeight,int top,int rows) throws IOException {
        Arrays.fill(pixels,0xffffffff);
        m=new PageTransform(width/page.width(),0,0,fullHeight/page.height(),0,-top);
        clip=new Clip(0,0,width,rows,0,0,width*4,rows*4);
        firstRow=top;
        pageRows=fullHeight;
        paint=null;
        scan.clip=null;
        scan.samplesLeft=Math.max(512_000_000L,1024L*width*rows);
        maskBytes=0;
        remaining=Math.max(128_000_000L,512L*width*rows);
        bounds();
        page.replay(this);
        if(!stack.isEmpty())throw new IOException("Unbalanced graphics state");
    }

    @FunctionalInterface public interface BandSink {
        /** Borrowed row-major ARGB buffer, valid only during this call. */
        void accept(int firstRow,int validRows,int[] pixels) throws IOException;
    }

    /** Select a strip bounded by destination space and simultaneous 16-bit clip masks.
     * Reserve a temporary mask for intersections. Use 65 for unknown clip nesting. */
    public static int bandRows(int width,int height,int bandBytes,int clipDepth) {
        if (width<1 || width>16384 || height<1 || height>32768 || bandBytes<4*width || clipDepth<0 || clipDepth>65)
            throw new IllegalArgumentException("Invalid strip geometry or budget");
        int pixels=Math.min(4_000_000,Math.min(bandBytes/4,MASK_BYTES/2/(clipDepth+1)));
        return Math.min(16384,Math.min(height,pixels/width));
    }

    private static void checkBand(int width,int height,int top,int rows){
        if(height<1 || height>32768 || (long)width*height>100_000_000 ||
                top<0 || rows<=0 || rows>height-top)
            throw new IllegalArgumentException("Invalid raster band");
    }

    /** Replay a repeatable page into one reusable strip. Discard partial output on failure. */
    public static void renderBands(Page page,int width,int height,int rows,BandSink sink) throws IOException {
        renderBands(page,width,height,rows,null,null,sink);
    }

    public static void renderBands(Page page,int width,int height,int rows,Jpeg jpeg,TextPainter text,
                                   BandSink sink) throws IOException {
        renderBands(page,width,height,rows,jpeg,text,sink,null);
    }

    private MemoryBudget.Lease photos;
    static void renderBands(Page page,int width,int height,int rows,Jpeg jpeg,TextPainter text,
                            BandSink sink,MemoryBudget.Lease photos) throws IOException {
        rows=Math.min(rows,height);
        checkBand(width,height,0,rows);
        var target=new RasterPage(page,width,rows);
        target.photos=photos;
        target.read(page,height,rows,jpeg,text,sink);
    }

    private void read(Page page,int fullHeight,int rows,Jpeg jpeg,TextPainter text,BandSink sink)
            throws IOException {
        decoder=jpeg;
        painter=text;
        for(int top=0;top<fullHeight;top+=rows){
            int valid=Math.min(rows,fullHeight-top);
            replay(page,fullHeight,top,valid);
            sink.accept(top,valid,pixels);
        }
    }

    /** Reuse one destination across sequential pages. No page, decoder or borrowed
     * source is cached. The buffer must stay inside the synchronous sink call. */
    public static final class BandBuffer {
        private int[] spare;

        public synchronized void read(Page page,int width,int height,int rows,Jpeg jpeg,
                                      TextPainter text,BandSink sink) throws IOException {
            checkBand(width,height,0,rows);
            int size=checkedSize(page,width,rows);
            int[] buffer=spare;
            spare=null; // Never lend the active strip to a reentrant sink.
            if(buffer==null || buffer.length!=size) buffer=new int[size];
            new RasterPage(width,rows,buffer).read(page,height,rows,jpeg,text,sink);
            spare=buffer;
        }
    }

    /** Scale the full page to the requested dimensions on an opaque white background. */
    public static int[] render(Page page,int width,int height) throws IOException {
        int[] output=allocate(page,width,height);
        new RasterPage(width,height,output).replay(page,height,0,height);
        return output;
    }

    public static String rgba(Page page,int width,int height) throws IOException {
        return rgba(page,width,height,null,null);
    }

    public static String rgba(Page page,int width,int height,Jpeg decoder,TextPainter painter) throws IOException {
        return rgbaBand(page,width,height,0,height,decoder,painter);
    }

    public static String rgbaBand(Page page,int width,int fullHeight,int top,int rows,
                                  Jpeg decoder,TextPainter painter) throws IOException {
        checkBand(width,fullHeight,top,rows);
        var target=new RasterPage(page,width,rows);
        target.decoder=decoder;
        target.painter=painter;
        target.replay(page,fullHeight,top,rows);
        return target.rgbaString(new byte[target.pixels.length*4],rows);
    }

    /** One page, one reusable strip. Discard the reader if replay fails. */
    public static final class BandReader {
        private final Page page;
        private final RasterPage target;
        private final int height;
        private final byte[] bytes;
        public BandReader(Page page,int width,int height,int rows){
            this(page,width,height,rows,null,null);
        }
        public BandReader(Page page,int width,int height,int rows,Jpeg jpeg,TextPainter text){
            checkBand(width,height,0,rows);
            this.page=page;
            this.height=height;
            target=new RasterPage(page,width,rows);
            target.decoder=jpeg;
            target.painter=text;
            bytes=new byte[Math.min(65536,target.pixels.length*4)];
        }
        public boolean fits(int columns,int lines,int rows){
            return columns==target.width && lines==height && rows<=target.height;
        }
        /** Borrow this strip synchronously. Do not retain or mutate the pixel array. */
        public void readArgb(int top, int rows, BandSink sink) throws IOException {
            checkBand(target.width, height, top, rows);
            if (rows > target.height) throw new IllegalArgumentException("Strip too large");
            target.replay(page, height, top, rows);
            sink.accept(top, rows, target.pixels);
        }
        public String read(int top,int rows) throws IOException {
            checkBand(target.width,height,top,rows);
            if(rows>target.height)throw new IllegalArgumentException("Strip too large");
            target.replay(page,height,top,rows);
            return target.rgbaString(bytes.length>=rows*target.width*4?bytes:new byte[rows*target.width*4],rows);
        }
        /** Opaque RGBA in little-endian words. Only the first count words are valid. */
        @FunctionalInterface public interface PixelBlock {
            void put(int offset,int count,int a,int b,int c,int d,int e,int f,int g,int h);
        }
        private static int rgba(int rgb){
            return 0xff000000 | (rgb & 255)<<16 | (rgb & 0xff00) | ((rgb>>>16)&255);
        }
        /** One callback per eight pixels, with no intermediate byte array or string. */
        public void packed(int top,int rows,PixelBlock sink) throws IOException {
            checkBand(target.width,height,top,rows);
            if(rows>target.height)throw new IllegalArgumentException("Strip too large");
            target.replay(page,height,top,rows);
            emitPacked(target.pixels,target.width*rows,0,sink);
        }

        /** Transfer an already rendered opaque ARGB strip. The offset is measured in pixels. */
        public static void emitPacked(int[] p,int n,int offset,PixelBlock sink) {
            if (n<0 || n>p.length || offset<0 || offset>Integer.MAX_VALUE-n)
                throw new IllegalArgumentException("Invalid packed strip");
            int i=0;
            for(;i<=n-8;i+=8)
                sink.put(offset+i,8,rgba(p[i]),rgba(p[i+1]),rgba(p[i+2]),rgba(p[i+3]),
                        rgba(p[i+4]),rgba(p[i+5]),rgba(p[i+6]),rgba(p[i+7]));
            if(i<n){
                int[] tail=new int[8];
                for(int j=0;j<n-i;j++)tail[j]=rgba(p[i+j]);
                sink.put(offset+i,n-i,tail[0],tail[1],tail[2],tail[3],tail[4],tail[5],tail[6],tail[7]);
            }
        }
        /** Emit at most 16,384 opaque pixels per callback in row-major order. */
        public void stream(int top,int rows,java.util.function.Consumer<String> sink) throws IOException {
            checkBand(target.width,height,top,rows);
            if(rows>target.height)throw new IllegalArgumentException("Strip too large");
            target.replay(page,height,top,rows);
            target.streamPixels(bytes,rows,sink);
        }
    }

    private String rgbaString(byte[] bytes,int rows){
        return rgbaRange(bytes,0,width*rows);
    }

    private void streamPixels(byte[] bytes,int rows,java.util.function.Consumer<String> sink){
        for(int i=0;i<width*rows;i+=bytes.length/4)
            sink.accept(rgbaRange(bytes,i,Math.min(width*rows,i+bytes.length/4)));
    }

    private String rgbaRange(byte[] bytes,int first,int end){
        int i=0;
        for(int j=first;j<end;j++) {
            int p=pixels[j];
            bytes[i++]=(byte)(p>>>16);
            bytes[i++]=(byte)(p>>>8);
            bytes[i++]=(byte)p;
            bytes[i++]=(byte)255;
        }
        return new String(bytes,0,i,java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    @Override public void save() {
        if(stack.size()>=64) throw new IllegalArgumentException("Graphics stack limit");
        stack.push(new State(m,clip,paint,scan.clip));
    }

    @Override public void restore() {
        var state=stack.pop();
        m=state.transform;
        clip=state.clip;
        paint=state.paint;
        short[] previous=state.mask;
        if(scan.clip!=null && previous!=scan.clip){
            maskBytes-=2L*pixels.length;
            spareClip=scan.clip;
        }
        scan.clip=previous;
        bounds();
    }

    private static int sample(double position){return (int)Math.ceil(position*4-.5);}

    private void bounds() {
        scan.ql=clip.ql;
        scan.qr=clip.qr;
        scan.qt=clip.qt;
        scan.qb=clip.qb;
        scan.window.left=clip.left;
        scan.window.right=clip.right;
        scan.window.top=clip.top;
        scan.window.bottom=clip.bottom;
    }

    @Override public void transform(double a,double b,double c,double d,double e,double f) {
        m=m.concatenate(a,b,c,d,e,f);
    }

    private void point(int at,double x,double y) {
        double u=m.x(x,y),v=m.y(x,y);
        if (!(Math.abs(u)<1e7 && Math.abs(v)<1e7)) throw new IllegalArgumentException("Invalid path");
        points[at]=u;
        points[at+1]=-v;
    }

    private int add(int kind) {
        if(count==kinds.length){
            if(count>=65536)throw new UnsupportedOperationException("Path exceeds portable raster limit");
            kinds=Arrays.copyOf(kinds,Math.min(65536,count*2));
            points=Arrays.copyOf(points,kinds.length*6);
        }
        kinds[count]=kind;
        return 6*count++;
    }

    @Override public void move(double x,double y){point(add(MOVE),x,y);}
    @Override public void line(double x,double y){point(add(LINE),x,y);}
    @Override public void close(){
        if(count>0 && kinds[count-1]!=CLOSE)add(CLOSE);
    }
    @Override public void curve(double a,double b,double c,double d,double x,double y){
        int at=add(CUBIC);
        point(at,a,b);point(at+2,c,d);point(at+4,x,y);
    }

    @Override public boolean isDone(){return index==count;}
    @Override public void next(){index++;}
    @Override public int currentSegment(double[] data){
        System.arraycopy(points,index*6,data,0,6);
        return kinds[index];
    }

    private void trace(Page.Shape shape) {
        index=count=0;
        shape.trace(this);
    }

    @Override public void clip(Page.Shape shape,boolean evenOdd) {
        trace(shape);
        int n=count;
        if(n>0 && kinds[n-1]==CLOSE)n--;
        if(n==5 && kinds[4]==LINE && ScanConverter.same(points[24],points[0]) && ScanConverter.same(points[25],points[1]))n--;
        if(n!=4){maskClip(evenOdd);return;}
        for(int i=0;i<4;i++) {
            int j=i*6,k=(j+6)%24,l=(k+6)%24;
            if(kinds[i]!=(i==0?MOVE:LINE) ||
                    !(ScanConverter.same(points[j],points[k]) && ScanConverter.same(points[k+1],points[l+1])
                      || ScanConverter.same(points[j+1],points[k+1]) && ScanConverter.same(points[k],points[l])))
                {maskClip(evenOdd);return;}
        }
        int l=Math.max(clip.ql,sample(Math.min(points[0],points[12])));
        int r=Math.min(clip.qr,sample(Math.max(points[0],points[12])));
        int t=Math.max(clip.qt,sample(-Math.max(points[1],points[13])));
        int b=Math.min(clip.qb,sample(-Math.min(points[1],points[13])));
        setClipBounds(l,t,r,b);
    }

    private void setClipBounds(int l,int t,int r,int b){
        clip=new Clip(l>>2,t>>2,(r+3)>>2,(b+3)>>2,l,t,r,b);
        bounds();
    }

    private void maskClip(boolean evenOdd){
        // A cubic lies inside the convex hull of its control points. Cull clips
        // outside the strip before allocating or walking a full coverage mask.
        int left=clip.right,right=clip.left,top=clip.bottom,bottom=clip.top;
        for(int j=0;j<count;j++){
            int end=6*j+(kinds[j]==CLOSE?0:kinds[j]==CUBIC?6:2);
            for(int i=6*j;i<end;i+=2){
                left=Math.min(left,(int)Math.floor(points[i]));
                right=Math.max(right,(int)Math.ceil(points[i]));
                top=Math.min(top,(int)Math.floor(-points[i+1]));
                bottom=Math.max(bottom,(int)Math.ceil(-points[i+1]));
            }
        }
        // Preserve the intersection in both representations so a following
        // rectangular clip cannot reopen an empty mask in another strip.
        int l=Math.max(clip.ql,left*4),t=Math.max(clip.qt,top*4);
        int r=Math.min(clip.qr,right*4),b=Math.min(clip.qb,bottom*4);
        setClipBounds(l,t,r,b);
        if(clip.left>=clip.right || clip.top>=clip.bottom)return;
        spend((long)(clip.right-clip.left)*(clip.bottom-clip.top)+count);
        if(maskBytes+2L*pixels.length>MASK_BYTES)throw new IllegalArgumentException("Clip memory limit");
        short[] mask=spareClip;
        spareClip=null;
        if(mask==null)mask=new short[pixels.length];
        else for(int row=clip.top;row<clip.bottom;row++)
            Arrays.fill(mask,row*width+clip.left,row*width+clip.right,(short)0);
        scan.collect=mask;
        try {
            if(!scan.fill(this,evenOdd,0))throw new UnsupportedOperationException("Complex clip limit");
        } finally { scan.collect=null; }
        if(scan.clip!=null){
            for(int row=clip.top;row<clip.bottom;row++)
                for(int i=row*width+clip.left;i<row*width+clip.right;i++)mask[i]&=scan.clip[i];
        }
        if(scan.clip==null || !stack.isEmpty() && stack.peek().mask==scan.clip)
            maskBytes+=2L*pixels.length;
        else spareClip=scan.clip;
        scan.clip=mask;
    }

    private void blend(int at,int color){
        int alpha=color>>>24;
        int mask=scan.clip==null?65535:scan.clip[at]&65535;
        if(((clip.ql|clip.qt|clip.qr|clip.qb)&3)!=0){
            int x=(at%width)*4,y=(at/width)*4;
            int lo=Math.max(0,clip.ql-x),hi=Math.min(4,clip.qr-x);
            int top=Math.max(0,clip.qt-y),bottom=Math.min(4,clip.qb-y);
            if(lo>=hi || top>=bottom)return;
            mask&=((1<<hi)-(1<<lo))*0x1111;
            mask&=(1<<(4*bottom))-(1<<(4*top));
        }
        if(mask!=65535)alpha=(alpha*Integer.bitCount(mask)+8)/16;
        if(alpha!=0)pixels[at]=ScanConverter.over(pixels[at],preview(at,color),alpha);
    }

    private void spend(long work) {
        if((remaining-=work)<0) throw new IllegalArgumentException("Raster work limit");
    }

    @Override public void graphic(Page.Shape shape,boolean evenOdd,Integer fill,Integer ink,Page.Stroke stroke){
        // Zero width requests the thinnest device mark. The print preview
        // samples four times per axis, so one sample is a quarter pixel.
        if(ink!=null && stroke.width()==0){
            double scale=Math.max(m.xAxisLength(),m.yAxisLength());
            if(scale>0)stroke=new Page.Stroke(.25/scale,stroke.cap(),stroke.join(),stroke.miter(),
                    stroke.dash(),stroke.phase());
        }
        scan.conservative=true;
        try { path(shape,evenOdd,fill,ink,stroke); }
        finally { scan.conservative=false; }
    }

    @Override public void path(Page.Shape shape,boolean evenOdd,Integer fill,Integer ink,Page.Stroke stroke){
        if(clip.left>=clip.right || clip.top>=clip.bottom)return;
        trace(shape);
        double x0=Double.POSITIVE_INFINITY,x1=-x0,y0=x0,y1=x1;
        for(int j=0;j<count;j++) for(int i=6*j;i<6*j+(kinds[j]==CLOSE?0:kinds[j]==CUBIC?6:2);i+=2){
            x0=Math.min(x0,points[i]);x1=Math.max(x1,points[i]);
            y0=Math.min(y0,-points[i+1]);y1=Math.max(y1,-points[i+1]);
        }
        if(x0>x1)return;
        double scale=m.xAxisLength()+m.yAxisLength();
        double margin=2+(ink==null?0:scale*stroke.width()*Math.max(2,stroke.join()==0?stroke.miter():2));
        if(x1+margin<clip.left || x0-margin>clip.right || y1+margin<clip.top || y0-margin>clip.bottom)return;
        double areaWidth=Math.max(0,Math.min(clip.right,x1+1)-Math.max(clip.left,x0-1));
        double areaHeight=Math.max(0,Math.min(clip.bottom,y1+1)-Math.max(clip.top,y0-1));
        spend((long)(areaWidth*areaHeight)+count);
        if(!scan.conservative && paint==null && fill!=null && fill>>>24==255){
            if(!scan.fill(this,evenOdd,fill))throw new UnsupportedOperationException("Unsupported portable fill");
        }else if(fill!=null){
            beginMask();
            try {
                if(!scan.fill(this,evenOdd,0))throw new UnsupportedOperationException("Unsupported portable fill");
            } finally { scan.collect=null; }
            flushMask(fill);
        }
        if(ink!=null){
            beginMask();
            try {
                var outline=new StrokeOutline(stroke,Math.max(m.xAxisLength(),m.yAxisLength()),strokeVertices,this::polygon);
                shape.trace(outline);
                outline.finish();
            } finally { scan.collect=null; }
            flushMask(ink);
        }
    }

    private void beginMask(){
        if(strokeMask==null)strokeMask=new short[pixels.length];
        scan.collect=strokeMask;
        scan.firstTouched=height;
        scan.lastTouched=-1;
    }

    private void flushMask(int color){
        if(scan.firstTouched>scan.lastTouched)return;
        for(int row=scan.firstTouched;row<=scan.lastTouched;row++){
            int from=scan.begin[row],to=scan.end[row];
            if(from>=to)continue;
            scan.begin[row]=width;
            scan.end[row]=0;
            spend(to-from);
            blendRow(color,row*width+from,row*width+to);
        }
    }

    private void blendRow(int color,int from,int to){
        for(int i=from;i<to;i++){
            int mask=strokeMask[i]&65535;
            if(mask==0)continue;
            strokeMask[i]=0;
            if(scan.clip!=null)mask&=scan.clip[i];
            int alpha=scan.conservative && (color>>>24)==255 ? ScanConverter.opacity(Integer.bitCount(mask))
                    : ((color>>>24)*Integer.bitCount(mask)+8)/16;
            if(alpha!=0)pixels[i]=ScanConverter.over(pixels[i],preview(i,color),alpha);
        }
    }

    private void polygon(double[] xy,int n){
        index=count=0;
        for(int i=0;i<n;i++)point(add(i==0?MOVE:LINE),xy[2*i],xy[2*i+1]);
        if(!scan.fill(this,false,0))throw new UnsupportedOperationException("Stroke geometry limit");
    }

    @Override public void processPixels(Page.ProcessImage image) throws IOException {
        // Resolve just the visible display samples for this band.
        samples(image.pixelWidth(),image.pixelHeight(),image::pixel,false);
    }

    @Override public void pixels(int w,int h,int[] argb) throws IOException {
        if((long)w*h!=argb.length)throw new IOException("Invalid pixel count");
        sampleImage(w,h,argb,null,false);
    }

    @Override public void pixels(int w,int h,int[] argb,boolean interpolate) throws IOException {
        if (!interpolate) {
            pixels(w,h,argb);
            return;
        }
        if ((long)w*h != argb.length) throw new IOException("Invalid pixel count");
        samples(w,h,i -> argb[i],true);
    }

    @Override public void samples(int w,int h,java.util.function.IntUnaryOperator source,
                                  boolean interpolate)throws IOException{
        sampleImage(w,h,null,source,interpolate);
    }

    private void sampleImage(int w,int h,int[] argb,java.util.function.IntUnaryOperator source,
                             boolean interpolate)throws IOException{
        double det=m.determinant();
        if(w<1 || h<1 || (long)w*h>100_000_000 || !Double.isFinite(det) || det==0)
            throw new IOException("Invalid raster geometry");
        int left=Math.max(clip.left,(int)Math.floor(m.e()+Math.min(0,m.a())+Math.min(0,m.c())));
        int right=Math.min(clip.right,(int)Math.ceil(m.e()+Math.max(0,m.a())+Math.max(0,m.c())));
        int top=Math.max(clip.top,(int)Math.floor(m.f()+Math.min(0,m.b())+Math.min(0,m.d())));
        int bottom=Math.min(clip.bottom,(int)Math.ceil(m.f()+Math.max(0,m.b())+Math.max(0,m.d())));
        if(left>=right || top>=bottom)return;
        spend((long)(right-left)*(bottom-top));
        for(int y=top;y<bottom;y++)for(int x=left;x<right;x++){
            double dx=x+.5-m.e(),dy=y+.5-m.f();
            double u=(m.d()*dx-m.c()*dy)/det,v=(m.a()*dy-m.b()*dx)/det;
            if(u>=0 && u<1 && v>=0 && v<1){
                int at=(int)(v*h)*w+(int)(u*w),i=y*width+x;
                int src=argb!=null?argb[at]:interpolate?bilinear(source,w,h,u*w-.5,v*h-.5):source.applyAsInt(at);
                if(argb!=null && argb==decoded && m.b()==0 && m.c()==0 && Math.abs(m.a())<w && Math.abs(m.d())<h)
                    src=average(argb,w,h,u*w,v*h,w/Math.abs(m.a()),h/Math.abs(m.d()));
                blend(i,src);
            }
        }
    }

    private static int bilinear(java.util.function.IntUnaryOperator source,int w,int h,double x,double y){
        x=Math.max(0,Math.min(w-1,x));
        y=Math.max(0,Math.min(h-1,y));
        int a=(int)y*w+(int)x,b=a+((int)x+1<w?1:0),stride=(int)y+1<h?w:0;
        int fx=(int)((x-(int)x)*256),fy=(int)((y-(int)y)*256);
        return mix(mix(source.applyAsInt(a),source.applyAsInt(b),fx),
                   mix(source.applyAsInt(a+stride),source.applyAsInt(b+stride),fx),fy);
    }

    private static int mix(int a,int b,int f){
        int left=(a>>>24)*(256-f),right=(b>>>24)*f,total=left+right;
        if(total==0)return 0;
        int value=((total+128)>>8)<<24;
        for(int s=0;s<=16;s+=8)value|=(((a>>s&255)*left+(b>>s&255)*right+total/2)/total)<<s;
        return value;
    }

    // Bounded box filter for minified opaque JPEGs. Avoid blurring masks or magnified scans.
    private static int average(int[] src,int w,int h,double x,double y,double dx,double dy){
        int r=0,g=0,b=0;
        for(int j=0;j<4;j++){
            int base=w*Math.max(0,Math.min(h-1,(int)(y+dy*(j-1.5)*.25)));
            for(int i=0;i<4;i++){
                int pixel=src[base+Math.max(0,Math.min(w-1,(int)(x+dx*(i-1.5)*.25)))];
                r+=pixel>>16&255;
                g+=pixel>>8&255;
                b+=pixel&255;
            }
        }
        return 0xff000000|((r+8)>>4)<<16|((g+8)>>4)<<8|((b+8)>>4);
    }

    @Override public void shade(Page.Gradient g) {
        var coords=g.coordinates();
        boolean radial=coords.size()==6;
        double x0=coords.get(0),y0=coords.get(1);
        double dx=coords.get(radial?3:2)-x0,dy=coords.get(radial?4:3)-y0;
        double radius=radial?coords.get(2):0;
        double size=radial?coords.get(5)-radius:dx*dx+dy*dy;
        double det=m.determinant();
        if(radial && (dx!=0 || dy!=0) || size==0 || det==0 || !Double.isFinite(det))
            throw new UnsupportedOperationException("Unsupported gradient geometry");
        if(clip.left>=clip.right || clip.top>=clip.bottom)return;
        spend((long)(clip.right-clip.left)*(clip.bottom-clip.top));
        for(int y=clip.top;y<clip.bottom;y++)for(int x=clip.left;x<clip.right;x++){
            double u=x+.5-m.e(),v=y+.5-m.f();
            double px=(m.d()*u-m.c()*v)/det-x0,py=(m.a()*v-m.b()*u)/det-y0;
            double t=(radial?Math.hypot(px,py)-radius:px*dx+py*dy)/size;
            if(t<0 && !g.extendStart() || t>1 && !g.extendEnd())continue;
            int lo=0,hi=g.stops().size()-1;
            while(hi-lo>1){
                int mid=(lo+hi)>>>1;
                if(t<g.stops().get(mid).offset())hi=mid;
                else lo=mid;
            }
            var a=g.stops().get(lo);
            var b=g.stops().get(hi);
            double f=Math.min(1,Math.max(0,(t-a.offset())/(b.offset()-a.offset())));
            blend(y*width+x,0xff000000|mix(a.red(),b.red(),f)<<16|
                    mix(a.green(),b.green(),f)<<8|mix(a.blue(),b.blue(),f));
        }
    }

    private static int mix(double a,double b,double t){return (int)Math.round(255*(a+(b-a)*t));}

    @Override public void text(String family,String text,double size,double x,double y,int color) throws IOException {
        if(painter==null || family.startsWith("Vertical"))
            throw new UnsupportedOperationException("Portable raster requires resolved text outlines");
        spend(1L+text.length());
        var tile=painter.draw(family,text,size,color,m.a(),m.b(),m.c(),m.d(),m.x(x,y),m.y(x,y));
        if(tile==null)throw new IOException("Text raster unavailable");
        if(tile.x<0 || tile.y<0 || tile.width<0 || tile.height<0 ||
                tile.x>width-tile.width || tile.y>height-tile.height ||
                (long)tile.width*tile.height!=tile.argb.length)throw new IOException("Invalid text raster bounds");
        spend(tile.argb.length);
        for(int v=Math.max(clip.top,tile.y);v<Math.min(clip.bottom,tile.y+tile.height);v++){
            for(int u=Math.max(clip.left,tile.x);u<Math.min(clip.right,tile.x+tile.width);u++){
                int pixel=tile.argb[(v-tile.y)*tile.width+u-tile.x];
                int at=v*width+u;
                blend(at,pixel);
            }
        }
    }

    // Retain at most two interleaved photographs, capped at 24 MiB in total.
    private Object lastKey,otherKey;
    private int[] decoded,other;
    private int lastWidth,otherWidth;
    @Override public void jpeg(Object key,int w,int h,Supplier<byte[]> source) throws IOException {
        if(m.e()+Math.max(0,m.a()*w)+Math.max(0,m.c()*h)<=clip.left ||
                m.e()+Math.min(0,m.a()*w)+Math.min(0,m.c()*h)>=clip.right ||
                m.f()+Math.max(0,m.b()*w)+Math.max(0,m.d()*h)<=clip.top ||
                m.f()+Math.min(0,m.b()*w)+Math.min(0,m.d()*h)>=clip.bottom)return;
        if(decoder==null)throw new UnsupportedOperationException("JPEG decoder required");
        if(w<=0 || h<=0 || (long)w*h>4_000_000)throw new IOException("JPEG raster limit");
        spend((long)w*h);
        if(key==null || key!=lastKey || lastWidth!=w || decoded==null || decoded.length!=w*h){
            int[] hit=key!=null && key==otherKey && otherWidth==w && other!=null &&
                    other.length==w*h ? other : null;
            boolean keep=lastKey!=null && decoded!=null && decoded.length+w*h<=6*1024*1024;
            if(photos!=null && !photos.resize(4L*(w*h+(keep?decoded.length:0)))){
                keep=false;
                if(!photos.resize(4L*w*h))throw new IOException("JPEG exceeds available raster memory");
            }
            other=keep?decoded:null;
            otherKey=keep?lastKey:null;
            otherWidth=lastWidth;
            decoded=null;
            lastKey=null;
            decoded=hit!=null?hit:decoder.decode(source.get(),w,h);
            if(decoded==null || decoded.length!=w*h)throw new IOException("Unexpected JPEG dimensions");
            lastKey=key;
            lastWidth=w;
        }
        int[] data=decoded;
        save();
        transform(w,0,0,h,0,0);
        pixels(w,h,data);
        restore();
    }
}
