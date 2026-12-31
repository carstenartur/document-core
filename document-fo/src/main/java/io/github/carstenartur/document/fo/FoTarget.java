package io.github.carstenartur.document.fo;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.structure.Structure;
import java.io.IOException;
import java.io.Writer;
import java.util.Objects;

/** Text reflow to XSL-FO. Reject missing text, unsupported structures and uncertain order by default. */
public final class FoTarget implements DocumentJob.Target {
    @FunctionalInterface
    private interface Output { void write(String text) throws IOException; }
    private final Output output;
    private final boolean allowSourceOrder;
    private int pages;

    public FoTarget(Writer output) { this(output,false); }
    public FoTarget(Writer output, boolean allowSourceOrder) {
        this.output=Objects.requireNonNull(output)::write;
        this.allowSourceOrder=allowSourceOrder;
    }
    @Override public void begin(DocumentJob.Limits limits)throws IOException {
        pages=0;
        output.write("<fo:root xmlns:fo='http://www.w3.org/1999/XSL/Format'>"
            +"<fo:layout-master-set><fo:simple-page-master master-name='body' page-height='297mm' "
            +"page-width='210mm' margin='20mm'><fo:region-body/></fo:simple-page-master></fo:layout-master-set>");
    }
    @Override public void accept(Page page)throws IOException {
        var content=page.structure();
        if(content.order()==Structure.Order.UNAVAILABLE || content.nodes().isEmpty())
            throw new IOException("Missing logical content");
        if(content.order()==Structure.Order.SOURCE && !allowSourceOrder)
            throw new IOException("Reading order unavailable");
        output.write("<fo:page-sequence master-reference='body'><fo:flow flow-name='xsl-region-body'>"
                +"<fo:block white-space-collapse='false' linefeed-treatment='preserve'>");
        for(var node:content.nodes())write(node);
        output.write("</fo:block></fo:flow></fo:page-sequence>");
        pages++;
    }
    private void write(Structure.Node node)throws IOException {
        switch(node.role()){
            case HEADING -> output.write("<fo:block font-weight='bold' font-size='16pt'>");
            case DOCUMENT,SECTION,PARAGRAPH -> output.write("<fo:block>");
            case RUN -> {
                if(!node.children().isEmpty())throw new IOException("Nested text run");
            }
            default -> throw new IOException("Unsupported FO role "+node.role());
        }
        String text=node.text();
        for(int i=0;i<text.length();){
            int cp=text.codePointAt(i);
            if(cp!=9 && cp!=10 && cp!=13 && (cp<32 || cp>=0xd800 && cp<=0xdfff || cp==65534 || cp==65535))
                throw new IOException("Invalid XML character");
            output.write("&#"+cp+";");
            i+=Character.charCount(cp);
        }
        for(var child:node.children())write(child);
        if(node.role()!=Structure.Role.RUN)output.write("</fo:block>");
    }
    @Override public void finish()throws IOException {
        if(pages==0)throw new IOException("Empty FO document");
        output.write("</fo:root>");
    }
}
