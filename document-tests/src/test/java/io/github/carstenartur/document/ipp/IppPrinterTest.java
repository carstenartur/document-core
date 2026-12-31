// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.ipp;

import com.sun.net.httpserver.HttpServer;
import io.github.carstenartur.document.DocumentJob;
import io.github.carstenartur.document.Page;
import io.github.carstenartur.document.pwg.PwgRaster;
import io.github.carstenartur.document.raster.RasterPage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.github.carstenartur.document.ipp.IppPrinter.Format.*;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.junit.jupiter.api.Assertions.*;

class IppPrinterTest {
    @TempDir Path temp;

    // Small independent IPP fixtures. Numeric fields and attribute lengths use network byte order.
    private static final class Reply {
        private final ByteBuffer packet = ByteBuffer.allocate(2048);

        Reply(int status, int requestId, int group) {
            packet.putShort((short) 0x0200).putShort((short) status).putInt(requestId).put((byte) 1);
            text(0x47, "attributes-charset", "utf-8");
            text(0x48, "attributes-natural-language", "en");
            packet.put((byte) group);
        }

        Reply field(int type, String key, byte... value) {
            byte[] name = key.getBytes(US_ASCII);
            packet.put((byte) type).putShort((short) name.length).put(name).putShort((short) value.length).put(value);
            return this;
        }

        Reply text(int type, String key, String value) {
            return field(type, key, value.getBytes(US_ASCII));
        }

        Reply number(int type, String key, int value) {
            return field(type, key, ByteBuffer.allocate(4).putInt(value).array());
        }

        Reply resolution(String key, int x, int y, int unit) {
            return field(0x32, key, ByteBuffer.allocate(9).putInt(x).putInt(y).put((byte) unit).array());
        }

        byte[] finish() {
            packet.put((byte) 3);
            return Arrays.copyOf(packet.array(), packet.position());
        }
    }

    private static byte[] capabilities(int requestId, boolean accepts) {
        return new Reply(0, requestId, 4)
                .text(0x49, "document-format-supported", "APPLICATION/PDF")
                .text(0x49, "", "image/pwg-raster")
                .field(0x22, "printer-is-accepting-jobs", (byte) (accepts ? 1 : 0))
                .number(0x23, "operations-supported", 11)
                .number(0x23, "", 2)
                .text(0x44, "sides-supported", "one-sided")
                .text(0x44, "pwg-raster-document-type-supported", "srgb_8")
                .resolution("pwg-raster-document-resolution-supported", 300, 300, 3)
                .resolution("", 600, 300, 3)
                .resolution("", 120, 120, 4)
                .text(0x41, "printer-info", "test spooler")
                .finish();
    }

    private static byte[] receipt(int requestId) {
        return new Reply(1, requestId, 2)
                .text(0x45, "job-uri", "ipps://queue.invalid/jobs/123")
                .number(0x21, "job-id", 123)
                .number(0x23, "job-state", 5)
                .finish();
    }

    private record Request(String method, String path, String contentType, byte[] body) {}

    /** Only the loopback interface on an ephemeral port. No daemon or printer prerequisites. */
    private static final class Spooler implements AutoCloseable {
        private final ConcurrentLinkedQueue<Request> requests = new ConcurrentLinkedQueue<>();
        private final HttpServer server;
        private final IppPrinter printer;

        Spooler(int httpStatus, String type, byte[]... responses) throws IOException {
            var replies = new ConcurrentLinkedQueue<>(List.of(responses));
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
                            exchange.getRequestHeaders().getFirst("Content-Type"), exchange.getRequestBody().readAllBytes()));
                    byte[] data = replies.poll();
                    if (data == null) {
                        exchange.sendResponseHeaders(500, -1);
                        return;
                    }
                    exchange.getResponseHeaders().set("Content-Type", type);
                    if (httpStatus == 307) exchange.getResponseHeaders().set("Location", "/unexpected");
                    exchange.sendResponseHeaders(httpStatus, 0); // chunked
                    exchange.getResponseBody().write(data);
                }
            });
            printer = new IppPrinter(URI.create("ipp://127.0.0.1:" + server.getAddress().getPort() + "/print%20queue"));
            server.start();
        }

        Request next(int operation, int id) {
            var request = requests.remove();
            assertEquals("POST", request.method());
            assertEquals("/print%20queue", request.path());
            assertEquals("application/ipp", request.contentType());
            var header = ByteBuffer.wrap(request.body());
            assertEquals(0x0200, header.getShort());
            assertEquals(operation, header.getShort());
            assertEquals(id, header.getInt());
            return request;
        }

        @Override public void close() { server.stop(0); }
    }

    @Test void capabilitiesFilterAnisotropicAndNonDpiResolutions() throws Exception {
        try (var queue = new Spooler(200, "application/ipp", capabilities(1, true))) {
            var caps = queue.printer.capabilities();
            assertTrue(caps.acceptsJobs());
            assertTrue(caps.printJob());
            assertEquals(Set.of("application/pdf", "image/pwg-raster"), caps.formats());
            assertEquals(Set.of("srgb_8"), caps.rasterTypes());
            assertEquals(Set.of(300), caps.rasterDpi());
            assertEquals(Set.of("one-sided"), caps.sides());
            assertThrows(UnsupportedOperationException.class, () -> caps.formats().clear());
            var query = queue.next(11, 1).body();
            assertEquals(3, query[query.length - 1]);
            assertTrue(new String(query, US_ASCII).contains("requested-attributes"));
            assertTrue(queue.requests.isEmpty());
        }
    }

    private static byte[] raster(int dpi) throws IOException {
        var stream = new ByteArrayOutputStream();
        var output = new PwgRaster(stream, dpi, PwgRaster.Color.SRGB, RasterPage.BandReader::new);
        DocumentJob.run(s -> s.accept(new Page() {
            public double width() { return 1; }
            public double height() { return 1; }
            public void replay(Canvas canvas) {}
        }), output, DocumentJob.Limits.DEFAULT);
        return stream.toByteArray();
    }

    @Test void forEachJobCheckCapabilitiesThenSendTheEntireSpoolFileOnce() throws Exception {
        byte[] pdf = "%PDF-1.7\n%%EOF\n".getBytes(US_ASCII);
        byte[] pwg = raster(300);
        var spoolFile = temp.resolve("private-customer-name");
        try (var queue = new Spooler(200, "application/ipp",
                capabilities(1, true), receipt(2), capabilities(3, true), receipt(4))) {
            for (var format : List.of(PDF, PWG_RASTER)) {
                byte[] original = format == PDF ? pdf : pwg;
                int id = format == PDF ? 2 : 4;
                Files.write(spoolFile, original);
                assertEquals(new IppPrinter.Receipt(123, 5, 1), queue.printer.print(spoolFile, format));
                queue.next(11, id - 1);
                byte[] body = queue.next(2, id).body();
                int start = body.length - original.length;
                assertEquals(3, body[start - 1]);
                assertArrayEquals(original, Arrays.copyOfRange(body, start, body.length));
                String attributes = new String(body, 0, start, US_ASCII);
                assertTrue(attributes.contains(format == PDF ? "application/pdf" : "image/pwg-raster"));
                assertTrue(attributes.contains("one-sided"));
                assertFalse(attributes.contains("private-customer-name"));
                assertTrue(queue.requests.isEmpty());
            }
        }
    }

    @Test void invalidSpoolFilesOrUnsupportedJobsNeverSubmitData() throws Exception {
        try (var queue = new Spooler(200, "application/ipp", capabilities(1, false), capabilities(2, true))) {
            Path file = temp.resolve("spool");
            assertThrows(IOException.class, () -> queue.printer.print(temp, PDF));
            Files.createFile(file);
            assertThrows(IOException.class, () -> queue.printer.print(file, PDF));
            Files.writeString(file, "plain text");
            assertThrows(IOException.class, () -> queue.printer.print(file, PDF));
            assertThrows(IOException.class, () -> queue.printer.print(file, PWG_RASTER));
            assertTrue(queue.requests.isEmpty());
            Files.writeString(file, "%PDF-1.7");
            assertThrows(IOException.class, () -> queue.printer.print(file, PDF));
            queue.next(11, 1);
            Files.write(file, raster(600));
            assertThrows(IOException.class, () -> queue.printer.print(file, PWG_RASTER));
            queue.next(11, 2);
            assertTrue(queue.requests.isEmpty());
        }
    }

    @Test void redirectsWrongMediaAndOversizedChunkedResponsesAreRejected() throws IOException {
        try (var queue = new Spooler(307, "application/ipp", capabilities(1, true))) {
            assertThrows(IOException.class, queue.printer::capabilities);
            assertEquals(1, queue.requests.size());
        }
        try (var queue = new Spooler(200, "text/plain", capabilities(1, true))) {
            assertThrows(IOException.class, queue.printer::capabilities);
        }
        try (var queue = new Spooler(200, "application/ipp", new byte[256 * 1024 + 1])) {
            IOException error = assertThrows(IOException.class, queue.printer::capabilities);
            assertTrue(error.getMessage().contains("exchange failed"));
        }
    }

    @Test void requireExplicitSecureEndpointExceptOnLiteralLoopback() {
        for (String uri : List.of("ipp://queue.invalid/a", "ipp://localhost/a", "ipps://queue.invalid",
                "ipps://user@queue.invalid/a", "ipps://queue.invalid/a?mode=1", "ipps://queue.invalid/a#b",
                "ipps://queue.invalid:0/a", "ipps://queue.invalid:65536/a", "ipps:/queue",
                "http://127.0.0.1/a", "ipps://queue.invalid/" + "a".repeat(1024))) {
            assertThrows(IllegalArgumentException.class, () -> new IppPrinter(URI.create(uri)), uri);
        }
        assertDoesNotThrow(() -> new IppPrinter(URI.create("ipps://queue.invalid/a")));
        assertDoesNotThrow(() -> new IppPrinter(URI.create("ipp://[::1]/a")));
    }

    @Test void wireRejectsWrongStatusTruncationOrInvalidAttributeGroups() {
        var status = assertThrows(IOException.class,
                () -> IppWire.response(new Reply(0x0400, 1, 4).finish(), 1, false));
        assertTrue(status.getMessage().contains("0x400"));
        byte[] caps = capabilities(1, true);
        for (byte[] reply : List.of(new byte[0], Arrays.copyOf(caps, 5), Arrays.copyOf(caps, caps.length - 1),
                Arrays.copyOf(caps, caps.length + 1), capabilities(2, true), receipt(1),
                new Reply(0, 1, 4).text(0x44, "", "one-sided").finish(),
                new Reply(0, 1, 4).field(0x22, "printer-is-accepting-jobs", (byte) 2).finish(),
                new Reply(0, 1, 4).field(0x22, "printer-is-accepting-jobs", (byte) 1)
                        .field(0x22, "", (byte) 0).finish(),
                new Reply(0, 1, 4).number(0x21, "operations-supported", 2).finish(),
                new Reply(0, 1, 4).number(0x32, "pwg-raster-document-resolution-supported", 300).finish(),
                new Reply(0, 1, 4).text(0x44, "document-format-supported", "application/pdf").finish(),
                new Reply(0, 1, 4).text(0x49, "document-format-supported", "").finish(),
                new Reply(0, 1, 4).text(0x49, "document-format-supported", "application/pdf\n").finish())) {
            assertThrows(IOException.class, () -> IppWire.response(reply, 1, false));
        }
    }

    private static Reply job(int id, int state) {
        return new Reply(0, 1, 2).text(0x45, "job-uri", "ipps://queue.invalid/jobs/" + id)
                .number(0x21, "job-id", id).number(0x23, "job-state", state);
    }

    @Test void receiptNeedsOnePositiveIdOneUriAndOneDefinedState() {
        for (Reply reply : List.of(
                new Reply(0, 1, 2).number(0x21, "job-id", 7).number(0x23, "job-state", 4),
                new Reply(0, 1, 2).text(0x45, "job-uri", "ipps://queue.invalid/jobs/7"),
                new Reply(0, 1, 2).text(0x45, "job-uri", "ipps://queue.invalid/jobs/7").number(0x21, "job-id", 7),
                job(0, 4), job(7, 2), job(7, 10),
                job(7, 4).number(0x21, "job-id", 8),
                job(7, 4).number(0x23, "job-state", 5),
                job(7, 4).text(0x45, "job-uri", "ipps://queue.invalid/jobs/8"))) {
            assertThrows(IOException.class, () -> IppWire.response(reply.finish(), 1, true));
        }
    }
}
