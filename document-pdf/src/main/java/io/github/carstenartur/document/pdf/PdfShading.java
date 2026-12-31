package io.github.carstenartur.document.pdf;

import io.github.carstenartur.document.Page;
import static io.github.carstenartur.document.pdf.PdfDocument.num;

/** PDF shading dictionaries. Low-level operands must come from a trusted PDF serializer. */
public final class PdfShading {
    private PdfShading() {}

    public static String dictionary(int type,String space,String coordinates,String domain,
                                    boolean start,boolean end,String function) {
        if(type<1 || type>3)throw new IllegalArgumentException("Invalid continuous shading type");
        return "<< /ShadingType "+type+" /ColorSpace "+space+
                (type==1?" /Domain "+domain:" /Coords "+coordinates+" /Domain "+domain+
                        " /Extend ["+start+" "+end+"]")+" /Function "+function+" >>";
    }

    private static String color(Page.Stop s,String space) {
        if (space.equals("/DeviceCMYK")) {
            int ink=s.cmyk();
            return "["+num((ink>>>24)/255.)+" "+num((ink>>>16&255)/255.)+" "
                    +num((ink>>>8&255)/255.)+" "+num((ink&255)/255.)+"]";
        }
        return "["+num(s.red())+" "+num(s.green())+" "+num(s.blue())+"]";
    }

    static String gradient(Page.Gradient g, String space) {
        var coords=new StringBuilder("[");
        for(double v:g.coordinates())coords.append(num(v)).append(' ');
        var functions=new StringBuilder();
        var bounds=new StringBuilder();
        var encode=new StringBuilder();
        long previous=0;
        for(int i=1;i<g.stops().size();i++) {
            var stop=g.stops().get(i);
            long value=Math.round(stop.offset()*1_000_000);
            if(value<=previous)throw new IllegalArgumentException("Indistinguishable gradient stops");
            previous=value;
            if(i+1<g.stops().size())bounds.append(num(stop.offset())).append(' ');
            encode.append("0 1 ");
            functions.append("<< /FunctionType 2 /Domain [0 1] /C0 ")
                    .append(color(g.stops().get(i-1),space)).append(" /C1 ").append(color(stop,space)).append(" /N 1 >> ");
        }
        String fn=g.stops().size()==2?functions.toString():
                "<< /FunctionType 3 /Domain [0 1] /Functions ["+functions+"] /Bounds ["+bounds+
                        "] /Encode ["+encode+"] >>";
        return dictionary(g.coordinates().size()==4?2:3,space,coords+"]","[0 1]",
                g.extendStart(),g.extendEnd(),fn);
    }
}
