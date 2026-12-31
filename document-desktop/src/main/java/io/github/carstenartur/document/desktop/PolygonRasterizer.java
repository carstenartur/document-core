package io.github.carstenartur.document.desktop;

import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.SinglePixelPackedSampleModel;
import io.github.carstenartur.document.raster.ScanConverter;

/** Desktop storage and path adapters for the portable scan converter. */
public class PolygonRasterizer extends ScanConverter {
    public static PolygonRasterizer forImage(BufferedImage image,double scale,double left,double top){
        return new PolygonRasterizer(image,scale,left,top,new Window());
    }

    protected PolygonRasterizer(BufferedImage image,double scale,double left,double top,Window window){
        super(storage(image),image.getWidth(),image.getHeight(),
                ((SinglePixelPackedSampleModel)image.getSampleModel()).getScanlineStride(),
                offset(image),scale,left,top,image.getType()==BufferedImage.TYPE_INT_RGB,window);
    }

    private static java.util.function.Supplier<int[]> storage(BufferedImage image){
        if (image.getType()!=BufferedImage.TYPE_INT_RGB && image.getType()!=BufferedImage.TYPE_INT_ARGB)
            throw new IllegalArgumentException("Expected RGB or straight ARGB");
        return ((DataBufferInt)image.getRaster().getDataBuffer())::getData;
    }

    private static int offset(BufferedImage image){
        var raster=image.getRaster();
        var model=(SinglePixelPackedSampleModel)raster.getSampleModel();
        return raster.getDataBuffer().getOffset()+model.getOffset(
                -raster.getSampleModelTranslateX(),-raster.getSampleModelTranslateY());
    }

    private record Iterator(PathIterator path) implements Segments {
        public boolean isDone(){return path.isDone();}
        public void next(){path.next();}
        public int currentSegment(double[] point){return path.currentSegment(point);}
    }

    public boolean fill(Path2D.Double path,int rgb){
        return fill(new Iterator(path.getPathIterator(null)),path.getWindingRule()==PathIterator.WIND_EVEN_ODD,rgb);
    }

    public boolean sampled(java.awt.Shape path,double dx,double dy,int rgb){
        return sampled(new Iterator(path.getPathIterator(null)),dx,dy,rgb);
    }
}
