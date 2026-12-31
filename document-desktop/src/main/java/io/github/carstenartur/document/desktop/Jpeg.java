package io.github.carstenartur.document.desktop;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Host JPEG decoding with geometry checked before allocating decoded samples. */
public final class Jpeg {
    private Jpeg() {}

    private interface Decode<T> { T read(ImageReader reader) throws IOException; }

    private static <T> T read(byte[] jpeg,int width,int height,int maxPixels,Decode<T> decode) throws IOException {
        if(width<=0 || height<=0 || (long)width*height>maxPixels)
            throw new IOException("Invalid JPEG dimensions");
        if(jpeg.length<2 || jpeg[0]!=(byte)0xff || jpeg[1]!=(byte)0xd8)
            throw new IOException("Missing JPEG signature");
        var readers=ImageIO.getImageReadersByFormatName("JPEG");
        if(!readers.hasNext())throw new IOException("JPEG reader unavailable");
        var reader=readers.next();
        try(var stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(jpeg))){
            reader.setInput(stream,true,false);
            if(reader.getWidth(0)!=width||reader.getHeight(0)!=height)
                throw new IOException("JPEG dimensions changed");
            return decode.read(reader);
        } finally { reader.dispose(); }
    }

    public static java.awt.image.BufferedImage image(byte[] jpeg,int width,int height,int maxPixels)
            throws IOException {
        return read(jpeg,width,height,maxPixels,reader -> {
            var image=reader.read(0);
            if(image.getWidth()!=width || image.getHeight()!=height)
                throw new IOException("Unexpected decoded JPEG dimensions");
            return image;
        });
    }

    public static byte[] samples(byte[] jpeg,int width,int height,int components,int colorTransform)
            throws IOException {
        if(components!=1&&components!=3&&components!=4)throw new IllegalArgumentException("unsupported JPEG components");
        return read(jpeg,width,height,Integer.MAX_VALUE/components,reader -> {
            var out=new byte[Math.multiplyExact(Math.multiplyExact(width,height),components)];int pos=0;
            int adobe=adobeTransform(jpeg);
            if(components==4||components==1||colorTransform==0||colorTransform==1){
                var raster=reader.readRaster(0,null);
                if(raster.getNumBands()!=components)throw new IllegalArgumentException("ioerror: JPEG component mismatch");
                boolean ycck=components==4&&(adobe==2||adobe<0&&colorTransform==1);
                boolean convert=ycck||components==3&&colorTransform==1;
                // Inverting all eight bits maps the rounded channel to its ink complement.
                int mask=ycck?255:0;
                for(int y=0;y<height;y++)for(int x=0;x<width;x++){
                    if(convert){
                        int luma=raster.getSample(x,y,0),cb=raster.getSample(x,y,1)-128,cr=raster.getSample(x,y,2)-128;
                        out[pos++]=(byte)(mask^sample(luma+1.402*cr));
                        out[pos++]=(byte)(mask^sample(luma-0.344136*cb-0.714136*cr));
                        out[pos++]=(byte)(mask^sample(luma+1.772*cb));
                        if(ycck)out[pos++]=(byte)raster.getSample(x,y,3);
                    }else for(int c=0;c<components;c++)out[pos++]=(byte)raster.getSample(x,y,c);
                }
            }else{
                var image=reader.read(0);
                for(int y=0;y<height;y++)for(int x=0;x<width;x++){
                    int rgb=image.getRGB(x,y);out[pos++]=(byte)(rgb>>>16);out[pos++]=(byte)(rgb>>>8);out[pos++]=(byte)rgb;
                }
            }
            return out;
        });
    }
    /** Adobe APP14 is authoritative for 4-component JPEGs; keep encoded ink polarity. */
    private static int adobeTransform(byte[] jpeg){
        int pos=2;
        while(pos+1<jpeg.length){
            if((jpeg[pos++]&255)!=255)break;
            int marker;do{if(pos>=jpeg.length)return -1;marker=jpeg[pos++]&255;}while(marker==255);
            if(marker==218||marker==217)return -1;
            if(marker==1)continue;
            if(pos+2>jpeg.length)return -1;
            int length=(jpeg[pos]&255)<<8|(jpeg[pos+1]&255);
            if(length<2||length>jpeg.length-pos)return -1;
            if(marker==238&&length>=14&&jpeg[pos+2]=='A'&&jpeg[pos+3]=='d'&&jpeg[pos+4]=='o'&&jpeg[pos+5]=='b'&&jpeg[pos+6]=='e')return jpeg[pos+13]&255;
            pos+=length;
        }
        return -1;
    }
    private static byte sample(double value){return (byte)Math.clamp(Math.round(value),0,255);}
}
