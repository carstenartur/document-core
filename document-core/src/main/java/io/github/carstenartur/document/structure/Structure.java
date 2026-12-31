package io.github.carstenartur.document.structure;

import java.util.List;
import java.util.Objects;

/** Optional logical content. The order of painting is not a reading-order claim. */
public record Structure(Order order, List<Node> nodes) {
    public enum Order { UNAVAILABLE, SOURCE, READING }
    public enum Role { DOCUMENT, SECTION, HEADING, PARAGRAPH, TABLE, ROW, CELL, FIGURE, RUN, UNKNOWN }
    public enum Origin { EXPLICIT, MAPPED, INFERRED }
    public static final Structure NONE=new Structure(Order.UNAVAILABLE,List.of());
    public record Node(String id, Role role, Origin origin, String text, List<Node> children) {
        public Node {
            if(Objects.requireNonNull(id).isBlank())throw new IllegalArgumentException("Empty id");
            Objects.requireNonNull(role);
            Objects.requireNonNull(origin);
            Objects.requireNonNull(text);
            children=List.copyOf(children);
        }
    }
    public Structure {
        Objects.requireNonNull(order);
        nodes=List.copyOf(nodes);
        if(order==Order.UNAVAILABLE && !nodes.isEmpty())throw new IllegalArgumentException("Unexpected nodes");
    }
    /** Simple mapped text runs, in input order. IDs are local to the page. */
    public static Structure mapped(List<String> strings) {
        if(strings.isEmpty())return NONE;
        var nodes=new java.util.ArrayList<Node>();
        for(String text:strings)nodes.add(new Node("run-"+nodes.size(),Role.RUN,Origin.MAPPED,text,List.of()));
        return new Structure(Order.SOURCE,nodes);
    }
    public long units() {
        var ids=new java.util.HashSet<String>();
        long count=0;
        for(var node:nodes)count+=units(node,0,ids);
        return count;
    }
    private static long units(Node node,int depth,java.util.Set<String> ids) {
        if(depth>=64 || ids.size()>=1_000_000)throw new IllegalArgumentException("Structure too large");
        if(!ids.add(node.id()))throw new IllegalArgumentException("Duplicate node id");
        long count=1L+node.text().length()+node.id().length();
        for(Node child:node.children())count+=units(child,depth+1,ids);
        return count;
    }
}
