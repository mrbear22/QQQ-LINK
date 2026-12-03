package com.qqqlink.core;

import java.util.Collection;
import java.util.Map;

/** The validated content of a {@code .mrpack}: metadata plus the client-side target file set. */
public record PackIndex(
        String name,
        String versionId,
        String summary,
        Map<String, String> dependencies,
        Map<String, PackFile> files,
        int skippedServerOnly,
        String archiveSha256) {

    public Collection<PackFile> all() { return files.values(); }

    public String minecraftVersion() { return dependencies.getOrDefault("minecraft", "?"); }

    public String fabricLoaderVersion() { return dependencies.get("fabric-loader"); }

    public long totalDownloadSize() {
        return files.values().stream().filter(f -> f.source() == PackFile.Source.DOWNLOAD).mapToLong(PackFile::size).sum();
    }
}
