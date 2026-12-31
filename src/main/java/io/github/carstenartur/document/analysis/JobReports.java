// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.Map;
import java.util.TreeMap;

/** Portable report serialization. No source bytes or printed text are included. */
public final class JobReports {
    private JobReports() {}

    private static final class Items {
        private final StringBuilder data=new StringBuilder();
        private final String end;
        Items(String begin,String end) { data.append(begin); this.end=end; }
        void add(String item) {
            if (data.length()>1) data.append(',');
            data.append(item);
        }
        @Override public String toString() { return data.toString()+end; }
    }

    static String quote(String s) {
        var b=new StringBuilder("\"");
        for (int i=0;i<s.length();i++) {
            char c=s.charAt(i);
            if (c=='"' || c=='\\') b.append('\\').append(c);
            else if (c<32 || c=='<' || c=='>' || c=='&' || Character.isSurrogate(c)) {
                b.append("\\u").append(Integer.toHexString(65536+c).substring(1));
            } else b.append(c);
        }
        return b.append('"').toString();
    }
    static String channels(Map<String,Double> values) {
        var items=new Items("{","}");
        new TreeMap<>(values).forEach((key,value)->items.add(quote(key)+":"+value));
        return items.toString();
    }
    public static String pageJson(PrintJob.Side page) {
        var r=page.resources();
        var c=page.coverage();
        var fonts=new Items("[","]");
        for (String font:r.fonts()) fonts.add(quote(font));
        var issues=new Items("[","]");
        for (var f:page.findings()) {
            issues.add("{\"severity\":\""+f.severity()+"\",\"code\":"+quote(f.code())
                    +",\"message\":"+quote(f.message())+",\"operation\":"+f.operation()+"}");
        }
        return "{\"number\":"+page.number()+",\"width\":"+page.width()+",\"height\":"+page.height()
                +",\"resources\":{\"paths\":"+r.paths()+",\"images\":"+r.images()+",\"textRuns\":"+r.textRuns()
                +",\"gradients\":"+r.gradients()+",\"imagePixels\":"+r.imagePixels()+",\"fonts\":"+fonts
                +"},\"coverage\":{\"appearance\":\""+c.appearance()+"\",\"marked\":"+c.marked()
                +",\"colored\":"+c.colored()+",\"plates\":"+channels(c.plates())+",\"method\":"+quote(c.method())
                +"},\"interpretationNanos\":"+page.interpretationNanos()+",\"rasterNanos\":"+page.rasterNanos()
                +",\"findings\":"+issues+"}";
    }
}
