// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.raster.RasterPage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.github.carstenartur.document.DocumentJob.Limits.DEFAULT;
import static org.junit.jupiter.api.Assertions.*;

class AnalysisLimitsTest {
    private record Blank(double width, double height) implements Page {
        @Override public void replay(Canvas canvas) {}
    }

    @Test void mediaChangesAreRelativeToTheImmediatelyPrecedingSide() throws IOException {
        var sides = new ArrayList<PrintJob.Side>();
        JobAnalyzer.scan(out -> {
            out.accept(new Blank(2, 2));
            out.accept(new Blank(2, 3));
            out.accept(new Blank(2, 3));
            out.accept(new Blank(3, 3));
        }, DEFAULT, 0, 0, 72, RasterPage.BandReader::new, sides::add);
        assertEquals(List.of(2, 4), sides.stream().filter(s -> s.findings().stream()
                .anyMatch(f -> f.code().equals("MEDIA_CHANGE"))).map(PrintJob.Side::number).toList());
        assertTrue(sides.stream().allMatch(s -> s.coverage().appearance() == PrintJob.Appearance.BLANK));
    }

    @Test void invalidGeometryStopsBeforeReplayOrAllocation() {
        var blank = new Blank(1, 1);
        for (int[] size : List.of(new int[]{0, 1}, new int[]{1, 0}, new int[]{16385, 1},
                new int[]{1, 32769}, new int[]{10001, 10000})) {
            assertThrows(IOException.class, () -> JobAnalyzer.inspect(blank, 1, size[0], size[1], 0));
        }
        for (int dpi : List.of(-1, 1201)) {
            assertThrows(IllegalArgumentException.class, () -> JobAnalyzer.scan(s -> s.accept(blank), DEFAULT,
                    0, 0, dpi, RasterPage.BandReader::new, page -> fail("Emitted invalid page")));
        }
        for (var page : List.of(new Blank(0, 1), new Blank(1, 16385))) {
            assertThrows(IOException.class, () -> JobAnalyzer.scan(s -> s.accept(page), DEFAULT,
                    0, 0, 72, RasterPage.BandReader::new, p -> fail("Emitted invalid page")));
        }
        for (int[] size : List.of(new int[]{0, 1}, new int[]{1, 0}, new int[]{50000, 50000})) {
            assertThrows(IOException.class, () -> JobAnalyzer.scan(s -> s.accept(blank), DEFAULT,
                    size[0], size[1], page -> fail("Emitted invalid page")));
        }
    }

    @Test void invalidStripCoordinatesDoNotChangeComputedBounds() {
        var bounds = new ColorReview.Region();
        int[] red = {0xffff0000};
        bounds.add(2, 1, 1, red);
        for (int[] strip : List.of(new int[]{0, 0, 1}, new int[]{0, 1, 0}, new int[]{-1, 1, 1},
                new int[]{Integer.MAX_VALUE, 1, 1}, new int[]{0, 2, 1})) {
            assertThrows(IllegalArgumentException.class, () -> bounds.add(strip[0], strip[1], strip[2], red));
        }
        assertEquals(new ColorReview.Bounds(0, 2, 1, 1), bounds.bounds());
    }

    @Test void commandOptionsAreValidatedBeforeOpeningInput(@TempDir Path temp) throws IOException {
        var output = new ByteArrayOutputStream();
        String missing = temp.resolve("unavailable").toString();
        for (var mode : List.of("analyze", "compare", "review")) {
            var args = new ArrayList<>(List.of(mode, "swatches", missing));
            if (mode.equals("compare")) args.addAll(List.of("swatches", missing));
            var invalid = switch (mode) {
                case "analyze" -> List.of("--dpi 0", "--dpi 1201", "--height -1", "--width 0",
                        "--width Infinity", "--sets 0", "--serial", "--resources", "--ignore 0,0,1,1", "--unknown 1");
                case "compare" -> List.of("--sets 2", "--mono 0.1", "--color 0.1", "--plates",
                        "--fail-on-warning", "--ignore 1,2");
                default -> List.of("--dpi 0", "--dpi 1201", "--height 0", "--ignore 0,0,1,1");
            };
            for (String option : invalid) {
                var command = new ArrayList<>(args);
                command.addAll(List.of(option.split(" ")));
                assertThrows(IllegalArgumentException.class, () -> PrintTool.run(command.toArray(String[]::new), output),
                        mode + " " + option);
            }
        }
        Path profile = Files.write(temp.resolve("too-large"), new byte[65537]);
        String[] review = {"review", "swatches", missing, "--profile", profile.toString()};
        assertThrows(IllegalArgumentException.class, () -> PrintTool.run(review, output));
        assertEquals(0, output.size());
    }
}
