package io.github.carstenartur.document.font;

/** OpenType HVAR/VVAR advances and CFF2 blend regions for a fixed, normalized design instance. */
public final class VariationStore {
    private final byte[] bytes;
    private final int store, map, blocks;
    private final double[] weights;

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("invalidfont: variation metrics");
    }
    private int unsigned(int offset, int width) {
        if (offset < 0 || offset > bytes.length - width) throw invalid();
        int n = 0;
        for (int i=0; i<width; i++) n = n << 8 | (bytes[offset+i] & 255);
        return n;
    }
    private int word(int offset) { return unsigned(offset,2); }
    private int offset(int base, int field) {
        int relative = unsigned(field,4);
        if (relative <= 0 || relative > bytes.length-base) throw invalid();
        return base+relative;
    }
    private double coordinate(int pos) {
        double n = (short)word(pos)/16384.0;
        if (n < -1 || n > 1) throw invalid();
        return n;
    }

    public VariationStore(byte[] bytes, double[] coordinates, boolean metrics) {
        this.bytes = bytes.clone();
        if (metrics && unsigned(0,4)!=0x10000) throw invalid();
        store = metrics ? offset(0,4) : 0;
        map = !metrics || unsigned(8,4)==0 ? 0 : offset(0,8);
        if (word(store)!=1) throw invalid();
        int regions = offset(store,store+2);
        blocks = word(store+6);
        if (blocks==0 || store+8+4*blocks>bytes.length || word(regions)!=coordinates.length) throw invalid();
        int count = word(regions+2);
        int p = regions+4;
        if (count>32768 || p+6*count*coordinates.length>bytes.length) throw invalid();
        weights = new double[count];
        for (int r=0; r<count; r++) {
            double weight = 1;
            for (double x : coordinates) {
                double start=coordinate(p), peak=coordinate(p+2), end=coordinate(p+4);
                p+=6;
                if (start>peak || peak>end || start<0 && end>0 || peak==0 || Double.compare(x,peak)==0) continue;
                if (x<=start || x>=end) weight=0;
                else weight *= x<peak ? (x-start)/(peak-start) : (end-x)/(end-peak);
            }
            weights[r]=weight;
        }
    }

    public double[] blendWeights(int outer) {
        if (outer<0 || outer>=blocks) throw invalid();
        int block=offset(store,store+8+4*outer);
        int regions=word(block+4);
        if (regions>512 || word(block)!=0 || word(block+2)!=0) throw invalid();
        var result=new double[regions];
        for (int i=0; i<regions; i++) {
            int region=word(block+6+2*i);
            if (region>=weights.length) throw invalid();
            result[i]=weights[region];
        }
        return result;
    }

    public double delta(int glyph) {
        int outer=0, inner=glyph;
        if (map!=0) {
            int format=unsigned(map,1), flags=unsigned(map+1,1);
            if (format>1 || flags>63) throw invalid();
            int size=1+(flags>>4), bits=1+(flags&15), length=2+2*format;
            int count=unsigned(map+2,length);
            int data=map+2+length;
            if (bits>size*8 || count<=0 || count>(bytes.length-data)/size) throw invalid();
            int index=unsigned(data+size*Math.min(count-1,glyph),size);
            outer=index>>>bits;
            inner=index&((1<<bits)-1);
        }
        if (outer>=blocks) throw invalid();
        int block=offset(store,store+8+4*outer);
        int items=word(block), flags=word(block+2), regions=word(block+4);
        int wide=flags&32767, unit=(flags&32768)==0 ? 1 : 2;
        int stride=unit*(regions+wide), start=block+6+2*regions;
        if (regions>4096 || wide>regions || inner>=items || start+(long)stride*items>bytes.length) throw invalid();
        int pos=start+stride*inner;
        double result=0;
        for (int i=0; i<regions; i++) {
            int region=word(block+6+2*i);
            if (region>=weights.length) throw invalid();
            int size=i<wide ? 2*unit : unit;
            int shift=32-8*size;
            int signed=unsigned(pos,size)<<shift>>shift;
            result+=weights[region]*signed;
            pos+=size;
        }
        return result;
    }
}
