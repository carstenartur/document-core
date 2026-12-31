package io.github.carstenartur.document.raster;

import java.util.Arrays;

/** Bounded, four-by-four scan conversion for solid straight-edged marks.
 * Complete validation precedes any writes, so unsupported geometry can fall back. */
public class ScanConverter {
    // Exact equality for edge topology, with the two signed zeros coincident.
    static boolean same(double a,double b){return a<=b && a>=b;}

    public static class Window {
        protected int top,bottom,left,right;
        public void reset(int width,int height){ top=left=0; bottom=height; right=width; }
        public boolean row(int row){ return true; }
    }

    private double[] x,y,cross;
    private final double[] point=new double[6];
    private int[] direction,previous,ordered,active;
    private final boolean allowFallback;
    private int cursor,live;
    private final java.util.function.Supplier<int[]> buffer;
    private int[] data;
    // Each bit represents one of 16 samples. Union stroke pieces before blending.
    short[] collect,clip;
    boolean conservative;

    // Project every edge onto the quarter-pixel rows it actually crosses.
    // Union the boundary with the interior before applying the clip or blending.
    // Ignore roundoff smaller than 1e-8 of a sample when an edge lands
    // on a lattice line. Otherwise a minute transform error can paint an
    // entire additional column of samples along a straight rule.
    private static final double EDGE_EPSILON=1e-8;

    private void boundary(int n,int first,int end){
        for(int i=0;i<n;i++){
            int j=previous[i],a=y[i]<y[j]?i:j,b=a==i?j:i;
            int lo=Math.max(Math.max(first*4,qt),(int)Math.floor(4*y[a]+EDGE_EPSILON));
            int hi=Math.min(Math.min(end*4,qb),(int)Math.ceil(4*y[b]-EDGE_EPSILON));
            if(hi<=lo || y[b]==y[a])continue;
            double slope=(x[b]-x[a])/(y[b]-y[a]);
            for(int q=lo;q<hi;q++){
                double u=q*.25<=y[a]?x[a]:x[a]+slope*(q*.25-y[a]);
                double v=(q+1)*.25>=y[b]?x[b]:x[a]+slope*((q+1)*.25-y[a]);
                int left=Math.max(ql,(int)Math.floor(4*Math.min(u,v)+EDGE_EPSILON));
                int right=Math.min(qr,(int)Math.ceil(4*Math.max(u,v)-EDGE_EPSILON));
                if(left<right)samples(q>>2,q&3,left,right);
            }
        }
    }
    int firstTouched,lastTouched;
    long samplesLeft;
    int ql,qt,qr=Integer.MAX_VALUE,qb=Integer.MAX_VALUE;
    final int[] begin,end;
    private void samples(int row,int sub,int a,int b){
        firstTouched=Math.min(firstTouched,row);
        lastTouched=Math.max(lastTouched,row);
        int start=a>>2,end=(b-1)>>2;
        if((samplesLeft-=end-start+1)<0)throw new IllegalArgumentException("Mask sample limit");
        if(collect!=null){
            begin[row]=Math.min(begin[row],start);
            this.end[row]=Math.max(this.end[row],end+1);
        }
        for(int i=start;i<=end;i++){
            int lo=i==start?a&3:0,hi=i==end?((b-1)&3)+1:4;
            int bits=((1<<hi)-(1<<lo))<<(4*sub);
            int k=row*width+i;
            if(collect!=null)collect[k]|=(short)bits;
            else coverage[i]+=Integer.bitCount(bits & clip[k]);
        }
    }

    private final int opaque;
    protected final Window window;
    protected final int width,height,offset,stride;
    protected final double scale,tx,ty;
    private final int[] starts=new int[4],ends=new int[4];
    private int[] coverage=new int[0];

    public ScanConverter(int[] argb,int width,int height) {
        this(checkedBuffer(argb,width,height),checkedWidth(width,height,1,0,0),height,width,0,1,0,0,false,new Window(),false);
    }

    private static int checkedWidth(int width,int height,double scale,double left,double top){
        if(width<=0 || height<=0 || !(scale>0) || !Double.isFinite(scale)
                || !Double.isFinite(left) || !Double.isFinite(top))
            throw new IllegalArgumentException("Invalid viewport");
        return width;
    }

    private static java.util.function.Supplier<int[]> checkedBuffer(int[] argb,int width,int height){
        if ((long)width*height!=argb.length) throw new IllegalArgumentException("Invalid raster length");
        return () -> argb;
    }

    protected ScanConverter(java.util.function.Supplier<int[]> buffer,int width,int height,int stride,
            int offset,double scale,double left,double top,boolean rgb,Window window) {
        this(buffer,checkedWidth(width,height,scale,left,top),height,stride,offset,scale,left,top,rgb,window,true);
    }

    private ScanConverter(java.util.function.Supplier<int[]> buffer,int width,int height,int stride,
            int offset,double scale,double left,double top,boolean rgb,Window window,boolean allowFallback) {
        this.allowFallback=allowFallback;
        int capacity=allowFallback?64:3072;
        x=new double[capacity];y=new double[capacity];cross=new double[capacity];
        direction=new int[capacity];previous=new int[capacity];
        ordered=new int[capacity];active=new int[capacity];
        this.buffer=buffer;
        this.width=width;
        this.height=height;
        begin=new int[allowFallback?0:this.height];
        end=new int[begin.length];
        Arrays.fill(begin,width);
        this.stride=stride;
        this.offset=offset;
        this.scale=scale;
        this.window=window;
        opaque=rgb?0xff000000:0;
        tx=-left*scale;
        ty=top*scale;
        window.reset(this.width,this.height);
    }

    /** Path iterator in upward-positive coordinates. */
    public interface Segments {
        int MOVE=0, LINE=1, CUBIC=3, CLOSE=4;
        boolean isDone();
        int currentSegment(double[] coordinates);
        void next();
    }

    private boolean sameVertex(int i,int j){
        return Double.compare(x[i]+0.0,x[j]+0.0)==0&&Double.compare(y[i]+0.0,y[j]+0.0)==0;
    }

    private int vertices(Segments it,double dx,double dy){
        int n=0;
        while(!it.isDone()){
            int kind=it.currentSegment(point);
            it.next();
            if(kind==Segments.CLOSE){
                if(!it.isDone())return 0;
                break;
            }
            if(n==x.length||kind!=(n==0?Segments.MOVE:Segments.LINE))return 0;
            x[n]=point[0]*scale+tx+dx;y[n]=ty-point[1]*scale+dy;
            if(n==0||!sameVertex(n,n-1))n++;
        }
        if(n>1&&sameVertex(n-1,0))n--;
        return n;
    }

    // Each contour closes on itself. Crossings are sorted together so holes
    // and overlapping contours obey the original winding rule.
    private boolean grow(){
        if(allowFallback || x.length>=65536)return false;
        int n=Math.min(65536,x.length*2);
        x=Arrays.copyOf(x,n);
        y=Arrays.copyOf(y,n);
        previous=Arrays.copyOf(previous,n);
        cross=new double[n];
        direction=new int[n];
        ordered=new int[n];
        active=new int[n];
        return true;
    }

    public boolean fill(Segments it,boolean evenOdd,int rgb){
        int n=0,start=-1;
        boolean curved=false;
        for(;!it.isDone();it.next()){
            int kind=it.currentSegment(point);
            if(kind==Segments.CLOSE){
                if(start<0)return false;
                if(n-start<3){
                    if(allowFallback)return false;
                    n=start;
                }else previous[start]=n-1;
                start=-1;
                continue;
            }
            if(n>=x.length && !grow())return false;
            if(kind==Segments.MOVE){
                if(start>=0){
                    if(allowFallback && (curved || n-start<3))return false;
                    if(n-start<3)n=start;
                    else previous[start]=n-1;
                }
                start=n;
            }else if(start<0)return false;
            else if(kind==Segments.CUBIC){
                curved=true;
                n=cubic(n,x[n-1],y[n-1],point[0]*scale+tx,ty-point[1]*scale,
                        point[2]*scale+tx,ty-point[3]*scale,point[4]*scale+tx,ty-point[5]*scale,0);
                if(n<0)return false;
                continue;
            }else if(kind!=Segments.LINE)return false;
            x[n]=point[0]*scale+tx;y[n]=ty-point[1]*scale;
            if(n!=start&&sameVertex(n,n-1))continue;
            previous[n]=n-1;
            n++;
        }
        if(start>=0){
            if(allowFallback && (curved || n-start<3))return false;
            if(n-start<3)n=start;
            else previous[start]=n-1;
        }
        return n==0 ? !allowFallback : paint(n,evenOdd,rgb,false);
    }

    static double distance(double ax,double ay,double bx,double by,double px,double py) {
        double dx=bx-ax,dy=by-ay,x=px-ax,y=py-ay;
        double length=dx*dx+dy*dy;
        double t=length==0?0:Math.min(1,Math.max(0,(x*dx+y*dy)/length));
        x-=t*dx;
        y-=t*dy;
        return x*x+y*y;
    }

    // De Casteljau subdivision in device space. Never accept a coarser
    // approximation just because the depth or vertex budget is exhausted.
    private int cubic(int n,double ax,double ay,double bx,double by,double cx,double cy,double dx,double dy,int depth){
        if(n>=x.length && !grow())return -1;
        if((!allowFallback && (Math.max(Math.max(ay,by),Math.max(cy,dy))<window.top ||
                Math.min(Math.min(ay,by),Math.min(cy,dy))>window.bottom)) ||
                Math.max(distance(ax,ay,dx,dy,bx,by),distance(ax,ay,dx,dy,cx,cy))<=1.0/256){
            x[n]=dx;y[n]=dy;previous[n]=n-1;
            return n+1;
        }
        if(depth>=(allowFallback?8:16))return -1;
        double ex=(ax+bx)*.5,ey=(ay+by)*.5,fx=(bx+cx)*.5,fy=(by+cy)*.5;
        double gx=(cx+dx)*.5,gy=(cy+dy)*.5,hx=(ex+fx)*.5,hy=(ey+fy)*.5;
        double ix=(fx+gx)*.5,iy=(fy+gy)*.5,mx=(hx+ix)*.5,my=(hy+iy)*.5;
        int next=cubic(n,ax,ay,ex,ey,hx,hy,mx,my,depth+1);
        return next<0?-1:cubic(next,mx,my,ix,iy,gx,gy,dx,dy,depth+1);
    }

    /** In small previews count touched subpixels, including shallow edges.
     * Only triangles and convex quads have a single guaranteed interval. */
    public boolean sampled(Segments path,double dx,double dy,int rgb){
        int n=vertices(path,dx,dy);
        if(n<3||n>4)return false;
        int sign=0;
        for(int i=0;i<n;i++){
            int j=(i+1)%n,k=(i+2)%n;
            double turn=(x[j]-x[i])*(y[k]-y[j])-(y[j]-y[i])*(x[k]-x[j]);
            if(turn==0)continue;
            int side=turn>0?1:-1;
            if(sign!=0&&sign!=side)return false;
            sign=side;
        }
        return sign!=0&&paint(n,false,rgb,true);
    }

    public boolean line(double x0,double y0,double x1,double y1,double thickness,
                        boolean clipped,boolean square,int rgb){
        double ax=x0*scale+tx,ay=ty-y0*scale;
        double bx=x1*scale+tx,by=ty-y1*scale;
        double dx=bx-ax,dy=by-ay,length=Math.hypot(dx,dy);
        if(!(length>0))return false;
        double half=Math.max(0.25,thickness*scale)*0.5;
        // Quarter-pixel ties can change the darkness of a thin axis by a full sample.
        if(clipped&&half<1.5&&(dx==0||dy==0))return false;
        double u=dx/length*half,v=dy/length*half;
        if(square){ax-=u;ay-=v;bx+=u;by+=v;}
        x[0]=ax-v;y[0]=ay+u;x[1]=bx-v;y[1]=by+u;
        x[2]=bx+v;y[2]=by-u;x[3]=ax+v;y[3]=ay-u;
        previous[0]=3;previous[1]=0;previous[2]=1;previous[3]=2;
        return paint(4,false,rgb,false);
    }

    // Sparse contours (for example Data Matrix modules) may have many edges but
    // only a few active on any single row. Bound insertion-sort work before drawing.
    private boolean affordable(int n,int first,int end) {
        if((long)n*n*(end-first)<=32_000_000L)return true;
        if(allowFallback || end-first>16384)return false;
        int[] events=new int[end-first+1];
        for(int i=0;i<n;i++){
            double a=y[i],b=y[previous[i]];
            if(same(a,b))continue;
            int lo=Math.max(first,(int)Math.floor(Math.min(a,b)));
            int hi=Math.min(end,(int)Math.ceil(Math.max(a,b)));
            if(lo<hi){
                events[lo-first]++;
                events[hi-first]--;
            }
        }
        long work=(long)n*16;
        int activeCount=0;
        for(int change:events){
            activeCount+=change;
            work+=(long)activeCount*activeCount;
            if(work>32_000_000L)return false;
        }
        return true;
    }

    private boolean paint(int n,boolean evenOdd,int rgb,boolean sampled){
        double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
        for(int i=0;i<n;i++){
            if(!(Math.abs(x[i])<1e7&&Math.abs(y[i])<1e7))return false;
            low=Math.min(low,y[i]);high=Math.max(high,y[i]);
        }
        // A very thin filled mark can fall between all four sample centres.
        if(allowFallback&&!sampled&&high-low<.25)return false;
        int first=Math.max(window.top,(int)Math.floor(low)),end=Math.min(window.bottom,(int)Math.ceil(high));
        if(first>=end)return true;
        if(width>65536||!affordable(n,first,end))return false;
        if(coverage.length==0){
            coverage=new int[width];
            data=buffer.get();
        }
        if(conservative && collect!=null)boundary(n,first,end);
        // For a rectangle the two crossings are constant. On complete
        // rows only the boundary pixels can need alpha compositing.
        boolean direct=!sampled && collect==null && clip==null;
        boolean rectangle=direct&&n==4&&previous[0]==3
                &&((x[0]==x[1]&&x[2]==x[3]&&y[0]==y[3]&&y[1]==y[2])
                ||(y[0]==y[1]&&y[2]==y[3]&&x[0]==x[3]&&x[1]==x[2]))&&x[0]!=x[2];
        boolean wide=direct&&!rectangle&&n>=3&&n<=4&&end-first>=4
                &&(Math.abs(x[0]-x[1])>=32||Math.abs(x[0]-x[2])>=32);
        boolean sweep=!sampled&&n>=12&&(end-first>=8 || n>512);
        if(sweep)sortEdges(n);
        for(int row=first;row<end;row++){
            if(!window.row(row))continue;
            if((rectangle||wide) && row*4>=qt && row*4+4<=qb){
                if(rectangle && row+.125>=low && row+.875<high){
                    rectangleRow(row,rgb);
                    continue;
                }
                if(wide&&spanRow(row,n,rgb))continue;
            }
            int left=width,right=0;
            for(int sub=0;sub<4;sub++){
                double sample=row+(sub+.5)*.25;
                int count=sampled?band(n,row+sub*.25):intersections(sweep?advance(n,sample):n,sample,sweep);
                if(row*4+sub<qt || row*4+sub>=qb)continue;
                int winding=0,start=0,last=Math.max(ql,window.left*4);
                for(int k=0;k<count;k++){
                    int before=winding;
                    winding=(sampled||evenOdd)?winding^1:winding+direction[k];
                    if(before==0)start=k;
                    if(winding!=0||cross[k]<=cross[start])continue;
                    int a=Math.max(last,sampleEdge(cross[start]));
                    int b=Math.min(Math.min(qr,window.right*4),sampleEdge(cross[k]));
                    if(a>=b)continue;
                    last=b;
                    left=Math.min(left,a>>2);right=Math.max(right,(b+3)>>2);
                    if(collect!=null || clip!=null){
                        samples(row,sub,a,b);
                        continue;
                    }
                    int firstPixel=a>>2,lastPixel=(b-1)>>2;
                    if(firstPixel==lastPixel)coverage[firstPixel]+=b-a;
                    else{
                        coverage[firstPixel]+=4-(a&3);
                        for(int i=firstPixel+1;i<lastPixel;i++)coverage[i]+=4;
                        coverage[lastPixel]+=1+((b-1)&3);
                    }
                }
            }
            if(collect!=null)continue;
            int base=offset+row*stride;
            for(int i=left;i<right;i++){
                int hits=coverage[i];
                if(hits==0)continue;
                coverage[i]=0;
                if(hits==16){
                    int j=i+1;
                    while(j<right&&coverage[j]==16)j++;
                    Arrays.fill(data,base+i,base+j,rgb);
                    Arrays.fill(coverage,i,j,0);
                    i=j-1;
                }else data[base+i]=over(data[base+i]|opaque,rgb,sampled?opacity(hits):(hits*255+8)/16);
            }
        }
        return true;
    }

    private static int sampleEdge(double x){return (int)Math.ceil(x*4-.5);}

    // Two crossings imply the same filled interval for either winding
    // rule. Validate all four subrows before writing anything. Fill their
    // common interior once and count samples only in the two edge bands.
    private boolean spanRow(int row,int n,int rgb){
        int left=width,right=0,from=0,to=width;
        for(int sub=0;sub<4;sub++){
            if(intersections(n,row+(sub+.5)*.25,false)!=2||cross[0]>=cross[1])return false;
            int a=Math.max(Math.max(ql,window.left*4),sampleEdge(cross[0]));
            int b=Math.min(Math.min(qr,window.right*4),sampleEdge(cross[1]));
            starts[sub]=a;
            ends[sub]=b;
            from=Math.max(from,(a+3)>>2);
            to=Math.min(to,b>>2);
            left=Math.min(left,a>>2);
            right=Math.max(right,(b+3)>>2);
        }
        if(to-from<8)return false;
        int base=offset+row*stride;
        Arrays.fill(data,base+from,base+to,rgb);
        for(int x=left;x<from;x++){
            int hits=0;
            for(int a:starts)hits+=Math.max(0,Math.min(4,4*x+4-a));
            blend(base+x,hits,rgb);
        }
        for(int x=to;x<right;x++){
            int hits=0;
            for(int b:ends)hits+=Math.max(0,Math.min(4,b-4*x));
            blend(base+x,hits,rgb);
        }
        return true;
    }

    private void blend(int at,int hits,int rgb){
        if(hits==16)data[at]=rgb;
        else if(hits>0)data[at]=over(data[at]|opaque,rgb,(hits*255+8)/16);
    }

    private void rectangleRow(int row,int rgb){
        int a=Math.max(Math.max(ql,window.left*4),sampleEdge(Math.min(x[0],x[2])));
        int b=Math.min(Math.min(qr,window.right*4),sampleEdge(Math.max(x[0],x[2])));
        if(a>=b)return;
        int base=offset+row*stride;
        if((a&3)!=0){
            int end=Math.min(b,(a+3)&~3),i=base+(a>>2);
            data[i]=over(data[i]|opaque,rgb,((end-a)*255+2)/4);
            a=end;
        }
        if(a>=b)return;
        Arrays.fill(data,base+(a>>2),base+(b>>2),rgb);
        if((b&3)!=0){
            int i=base+(b>>2);
            data[i]=over(data[i]|opaque,rgb,((b&3)*255+2)/4);
        }
    }

    // Project the part of each edge inside a quarter-pixel band onto x.
    private int band(int n,double top){
        double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
        for(int i=0,j=n-1;i<n;j=i++){
            int a=y[i]<y[j]?i:j,b=a==i?j:i;
            if(y[b]<=top||y[a]>=top+.25||y[b]<=y[a])continue;
            double slope=(x[b]-x[a])/(y[b]-y[a]);
            double u=y[a]>=top?x[a]:x[a]+slope*(top-y[a]);
            double v=y[b]<=top+.25?x[b]:x[a]+slope*(top+.25-y[a]);
            low=Math.min(low,Math.min(u,v));high=Math.max(high,Math.max(u,v));
        }
        if(!(low<high))return 0;
        cross[0]=low;cross[1]=high;
        return 2;
    }

    // Complex contours often have only two crossings per scan line. Retire
    // finished edges and evaluate x using the original equation to avoid drift.
    private double low(int edge){return Math.min(y[edge],y[previous[edge]]);}

    private void sortEdges(int n){
        cursor=live=0;
        if(n>512){
            for(int i=0;i<n;i++)ordered[i]=i;
            for(int size=1;size<n;size*=2){
                for(int at=0;at<n;at+=size*2){
                    int mid=Math.min(n,at+size),end=Math.min(n,mid+size);
                    int left=at,right=mid;
                    for(int j=at;j<end;j++){
                        if(right==end || left<mid && low(ordered[left])<=low(ordered[right]))
                            active[j]=ordered[left++];
                        else active[j]=ordered[right++];
                    }
                }
                int[] swap=active;active=ordered;ordered=swap;
            }
            return;
        }
        for(int i=0;i<n;i++){
            int k=i;
            double low=Math.min(y[i],y[previous[i]]);
            while(k>0){
                int j=ordered[k-1];
                if(Math.min(y[j],y[previous[j]])<=low)break;
                ordered[k--]=j;
            }
            ordered[k]=i;
        }
    }

    private int advance(int n,double sample){
        while(cursor<n){
            int i=ordered[cursor];
            if(Math.min(y[i],y[previous[i]])>sample)break;
            active[live++]=i;
            cursor++;
        }
        int keep=0;
        for(int k=0;k<live;k++){
            int i=active[k];
            if(Math.max(y[i],y[previous[i]])>sample)active[keep++]=i;
        }
        live=keep;
        return keep;
    }

    // Half-open edges count shared vertices exactly once. Sort crossings
    // together with their direction for nonzero winding and self-intersections.
    private int intersections(int n,double sample,boolean sweep){
        int count=0;
        for(int edge=0;edge<n;edge++){
            int i=sweep?active[edge]:edge,j=previous[i];
            if(!sweep&&(y[j]>sample)==(y[i]>sample))continue;
            double at=x[j]+(sample-y[j])*(x[i]-x[j])/(y[i]-y[j]);
            int k=count++;
            while(k>0&&cross[k-1]>at){
                cross[k]=cross[k-1];direction[k]=direction[k-1];k--;
            }
            cross[k]=at;direction[k]=y[i]>y[j]?1:-1;
        }
        return count;
    }

    public static int opacity(int count){
        return Math.min(255,(count>8?count-1:count)*17+(count>=8?1:0));
    }

    static int over(int dst,int src,int alpha){
        int old=dst>>>24;
        if(old==0)return alpha<<24|(src&0xffffff);
        int back=old*(255-alpha),front=alpha*255,total=back+front;
        int result=((total+127)/255)<<24;
        for(int shift=0;shift<=16;shift+=8){
            int sum=((src>>>shift)&255)*front+((dst>>>shift)&255)*back;
            result|=((sum+total/2)/total)<<shift;
        }
        return result;
    }
}
