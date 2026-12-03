package com.qqqlink.core;

import com.qqqlink.updater.Hashes;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** HTTPS downloads with timeouts, retries, mirror fallback and hash verification. */
public final class Downloader {
    public static final int CONNECT_TIMEOUT_MS = 15_000;
    public static final int READ_TIMEOUT_MS = 30_000;
    public static final int ATTEMPTS_PER_URL = 3;
    public static final long MAX_PACK_BYTES = 512L << 20;

    /** Opens a URL. Replaceable so tests can run without a network. */
    public interface Transport {
        Response open(String url, Map<String, String> headers) throws IOException;
    }

    public record Response(int status, InputStream body, long length, String etag) implements AutoCloseable {
        @Override public void close() throws IOException {
            if (body != null) body.close();
        }
    }

    public interface Progress {
        /** Called with positive deltas while reading, and a negative delta when a failed attempt is discarded. */
        void bytes(long delta);

        Progress NONE = d -> {};
    }

    public static final class DownloadException extends IOException {
        public DownloadException(String message) { super(message); }
    }

    public static final class CancelledException extends InterruptedIOException {
        public CancelledException() { super("Cancelled"); }
    }

    private final Transport transport;
    private final String userAgent;
    private long retryDelayMillis = 1000;

    /** Base delay between retries (multiplied by the attempt number). */
    public Downloader retryDelay(long millis) {
        this.retryDelayMillis = millis;
        return this;
    }

    public Downloader(Transport transport, String userAgent) {
        this.transport = transport;
        this.userAgent = userAgent;
    }

    /** The real HTTPS transport. Non-HTTPS URLs and redirects to non-HTTPS URLs are refused. */
    public static Transport https() {
        return (url, headers) -> {
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme())) throw new IOException("Refusing non-HTTPS URL " + url);
            HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
            c.setConnectTimeout(CONNECT_TIMEOUT_MS);
            c.setReadTimeout(READ_TIMEOUT_MS);
            c.setInstanceFollowRedirects(true); // HttpURLConnection never follows a redirect to another protocol
            headers.forEach(c::setRequestProperty);
            int status = c.getResponseCode();
            if (!"https".equalsIgnoreCase(c.getURL().getProtocol())) {
                c.disconnect();
                throw new IOException("Redirected to a non-HTTPS URL");
            }
            InputStream body = status >= 400 ? c.getErrorStream() : (status == 304 ? null : c.getInputStream());
            return new Response(status, body, c.getContentLengthLong(), c.getHeaderField("ETag"));
        };
    }

    /**
     * Downloads {@code file} to {@code dest}, trying every URL in order with retries. The file
     * only appears at {@code dest} after its size, SHA-1 and SHA-512 matched the manifest.
     */
    public void download(PackFile file, Path dest, Progress progress, BooleanSupplier cancelled) throws IOException {
        List<String> failures = new ArrayList<>();
        Path part = dest.resolveSibling(dest.getFileName() + ".part");
        Files.createDirectories(dest.getParent());
        for (String url : file.downloads()) {
            if (!MrpackReader.isAllowedUrl(url)) {
                failures.add(url + ": URL not allowed");
                continue;
            }
            for (int attempt = 1; attempt <= ATTEMPTS_PER_URL; attempt++) {
                if (cancelled.getAsBoolean()) throw new CancelledException();
                long counted = 0;
                try {
                    MessageDigest s1 = Hashes.sha1();
                    MessageDigest s512 = Hashes.sha512();
                    try (Response r = transport.open(url, Map.of("User-Agent", userAgent))) {
                        if (r.status() != 200) throw new IOException("HTTP " + r.status());
                        try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(part)) {
                            byte[] buf = new byte[1 << 16];
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                if (cancelled.getAsBoolean()) throw new CancelledException();
                                out.write(buf, 0, n);
                                s1.update(buf, 0, n);
                                s512.update(buf, 0, n);
                                counted += n;
                                progress.bytes(n);
                                if (counted > file.size()) throw new IOException("Received more data than the expected " + file.size() + " bytes");
                            }
                        }
                    }
                    if (counted != file.size()) throw new IOException("Size mismatch: got " + counted + " of " + file.size() + " bytes");
                    String got1 = Hashes.hex(s1.digest());
                    String got512 = Hashes.hex(s512.digest());
                    if (!got512.equals(file.sha512())) throw new IOException("SHA-512 mismatch");
                    if (!got1.equals(file.sha1())) throw new IOException("SHA-1 mismatch");
                    moveInto(part, dest);
                    return;
                } catch (CancelledException e) {
                    progress.bytes(-counted);
                    Files.deleteIfExists(part);
                    throw e;
                } catch (IOException | RuntimeException e) {
                    progress.bytes(-counted);
                    Files.deleteIfExists(part);
                    failures.add(host(url) + " attempt " + attempt + ": " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                    sleep(retryDelayMillis * attempt, cancelled);
                }
            }
        }
        throw new DownloadException("Could not download " + file.path() + " — " + String.join("; ", failures));
    }

    /**
     * Fetches the pack archive into {@code cache}, using an ETag to skip unchanged downloads.
     * Returns true when a new archive was downloaded.
     */
    public boolean fetchPack(String url, Path cache, Path etagFile) throws IOException {
        Files.createDirectories(cache.getParent());
        String etag = Files.exists(cache) && Files.exists(etagFile) ? Files.readString(etagFile, StandardCharsets.UTF_8).trim() : null;
        IOException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS_PER_URL; attempt++) {
            Path part = cache.resolveSibling(cache.getFileName() + ".part");
            Map<String, String> headers = etag == null || etag.isEmpty()
                    ? Map.of("User-Agent", userAgent, "Cache-Control", "no-cache")
                    : Map.of("User-Agent", userAgent, "If-None-Match", etag);
            try (Response r = transport.open(url, headers)) {
                if (r.status() == 304 && Files.exists(cache)) return false;
                if (r.status() != 200) throw new IOException("HTTP " + r.status() + " for the modpack");
                long total = 0;
                try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(part)) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_PACK_BYTES) throw new IOException("The modpack archive is unexpectedly large");
                        out.write(buf, 0, n);
                    }
                }
                if (r.length() >= 0 && total != r.length()) throw new IOException("Modpack download incomplete (" + total + " of " + r.length() + " bytes)");
                moveInto(part, cache);
                if (r.etag() != null) Files.writeString(etagFile, r.etag(), StandardCharsets.UTF_8);
                else Files.deleteIfExists(etagFile);
                return true;
            } catch (IOException e) {
                Files.deleteIfExists(part);
                last = e;
                sleep(retryDelayMillis * attempt, () -> false);
            }
        }
        throw last;
    }

    /** Forgets the cached ETag so the next {@link #fetchPack} downloads the archive again. */
    public static void invalidate(Path etagFile) throws IOException {
        Files.deleteIfExists(etagFile);
    }

    private static void moveInto(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String host(String url) {
        try {
            return URI.create(url).getHost();
        } catch (Exception e) {
            return url;
        }
    }

    private static void sleep(long millis, BooleanSupplier cancelled) throws CancelledException {
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            if (cancelled.getAsBoolean()) throw new CancelledException();
            try {
                Thread.sleep(Math.min(100, Math.max(1, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancelledException();
            }
        }
    }
}
