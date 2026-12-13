package com.qqqlink.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.qqqlink.updater.Hashes;
import com.qqqlink.updater.SafePaths;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * Reads and validates a Modrinth modpack ({@code .mrpack}, format version 1).
 * See https://support.modrinth.com/en/articles/8802351-modrinth-modpack-format
 *
 * <p>Nothing from the archive is trusted: paths are validated against the instance directory,
 * hashes must be well-formed, download URLs must be HTTPS on the hosts the format allows, and
 * archive entries are size-limited while they are hashed.
 */
public final class MrpackReader {
    public static final String INDEX = "modrinth.index.json";
    /** Hosts the Modrinth format allows for downloads. */
    public static final Set<String> ALLOWED_HOSTS = Set.of("cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com");

    static final long MAX_INDEX_BYTES = 32L << 20;
    static final long MAX_ENTRY_BYTES = 1L << 30;
    static final long MAX_TOTAL_BYTES = 4L << 30;
    static final int MAX_ENTRIES = 50_000;
    /** Pack metadata of QQQ Craft: pack version and the mods the server accepts on top of the pack. */
    public static final String PACK_INFO = "config/qqq-pack.json";
    /** Overrides QQQ-LINK reads itself, not only installs. */
    private static final Set<String> KEPT = Set.of(OptionsMerge.FILE, PACK_INFO);
    private static final long MAX_KEPT_BYTES = 4L << 20;

    private MrpackReader() {}

    public static final class InvalidPackException extends IOException {
        public InvalidPackException(String message) { super(message); }

        public InvalidPackException(String message, Throwable cause) { super(message, cause); }
    }

    /**
     * @param gameDir the instance directory every target path must stay inside
     */
    public static PackIndex read(Path mrpack, Path gameDir) throws IOException {
        String archiveSha256 = Hashes.sha256(mrpack);
        try (ZipFile zip = new ZipFile(mrpack.toFile(), StandardCharsets.UTF_8)) {
            if (zip.size() > MAX_ENTRIES) throw new InvalidPackException("Archive has too many entries (" + zip.size() + ")");
            ZipEntry indexEntry = zip.getEntry(INDEX);
            if (indexEntry == null) throw new InvalidPackException("The archive has no " + INDEX);
            JsonObject root;
            try (InputStream in = new LimitedInputStream(zip.getInputStream(indexEntry), MAX_INDEX_BYTES)) {
                JsonElement parsed = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                if (!parsed.isJsonObject()) throw new InvalidPackException(INDEX + " is not a JSON object");
                root = parsed.getAsJsonObject();
            } catch (JsonParseException | IllegalStateException e) {
                throw new InvalidPackException(INDEX + " is not valid JSON: " + e.getMessage(), e);
            }

            int format = intField(root, "formatVersion");
            if (format != 1) throw new InvalidPackException("Unsupported formatVersion " + format);
            String game = stringField(root, "game", true);
            if (!"minecraft".equals(game)) throw new InvalidPackException("Unsupported game '" + game + "'");
            String versionId = stringField(root, "versionId", true);
            String name = stringField(root, "name", true);
            String summary = stringField(root, "summary", false);

            Map<String, String> deps = new LinkedHashMap<>();
            if (root.has("dependencies") && root.get("dependencies").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("dependencies").entrySet()) {
                    if (e.getValue().isJsonPrimitive()) deps.put(e.getKey(), e.getValue().getAsString());
                }
            }
            if (!deps.containsKey("minecraft")) throw new InvalidPackException("Pack does not declare a Minecraft version");

            Map<String, PackFile> files = new LinkedHashMap<>();
            int skipped = 0;
            JsonElement filesEl = root.get("files");
            if (filesEl == null || !filesEl.isJsonArray()) throw new InvalidPackException(INDEX + " has no files array");
            for (JsonElement el : filesEl.getAsJsonArray()) {
                if (!el.isJsonObject()) throw new InvalidPackException("Malformed file entry");
                JsonObject f = el.getAsJsonObject();
                String path = stringField(f, "path", true);
                try {
                    SafePaths.requireSafe(path, gameDir);
                } catch (SafePaths.UnsafePathException e) {
                    throw new InvalidPackException(e.getMessage());
                }
                boolean optional = false;
                if (f.has("env") && f.get("env").isJsonObject()) {
                    JsonObject env = f.getAsJsonObject("env");
                    String client = env.has("client") ? env.get("client").getAsString() : "required";
                    if ("unsupported".equals(client)) {
                        skipped++;
                        continue;
                    }
                    optional = "optional".equals(client);
                }
                JsonObject hashes = f.has("hashes") && f.get("hashes").isJsonObject() ? f.getAsJsonObject("hashes") : new JsonObject();
                String sha1 = lower(hashes, "sha1");
                String sha512 = lower(hashes, "sha512");
                if (!Hashes.isSha1(sha1) || !Hashes.isSha512(sha512)) {
                    throw new InvalidPackException("Missing or malformed sha1/sha512 for " + path);
                }
                List<String> downloads = new ArrayList<>();
                JsonElement dl = f.get("downloads");
                if (dl == null || !dl.isJsonArray() || dl.getAsJsonArray().isEmpty()) {
                    throw new InvalidPackException("No download URL for " + path);
                }
                for (JsonElement u : (JsonArray) dl) {
                    String url = u.getAsString();
                    if (!isAllowedUrl(url)) throw new InvalidPackException("Download URL not allowed for " + path + ": " + url);
                    downloads.add(url);
                }
                long size = f.has("fileSize") ? f.get("fileSize").getAsLong() : -1;
                if (size < 0 || size > MAX_ENTRY_BYTES) throw new InvalidPackException("Invalid fileSize for " + path);
                if (files.put(path, new PackFile(path, sha1, sha512, size, List.copyOf(downloads), PackFile.Source.DOWNLOAD, null, optional)) != null) {
                    throw new InvalidPackException("Duplicate path " + path);
                }
            }

            // overrides first, then client-overrides on top; server-overrides are never used.
            long[] total = {0};
            Map<String, byte[]> kept = new java.util.HashMap<>();
            readOverrides(zip, "overrides/", gameDir, files, total, kept);
            readOverrides(zip, "client-overrides/", gameDir, files, total, kept);
            String options = kept.containsKey(OptionsMerge.FILE) ? new String(kept.get(OptionsMerge.FILE), StandardCharsets.UTF_8) : null;

            return new PackIndex(name, versionId, summary, Map.copyOf(deps), files, skipped, archiveSha256, options, allowedMods(kept.get(PACK_INFO)));
        } catch (ZipException e) {
            throw new InvalidPackException("The downloaded file is not a valid .mrpack archive: " + e.getMessage(), e);
        }
    }

    /**
     * Mods the server accepts on top of the pack: {@code client_allowed} and {@code server_only} from the
     * pack's config/qqq-pack.json; null when the list is missing or unreadable.
     */
    private static Set<String> allowedMods(byte[] packInfo) {
        if (packInfo == null) return null;
        try {
            JsonObject info = JsonParser.parseString(new String(packInfo, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonElement list = info.get("client_allowed");
            if (list == null || !list.isJsonArray()) return null;
            Set<String> ids = new java.util.HashSet<>();
            for (JsonElement id : list.getAsJsonArray()) ids.add(id.getAsString());
            JsonElement serverOnly = info.get("server_only");
            if (serverOnly != null && serverOnly.isJsonArray()) for (JsonElement id : serverOnly.getAsJsonArray()) ids.add(id.getAsString());
            return Set.copyOf(ids);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void readOverrides(ZipFile zip, String prefix, Path gameDir, Map<String, PackFile> files, long[] total,
                                      Map<String, byte[]> kept) throws IOException {
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = entry.getName();
            if (!name.startsWith(prefix) || entry.isDirectory() || name.endsWith("/")) continue;
            String path = name.substring(prefix.length());
            try {
                SafePaths.requireSafe(path, gameDir);
            } catch (SafePaths.UnsafePathException e) {
                throw new InvalidPackException("Archive entry rejected: " + e.getMessage());
            }
            MessageDigest s1 = Hashes.sha1();
            MessageDigest s512 = Hashes.sha512();
            long size = 0;
            java.io.ByteArrayOutputStream copy = KEPT.contains(path) ? new java.io.ByteArrayOutputStream() : null;
            try (InputStream in = new LimitedInputStream(zip.getInputStream(entry), copy != null ? MAX_KEPT_BYTES : MAX_ENTRY_BYTES)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (copy != null) copy.write(buf, 0, n);
                    s1.update(buf, 0, n);
                    s512.update(buf, 0, n);
                    size += n;
                    total[0] += n;
                    if (total[0] > MAX_TOTAL_BYTES) throw new InvalidPackException("Archive expands to more than " + MAX_TOTAL_BYTES + " bytes");
                }
            }
            files.put(path, new PackFile(path, Hashes.hex(s1.digest()), Hashes.hex(s512.digest()), size, List.of(),
                    PackFile.Source.OVERRIDE, name, false));
            if (copy != null) kept.put(path, copy.toByteArray());
        }
    }

    public static boolean isAllowedUrl(String url) {
        try {
            URI uri = new URI(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && ALLOWED_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT)) && uri.getUserInfo() == null;
        } catch (Exception e) {
            return false;
        }
    }

    private static String lower(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString().toLowerCase(Locale.ROOT) : null;
    }

    private static int intField(JsonObject o, String key) throws InvalidPackException {
        try {
            return o.get(key).getAsInt();
        } catch (Exception e) {
            throw new InvalidPackException(INDEX + " is missing '" + key + "'");
        }
    }

    private static String stringField(JsonObject o, String key, boolean required) throws InvalidPackException {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive()) {
            if (required) throw new InvalidPackException(INDEX + " is missing '" + key + "'");
            return "";
        }
        return e.getAsString();
    }

    /** Stops reading (with an exception) once more than {@code limit} bytes were produced. */
    static final class LimitedInputStream extends java.io.FilterInputStream {
        private long remaining;

        LimitedInputStream(InputStream in, long limit) {
            super(in);
            this.remaining = limit;
        }

        @Override public int read() throws IOException {
            int b = super.read();
            if (b >= 0 && --remaining < 0) throw new InvalidPackException("Archive entry exceeds the size limit");
            return b;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0 && (remaining -= n) < 0) throw new InvalidPackException("Archive entry exceeds the size limit");
            return n;
        }
    }
}
