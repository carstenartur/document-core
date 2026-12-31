package io.github.carstenartur.document.svg;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.MemoryBudget;
import io.github.carstenartur.document.Page;
import java.io.IOException;
import java.util.Objects;

/** Delivers a standalone SVG per completed page. The caller owns any retained strings. */
public final class SvgTarget implements DocumentJob.Target {
    @FunctionalInterface public interface Output {
        void page(int number, String svg) throws IOException;
    }
    private final MemoryBudget memory;
    private final Output output;
    private int number;
    private boolean active;

    public SvgTarget(Output output) { this(new MemoryBudget(64L<<20),output); }
    public SvgTarget(MemoryBudget memory, Output output) {
        this.memory=Objects.requireNonNull(memory);
        this.output=Objects.requireNonNull(output);
    }
    @Override public DocumentJob.Capabilities capabilities() {
        return new DocumentJob.Capabilities(true,true,true,true,false);
    }
    @Override public void begin(DocumentJob.Limits limits) {
        if(active)throw new IllegalStateException("SVG target already active");
        active=true;
        number=0;
    }
    @Override public void accept(Page page) throws IOException {
        if(!active)throw new IllegalStateException("Inactive SVG target");
        try(var text=memory.lease()) {
            var canvas=new SvgCanvas(page.width(),page.height(),memory,text);
            page.replay(canvas);
            output.page(++number,canvas.finish());
        }
    }
    @Override public void finish(){ active=false; }
    @Override public void abort(){ active=false; }
}
