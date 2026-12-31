// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.desktop.PageComparison.Box;
import io.github.carstenartur.document.desktop.PrintRaster;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Properties;

/** Opt-in measurements and interoperability commands. Emit JSON only after trailer success. */
final class ReviewTool {
    private ReviewTool() {}

    static int run(String[] args,OutputStream output) throws IOException {
        if (args.length<3 || args.length%2==0) throw new IllegalArgumentException("Expected FORMAT FILE and option pairs");
        String command=args[0];
        boolean review=command.equals("review"), manifest=command.equals("manifest");
        int width=612,height=792,dpi=72;
        var masks=new ArrayList<Box>();
        var settings=new Properties();
        for (int i=3;i<args.length;i+=2) {
            String key=args[i],value=args[i+1];
            if (key.equals("--width")) width=Integer.parseInt(value);
            else if (key.equals("--height")) height=Integer.parseInt(value);
            else if (review && key.equals("--dpi")) dpi=Integer.parseInt(value);
            else if (review && key.equals("--profile")) {
                var file=Path.of(value);
                if (Files.size(file)>65536) throw new IllegalArgumentException("Profile too large");
                try (var reader=Files.newBufferedReader(file)) { settings.load(reader); }
            } else if (manifest && key.equals("--ignore")) {
                String[] parts=value.split(",",-1);
                if (parts.length!=4) throw new IllegalArgumentException("Invalid mask");
                masks.add(new Box(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]),Integer.parseInt(parts[3])));
            } else throw new IllegalArgumentException("Unexpected option "+key);
        }
        if (width<1 || height<1 || dpi<1 || dpi>1200) throw new IllegalArgumentException("Invalid dimensions or dpi");
        var provider=PrintInput.require(args[1]);
        String json;
        int code=0;
        try (var stream=new BufferedInputStream(Files.newInputStream(Path.of(args[2])))) {
            if (manifest) json=ComparisonManifest.create(provider.source(stream,width,height),provider.format(),width,height,masks);
            else if (review) {
                var study=new Preflight(settings,dpi);
                JobAnalyzer.scan(provider.source(stream,width,height),DocumentJob.Limits.DEFAULT,0,0,dpi,
                        new PrintRaster.Session(),study);
                json=study.json();
                if (study.failed()) code=1;
            } else json=provider.inspect(stream,width,height);
        }
        output.write(json.getBytes(StandardCharsets.UTF_8));
        return code;
    }
}
