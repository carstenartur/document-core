// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Approximate recurring layouts on opaque RGB strips. Order matters. Each
 * family is anchored to its first raster, preventing gradual layout drift.
 * Tile fingerprints are hints for review, never a proof of image equality.
 */
public final class FormStudy {
    private static final int COLUMNS=12, ROWS=16, CELLS=COLUMNS*ROWS;
    private static final int MAX_FAMILIES=64, MAX_SIDES=100_000;
    private final List<Family> families=new ArrayList<>();
    private final int[] hashes=new int[CELLS];
    private int[] column=new int[0];
    private int height, nextRow, lastPage, sides, unclassified;

    public void beginSide(int width,int rows) {
        if (height!=0) throw new IllegalStateException("Previous form page still open");
        if (width<1 || width>16384 || rows<1 || rows>32768 || (long)width*rows>100_000_000)
            throw new IllegalArgumentException("Invalid form page dimensions");
        if (column.length!=width) {
            column=new int[width];
            for (int x=0;x<width;x++) column[x]=x*COLUMNS/width;
        }
        height=rows;
        nextRow=0;
        Arrays.fill(hashes,0);
    }

    /** Consume ordered strips. Ignore trailing storage in a reused buffer. */
    public void strip(int top,int rows,int[] pixels) {
        int width=column.length;
        if (top!=nextRow || rows<1 || rows>height-top || width*rows>pixels.length)
            throw new IllegalArgumentException("Invalid form strip");
        for (int y=top,i=0;y<top+rows;y++) {
            int row=(y*ROWS/height)*COLUMNS;
            for (int x=0;x<width;x++,i++) {
                int rgb=pixels[i]&0xffffff;
                if (rgb==0xffffff) continue;
                // Include position to distinguish shifts within one tile. Zero means white.
                int cell=row+column[x];
                int hash=((hashes[cell]^(y*width+x+1))*16777619^rgb)*16777619;
                hashes[cell]=hash==0 ? 1 : hash;
            }
        }
        nextRow+=rows;
    }

    /** Return the latest snapshot of this family. Keep the last snapshot per
     * family after a successful scan, since later pages can revise a region. */
    public String finishSide(int page) {
        if (height==0 || nextRow!=height) throw new IllegalStateException("Incomplete form page");
        if (page<=lastPage) throw new IllegalArgumentException("Form pages out of order");
        lastPage=page;
        Family selected=null;
        if (++sides<=MAX_SIDES) {
            double best=0;
            for (var candidate:families) {
                if (candidate.width!=column.length || candidate.height!=height) continue;
                double score=candidate.similarity(hashes);
                if (score>best) {
                    selected=candidate;
                    best=score;
                    if (score==1) break;
                }
            }
            if (selected==null && families.size()<MAX_FAMILIES) {
                selected=new Family(families.size()+1,column.length,height,hashes);
                families.add(selected);
            }
        }
        height=0;
        if (selected==null) {
            unclassified++;
            return "{\"family\":0}";
        }
        selected.add(page,hashes);
        return selected.snapshot(false);
    }

    /** Aggregate for the CLI. All locations are row-major, top-left first. */
    public String json() {
        if (height!=0) throw new IllegalStateException("Incomplete form page");
        var out=new StringBuilder("{\"columns\":").append(COLUMNS).append(",\"rows\":").append(ROWS)
                .append(",\"unclassified\":").append(unclassified).append(",\"families\":[");
        for (var family:families) {
            if (family.id!=1) out.append(',');
            out.append(family.snapshot(true));
        }
        return out.append("]}").toString();
    }

    private static final class Family {
        final int id, width, height;
        final List<Integer> pages=new ArrayList<>();
        final int[] seed, alternative=new int[CELLS], differences=new int[CELLS], first=new int[CELLS];

        Family(int id,int width,int height,int[] hashes) {
            this.id=id;
            this.width=width;
            this.height=height;
            seed=hashes.clone();
        }

        // Intersection of identical printed tiles divided by the union of
        // printed tiles. Common whitespace alone cannot establish a match.
        double similarity(int[] hashes) {
            int union=0, matches=0;
            for (int i=0;i<CELLS;i++) {
                if (hashes[i]==0 && seed[i]==0) continue;
                union++;
                if (hashes[i]==seed[i]) matches++;
            }
            if (union==0) return 1;
            return matches*3<union ? 0 : (double)matches/union;
        }

        void add(int page,int[] hashes) {
            pages.add(page);
            for (int i=0;i<CELLS;i++) {
                if (seed[i]==hashes[i]) continue;
                if (++differences[i]==1) {
                    first[i]=page;
                    alternative[i]=hashes[i];
                } else if (hashes[i]!=alternative[i]) first[i]=0;
            }
        }

        String snapshot(boolean includePages) {
            int count=pages.size();
            var out=new StringBuilder("{\"family\":").append(id);
            if (includePages) out.append(",\"width\":").append(width).append(",\"height\":").append(height)
                    .append(",\"pages\":").append(pages);
            out.append(",\"regions\":\"");
            for (int i=0;i<CELLS;i++)
                out.append(differences[i]>0 ? 'V' : seed[i]==0 ? '.' : count==1 ? '?' : 'F');
            out.append("\",\"outliers\":[");
            // A single dissenting page, including a possible anomalous seed.
            boolean comma=false;
            if (count>=3) for (int i=0;i<CELLS;i++) {
                if (first[i]==0 || differences[i]!=1 && differences[i]!=count-1) continue;
                if (comma) out.append(',');
                out.append('[').append(i).append(',').append(differences[i]==1 ? first[i] : pages.get(0)).append(']');
                comma=true;
            }
            return out.append("]}").toString();
        }
    }
}
