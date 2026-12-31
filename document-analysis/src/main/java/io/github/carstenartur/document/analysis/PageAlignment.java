// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.*;

/** Align ordered, non-null page keys. A key must include every attribute that
 * distinguishes pages, including geometry when it varies. */
public final class PageAlignment {
    private PageAlignment() {}
    public enum Kind { SAME, MOVED, INSERTED, REMOVED, CHANGED }
    /** One-based numbers. Zero means absent. Repeated images cannot identify a recipient. */
    public record Match(int left,int right,Kind kind,boolean ambiguous) {}

    /** Match equal pages and align unmatched spans between stable anchors. */
    public static <K> List<Match> align(List<K> a,List<K> b) {
        var positions=new HashMap<K,Deque<Integer>>();
        var repeated=new HashSet<K>();
        for (var input:List.of(a,b)) {
            var seen=new HashSet<K>();
            for (var key:input) if (!seen.add(key)) repeated.add(key);
        }
        int[] pair=new int[a.size()];
        Arrays.fill(pair,-1);
        boolean[] used=new boolean[b.size()];
        // Anchor equal prefixes and suffixes first, including repeated cover or blank sheets.
        int first=0, end=a.size(), limit=b.size();
        while (first<Math.min(end,limit) && a.get(first).equals(b.get(first))) {
            pair[first]=first;
            used[first++]=true;
        }
        while (end>first && limit>first && a.get(end-1).equals(b.get(limit-1))) {
            pair[--end]=--limit;
            used[limit]=true;
        }
        for (int j=first;j<limit;j++) positions.computeIfAbsent(b.get(j),k->new ArrayDeque<>()).add(j);
        for (int i=first;i<end;i++) {
            var candidates=positions.get(a.get(i));
            if (candidates!=null && !candidates.isEmpty()) {
                pair[i]=candidates.removeFirst();
                used[pair[i]]=true;
            }
        }
        var stable=ordered(pair);
        var matches=new ArrayList<Match>();
        int i=0,j=0;
        for (int stop=0;stop<=a.size();stop++) {
            if (stop<a.size() && !stable.get(stop)) continue;
            int until=stop==a.size() ? b.size() : pair[stop];
            while (i<stop) {
                if (pair[i]>=0) {
                    matches.add(new Match(i+1,pair[i]+1,Kind.MOVED,repeated.contains(a.get(i))));
                } else {
                    while (j<until && used[j]) j++;
                    if (j<until) {
                        matches.add(new Match(i+1,j+1,Kind.CHANGED,true));
                        j++;
                    } else matches.add(new Match(i+1,0,Kind.REMOVED,repeated.contains(a.get(i))));
                }
                i++;
            }
            while (j<until) {
                if (!used[j]) matches.add(new Match(0,j+1,Kind.INSERTED,repeated.contains(b.get(j))));
                j++;
            }
            if (stop<a.size()) {
                matches.add(new Match(i+1,j+1,Kind.SAME,repeated.contains(a.get(i))));
                i++; j++;
            }
        }
        return List.copyOf(matches);
    }

    /** Longest increasing subsequence of matched right-hand page numbers in O(n log n). */
    private static BitSet ordered(int[] pair) {
        int[] tail=new int[pair.length],previous=new int[pair.length];
        int length=0;
        for (int i=0;i<pair.length;i++) {
            if (pair[i]<0) continue;
            int low=0, high=length;
            while (low<high) {
                int middle=(low+high)>>>1;
                if (pair[tail[middle]]<pair[i]) low=middle+1;
                else high=middle;
            }
            previous[i]=low==0 ? -1 : tail[low-1];
            tail[low]=i;
            if (low==length) length++;
        }
        var stable=new BitSet();
        if (length>0) for (int i=tail[length-1];i>=0;i=previous[i]) stable.set(i);
        return stable;
    }
}
