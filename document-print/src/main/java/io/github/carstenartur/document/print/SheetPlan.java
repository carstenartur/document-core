package io.github.carstenartur.document.print;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Uncollated, one-up output in source order. Copies are counts, never expanded lists.
 * Page numbers start at one. A back of zero means no back on a simplex sheet and
 * an explicit blank back on a duplex sheet. Tray zero requests the device default.
 */
public record SheetPlan(List<Sheet> sheets) {
    public enum Sides { SIMPLEX, DUPLEX, TUMBLE }

    public record Media(Sides sides, int tray, int copies) {
        public static final Media DEFAULT = new Media(Sides.SIMPLEX, 0, 1);
        public Media {
            Objects.requireNonNull(sides);
            if (tray < 0 || copies < 1) throw new IllegalArgumentException("Invalid tray or copy count");
        }
    }

    public record Sheet(int front, int back, Sides sides, int tray, int copies) {
        public Sheet {
            new Media(sides, tray, copies);
            if (front < 1 || back < 0 || back != 0 && (sides == Sides.SIMPLEX || back != front + 1))
                throw new IllegalArgumentException("Invalid sheet sides");
        }
    }

    public SheetPlan {
        sheets = List.copyOf(sheets);
        int page = 1;
        for (var sheet : sheets) {
            if (sheet.front != page) throw new IllegalArgumentException("Non-sequential sheet plan");
            page += sheet.back == 0 ? 1 : 2;
        }
    }

    public long physicalSheets() {
        long count = 0;
        for (var sheet : sheets) count += sheet.copies;
        return count;
    }

    public int pages() {
        if (sheets.isEmpty()) return 0;
        var last = sheets.getLast();
        return Math.max(last.front, last.back);
    }

    /**
     * Export one row per sheet descriptor. The first column is the physical
     * number of its first copy. Caller-supplied recipient starts on a back
     * are flagged without moving pages or disclosing recipient information.
     */
    public void writeCsv(Appendable output, Set<Integer> recipientStarts) throws IOException {
        int count = pages();
        for (int page : recipientStarts) {
            if (page < 1 || page > count) throw new IllegalArgumentException("Invalid recipient start");
        }
        output.append("firstPhysicalSheet,front,back,sides,tray,copies,reverse,warning\n");
        long number = 1;
        for (var sheet : sheets) {
            String reverse = sheet.sides == Sides.SIMPLEX ? "UNUSED" : sheet.back == 0 ? "BLANK" : "PAGE";
            boolean conflict = sheet.back > 0 && recipientStarts.contains(sheet.back);
            output.append(number + "," + sheet.front + "," + sheet.back + "," + sheet.sides.name()
                    + "," + sheet.tray + "," + sheet.copies + "," + reverse + ","
                    + (conflict ? "RECIPIENT_ON_BACK" : "") + "\n");
            number += sheet.copies;
        }
    }

    /** One-based sheet descriptor number before multiplying by sheet copies. */
    public record Position(int number, boolean back) {}

    /** Hold only one open front while collecting sheet descriptors, never page content. */
    public static final class Builder {
        private final List<Sheet> sheets = new ArrayList<>();
        private Media pending;
        private int pages;
        private double frontWidth, frontHeight;

        /** Pair compatible physical sizes and immediately return the side for a streaming preview. */
        public Position place(Media media, double width, double height) {
            Objects.requireNonNull(media);
            if (!(width > 0 && height > 0 && Double.isFinite(width) && Double.isFinite(height)))
                throw new IllegalArgumentException("Invalid paper dimensions");
            if (pending != null && (Double.compare(width, frontWidth) != 0
                    || Double.compare(height, frontHeight) != 0)) eject();
            boolean back = media.equals(pending);
            append(media);
            frontWidth = width;
            frontHeight = height;
            return new Position(sheets.size() + (pending == null ? 0 : 1), back);
        }

        public void page(Media media) {
            Objects.requireNonNull(media);
            if (frontWidth > 0) eject();
            frontWidth = frontHeight = 0;
            append(media);
        }

        private void append(Media media) {
            if (media.equals(pending)) {
                sheets.add(new Sheet(pages, pages + 1, media.sides, media.tray, media.copies));
                pages++;
                pending = null;
            } else {
                eject();
                pages++;
                pending = media;
                if (media.sides == Sides.SIMPLEX) eject();
            }
        }

        /** Start the next page on a fresh sheet, including at a recipient boundary. */
        public void eject() {
            if (pending == null) return;
            sheets.add(new Sheet(pages, 0, pending.sides, pending.tray, pending.copies));
            pending = null;
        }

        public SheetPlan build() {
            eject();
            return new SheetPlan(sheets);
        }
    }
}
