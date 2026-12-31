// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.analysis;

import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

public class PrintToolTest {
    /** Test-only SPI. Each byte describes a page with one colored pixel at the origin. */
    public static final class Swatches implements PrintInput {
        public String format() { return "swatches"; }

        public DocumentJob.Source source(InputStream input, double width, double height) {
            return sink -> {
                for (int red; (red = input.read()) != -1; ) {
                    if (red == 255) throw new IOException("Invalid swatch");
                    int color = 0xff000000 | red << 16;
                    sink.accept(new Page() {
                        public double width() { return width; }
                        public double height() { return height; }
                        public void replay(Canvas out) throws IOException {
                            out.pixels(1, 1, new int[]{color});
                        }
                    });
                }
            };
        }
    }

    @TempDir Path temp;

    private String run(int expected, String... args) throws IOException {
        var output = new ByteArrayOutputStream();
        assertEquals(expected, PrintTool.run(args, output));
        return output.toString(StandardCharsets.UTF_8);
    }

    @Test void analysisSelectsTheProviderAndAppliesSetPrices() throws IOException {
        String input = Files.write(temp.resolve("swatches"), new byte[]{0, 100}).toString();
        String json = run(1, "analyze", "SWATCHES", input, "--width", "4", "--height", "3",
                "--dpi", "72", "--sets", "3", "--mono", "0.10", "--color", "0.50", "--fail-on-warning");
        assertTrue(json.contains("\"gray\":3,\"color\":3,\"cost\":1.80,\"grayscaleCost\":0.60"), json);
        assertTrue(json.contains("\"width\":4.0,\"height\":3.0"));
        assertTrue(json.contains("LOW_DPI"));
        assertThrows(IllegalArgumentException.class, () -> run(0, "analyze", "swatches", input, "--plates"));
    }

    @Test void compareHonorsMaskAndReportsDifferencesForSerialAndParallelSources() throws IOException {
        String left = Files.write(temp.resolve("left"), new byte[]{0}).toString();
        String right = Files.write(temp.resolve("right"), new byte[]{120}).toString();
        var diff = run(1, "compare", "swatches", left, "swatches", right, "--width", "4", "--height", "4",
                "--text", "--resources", "--format", "html");
        assertTrue(diff.contains("Differences found"));
        var same = run(0, "compare", "swatches", left, "swatches", right, "--width", "4", "--height", "4",
                "--ignore", "0,0,1,1", "--serial");
        assertTrue(same.contains("\"identical\":true"));
    }

    @Test void inspectionManifestAndReviewUseTheRequestedPageSize() throws IOException {
        String input = Files.write(temp.resolve("job"), new byte[]{0}).toString();
        String profile = Files.writeString(temp.resolve("profile.properties"), "minImagePpi=144\n").toString();
        var inspection = run(0, "inspect", "swatches", input);
        assertTrue(inspection.contains("\"images\":1,\"argbBytes\":4"), inspection);
        var manifest = run(0, "manifest", "swatches", input, "--width", "3", "--height", "2",
                "--ignore", "0,0,1,1");
        assertTrue(manifest.contains("\"width\":3,\"height\":2,\"ignore\":[[0,0,1,1]]"));
        var review = run(1, "review", "swatches", input, "--width", "3", "--height", "2",
                "--profile", profile, "--dpi", "144");
        assertTrue(review.contains("\"dpi\":144"));
        assertTrue(review.contains("\"failed\":true"));
        assertTrue(review.contains("\"imagePpi\":72.0"));
    }

    @Test void invalidOptionsAndLateInputFailuresProduceNoPartialReport() throws IOException {
        var out = new ByteArrayOutputStream();
        String file = Files.createFile(temp.resolve("empty")).toString();
        for (String[] args : new String[][] {
                {}, {"analyze", "unknown", file}, {"analyze", "swatches", file, "--dpi"},
                {"analyze", "swatches", file, "--mono", "-1"}, {"analyze", "swatches", file, "--text"},
                {"manifest", "swatches", file, "--ignore", "1,2"}, {"review", "swatches", file, "--width", "0"},
                {"inspect", "swatches", file, "--dpi", "72"}, {"review", "swatches", file, "--profile"}}) {
            assertThrows(IllegalArgumentException.class, () -> PrintTool.run(args, out));
        }
        String[] analyze = {"analyze", "swatches", file, "--width", "4", "--height", "4"};
        assertThrows(IOException.class, () -> PrintTool.run(analyze, out));
        Files.write(Path.of(file), new byte[]{10, -1});
        assertThrows(IOException.class, () -> PrintTool.run(analyze, out));
        assertEquals(0, out.size());
    }
}
