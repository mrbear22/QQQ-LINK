package com.qqqlink.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * QQQ-LINK's ownership manifest ({@code .qqq-link/managed.json}): which files QQQ-LINK installed,
 * with the hash it installed, plus the player's conflict decisions and a hash cache. Only files
 * listed here are ever removed automatically.
 */
public final class ManagedState {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public int schema = 1;
    public String packName;
    public String packVersion;
    public String packSha256;
    public String syncedAt;
    public Map<String, Entry> files = new TreeMap<>();
    /** Conflicts where the player chose to keep their own file, keyed by path. */
    public Map<String, Decision> decisions = new TreeMap<>();
    public Map<String, CachedHash> hashCache = new TreeMap<>();
    /** How often an installation was handed to the updater for a given pack archive (loop guard). */
    public Map<String, Integer> attempts = new LinkedHashMap<>();
    /** Pack archive of the plan currently waiting for the updater, if any. */
    public String pendingPackSha256;

    public String packSha256Pending() { return pendingPackSha256; }

    public static final class Entry {
        public String sha512;
        public long size;
        public String project;
        public String modId;
        public String name;
        public String version;

        public Entry() {}

        public Entry(String sha512, long size) {
            this.sha512 = sha512;
            this.size = size;
        }
    }

    public static final class Decision {
        public String targetSha512;
        public boolean keep = true;

        public Decision() {}

        public Decision(String targetSha512) { this.targetSha512 = targetSha512; }
    }

    public static final class CachedHash {
        public long size;
        public long modified;
        public String sha512;

        public CachedHash() {}

        public CachedHash(long size, long modified, String sha512) {
            this.size = size;
            this.modified = modified;
            this.sha512 = sha512;
        }
    }

    public static ManagedState load(Path file) throws IOException {
        if (!Files.exists(file)) return new ManagedState();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            ManagedState s = GSON.fromJson(r, ManagedState.class);
            if (s == null) return new ManagedState();
            if (s.files == null) s.files = new TreeMap<>();
            if (s.decisions == null) s.decisions = new TreeMap<>();
            if (s.hashCache == null) s.hashCache = new TreeMap<>();
            if (s.attempts == null) s.attempts = new LinkedHashMap<>();
            s.files.values().removeIf(e -> e == null || e.sha512 == null);
            return s;
        } catch (JsonParseException e) {
            throw new IOException("The QQQ-LINK manifest " + file + " is corrupted: " + e.getMessage(), e);
        }
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            GSON.toJson(this, w);
        }
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public ManagedState copy() {
        return GSON.fromJson(GSON.toJson(this), ManagedState.class);
    }
}
