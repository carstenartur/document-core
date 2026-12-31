package io.github.carstenartur.document.raster;

import io.github.carstenartur.document.Page;
import java.util.List;

/** Expand in user space, then transform. All primitives share one subpixel union. */
final class StrokeOutline implements Page.Pen {
    interface Output {
        void polygon(double[] xy,int count);
    }

    private final Output output;
    private final int cap,join;
    private final double half,miter,tolerance,phase;
    private final List<Double> dash;
    private final double[] xy;
    private int budget=200_000,pattern;
    private double x,y,startX,startY,remaining;
    private double firstX,firstY,lastX,lastY;
    private boolean open,down,connected,firstPaint,atStart,drawn;

    StrokeOutline(Page.Stroke style,double scale,double[] scratch,Output output) {
        this.output=output;
        xy=scratch;
        cap=style.cap();
        join=style.join();
        miter=style.miter();
        if(!(scale>0 && Double.isFinite(scale)) || cap<0 || cap>2 || join<0 || join>2 ||
                !(miter>=1) || !Double.isFinite(miter) || !(style.width()>=0) || !Double.isFinite(style.width()))
            throw new IllegalArgumentException("Invalid stroke");
        half=style.width()==0?.5/scale:style.width()*.5;
        tolerance=.0625/scale;
        dash=style.dash();
        double period=0;
        for(double v:dash){
            if(!(v>=0))throw new IllegalArgumentException("Negative dash");
            period+=v;
        }
        if(dash.size()%2!=0)period*=2;
        if(!Double.isFinite(style.phase()) || !Double.isFinite(period) || !dash.isEmpty() && period==0)
            throw new IllegalArgumentException("Invalid dash");
        double offset=dash.isEmpty()?0:style.phase()%period;
        phase=offset<0?offset+period:offset;
    }

    private void charge(int n){
        if((budget-=n)<0)throw new IllegalArgumentException("Stroke subdivision limit");
    }

    private void next(){
        charge(1);
        down=!down;
        pattern=(pattern+1)%dash.size();
        remaining=dash.get(pattern);
    }

    @Override public void move(double a,double b){
        finish();
        open=atStart=down=true;
        drawn=connected=firstPaint=false;
        x=startX=a;y=startY=b;
        pattern=0;
        remaining=dash.isEmpty()?Double.POSITIVE_INFINITY:dash.get(0);
        double skip=phase;
        while(skip>0 && skip>=remaining){skip-=remaining;next();}
        remaining-=skip;
    }

    private void vertex(int i,double a,double b){xy[2*i]=a;xy[2*i+1]=b;}

    private void disk(double a,double b){
        int n=Math.max(8,(int)Math.ceil(Math.PI/Math.acos(Math.max(0,1-tolerance/half))));
        if(n>512)throw new UnsupportedOperationException("Round stroke exceeds subdivision limit");
        charge(n);
        for(int i=0;i<n;i++){
            double angle=i*(2*Math.PI/n);
            vertex(i,a+half*Math.cos(angle),b+half*Math.sin(angle));
        }
        output.polygon(xy,n);
    }

    private void end(double a,double b,double u,double v){
        if(cap==1)disk(a,b);
        if(cap==2){
            vertex(0,a-v,b+u);vertex(1,a+v,b-u);
            vertex(2,a+u+v,b+v-u);vertex(3,a+u-v,b+v+u);
            output.polygon(xy,4);
        }
    }

    private void corner(double a,double b,double u,double v,double s,double t){
        if(join==1){disk(a,b);return;}
        double cross=u*t-v*s;
        if(cross==0)return;
        double sign=cross>0?1:-1;
        double nx=sign*v,ny=-sign*u,mx=sign*t,my=-sign*s;
        vertex(0,a,b);vertex(1,a+nx,b+ny);
        int n=2;
        double denominator=1+(u*s+v*t)/(half*half);
        if(join==0 && denominator>0 && 2<=miter*miter*denominator)
            vertex(n++,a+(nx+mx)/denominator,b+(ny+my)/denominator);
        vertex(n++,a+mx,b+my);
        output.polygon(xy,n);
    }

    private void piece(double a,double b,double c,double d,double u,double v){
        if(connected)corner(a,b,lastX,lastY,u,v);
        else if(atStart){firstX=u;firstY=v;firstPaint=true;}
        else end(a,b,-u,-v);
        vertex(0,a-v,b+u);vertex(1,a+v,b-u);
        vertex(2,c+v,d-u);vertex(3,c-v,d+u);
        output.polygon(xy,4);
        lastX=u;lastY=v;connected=true;
    }

    @Override public void line(double a,double b){
        if(!open)move(x,y);
        double dx=a-x,dy=b-y,length=Math.hypot(dx,dy);
        if(!Double.isFinite(length))throw new IllegalArgumentException("Invalid stroke segment");
        if(length==0){if(!drawn && cap==1 && down)disk(x,y);return;}
        double u=dx/length*half,v=dy/length*half;
        for(double pos=0;pos<length;){
            charge(1);
            double fromX=x+dx*(pos/length),fromY=y+dy*(pos/length);
            while(remaining==0){
                if(down)end(fromX,fromY,u,v);
                next();
            }
            double step=Math.min(remaining,length-pos),to=pos+step;
            if(to<=pos)throw new IllegalArgumentException("Unrepresentable dash");
            double toX=to>=length?a:x+dx*(to/length),toY=to>=length?b:y+dy*(to/length);
            if(down)piece(fromX,fromY,toX,toY,u,v);
            else if(connected){end(fromX,fromY,lastX,lastY);connected=false;}
            atStart=false;
            remaining-=step;
            if(remaining==0)next();
            pos=to;
        }
        drawn=true;
        x=a;y=b;
    }

    @Override public void curve(double a,double b,double c,double d,double e,double f){
        flatten(a,b,c,d,e,f,0);
    }

    private void flatten(double a,double b,double c,double d,double e,double f,int depth){
        charge(1);
        if(Math.max(ScanConverter.distance(x,y,e,f,a,b),ScanConverter.distance(x,y,e,f,c,d))
                <=tolerance*tolerance){line(e,f);return;}
        if(depth>=16)throw new UnsupportedOperationException("Stroke curve exceeds subdivision limit");
        double ax=(x+a)*.5,ay=(y+b)*.5,bx=(a+c)*.5,by=(b+d)*.5,cx=(c+e)*.5,cy=(d+f)*.5;
        double px=(ax+bx)*.5,py=(ay+by)*.5,qx=(bx+cx)*.5,qy=(by+cy)*.5;
        flatten(ax,ay,px,py,(px+qx)*.5,(py+qy)*.5,depth+1);
        flatten(qx,qy,cx,cy,e,f,depth+1);
    }

    @Override public void close(){
        if(!open)return;
        if(!ScanConverter.same(x,startX) || !ScanConverter.same(y,startY))line(startX,startY);
        if(connected && firstPaint){
            corner(x,y,lastX,lastY,firstX,firstY);
            connected=firstPaint=false;
        }
        finish();
    }

    void finish(){
        if(!open)return;
        if(firstPaint)end(startX,startY,-firstX,-firstY);
        if(connected)end(x,y,lastX,lastY);
        open=false;
    }
}
