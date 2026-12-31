package io.github.carstenartur.document.svg;

import java.util.function.IntUnaryOperator;

/** Straight RGBA PNG, stored DEFLATE blocks. One exactly sized array, no raster copy. */
public final class Png {
    private final byte[] data;
    private int pos;
    private int crc;
    private Png(byte[] data) { this.data = data; }

    public static int size(int width, int height) {
        if (width < 1 || height < 1 || (long)width*height > 100_000_000)
            throw new IllegalArgumentException("Invalid PNG size");
        int raw = (1+4*width)*height;
        return 63 + raw + 5*((raw+65534)/65535);
    }

    private void put(int value) {
        data[pos++] = (byte)value;
        crc ^= value & 255;
        for (int i=0;i<8;i++) crc=(crc>>>1)^((crc&1)==0?0:0xedb88320);
    }
    private void integer(int n) { put(n>>>24); put(n>>>16); put(n>>>8); put(n); }
    private void start(int size, int type) { integer(size); crc=-1; integer(type); }

    public static byte[] encode(int width, int height, IntUnaryOperator source) {
        byte[] result = new byte[size(width,height)];
        var png = new Png(result);
        png.integer(0x89504e47);
        png.integer(0x0d0a1a0a);
        png.start(13,0x49484452);
        png.integer(width);
        png.integer(height);
        png.put(8);
        png.integer(0x06000000);
        png.integer(~png.crc);
        png.start(png.data.length-57,0x49444154);
        png.put(0x78);
        png.put(1);
        int a=1,b=0,stride=1+4*width,length=stride*height,pixel=0,index=0;
        for (int i=0;i<length;i++) {
            if (i%65535==0) {
                int n=Math.min(65535,length-i);
                png.put(i+n==length?1:0);
                png.put(n); png.put(n>>>8);
                png.put(~n); png.put(~n>>>8);
            }
            int col=i%stride-1;
            if ((col&3)==0) pixel=source.applyAsInt(index++);
            int value=col<0?0:(pixel>>>((col&3)==3?24:16-8*(col&3)))&255;
            png.put(value);
            a=(a+value)%65521;
            b=(b+a)%65521;
        }
        png.integer(b<<16|a);
        png.integer(~png.crc);
        png.start(0,0x49454e44);
        png.integer(~png.crc);
        return result;
    }
}
