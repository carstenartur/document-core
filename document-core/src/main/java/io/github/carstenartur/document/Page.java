package io.github.carstenartur.document;

import java.io.IOException;
import java.util.List;

/** Synchronous display list in points, top-left origin. Resources are borrowed during replay. */
public interface Page {
    /** Optional logical data, separate from display-list replay. */
    default io.github.carstenartur.document.structure.Structure structure() {
        return io.github.carstenartur.document.structure.Structure.NONE;
    }

    double width();

    double height();

    void replay(Canvas canvas) throws IOException;

    @FunctionalInterface
    interface Sink {
        void accept(Page page) throws IOException;
    }

    @FunctionalInterface
    interface Shape {
        void trace(Pen pen);
    }

    interface Pen {
        void move(double x, double y);

        void line(double x, double y);

        void curve(double a, double b, double c, double d, double x, double y);

        void close();
    }

    /** PDF/PostScript cap and join codes. Width and dash lengths are in local coordinates. */
    record Stroke(double width, int cap, int join, double miter, List<Double> dash, double phase) {
        public Stroke {
            dash = List.copyOf(dash);
        }
    }

    /** A display color with optional source process ink, packed as 0xCCMMYYKK. */
    record Stop(double offset,double red,double green,double blue,Integer cmyk) {
        public Stop(double offset,double red,double green,double blue) {
            this(offset,red,green,blue,null);
        }
        public Stop {
            for(double value:new double[]{offset,red,green,blue})
                if (!(value>=0 && value<=1)) throw new IllegalArgumentException("Invalid gradient stop");
        }
    }

    /** Axial (two points) or radial (two circles) shading with a unit domain.
     * An all-CMYK stop list permits interpolation in the source process space. */
    record Gradient(List<Double> coordinates,List<Stop> stops,boolean extendStart,boolean extendEnd) {
        public Gradient {
            coordinates=List.copyOf(coordinates);
            stops=List.copyOf(stops);
            if(coordinates.size()!=4 && coordinates.size()!=6 || stops.size()<2 || stops.size()>4096
                    || stops.getFirst().offset()!=0 || stops.getLast().offset()!=1)
                throw new IllegalArgumentException("Invalid gradient geometry");
            for(double value:coordinates)
                if(!Double.isFinite(value))throw new IllegalArgumentException("Invalid coordinate");
            if(coordinates.size()==6 && (coordinates.get(2)<0 || coordinates.get(5)<0))
                throw new IllegalArgumentException("Negative radius");
            for(int i=1;i<stops.size();i++)
                if(!(stops.get(i).offset()>stops.get(i-1).offset()))
                    throw new IllegalArgumentException("Non-increasing gradient offsets");
        }
    }

    /** Optional output screening in device coordinates. Rows start at the top. */
    record Screen(int width,int height,String thresholds){
        public Screen {
            if(width<=0 || height<=0 || (long)width*height!=thresholds.length())
                throw new IllegalArgumentException("Invalid threshold array");
        }
    }

    /** Immutable identity for an explicitly selected source printing condition. */
    final class CmykProfile {
        private final byte[] data;
        public CmykProfile(byte[] data) {
            if (data.length < 132 || data.length > 16_777_216)
                throw new IllegalArgumentException("Invalid ICC profile length");
            this.data = data.clone();
        }
        public boolean matches(byte[] output) { return java.util.Arrays.equals(data, output); }
    }

    /** Row-major 0xCCMMYYKK process samples. Alpha is independent of all four inks.
     * A null source profile means device values prepared for the selected output condition. */
    interface ProcessImage {
        int pixelWidth();
        int pixelHeight();
        int pixel(int index);
        int ink(int index);
        int alpha(int index);
        int[] argb();
        default CmykProfile sourceProfile() { return null; }
    }

    /** Colors are packed sRGB ARGB. A null paint omits that operation.
     * CMYK-aware overloads also carry the original four process ink bytes as 0xCCMMYYKK.
     * Null means no source process ink. Default methods retain the RGB preview. */
    interface Canvas {
        /** Optional output window for analytic paint servers, measured in device pixels. */
        record Band(int width,int height,int top,int rows,int left,int right,int first,int end){}
        default Band band(){return null;}

        /** True only when a filled path contained by the given user-space box
         * cannot touch this output window. All control points must be included. */
        default boolean outsideBand(double x0,double y0,double x1,double y1) { return false; }

        /** A non-rendering inventory sink can accept complex shadings by count alone. */
        default boolean inventory() { return false; }
        default void shadingResource() { throw new UnsupportedOperationException(); }
        default void resource(String type, String value) {}

        /** RGB preview of a process or alternate spot color. Strict vector sinks reject it. */
        default void printPaint(boolean overprint,Screen screen)throws IOException{
            throw new IOException("Use native PostScript output for print-specific inks or halftones");
        }

        /** Borrow straight ARGB pixels by linear index, keeping large source rasters packed. */
        default void samples(int width,int height,java.util.function.IntUnaryOperator source,
                             boolean interpolate)throws IOException{
            if(width<1 || height<1 || (long)width*height>1_000_000)throw new IOException("Portable raster limit");
            int[] data=new int[width*height];
            for(int i=0;i<data.length;i++)data[i]=source.applyAsInt(i);
            pixels(width,height,data,interpolate);
        }

        void save();

        void restore();

        void transform(double a, double b, double c, double d, double e, double f);

        void clip(Shape shape, boolean evenOdd);

        void path(Shape shape, boolean evenOdd, Integer fill, Integer ink, Stroke stroke);

        /** A single filled glyph outline. Ordinary canvases need only implement path. */
        default void glyph(Shape shape,boolean evenOdd,int fill) {
            path(shape,evenOdd,fill,null,null);
        }

        default void path(Shape shape, boolean evenOdd, Integer fill, Integer ink, Stroke stroke,
                          Integer fillCmyk, Integer strokeCmyk) {
            path(shape,evenOdd,fill,ink,stroke);
        }

        /** Include partially covered subpixels for graphic contours on print previews. */
        default void graphic(Shape shape, boolean evenOdd, Integer fill, Integer ink, Stroke stroke){
            path(shape,evenOdd,fill,ink,stroke);
        }

        /** Optional memoization of an immutable filled shape by identity. */
        default void symbol(Object key, int cost, Shape shape, boolean evenOdd, int fill)
                throws IOException {
            path(shape, evenOdd, fill, null, null);
        }

        default void symbol(Object key, int cost, Shape shape, boolean evenOdd, int fill, Integer cmyk)
                throws IOException {
            if (cmyk==null) symbol(key,cost,shape,evenOdd,fill);
            else path(shape,evenOdd,fill,null,null,cmyk,null);
        }

        /** Logical family, Unicode text and baseline origin. */
        void text(String family, String text, double size, double x, double y, int color)
                throws IOException;

        default void text(String family, String text, double size, double x, double y, int color, Integer cmyk)
                throws IOException {
            text(family,text,size,x,y,color);
        }

        /** Intrinsic pixel-size rectangle at the origin. Keys must identify immutable resources. */
        void jpeg(Object key, int width, int height, java.util.function.Supplier<byte[]> encoded)
                throws IOException;

        /** Unit rectangle at the origin. Input is straight-alpha row-major ARGB, top row first. */
        void pixels(int width, int height, int[] argb) throws IOException;

        default void pixels(int width,int height,int[] argb,boolean interpolate) throws IOException {
            if(interpolate) throw new IOException("Image interpolation unavailable");
            pixels(width,height,argb);
        }

        /** Borrow native separations during replay. Display targets request the preview lazily. */
        default void processPixels(ProcessImage image) throws IOException {
            pixels(image.pixelWidth(),image.pixelHeight(),image.argb());
        }

        default void shade(Gradient gradient) throws IOException {
            throw new IOException("Gradient shading unavailable");
        }
    }
}
