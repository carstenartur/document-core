package io.github.carstenartur.document.raster;

import java.io.IOException;
import java.util.Arrays;
import io.github.carstenartur.document.MemoryBudget;

/** Portable MSB-first T.4 (1D or mixed) and T.6 (2D) decoding of a single fax strip. */
public final class FaxDecoder {
    public enum Mode { GROUP3, MIXED, GROUP4 }
    private final Mode mode;
    private final MemoryBudget memory;
    public FaxDecoder(Mode mode) { this(mode,new MemoryBudget(Long.MAX_VALUE)); }
    public FaxDecoder(Mode mode,MemoryBudget memory) {
        this.mode=java.util.Objects.requireNonNull(mode);
        this.memory=java.util.Objects.requireNonNull(memory);
    }

    // ITU-T T.4 tables 2 and 3. Entries 0..63 terminate a run, then multiples of 64.
    private static final String LONG="00000001000 00000001100 00000001101 000000010010 000000010011 "
            +"000000010100 000000010101 000000010110 000000010111 000000011100 000000011101 000000011110 000000011111";
    private static final int[] WHITE=table(
            "00110101 000111 0111 1000 1011 1100 1110 1111 10011 10100 00111 01000 001000 000011 110100 110101 "
            +"101010 101011 0100111 0001100 0001000 0010111 0000011 0000100 0101000 0101011 0010011 0100100 "
            +"0011000 00000010 00000011 00011010 00011011 00010010 00010011 00010100 00010101 00010110 "
            +"00010111 00101000 00101001 00101010 00101011 00101100 00101101 00000100 00000101 00001010 "
            +"00001011 01010010 01010011 01010100 01010101 00100100 00100101 01011000 01011001 01011010 "
            +"01011011 01001010 01001011 00110010 00110011 00110100 "
            +"11011 10010 010111 0110111 00110110 00110111 01100100 01100101 01101000 01100111 011001100 "
            +"011001101 011010010 011010011 011010100 011010101 011010110 011010111 011011000 011011001 "
            +"011011010 011011011 010011000 010011001 010011010 011000 010011011 "+LONG);
    private static final int[] BLACK=table(
            "0000110111 010 11 10 011 0011 0010 00011 000101 000100 0000100 0000101 0000111 00000100 00000111 "
            +"000011000 0000010111 0000011000 0000001000 00001100111 00001101000 00001101100 00000110111 "
            +"00000101000 00000010111 00000011000 000011001010 000011001011 000011001100 000011001101 "
            +"000001101000 000001101001 000001101010 000001101011 000011010010 000011010011 000011010100 "
            +"000011010101 000011010110 000011010111 000001101100 000001101101 000011011010 000011011011 "
            +"000001010100 000001010101 000001010110 000001010111 000001100100 000001100101 000001010010 "
            +"000001010011 000000100100 000000110111 000000111000 000000100111 000000101000 000001011000 "
            +"000001011001 000000101011 000000101100 000001011010 000001100110 000001100111 "
            +"0000001111 000011001000 000011001001 000001011011 000000110011 000000110100 000000110101 "
            +"0000001101100 0000001101101 0000001001010 0000001001011 0000001001100 0000001001101 0000001110010 "
            +"0000001110011 0000001110100 0000001110101 0000001110110 0000001110111 0000001010010 0000001010011 "
            +"0000001010100 0000001010101 0000001011010 0000001011011 0000001100100 0000001100101 "+LONG);

    private static int[] table(String codes) {
        int[] values=new int[16384];
        Arrays.fill(values,-1);
        int n=0;
        for (String code:codes.split(" ")) {
            values[Integer.parseInt("1"+code,2)]=n<64?n:(n-63)*64;
            n++;
        }
        if (n!=104) throw new IllegalStateException("Invalid T.4 table");
        return values;
    }

    private static final class Bits {
        final byte[] bytes;
        int offset;
        Bits(byte[] bytes) { this.bytes=bytes; }
        int read() throws IOException {
            if ((offset>>>3)>=bytes.length) throw new IOException("Truncated fax strip");
            int p=offset++;
            return (bytes[p>>>3]>>>(7-(p&7)))&1;
        }
        void eol() throws IOException {
            int zeros=0;
            while (read()==0) zeros++;
            if (zeros<11) throw new IOException("Missing T.4 EOL");
        }
        int run(boolean black,int max) throws IOException {
            int[] values=black?BLACK:WHITE;
            int sum=0;
            while (true) {
                int code=1;
                do {
                    if (code>=8192) throw new IOException("Invalid fax run");
                    code=2*code+read();
                } while (values[code]<0);
                sum+=values[code];
                if (sum>max) throw new IOException("Fax run exceeds row");
                if (values[code]<64) return sum;
            }
        }
        // 4 = pass, 5 = horizontal. Other results are signed vertical offsets.
        int mode() throws IOException {
            if (read()==1) return 0;
            if (read()==1) return read()==1?1:-1;
            if (read()==1) return 5;
            if (read()==1) return 4;
            if (read()==1) return read()==1?2:-2;
            if (read()==1) return read()==1?3:-3;
            throw new IOException("Unsupported fax extension or premature end");
        }
    }

    public int[] decode(byte[] encoded,int width,int height,int maxPixels) throws IOException {
        if (width<1 || height<1 || width>65535 || (long)width*height>maxPixels)
            throw new IOException("Invalid fax dimensions");
        try(var bytes=memory.lease()) {
            if(!bytes.resize(4L*((long)width*height+width+3)))throw new IOException("Fax memory limit");
            return strip(encoded,width,height);
        }
    }

    private int[] strip(byte[] encoded,int width,int height) throws IOException {
        var bits=new Bits(encoded);
        int[] pixels=new int[width*height];
        Arrays.fill(pixels,0xffffffff);
        // Transition indices alternate entering black and white. Sentinel transitions are at the right edge.
        int[] reference=new int[width+3];
        Arrays.fill(reference,width);
        for (int row=0;row<height;row++) {
            if (mode!=Mode.GROUP4) bits.eol();
            boolean one=mode==Mode.GROUP3 || mode==Mode.MIXED && bits.read()==1;
            if (row==0 && mode==Mode.MIXED && !one) throw new IOException("Missing initial 1D fax row");
            int start=row*width,x=0,cursor=0,steps=0;
            boolean black=false;
            while (x<width) {
                if (++steps>2*width+2) throw new IOException("Excessive fax transitions");
                int op=one?5:bits.mode();
                if (op==5) {
                    int first=bits.run(black,width-x);
                    int second=one && x+first==width?0:bits.run(!black,width-x-first);
                    if (first+second==0) throw new IOException("Empty fax pair");
                    Arrays.fill(pixels,start+x+(black?0:first),start+x+first+(black?0:second),0xff000000);
                    x+=first+second;
                } else {
                    if (steps>1) while (reference[cursor]<=x) cursor++;
                    int b1=cursor+((cursor&1)==(black?1:0)?0:1);
                    int next=op==4?reference[b1+1]:reference[b1]+op;
                    if (next<x || next>width || next==x && steps>1) throw new IOException("Invalid fax transition");
                    if (black) Arrays.fill(pixels,start+x,start+next,0xff000000);
                    if (op!=4) black=!black;
                    x=next;
                }
            }
            int n=0,previous=0xffffffff;
            for (int i=0;i<width;i++) {
                if (pixels[start+i]!=previous) {
                    reference[n++]=i;
                    previous=pixels[start+i];
                }
            }
            reference[n]=reference[n+1]=reference[n+2]=width;
        }
        return pixels;
    }
}
