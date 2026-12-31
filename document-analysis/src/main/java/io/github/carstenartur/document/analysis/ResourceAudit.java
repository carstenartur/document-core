// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Bounded display-list counters. Never retains printed text or raster buffers. */
public final class ResourceAudit {
    private static final int LIMIT=256;
    private static final class Face {
        int first,last,pages;
        long runs,mapped,missing;
        boolean substituted;
    }
    private final Map<String,Face> faces=new LinkedHashMap<>();
    private final Set<String> replacements=new LinkedHashSet<>();
    private long images,bytes,largest,symbols,reused;
    private int page;
    private boolean truncated;

    /** A single page, suitable for a private preview. */
    public ResourceAudit() { page=1; }
    void page(int number) { page=number; }

    public void font(String name,boolean substitute,int mapped,int missing) {
        if (mapped<0 || missing<0) throw new IllegalArgumentException("Invalid mapping count");
        add(name,substitute,1,mapped,missing);
    }

    private String label(String name) {
        if (name.length()<=192) return name;
        truncated=true;
        return name.substring(0,192);
    }

    private void add(String name,boolean substitute,long runs,long mapped,long missing) {
        name=label(name);
        var face=faces.get(name);
        if (face==null) {
            if (faces.size()>=LIMIT) { truncated=true; return; }
            face=new Face();
            faces.put(name,face);
            face.first=page;
        }
        if (face.last!=page) { face.pages++; face.last=page; }
        face.runs+=runs;
        face.substituted|=substitute;
        face.mapped+=mapped;
        face.missing+=missing;
    }

    void substitution(String name) {
        String value=label(name);
        if (replacements.size()<LIMIT) replacements.add(value);
        else if (!replacements.contains(value)) truncated=true;
    }

    /** Merge producer-supplied glyph counts once per output page, including copies. */
    public void includeFonts(ResourceAudit source) {
        truncated|=source.truncated;
        source.faces.forEach((key,f)->add(key,f.substituted,f.runs,f.mapped,f.missing));
    }

    public void image(int width,int height) {
        if (width<1 || height<1) throw new IllegalArgumentException("Invalid raster size");
        long count=Math.multiplyExact((long)width*height,4L);
        bytes=Math.addExact(bytes,count);
        largest=Math.max(largest,count);
        images++;
    }

    void symbol(boolean repeated,boolean tracked) {
        symbols++;
        if (repeated) reused++;
        if (!tracked) truncated=true;
    }

    public String json() {
        var out=new StringBuilder("{\"pages\":").append(page).append(",\"fonts\":[");
        boolean comma=false;
        for (var entry:faces.entrySet()) {
            if (comma) out.append(',');
            var f=entry.getValue();
            out.append("{\"name\":").append(JobReports.quote(entry.getKey()))
                    .append(",\"substituted\":").append(f.substituted)
                    .append(",\"pages\":").append(f.pages)
                    .append(",\"first\":").append(f.first).append(",\"last\":").append(f.last)
                    .append(",\"runs\":").append(f.runs).append(",\"mapped\":").append(f.mapped)
                    .append(",\"missing\":").append(f.missing).append('}');
            comma=true;
        }
        out.append("],\"substitutions\":[");
        comma=false;
        for (String value:replacements) {
            if (comma) out.append(',');
            out.append(JobReports.quote(value));
            comma=true;
        }
        return out.append("],\"images\":").append(images)
                .append(",\"argbBytes\":").append(bytes).append(",\"largestArgbBytes\":").append(largest)
                .append(",\"symbols\":").append(symbols).append(",\"reusedSymbols\":").append(reused)
                .append(",\"truncated\":").append(truncated).append('}').toString();
    }
}
