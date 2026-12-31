// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import java.io.IOException;
import java.util.List;
import java.util.TreeMap;

/** ISO 16612-2:2010 §6.5 tables 3–4. Job > document > recipient. */
final class PdfParts {
    private final List<PdfRecord> records;
    private final int[] leaves;
    private int record;
    private int page;

    PdfParts(List<PdfRecord> records) {
        if (records.isEmpty() || records.size() > 100_000)
            throw new IllegalArgumentException("Expected 1..100000 PDF/VT records");
        this.records = List.copyOf(records);
        int next = 1, document = 0, budget = 4_194_304;
        for (var entry : this.records) {
            if (entry.firstPage() != next || entry.document() < document)
                throw new IllegalArgumentException("Unordered documents or incomplete PDF/VT partition at page " + next);
            document = entry.document();
            next = entry.lastPage() + 1;
            for (var field : entry.metadata().entrySet()) {
                budget -= field.getKey().length() + field.getValue().length() + 32;
                if (budget < 0) throw new IllegalArgumentException("PDF/VT metadata limit exceeded");
            }
        }
        leaves = new int[this.records.size()];
    }

    String page(PdfObjects doc) throws IOException {
        if (record >= records.size()) throw new IOException("Extra page after final PDF/VT record");
        var entry = records.get(record);
        if (++page == entry.firstPage()) leaves[record] = doc.reserve();
        int id = leaves[record];
        if (page == entry.lastPage()) record++;
        return " /DPart " + id + " 0 R";
    }

    String catalog(PdfObjects doc, List<Integer> pages) throws IOException {
        if (record != records.size() || pages.size() != page)
            throw new IOException("Missing pages in PDF/VT partition");
        int root = doc.reserve(), job = doc.reserve();
        doc.object(root, "<< /Type /DPartRoot /DPartRootNode " + job
                + " 0 R /NodeNameList [/Job /Document /Recipient] /RecordLevel 2 >>");
        var documents = new Children();
        int i = 0;
        while (i < records.size()) {
            int document = records.get(i).document();
            int id = doc.reserve();
            documents.add(id);
            var recipients = new Children();
            do {
                recipients.add(leaves[i]);
                doc.object(leaves[i], leaf(id, records.get(i), pages));
                i++;
            } while (i < records.size() && records.get(i).document() == document);
            doc.object(id, recipients.dictionary(job));
        }
        doc.object(job, documents.dictionary(root));
        return " /DPartRoot " + root + " 0 R";
    }

    private static String leaf(int parent, PdfRecord entry, List<Integer> pages) {
        var body = new StringBuilder("<< /Type /DPart /Parent ").append(parent)
                .append(" 0 R /Start ").append(pages.get(entry.firstPage() - 1)).append(" 0 R");
        if (entry.lastPage() > entry.firstPage())
            body.append(" /End ").append(pages.get(entry.lastPage() - 1)).append(" 0 R");
        if (!entry.metadata().isEmpty()) {
            body.append(" /DPM <<");
            new TreeMap<>(entry.metadata()).forEach((key, value) ->
                    body.append(" /").append(key).append(' ').append(PressPdf.string(value)));
            body.append(" >>");
        }
        return body.append(" >>").toString();
    }

    private static final class Children {
        private final StringBuilder ids = new StringBuilder("[[");
        private int size;

        void add(int id) {
            if (size > 0 && size % 8192 == 0) ids.append("] [");
            ids.append(id).append(" 0 R ");
            size++;
        }

        String dictionary(int parent) {
            return "<< /Type /DPart /Parent " + parent + " 0 R /DParts " + ids + "]] >>";
        }
    }
}
