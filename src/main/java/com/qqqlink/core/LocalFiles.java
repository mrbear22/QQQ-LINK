package com.qqqlink.core;

import com.qqqlink.updater.Hashes;
import com.qqqlink.updater.Layout;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.Map;

/** Access to files in the instance, with SHA-512 results cached by size and modification time. */
public final class LocalFiles {
    private final Layout layout;
    private final ManagedState state;
    private final Map<String, ModMeta> metaCache = new HashMap<>();

    public LocalFiles(Layout layout, ManagedState state) {
        this.layout = layout;
        this.state = state;
    }

    public Layout layout() { return layout; }

    public boolean exists(String path) { return Files.isRegularFile(layout.game(path)); }

    /** SHA-512 of the file, or null when it does not exist (directories hash to a marker). */
    public String sha512(String path) throws IOException {
        Path file = layout.game(path);
        if (!Files.exists(file)) return null;
        if (Files.isDirectory(file)) return "<directory>";
        BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
        long modified = attrs.lastModifiedTime().toMillis();
        ManagedState.CachedHash cached = state.hashCache.get(path);
        if (cached != null && cached.size == attrs.size() && cached.modified == modified && cached.sha512 != null) {
            return cached.sha512;
        }
        String sha = Hashes.sha512(file);
        state.hashCache.put(path, new ManagedState.CachedHash(attrs.size(), modified, sha));
        return sha;
    }

    public String readString(String path) throws IOException {
        return Files.readString(layout.game(path), java.nio.charset.StandardCharsets.UTF_8);
    }

    public ModMeta modMeta(String path) {
        return metaCache.computeIfAbsent(path, p -> exists(p) ? ModMeta.read(layout.game(p)) : null);
    }

    /** Drops cache entries for files that no longer exist. */
    public void pruneCache() {
        state.hashCache.keySet().removeIf(p -> !Files.isRegularFile(layout.game(p)));
    }
}
