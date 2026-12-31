// SPDX-License-Identifier: MIT
package io.github.carstenartur.document.ipp;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import io.github.carstenartur.document.pwg.PwgRaster;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Explicit IPP 2.0 requests to one trusted printer. No discovery, redirects or job retries. */
public final class IppPrinter {
    private static final int TIMEOUT = 60;
    private static final int MAX_RESPONSE = 256 * 1024;
    private static final long MAX_DOCUMENT = 2L * 1024 * 1024 * 1024;
    private final URI printer;
    private final URI endpoint;
    private final AtomicInteger ids = new AtomicInteger();

    public enum Format {
        PDF("application/pdf"), PWG_RASTER("image/pwg-raster");
        final String mime;
        Format(String mime) { this.mime = mime; }
    }

    public record Capabilities(boolean acceptsJobs, boolean printJob, Set<String> formats,
                               Set<String> rasterTypes, Set<Integer> rasterDpi, Set<String> sides) {
        public Capabilities {
            formats = Set.copyOf(formats);
            rasterTypes = Set.copyOf(rasterTypes);
            rasterDpi = Set.copyOf(rasterDpi);
            sides = Set.copyOf(sides);
        }
    }

    /** Initial IPP job state and status. Query the queue separately to confirm delivery. */
    public record Receipt(int jobId, int jobState, int statusCode) {}

    /** Use ipps for remote devices. Literal loopback addresses can also use ipp for a local spooler. */
    public IppPrinter(URI uri) {
        String host = uri.getHost();
        boolean tls = "ipps".equalsIgnoreCase(uri.getScheme());
        int port = uri.getPort() == -1 ? 631 : uri.getPort();
        boolean local = "127.0.0.1".equals(host) || "[::1]".equals(host);
        if (host == null || (!tls && !(local && "ipp".equalsIgnoreCase(uri.getScheme()))) ||
                uri.getRawUserInfo() != null || uri.getRawFragment() != null || uri.getRawQuery() != null ||
                uri.getRawPath().isEmpty() || port < 1 || port > 65535 || uri.toASCIIString().length() > 1023)
            throw new IllegalArgumentException("Expected an explicit ipps printer URI with a path");
        printer = uri;
        endpoint = URI.create((tls ? "https://" : "http://") + host + ":" + port + uri.getRawPath());
    }

    /** Performs one Get-Printer-Attributes exchange, without sending document data. */
    public Capabilities capabilities() throws IOException, InterruptedException {
        var response = send(null,InputStream.nullInputStream(),0);
        return new Capabilities(response.accepts,response.prints,response.formats,
                response.types,response.dpi,response.sides);
    }

    /**
     * Submit a stable, caller-approved file after checking the printer's advertised capabilities.
     * Check the queue before resubmitting if the network fails during Print-Job.
     */
    public Receipt print(Path file, Format format) throws IOException, InterruptedException {
        Objects.requireNonNull(format);
        if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Expected a regular spool file");
        try (var channel = Files.newByteChannel(file,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)) {
            long length = channel.size();
            if (length < 1 || length > MAX_DOCUMENT) throw new IOException("IPP document size limit");
            PwgRaster.Profile profile = null;
            var input = new BufferedInputStream(Channels.newInputStream(channel));
            if (format == Format.PWG_RASTER) profile = PwgRaster.inspect(input);
            else if (!Arrays.equals(input.readNBytes(5),"%PDF-".getBytes(StandardCharsets.US_ASCII)))
                throw new IOException("Missing PDF signature");
            var caps = capabilities();
            if (!caps.acceptsJobs || !caps.printJob || !caps.formats.contains(format.mime) ||
                    !caps.sides.contains("one-sided"))
                throw new IOException("Printer does not advertise an available one-sided " + format.mime + " job");
            if (profile != null && (!caps.rasterTypes.contains(profile.color().keyword()) ||
                    !caps.rasterDpi.contains(profile.dpi())))
                throw new IOException("Printer does not advertise the PWG color type and resolution");
            if (channel.size() != length) throw new IOException("Spool file changed");
            channel.position(0);
            var result = send(format,Channels.newInputStream(channel),length);
            return new Receipt(result.jobId,result.jobState,result.status);
        }
    }

    private IppWire.Response send(Format format, InputStream document, long length)
            throws IOException, InterruptedException {
        int id = ids.updateAndGet(previous -> previous == Integer.MAX_VALUE ? 1 : previous + 1);
        byte[] attributes = IppWire.request(printer,id,format);
        var once = new AtomicBoolean();
        var input = BodyPublishers.ofInputStream(() -> once.compareAndSet(false,true)
                ? new SequenceInputStream(new ByteArrayInputStream(attributes),document) : null);
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(TIMEOUT))
                .header("Content-Type","application/ipp")
                .POST(BodyPublishers.fromPublisher(input,attributes.length+length)).build();
        var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10)).build();
        try {
            var response = client.sendAsync(request,ignored -> new BoundedResponse()).get(TIMEOUT,TimeUnit.SECONDS);
            if (response.statusCode() != 200 || !response.headers().firstValue("Content-Type")
                    .orElse("").equalsIgnoreCase("application/ipp"))
                throw new IOException("Unexpected IPP HTTP response " + response.statusCode());
            return IppWire.response(response.body(),id,format != null);
        } catch (TimeoutException | ExecutionException failure) {
            throw new IOException("IPP exchange failed",failure);
        } finally {
            client.shutdownNow();
        }
    }

    // Keep the response limit active during transfer, including for chunked HTTP/1.1.
    private static final class BoundedResponse implements HttpResponse.BodySubscriber<byte[]> {
        final CompletableFuture<byte[]> result = new CompletableFuture<>();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;
        public CompletableFuture<byte[]> getBody() { return result; }
        public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            value.request(Long.MAX_VALUE);
        }
        public void onNext(List<ByteBuffer> parts) {
            for (ByteBuffer data : parts) {
                if (data.remaining() > MAX_RESPONSE - bytes.size()) {
                    result.completeExceptionally(new IOException("IPP response size limit"));
                    if (subscription != null) subscription.cancel();
                    return;
                }
                byte[] part = new byte[data.remaining()];
                data.get(part);
                bytes.writeBytes(part);
            }
        }
        public void onError(Throwable error) { result.completeExceptionally(error); }
        public void onComplete() { result.complete(bytes.toByteArray()); }
    }
}
