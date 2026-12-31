// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import java.util.ArrayList;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.TreeMap;
import static io.github.carstenartur.document.analysis.JobReports.*;

/** Self-contained reports. Text from the document is never included. Treat resource names as private. */
public final class PrintReports {
    private PrintReports() {}
    public enum Format { JSON, CSV, HTML }

    public static String analysis(PrintJob job,int dpi,Estimate estimate,Format format) {
        var methods=new java.util.TreeSet<String>();
        for (var side:job.pages()) methods.add(side.coverage().method());
        String basis=String.join(" + ",methods);
        if (format==Format.JSON) {
            var pages=new StringJoiner(",","[","]");
            for (var side:job.pages()) pages.add(pageJson(side));
            return "{\"version\":1,\"dpi\":"+dpi+",\"blank\":"+estimate.blank()+",\"gray\":"+estimate.gray()
                    +",\"color\":"+estimate.color()+",\"cost\":"+estimate.cost()+",\"grayscaleCost\":"+estimate.grayscaleCost()
                    +",\"coverageBasis\":"+quote(basis)+",\"areaCm2\":"+estimate.areaCm2()+",\"equivalentCm2\":"+channels(estimate.equivalentCm2())
                    +",\"pages\":"+pages+"}\n";
        }
        String counts=estimate.blank()+" blank, "+estimate.gray()+" gray, "+estimate.color()+" color";
        String total="Estimated cost "+estimate.cost()+", all gray "+estimate.grayscaleCost();
        var report=new Table(format,"Print analysis",dpi,17,
                counts+". "+total+". Equivalent ink area (cm², "+basis+") "+new TreeMap<>(estimate.equivalentCm2())
                +". RGB estimates use neutral removal. No printer calibration.",
                "Page","Width pt","Height pt","Appearance","Marked %","Color %","Method","Channels %",
                "Paths","Images","Image pixels","Text runs","Gradients","Fonts","Interpret ms","Raster ms",
                "Findings","Job blank","Job gray","Job color","Job cost","All gray cost","DPI","Job equivalent cm²","Job coverage basis");
        for (var page:job.pages()) {
            var c=page.coverage();
            var r=page.resources();
            var findings=new StringJoiner(" | ");
            for (var issue:page.findings()) {
                String where=issue.operation()<0 ? "" : " #"+(issue.operation()+1);
                findings.add(issue.severity()+" "+issue.code()+where+" "+issue.message());
            }
            var inks=new StringJoiner(", ");
            new TreeMap<>(c.plates()).forEach((key,value)->inks.add(key+" "+decimal(100*value)));
            report.add(page.number(),page.width(),page.height(),c.appearance(),decimal(100*c.marked()),
                    decimal(100*c.colored()),c.method(),inks,r.paths(),r.images(),r.imagePixels(),r.textRuns(),
                    r.gradients(),String.join(", ",r.fonts()),decimal(page.interpretationNanos()/1e6),
                    decimal(page.rasterNanos()/1e6),findings,estimate.blank(),estimate.gray(),estimate.color(),
                    estimate.cost(),estimate.grayscaleCost(),dpi,new TreeMap<>(estimate.equivalentCm2()),basis);
        }
        return report.finish();
    }

    private static String decimal(double x) { return String.format(Locale.ROOT,"%.5f",x); }

    public static String comparison(JobComparison.Report report,Format format) {
        if (format==Format.JSON) {
            var pairs=new StringJoiner(",","[","]");
            for (var m:report.matches())
                pairs.add("{\"left\":"+m.left()+",\"right\":"+m.right()+",\"kind\":\""+m.kind()
                        +"\",\"ambiguous\":"+m.ambiguous()+"}");
            return "{\"version\":1,\"dpi\":"+report.dpi()+",\"identical\":"+report.identical()
                    +",\"matches\":"+pairs+"}\n";
        }
        var table=new Table(format,"Job comparison",report.dpi(),5,
                (report.identical() ? "Match" : "Differences found")+". Page 0 denotes an absent page.",
                "Left","Right","Result","Ambiguous","DPI");
        for (var m:report.matches()) table.add(m.left(),m.right(),m.kind(),m.ambiguous(),report.dpi());
        return table.finish();
    }

    private static String html(String data) {
        return data.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");
    }

    private static String csv(String data) {
        String stripped=data.stripLeading();
        if (!stripped.isEmpty() && "=+-@".indexOf(stripped.charAt(0))>=0) data="'"+data;
        return "\""+data.replace("\"","\"\"")+"\"";
    }

    private static final class Table {
        private final boolean web;
        private final int displayed;
        private final StringBuilder data=new StringBuilder();
        Table(Format format,String title,int dpi,int htmlColumns,String summary,String... fields) {
            web=format==Format.HTML;
            displayed=htmlColumns; // CSV repeats job totals on every row.
            if (web) {
                data.append("""
                        <!doctype html><html lang="en"><meta charset="utf-8">
                        <meta name="viewport" content="width=device-width,initial-scale=1">
                        <meta http-equiv="Content-Security-Policy" content="default-src 'none';style-src 'unsafe-inline'">
                        <title>""").append(title).append("""
                        </title><style>
                        body{font:15px/1.5 system-ui;color:#162e43;margin:3vw;background:#f4f7fa}
                        p{max-width:85ch;overflow-wrap:anywhere}section{overflow:auto;max-height:72vh}
                        table{background:white;border-spacing:0;font-variant-numeric:tabular-nums}
                        th,td{padding:9px 13px;text-align:left;border-bottom:1px solid #d2e0e5}
                        th{background:#154663;color:white;position:sticky;top:0}
                        tr:hover{background:#e2f6f1}td{min-width:5ch;overflow-wrap:anywhere}
                        td:last-child,td:nth-child(8){min-width:23ch}
                        </style><main><h1>""").append(title).append(" · ").append(dpi).append(" dpi</h1><p>")
                        .append(html(summary)).append("</p><section><table><thead><tr>");
                for (int i=0;i<displayed;i++) data.append("<th>").append(html(fields[i])).append("</th>");
                data.append("</tr></thead><tbody>");
            } else add((Object[])fields);
        }
        void add(Object... cells) {
            if (web) {
                data.append("<tr>");
                for (int i=0;i<displayed;i++)
                    data.append("<td>").append(html(cells[i].toString())).append("</td>");
                data.append("</tr>\n");
            } else {
                var values=new ArrayList<String>(cells.length);
                for (var entry:cells) values.add(csv(entry.toString()));
                data.append(String.join(",",values)).append("\r\n");
            }
        }
        String finish() {
            if (web) data.append("</tbody></table></section></main></html>\n");
            return data.toString();
        }
    }
}
