// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.desktop.PageComparison.Box;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;

/** Reports go to stdout. Exit 0 for success, 1 for differences or requested warnings, 2 for failure. */
public final class PrintTool {
    private PrintTool() {}
    private static final String USAGE="""
            analyze FORMAT FILE [options] | compare FORMAT FILE FORMAT FILE [options]
            manifest FORMAT FILE [--width PX --height PX --ignore X,Y,W,H]
            inspect FORMAT FILE [--width PT --height PT]
            review FORMAT FILE [--profile FILE --dpi N --width PT --height PT]
            FORMAT: ps or afp. Options: --format json|csv|html --dpi N --width PT --height PT
            Analyze: --plates --sets N --mono RATE --color RATE --fail-on-warning
            Compare: --ignore X,Y,W,H (pixels, repeatable) --text --resources --serial
            """;

    public static void main(String[] args) {
        try {
            int code=run(args,System.out);
            if (System.out.checkError()) throw new IOException("Report write failed");
            System.exit(code);
        } catch (IOException | RuntimeException e) {
            System.err.println("Print job failed: "+e.getMessage());
            System.exit(2);
        }
    }

    private static BigDecimal price(String input) {
        if (!input.matches("[0-9]{1,9}([.][0-9]{1,8})?")) throw new IllegalArgumentException("Invalid rate");
        return new BigDecimal(input);
    }

    public static int run(String[] args,OutputStream output) throws IOException {
        if (args.length>0 && (args[0].equals("manifest") || args[0].equals("review") || args[0].equals("inspect")))
            return ReviewTool.run(args,output);
        boolean compare=args.length>0 && args[0].equals("compare");
        int first=compare ? 5 : 3;
        if (args.length<first || !compare && !args[0].equals("analyze"))
            throw new IllegalArgumentException(USAGE);
        int dpi=72,sets=1;
        double width=612,height=792;
        BigDecimal mono=BigDecimal.ZERO,color=BigDecimal.ZERO;
        boolean plates=false,strict=false,text=false,resources=false,serial=false;
        var masks=new ArrayList<Box>();
        var format=PrintReports.Format.JSON;
        for (int i=first;i<args.length;i++) {
            String key=args[i];
            switch (key) {
                case "--plates" -> plates=true;
                case "--fail-on-warning" -> strict=true;
                case "--text" -> text=true;
                case "--serial" -> serial=true;
                case "--resources" -> resources=true;
                default -> {
                    if (++i==args.length) throw new IllegalArgumentException("Missing value for "+key);
                    String value=args[i];
                    switch (key) {
                        case "--width" -> width=Double.parseDouble(value);
                        case "--height" -> height=Double.parseDouble(value);
                        case "--dpi" -> dpi=Integer.parseInt(value);
                        case "--sets" -> sets=Integer.parseInt(value);
                        case "--mono" -> mono=price(value);
                        case "--color" -> color=price(value);
                        case "--format" -> format=PrintReports.Format.valueOf(value.toUpperCase(Locale.ROOT));
                        case "--ignore" -> {
                            var v=value.split(",",-1);
                            if (v.length!=4) throw new IllegalArgumentException(USAGE);
                            masks.add(new Box(Integer.parseInt(v[0]),Integer.parseInt(v[1]),
                                    Integer.parseInt(v[2]),Integer.parseInt(v[3])));
                        }
                        default -> throw new IllegalArgumentException(USAGE);
                    }
                }
            }
        }
        if (dpi<1 || dpi>1200 || sets<1 || !(width>0 && height>0 && Double.isFinite(width+height))
                || (compare ? plates || strict || sets!=1 || mono.signum()!=0 || color.signum()!=0
                            : serial || text || resources || !masks.isEmpty())) throw new IllegalArgumentException(USAGE);
        var left=PrintInput.require(args[1]);
        String result;
        boolean fail;
        try (var a=new BufferedInputStream(Files.newInputStream(Path.of(args[2])))) {
            if (compare) {
                var right=PrintInput.require(args[3]);
                try (var b=new BufferedInputStream(Files.newInputStream(Path.of(args[4])))) {
                    var firstInput=left.source(a,width,height);
                    var secondInput=right.source(b,width,height);
                    var options=new JobComparison.Options(dpi,masks,text,resources);
                    var comparison=serial ? JobComparison.compare(firstInput,secondInput,options)
                            : JobComparison.compareIndependent(firstInput,secondInput,options);
                    result=PrintReports.comparison(comparison,format);
                    fail=!comparison.identical();
                }
            } else {
                var job=left.analyze(a,width,height,dpi,plates);
                if (job.pages().isEmpty()) throw new IOException("Empty job");
                result=PrintReports.analysis(job,dpi,Estimate.price(job,sets,mono,color),format);
                fail=strict && job.pages().stream().flatMap(p->p.findings().stream())
                        .anyMatch(issue->issue.severity()!=PrintJob.Severity.INFO);
            }
        }
        output.write(result.getBytes(StandardCharsets.UTF_8));
        return fail ? 1 : 0;
    }
}
