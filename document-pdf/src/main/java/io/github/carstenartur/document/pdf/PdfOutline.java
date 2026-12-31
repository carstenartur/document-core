// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.pdf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** PDF 1.7 document outline with explicit local page destinations. */
final class PdfOutline {
    private static final class Entry {
        final Entry parent, previous;
        final int depth, page;
        final String title;
        Entry next, first, last;
        int id, descendants;

        Entry(Entry parent, String title, int page) {
            this.parent = parent;
            this.title = title;
            this.page = page;
            depth = parent == null ? -1 : parent.depth + 1;
            previous = parent == null ? null : parent.last;
            if (parent != null) {
                if (previous == null) parent.first = this;
                else previous.next = this;
                parent.last = this;
            }
        }

        String children() {
            if (first == null) return "";
            return " /First " + first.id + " 0 R /Last " + last.id + " 0 R /Count " + descendants;
        }
    }

    private final Entry root = new Entry(null, null, 0);
    private final List<Entry> entries = new ArrayList<>();
    private int units;

    void add(int depth, String title, int page) {
        Entry parent = entries.isEmpty() ? root : entries.getLast();
        if (depth < 0 || depth > 65 || depth > parent.depth + 1 || page < 1)
            throw new IllegalArgumentException("Invalid PDF bookmark depth or page");
        if (title == null || title.length() > 256 || title.isBlank())
            throw new IllegalArgumentException("Invalid PDF bookmark title");
        for (int i = 0; i < title.length();) {
            int c = title.codePointAt(i);
            if (Character.isISOControl(c) || (c >= 0xd800 && c <= 0xdfff) || c == 0xfffe || c == 0xffff)
                throw new IllegalArgumentException("Invalid PDF bookmark character");
            i += Character.charCount(c);
        }
        if (entries.size() >= 100_000 || units + title.length() > 4_194_304)
            throw new IllegalArgumentException("limitcheck: PDF bookmarks");
        while (parent.depth >= depth) parent = parent.parent;
        entries.add(new Entry(parent, title, page));
        units += title.length();
    }

    String write(PdfObjects pdf, List<Integer> pages) throws IOException {
        if (entries.isEmpty()) return "";
        root.id = pdf.reserve();
        for (Entry entry : entries) {
            if (entry.page > pages.size()) throw new IllegalArgumentException("Missing PDF bookmark page");
            entry.id = pdf.reserve();
        }
        // All branches start open. Reverse preorder gives each parent a complete
        // count of its visible descendants before its dictionary is written.
        for (int i = entries.size() - 1; i >= 0; i--) {
            var entry = entries.get(i);
            entry.parent.descendants += 1 + entry.descendants;
            String title = PdfObjects.hex(entry.title.getBytes(StandardCharsets.UTF_16BE));
            pdf.object(entry.id, "<< /Title <FEFF" + title + "> /Parent " + entry.parent.id + " 0 R"
                    + (entry.previous == null ? "" : " /Prev " + entry.previous.id + " 0 R")
                    + (entry.next == null ? "" : " /Next " + entry.next.id + " 0 R")
                    + entry.children() + " /Dest [" + pages.get(entry.page - 1) + " 0 R /Fit] >>");
        }
        pdf.object(root.id, "<< /Type /Outlines" + root.children() + " >>");
        return " /Outlines " + root.id + " 0 R /PageMode /UseOutlines";
    }
}
