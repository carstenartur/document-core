// SPDX-License-Identifier: MIT
package io.github.carstenartur.document;

import io.github.carstenartur.document.fo.FoOutput;
import io.github.carstenartur.document.structure.Structure;
import io.github.carstenartur.document.svg.SvgOutput;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import static org.junit.jupiter.api.Assertions.*;

class VectorOutputTest {
    @FunctionalInterface interface Draw { void draw(Page.Canvas c) throws IOException; }

    private record Sheet(Structure structure, Draw draw) implements Page {
        public double width() { return 12; }
        public double height() { return 12; }
        public void replay(Canvas canvas) throws IOException { draw.draw(canvas); }
    }

    private static Document parse(ByteArrayOutputStream out) throws Exception {
        return DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(out.toByteArray()));
    }

    private static Document svg(Draw draw) throws Exception {
        var out = new ByteArrayOutputStream();
        DocumentJob.run(s -> s.accept(new Sheet(Structure.NONE, draw)),
                new SvgOutput().target(out), DocumentJob.Limits.DEFAULT);
        return parse(out);
    }

    @Test void dashedHairlinePreservesLocalCoordinatesAndOpacity() throws Exception {
        Page.Shape arc = p -> { p.move(0, 0); p.curve(1, 0, 2, 1, 2, 2); };
        var xml = svg(c -> c.graphic(arc, true, null, 0x80aabbcc,
                new Page.Stroke(0, 2, 1, 4, List.of(1.5, 2.0), .25)));
        var path = (Element) xml.getElementsByTagName("path").item(0);
        assertEquals("M0 0C1 0 2 1 2 2", path.getAttribute("d"));
        assertEquals("non-scaling-stroke", path.getAttribute("vector-effect"));
        assertEquals("square", path.getAttribute("stroke-linecap"));
        assertEquals("round", path.getAttribute("stroke-linejoin"));
        assertEquals("1.5 2", path.getAttribute("stroke-dasharray").strip());
        assertEquals("0.25", path.getAttribute("stroke-dashoffset"));
        assertEquals(128 / 255.0, Double.parseDouble(path.getAttribute("stroke-opacity")));
        for (var dash : List.of(List.of(-1.0), List.of(0d, 0d))) {
            var stroke = new Page.Stroke(1, 0, 0, 1, dash, 0);
            assertThrows(IllegalArgumentException.class, () -> svg(c -> c.path(arc, false, null, -1, stroke)));
        }
    }

    @Test void imageDefinitionsAreLocalAndSharedPlacementRestoresTheTransform() throws Exception {
        var data = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB), "jpeg", data));
        var key = new Object();
        var xml = svg(c -> {
            c.transform(2, 0, 0, 1, 4, 5);
            c.jpeg(key, 2, 1, data::toByteArray);
            c.transform(1, 0, 0, 1, 1, 0);
            c.jpeg(key, 2, 1, () -> fail("JPEG fetched twice"));
            c.pixels(2, 1, new int[]{0xff123456, 0x40000000}, false);
        });
        var images = xml.getElementsByTagName("image");
        var uses = xml.getElementsByTagName("use");
        assertEquals(2, images.getLength());
        assertEquals(2, uses.getLength());
        assertEquals("matrix(1 0 0 1 0 0)", ((Element) images.item(0)).getAttribute("transform"));
        assertEquals("matrix(2 0 0 1 4 5)", ((Element) uses.item(0)).getAttribute("transform"));
        assertEquals("matrix(2 0 0 1 6 5)", ((Element) uses.item(1)).getAttribute("transform"));
        var png = (Element) images.item(1);
        assertEquals("pixelated", png.getAttribute("image-rendering"));
        var bytes = Base64.getDecoder().decode(png.getAttribute("href").split(",", 2)[1]);
        var decoded = ImageIO.read(new ByteArrayInputStream(bytes));
        assertEquals(0x40000000, decoded.getRGB(1, 0));
        assertThrows(IOException.class, () -> svg(c -> c.jpeg(key, 1, 1, () -> new byte[4])));
    }

    @Test void radialShadingRequiresAnInteriorFocalPoint() throws Exception {
        var stops = List.of(new Page.Stop(0, 1, 0, .5), new Page.Stop(1, 0, 0, 0));
        var gradient = new Page.Gradient(List.of(1d, 2d, 0d, 3d, 4d, 5d), stops, true, true);
        var xml = svg(c -> c.shade(gradient));
        var radial = (Element) xml.getElementsByTagName("radialGradient").item(0);
        assertEquals("1", radial.getAttribute("fx"));
        assertEquals("5", radial.getAttribute("r"));
        assertEquals(2, radial.getElementsByTagName("stop").getLength());
        var outside = new Page.Gradient(List.of(0d, 0d, 0d, 3d, 4d, 5d), stops, true, true);
        assertThrows(IOException.class, () -> svg(c -> c.shade(outside)));
        assertThrows(IllegalArgumentException.class, () -> new Page.Stop(.5, Double.NaN, 0, 0));
        assertThrows(IllegalArgumentException.class, () ->
                new Page.Gradient(List.of(0d, 0d, 0d, 3d, 4d, -5d), stops, true, true));
    }

    @Test void foReflowsOrderedTextAcrossPagesWhileSvgRequiresOnePagePerStream() throws Exception {
        var run = new Structure.Node("s", Structure.Role.RUN, Structure.Origin.EXPLICIT, "Ä & <β>", List.of());
        var logical = new Sheet(new Structure(Structure.Order.READING, List.of(run)), c -> fail("Painted FO"));
        var out = new ByteArrayOutputStream();
        DocumentJob.run(s -> { s.accept(logical); s.accept(logical); },
                new FoOutput().target(out), DocumentJob.Limits.DEFAULT);
        var pages = parse(out).getElementsByTagName("fo:page-sequence");
        assertEquals(2, pages.getLength());
        assertEquals(run.text(), pages.item(1).getTextContent());

        var empty = new Sheet(Structure.NONE, c -> {});
        assertThrows(IOException.class, () -> DocumentJob.run(s -> s.accept(empty),
                new FoOutput().target(new ByteArrayOutputStream()), DocumentJob.Limits.DEFAULT));
        assertThrows(IOException.class, () -> DocumentJob.run(s -> { s.accept(empty); s.accept(empty); },
                new SvgOutput().target(new ByteArrayOutputStream()), DocumentJob.Limits.DEFAULT));
    }

    @Test void foHonorsReadingOrderAndValidatesNestedLogicalStructure() throws Exception {
        var mapped = new Sheet(Structure.mapped(List.of("a\t", "b\n", "c\r", "🖨")), c -> fail());
        var writer = new java.io.StringWriter();
        var relaxed = new io.github.carstenartur.document.fo.FoTarget(writer, true);
        DocumentJob.run(s -> s.accept(mapped), relaxed, DocumentJob.Limits.DEFAULT);
        assertTrue(writer.toString().contains("&#9;"));
        assertTrue(writer.toString().contains("&#10;"));
        assertTrue(writer.toString().contains("&#13;"));
        var strict = new FoOutput();
        assertThrows(IOException.class, () -> DocumentJob.run(s -> s.accept(mapped),
                strict.target(new ByteArrayOutputStream()), DocumentJob.Limits.DEFAULT));
        assertThrows(IOException.class, () -> DocumentJob.run(s -> {},
                strict.target(new ByteArrayOutputStream()), DocumentJob.Limits.DEFAULT));
        var origin = Structure.Origin.EXPLICIT;
        var child = new Structure.Node("child", Structure.Role.RUN, origin, "Body", List.of());
        for (var role : List.of(Structure.Role.DOCUMENT, Structure.Role.SECTION, Structure.Role.PARAGRAPH)) {
            var parent = new Structure.Node("parent", role, origin, "", List.of(child));
            var sheet = new Sheet(new Structure(Structure.Order.READING, List.of(parent)), c -> fail());
            var out = new ByteArrayOutputStream();
            DocumentJob.run(s -> s.accept(sheet), strict.target(out), DocumentJob.Limits.DEFAULT);
            assertEquals("Body", parse(out).getDocumentElement().getTextContent());
        }
        var nested = new Structure.Node("parent", Structure.Role.RUN, origin, "", List.of(child));
        for (var nodes : List.of(List.of(nested), List.<Structure.Node>of())) {
            var sheet = new Sheet(new Structure(Structure.Order.READING, nodes), c -> fail());
            assertThrows(IOException.class, () -> DocumentJob.run(s -> s.accept(sheet),
                    strict.target(new ByteArrayOutputStream()), DocumentJob.Limits.DEFAULT));
        }
    }

    @Test void foRejectsForbiddenXmlCharactersAndMalformedTrees() {
        for (String text : List.of("\ud800", "\ufffe", "\uffff")) {
            var node = new Structure.Node("id", Structure.Role.RUN, Structure.Origin.EXPLICIT, text, List.of());
            var sheet = new Sheet(new Structure(Structure.Order.READING, List.of(node)), c -> fail());
            assertThrows(IOException.class, () -> DocumentJob.run(s -> s.accept(sheet),
                    new FoOutput().target(new ByteArrayOutputStream()), DocumentJob.Limits.DEFAULT));
        }
        assertEquals(Structure.NONE, Structure.mapped(List.of()));
        var leaf = Structure.mapped(List.of("a")).nodes().getFirst();
        assertThrows(IllegalArgumentException.class, () -> new Structure(Structure.Order.UNAVAILABLE, List.of(leaf)));
        assertThrows(IllegalArgumentException.class, () ->
                new Structure.Node(" ", Structure.Role.RUN, Structure.Origin.MAPPED, "a", List.of()));
        var tree = leaf;
        for (int i = 0; i < 64; i++)
            tree = new Structure.Node("id" + i, Structure.Role.SECTION, Structure.Origin.EXPLICIT, "", List.of(tree));
        var tooDeep = new Structure(Structure.Order.READING, List.of(tree));
        assertThrows(IllegalArgumentException.class, tooDeep::units);
    }

    @Test void svgRejectsInvalidGraphicsStateAndGeometry() throws Exception {
        Page.Shape line = p -> { p.move(0, 0); p.line(1, 2); };
        for (var stroke : List.of(new Page.Stroke(-1, 0, 0, 2, List.of(), 0),
                new Page.Stroke(1, 0, 0, 0, List.of(), 0), new Page.Stroke(1, 3, 0, 2, List.of(), 0),
                new Page.Stroke(1, 1, 3, 2, List.of(), 0))) {
            assertThrows(IllegalArgumentException.class, () -> svg(c -> c.path(line, false, null, -1, stroke)));
        }
        assertThrows(IllegalStateException.class, () -> svg(Page.Canvas::restore));
        assertThrows(IllegalStateException.class, () -> svg(c -> {
            for (int i = 0; i <= 1024; i++) c.save();
        }));
        assertThrows(IllegalStateException.class, () -> svg(c -> {
            for (int i = 0; i <= 512; i++) c.clip(line, false);
        }));
        assertThrows(IllegalArgumentException.class, () -> svg(c -> c.text("f", "x", 0, 0, 0, -1)));
        assertThrows(IllegalArgumentException.class, () -> svg(c -> c.text("f", "x", 9, Double.NaN, 0, -1)));
        assertThrows(IllegalArgumentException.class, () -> svg(c -> c.pixels(1, 2, new int[1])));
        var stops = List.of(new Page.Stop(0, 0, 0, 0), new Page.Stop(1, 1, 1, 1));
        for (var coords : List.of(List.of(0d, 0d, 0d, 0d), List.of(0d, 0d, 1d, 2d, 3d, 5d),
                List.of(0d, 0d, 0d, 2d, 3d, 0d))) {
            assertThrows(IOException.class, () -> svg(c -> c.shade(new Page.Gradient(coords, stops, true, true))));
        }
    }

    @Test void svgEmitsFallbackPathForAnUncachedSymbolAndKeepsWhitespace() throws Exception {
        var xml = svg(c -> {
            c.symbol(null, 2, p -> p.move(1, 1), false, -1, 0);
            c.text("Serif", "a\tb\nc\r\ue001", 7, 0, 0, -1, 0);
        });
        assertEquals(1, xml.getElementsByTagName("path").getLength());
        assertEquals(0, xml.getElementsByTagName("use").getLength());
        assertEquals("a\tb\nc\r\ue001", xml.getElementsByTagName("text").item(0).getTextContent());
    }
}
