package com.qqqlink;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.qqqlink.core.Downloader;
import com.qqqlink.updater.Hashes;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Builds .mrpack archives and serves their downloads from memory. */
public final class TestPack {
    public final String version;
    private final Map<String, JsonObject> files = new LinkedHashMap<>();
    private final Map<String, byte[]> overrides = new LinkedHashMap<>();
    private final Map<String, byte[]> rawEntries = new LinkedHashMap<>();

    /** Shared fake CDN: URL -> content. */
    public static final class Cdn implements Downloader.Transport {
        public final Map<String, byte[]> content = new ConcurrentHashMap<>();
        public final Map<String, byte[]> corrupt = new ConcurrentHashMap<>();
        /** URLs that fail half-way through the transfer this many more times. */
        public final Map<String, AtomicInteger> interrupt = new ConcurrentHashMap<>();
        public final AtomicInteger requests = new AtomicInteger();

        @Override public Downloader.Response open(String url, Map<String, String> headers) throws IOException {
            requests.incrementAndGet();
            byte[] body = corrupt.getOrDefault(url, content.get(url));
            if (body == null) return new Downloader.Response(404, InputStream.nullInputStream(), 0, null);
            AtomicInteger left = interrupt.get(url);
            if (left != null && left.getAndDecrement() > 0) {
                byte[] all = body;
                InputStream in = new InputStream() {
                    int pos;

                    @Override public int read() throws IOException {
                        if (pos >= all.length / 2) throw new IOException("Connection reset");
                        return all[pos++] & 0xFF;
                    }
                };
                return new Downloader.Response(200, in, body.length, null);
            }
            return new Downloader.Response(200, new ByteArrayInputStream(body), body.length, null);
        }
    }

    public TestPack(String version) { this.version = version; }

    /** Adds a manifest file hosted on the fake CDN. */
    public TestPack file(Cdn cdn, String path, byte[] content, String project, String env) {
        String url = "https://cdn.modrinth.com/data/" + project + "/versions/v" + version + "xxxx/" + path.substring(path.lastIndexOf('/') + 1);
        cdn.content.put(url, content);
        return file(path, content, url, env);
    }

    public TestPack file(String path, byte[] content, String url, String env) {
        JsonObject f = new JsonObject();
        f.addProperty("path", path);
        JsonObject hashes = new JsonObject();
        hashes.addProperty("sha1", sha1(content));
        hashes.addProperty("sha512", sha512(content));
        f.add("hashes", hashes);
        if (env != null) {
            JsonObject e = new JsonObject();
            e.addProperty("client", env);
            e.addProperty("server", "required");
            f.add("env", e);
        }
        JsonArray dl = new JsonArray();
        dl.add(url);
        f.add("downloads", dl);
        f.addProperty("fileSize", content.length);
        files.put(path, f);
        return this;
    }

    public TestPack raw(String path, JsonObject entry) {
        files.put(path, entry);
        return this;
    }

    public TestPack override(String path, String content) { return override(path, content.getBytes(StandardCharsets.UTF_8)); }

    public TestPack override(String path, byte[] content) {
        overrides.put("overrides/" + path, content);
        return this;
    }

    public TestPack clientOverride(String path, String content) {
        overrides.put("client-overrides/" + path, content.getBytes(StandardCharsets.UTF_8));
        return this;
    }

    public TestPack rawEntry(String name, byte[] content) {
        rawEntries.put(name, content);
        return this;
    }

    public JsonObject index() {
        JsonObject root = new JsonObject();
        root.addProperty("formatVersion", 1);
        root.addProperty("game", "minecraft");
        root.addProperty("versionId", version);
        root.addProperty("name", "Test Pack");
        JsonObject deps = new JsonObject();
        deps.addProperty("minecraft", "1.21.1");
        deps.addProperty("fabric-loader", "0.19.5");
        root.add("dependencies", deps);
        JsonArray arr = new JsonArray();
        files.values().forEach(arr::add);
        root.add("files", arr);
        return root;
    }

    public Path write(Path file) throws IOException {
        return writeWithIndex(file, index().toString());
    }

    public Path writeWithIndex(Path file, String indexJson) throws IOException {
        Files.createDirectories(file.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            if (indexJson != null) {
                zip.putNextEntry(new ZipEntry("modrinth.index.json"));
                zip.write(indexJson.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            for (Map.Entry<String, byte[]> e : overrides.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
            for (Map.Entry<String, byte[]> e : rawEntries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return file;
    }

    /** A minimal Fabric mod jar. */
    public static byte[] modJar(String id, String version) {
        return modJar(id, version, "");
    }

    /** A mod jar with an {@code environment} ("*", "client" or "server"). */
    public static byte[] modJarFor(String id, String version, String environment) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                zip.putNextEntry(new ZipEntry("fabric.mod.json"));
                String json = "{\"schemaVersion\":1,\"id\":\"" + id + "\",\"version\":\"" + version + "\",\"environment\":\"" + environment + "\"}";
                zip.write(json.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] modJar(String id, String version, String salt) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                zip.putNextEntry(new ZipEntry("fabric.mod.json"));
                String json = "{\"schemaVersion\":1,\"id\":\"" + id + "\",\"version\":\"" + version + "\",\"name\":\"" + id.toUpperCase() + " Mod\"}";
                zip.write(json.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry("data.txt"));
                zip.write((id + version + salt).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha1(byte[] b) { return Hashes.hex(Hashes.sha1().digest(b)); }

    public static String sha512(byte[] b) { return Hashes.hex(Hashes.sha512().digest(b)); }
}
