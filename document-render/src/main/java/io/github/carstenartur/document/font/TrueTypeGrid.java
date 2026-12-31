package io.github.carstenartur.document.font;
import io.github.carstenartur.document.font.TrueTypeControl;


/**
 * Bounded TrueType grid fitting for simple outline previews.
 * Coordinates are in pixels until the fitted points are converted back to font units.
 * No calls, jumps, storage, font programs or writes to the original outline.
 */
public final class TrueTypeGrid extends TrueTypeProgram {
    private final double[][] original,position;
    private final boolean[][] touched;
    private final int[] ends;
    private final byte[] font;
    private final int size,limit;
    private final TrueTypeControl.Prepared controls;
    private double px=1,py,fx=1,fy;
    private double project(double[][] data,int p){return px*data[0][p]+py*data[1][p];}
    private void move(int p,double target){
        double dot=px*fx+py*fy;
        if(Math.abs(dot)<1e-6)throw new Unsupported();
        double shift=(target-project(position,p))/dot;
        if(fx!=0)setAxis(0,p,position[0][p]+fx*shift);
        if(fy!=0)setAxis(1,p,position[1][p]+fy*shift);
    }
    private void lineVector(int op){
        int b=point(),a=point();
        double x=position[0][b]-position[0][a],y=position[1][b]-position[1][a];
        double length=Math.hypot(x,y);
        if(controls==null||length==0)throw new Unsupported();
        double u=((op&1)==0?x:-y)/length,v=((op&1)==0?y:x)/length;
        if(op<8){px=u;py=v;}else{fx=u;fy=v;}
    }
    private int pc,r0,r1,r2,loop=1,budget=16384;
    private TrueTypeGrid(byte[] font,int pc,int length,TrueTypeControl.Prepared controls,int size,double scale,
                         int[] x,int[] y,int[] ends,int advance){
        super(512);
        this.font=font;this.pc=pc;limit=pc+length;this.controls=controls;
        this.size=size;this.ends=ends;
        int n=x.length;
        original=new double[2][n+4];
        for(int i=0;i<n;i++){original[0][i]=x[i]*scale;original[1][i]=y[i]*scale;}
        original[0][n+1]=advance*scale;
        position=new double[][]{original[0].clone(),original[1].clone()};
        touched=new boolean[2][n+4];
    }
    public record Fitted(double[] x,double[] y){
        public Fitted { x=x.clone(); y=y.clone(); }
        @Override public double[] x(){return x.clone();}
        @Override public double[] y(){return y.clone();}
        public double x(int index){return x[index];}
        public double y(int index){return y[index];}
    }
    public static Fitted fit(byte[] font,int pc,int length,TrueTypeControl.Prepared controls,int size,double scale,
                          int[] x,int[] y,int[] ends,int advance){
        if(controls==null||length==0||length>4096||x.length>2048||size<1||size>256)return null;
        var grid=new TrueTypeGrid(font,pc,length,controls,size,scale,x,y,ends,advance);
        try{
            grid.run();
            for(var row:grid.position)for(int i=0;i<x.length;i++){
                if(!(Math.abs(row[i])<32768))return null;
                row[i]/=scale;
            }
            return new Fitted(grid.position[0],grid.position[1]);
        }catch(Unsupported ignored){return null;}
    }
    private void charge(int n){if((budget-=n)<0)throw new Unsupported();}
    @Override int next(){if(pc>=limit)throw new Unsupported();return font[pc++]&255;}
    private int point(){
        int p=pop();
        if(p<0||p>=position[0].length)throw new Unsupported();
        return p;
    }
    private void setAxis(int axis,int p,double value){
        position[axis][p]=Math.rint(value*64)/64;
        touched[axis][p]=true;
    }
    private void relative(int op){
        int index=op>=224?pop():-1;
        int p=point();
        double d=project(original,p)-project(original,r0);
        if(op>=224){
            if(index<0||index>=controls.size())throw new Unsupported();
            double target=Math.copySign(controls.at(index)/64.0,d);
            if((op&4)==0||Math.abs(target-d)<controls.cutIn()/64.0)d=target;
        }
        if((op&4)!=0)d=Math.copySign(Math.floor(Math.abs(d)+0.5),d);
        if((op&8)!=0&&Math.abs(d)<1)d=Math.copySign(1,d);
        move(p,project(position,r0)+d);
        r1=r0;r2=p;
        if((op&16)!=0)r0=p;
    }
    private static double interpolate(double v,double a,double b,double u,double w){
        return a==b?u+v-a:u+(v-a)*(w-u)/(b-a);
    }
    private void untouched(int direction){
        var old=original[direction];var row=position[direction];var marked=touched[direction];
        charge(old.length);
        int start=0;
        for(int end:ends){
            int first=start;
            while(first<=end&&!marked[first])first++;
            if(first<=end){
                int left=first;
                do{
                    int right=left;
                    do{right=right==end?start:right+1;}while(!marked[right]);
                    int a=old[left]<=old[right]?left:right,b=a==left?right:left;
                    for(int i=left==end?start:left+1;i!=right;i=i==end?start:i+1){
                        double v=old[i];
                        row[i]=v<=old[a]?v+row[a]-old[a]:v>=old[b]?v+row[b]-old[b]:
                                interpolate(v,old[a],old[b],row[a],row[b]);
                    }
                    left=right;
                }while(left!=first);
            }
            start=end+1;
        }
    }
    private void run(){
        int skip=0;
        while(pc<limit){
            charge(1);
            int op=next();
            if(literals(op,skip==0))continue;
            if(skip!=0||op==27||op>=80&&op<=89)skip=condition(op,skip);
            else if(op>=192)relative(op);
            else switch(op){
                case 0,1 -> {px=fx=op;py=fy=1-op;}
                case 4,5 -> {fx=op-4;fy=5-op;}
                case 6,7,8,9 -> lineVector(op);
                case 14 -> {fx=px;fy=py;}
                case 16 -> r0=point();
                case 17 -> r1=point();
                case 18 -> r2=point();
                case 23 -> {loop=pop();if(loop<1||loop>512)throw new Unsupported();}
                case 34 -> sp=0;
                case 46,47 -> {
                    int p=point();double v=project(position,p);
                    move(p,op==47?Math.floor(v+0.5):v);r0=p;r1=p;
                }
                case 48,49 -> untouched(49-op);
                case 50,51,57,60 -> {

                    int ref=op==50?r2:r1;
                    for(int j=0;j<loop;j++){
                        int p=point();
                        move(p,op==60?project(position,r0):op==57?interpolate(project(original,p),
                                project(original,r1),project(original,r2),project(position,r1),project(position,r2)):
                                project(position,p)+project(position,ref)-project(original,ref));
                    }
                    loop=1;
                }
                case 75 -> push(size);
                case 93,113,114 -> {
                    int n=pop();if(n<0||n>sp/2)throw new Unsupported();
                    int base=op==93?9:op==113?25:41;
                    for(int i=0;i<n;i++){
                        int p=point(),arg=pop();
                        int delta=(arg&15)-8;
                        if(size==base+(arg>>4))move(p,project(position,p)+(delta<0?delta:delta+1)/8.0);
                    }
                }
                default -> throw new Unsupported();
            }
        }
        if(skip!=0)throw new Unsupported();
    }
}
