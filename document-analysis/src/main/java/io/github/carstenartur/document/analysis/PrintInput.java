// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.raster.RasterSource;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.ServiceLoader;

/** Explicit format selection only. An input stream remains owned by the caller. */
public interface PrintInput extends io.github.carstenartur.document.spi.DocumentInput {
    String format();

    DocumentJob.Source source(InputStream input,double width,double height) throws IOException;

    /** Bounded resource usage, without the page text or raster output. */
    default String inspect(InputStream input,double width,double height) throws IOException {
        return ResourceInspector.inspect(source(input,width,height),null);
    }

    default PrintJob analyze(InputStream input,double width,double height,int dpi,boolean plates) throws IOException {
        if (plates) throw new IllegalArgumentException("Native plates unavailable for " + format());
        if (dpi<1) throw new IllegalArgumentException("Invalid dpi");
        var pages=new ArrayList<PrintJob.Side>();
        JobAnalyzer.scan(source(input,width,height),DocumentJob.Limits.DEFAULT,0,0,dpi,
                RasterSource.require(),pages::add);
        return new PrintJob(pages);
    }

    static PrintInput require(String format) {
        for (var input:ServiceLoader.load(PrintInput.class))
            if (input.format().equalsIgnoreCase(format)) return input;
        throw new IllegalArgumentException("No print input provider for " + format);
    }
}
