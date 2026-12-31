// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.structure.Structure;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Opt-in, bounded index of mapped text in paint order. Offsets count UTF-16 units.
 * Boxes describe whole text runs in top-left page coordinates. This content can
 * include sensitive data and must stay separate from ordinary job reports.
 */
public record TextIndex(String text, String heading, String group, List<Span> spans, boolean truncated) {
    public record Box(int left,int top,int right,int bottom) {
        public Box {
            if (right <= left || bottom <= top) throw new IllegalArgumentException("Invalid run box");
        }
    }
    public record Span(int start,int end,Box box) {
        public Span {
            if (start < 0 || end <= start) throw new IllegalArgumentException("Invalid run offsets");
            Objects.requireNonNull(box);
        }
    }
    public TextIndex {
        Objects.requireNonNull(text);
        Objects.requireNonNull(heading);
        Objects.requireNonNull(group);
        spans = List.copyOf(spans);
        int last=0;
        for (var span:spans) {
            if (span.start()<last || span.end()>text.length()) throw new IllegalArgumentException("Invalid spans");
            last=span.end();
        }
    }

    /** Index logical content of any page producer, including nested groups. */
    public static TextIndex of(Structure structure) {
        var builder=new Builder();
        builder.visit(structure.nodes(),0);
        return builder.build();
    }

    public static final class Builder {
        private final StringBuilder data=new StringBuilder();
        private final List<Span> spans=new ArrayList<>();
        private Box previous;
        private String title="";
        private int nodes;
        private boolean truncated;

        private void visit(List<Structure.Node> entries,int depth) {
            if (depth>=64) { truncated=true; return; }
            for (var node:entries) {
                if (truncated || ++nodes>65536) { truncated=true; return; }
                if (title.isEmpty() && node.role()==Structure.Role.HEADING) title=shortTitle(node.text());
                add(node.text(),null);
                if (!node.children().isEmpty()) visit(node.children(),depth+1);
            }
        }

        /** Supply a null position when a producer cannot locate a run. */
        public void add(String run,Box position) {
            if (truncated || run.isEmpty()) return;
            int start=data.length();
            String separator=start==0 ? "" : separator(previous,position);
            if (run.length()>65536-start-separator.length()) { truncated=true; return; }
            data.append(separator).append(run);
            if (position!=null) spans.add(new Span(start+separator.length(),data.length(),position));
            previous=position;
        }

        // Join adjacent fragments on a baseline, keeping line breaks and word gaps.
        private static String separator(Box a,Box b) {
            if (a==null || b==null || b.left()<a.left()
                    || b.top()>=a.bottom() || a.top()>=b.bottom()) return "\n";
            return (long)b.left()-a.right()>Math.max(1,((long)a.bottom()-a.top())/4) ? " " : "";
        }

        private static String shortTitle(String value) {
            String trimmed=value.substring(0,Math.min(value.length(),160)).trim();
            return trimmed.substring(0,Math.min(96,trimmed.length()));
        }

        /** Headings come from explicit structure or, as a hint, the first nonempty line. */
        public TextIndex build() {
            String text=data.toString();
            String label=title;
            if (label.isEmpty()) {
                String trimmed=text.trim();
                int end=trimmed.indexOf('\n');
                label=shortTitle(end<0 ? trimmed : trimmed.substring(0,end));
            }
            StringBuilder key=new StringBuilder();
            boolean number=false;
            for (int i=0;i<label.length();i++) {
                char c=label.charAt(i);
                boolean digit=c>='0' && c<='9';
                if (!digit || !number) key.append(digit ? '#' : Character.toLowerCase(c));
                number=digit;
            }
            return new TextIndex(text,label,key.toString(),spans,truncated);
        }
    }

    /** Serialization for private viewer use only. Omitted positions do not remove search hits. */
    public String viewerJson(int boxCharacters) {
        if (boxCharacters<0) throw new IllegalArgumentException("Invalid box budget");
        var boxes=new StringBuilder();
        for (var span:spans) {
            var b=span.box();
            String entry="["+span.start()+","+span.end()+","+b.left()+","+b.top()+","+b.right()+","+b.bottom()+"]";
            if (boxes.length()+entry.length()+1>boxCharacters) break;
            if (!boxes.isEmpty()) boxes.append(',');
            boxes.append(entry);
        }
        return "{\"text\":"+JobReports.quote(text)+",\"heading\":"+JobReports.quote(heading)
                +",\"group\":"+JobReports.quote(group)+",\"truncated\":"+truncated+",\"boxes\":["+boxes+"]}";
    }
}
