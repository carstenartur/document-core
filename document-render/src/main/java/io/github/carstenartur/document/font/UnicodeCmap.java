package io.github.carstenartur.document.font;

import io.github.carstenartur.document.MemoryBudget;

/** Validated Unicode cmap with lazily allocated blocks for non-contiguous planes. */

public final class UnicodeCmap implements AutoCloseable {
    private char[][] blocks;
    private final MemoryBudget.Lease storage;
    private long bytes=8L*0x1100;

    public UnicodeCmap(byte[] table) {
        this(table,new MemoryBudget(3L<<20));
    }

    public UnicodeCmap(byte[] table,MemoryBudget memory) {
        storage=memory.lease();
        try {
            storage.require(bytes);
            blocks=new char[0x1100][];
            decode(table,0x110000,this::put);
        } catch(RuntimeException | Error failure) {
            storage.close();
            throw failure;
        }
    }
    private void put(int code,int glyph) {
        int block = code >>> 8;
        if (blocks[block] == null) {
            storage.require(bytes+512);
            bytes+=512;
            blocks[block] = new char[256];
        }
        blocks[block][code & 255] = (char)glyph;
    }
    @Override public void close() {
        blocks=null;
        storage.close();
    }

    public int glyph(int code) {
        if(blocks==null)throw new IllegalStateException("Closed cmap");
        if (!Character.isValidCodePoint(code)) return 0;
        var block = blocks[code >>> 8];
        return block == null ? 0 : block[code & 255];
    }

    public static void decodeBytes(byte[] table, int[] ids) {
        if (ids.length < 256) throw invalid();
        decode(table, 256, (code, glyph) -> ids[code] = glyph);
    }

    private interface Entry { void put(int code,int glyph); }

    private static IllegalArgumentException invalid(){return new IllegalArgumentException("invalidfont: cmap");}
    private static int word(byte[] b,int at){
        if(at<0||at>b.length-2)throw invalid();
        return (b[at]&255)*256+(b[at+1]&255);
    }
    private static int wide(byte[] b,int at){
        int value=word(b,at)<<16|word(b,at+2);
        if(value<0)throw invalid();
        return value;
    }
    private static void decode(byte[] b,int limit,Entry ids){
        if(word(b,0)!=0)throw invalid();
        int count=word(b,2),start=-1,best=0;
        if(count>256||4+8*count>b.length)throw invalid();
        for(int i=0;i<count;i++){
            int p=4+i*8,platform=word(b,p),encoding=word(b,p+2);
            if(platform!=0&&!(platform==3&&(encoding==1||encoding==10)))continue;
            int at=wide(b,p+4),format=word(b,at);
            int rank=switch(format){case 12->6;case 4->5;case 10->4;case 6->3;case 13->2;case 0->1;default->0;};
            if(rank>best){start=at;best=rank;}
        }
        if(start<0)throw invalid();
        int format=word(b,start);
        if(format==0){
            if(word(b,start+2)!=262||262>b.length-start)throw invalid();
            for(int c=0;c<256;c++)ids.put(c,b[start+6+c]&255);
        }else if(format==6||format==10){
            boolean wideCodes=format==10;
            int header=wideCodes?20:10;
            int length=wideCodes?wide(b,start+4):word(b,start+2);
            int first=wideCodes?wide(b,start+12):word(b,start+6);
            int size=wideCodes?wide(b,start+16):word(b,start+8);
            if(length>b.length-start||length!=header+2L*size||
                    first>(wideCodes?0x110000:65536)-size)throw invalid();
            for(int i=0;i<size&&first+i<limit;i++)ids.put(first+i,word(b,start+header+2*i));
        }else if(format==12||format==13){
            int length=wide(b,start+4),groups=wide(b,start+12);
            if(length<16||length>b.length-start||groups>(length-16)/12)throw invalid();
            int previous=-1;
            for(int i=0;i<groups;i++){
                int p=start+16+i*12,from=wide(b,p),to=wide(b,p+4),glyph=wide(b,p+8);
                if(from<=previous||to<from||to>0x10ffff||glyph>65535||format==12&&to-from>65535-glyph)throw invalid();
                for(int c=from;c<=to&&c<limit;c++)ids.put(c,format==13?glyph:glyph+c-from);
                previous=to;
            }
        }else{
            int length=word(b,start+2),twice=word(b,start+6);
            if(length>b.length-start||twice<2||twice%2!=0||length<16+4*twice)throw invalid();
            int previous=-1;
            for(int j=0;j<twice;j+=2){
                int end=word(b,start+14+j),from=word(b,start+16+twice+j);
                int delta=word(b,start+16+2*twice+j),pos=start+16+3*twice+j,range=word(b,pos);
                if(from<=previous||from>end||range%2!=0)throw invalid();
                for(int c=from;c<=end&&c<limit;c++){
                    int address=pos+range+2*(c-from);
                    if(range!=0&&(address<start+16+4*twice||address>start+length-2))throw invalid();
                    int glyph=range==0?c:word(b,address);
                    ids.put(c,range!=0&&glyph==0?0:(glyph+delta)&65535);
                }
                previous=end;
            }
        }
    }
}
