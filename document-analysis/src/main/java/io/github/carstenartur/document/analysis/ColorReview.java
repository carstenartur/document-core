// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.ArrayList;
import java.util.List;

/** Candidates for human review, never automatic conversions. Bounds use top-left device pixels. */
public final class ColorReview {
    private ColorReview() {}
    public record Bounds(int x,int y,int width,int height) {}
    public record Candidate(int page,double fraction) {}
    public static List<Candidate> candidates(PrintJob job,double maximum) {
        if (!(maximum>=0 && maximum<=1)) throw new IllegalArgumentException("Invalid visible color ratio");
        var result=new ArrayList<Candidate>();
        for (var side:job.pages()) {
            double ratio=side.coverage().colored();
            if (ratio>0 && ratio<=maximum) result.add(new Candidate(side.number(),ratio));
        }
        return List.copyOf(result);
    }

    /** Consume strips in order. White or covered source marks do not affect these bounds. */
    public static final class Region {
        private int left=Integer.MAX_VALUE,top=Integer.MAX_VALUE,right=-1,bottom=-1;
        public void add(int y,int width,int rows,int[] argb) {
            if (width<1 || rows<1 || y<0 || y>Integer.MAX_VALUE-rows || (long)width*rows>argb.length)
                throw new IllegalArgumentException("Invalid color strip");
            for (int i=0;i<width*rows;i++) {
                int p=argb[i];
                if ((p&65535)==(p>>>8&65535)) continue;
                int x=i%width, row=y+i/width;
                left=Math.min(left,x);
                right=Math.max(right,x);
                top=Math.min(top,row);
                bottom=Math.max(bottom,row);
            }
        }
        public Bounds bounds() {
            return right<0 ? null : new Bounds(left,top,right-left+1,bottom-top+1);
        }
    }
}
