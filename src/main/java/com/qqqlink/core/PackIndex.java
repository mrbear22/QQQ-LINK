package com.qqqlink.core;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

/**
 * The validated content of a {@code .mrpack}: metadata plus the client-side target file set.
 * {@code options} is the pack's options.txt (null when it ships none); {@code allowedMods} are the
 * ids of mods the server accepts on top of the pack ({@code client_allowed} in the pack's
 * config/qqq-pack.json), or null when the pack does not say.
 */
public record PackIndex(
        String name,
        String versionId,
        String summary,
        Map<String, String> dependencies,
        Map<String, PackFile> files,
        int skippedServerOnly,
        String archiveSha256,
        String options,
        Set<String> allowedMods) {

    public Collection<PackFile> all() { return files.values(); }

    public String minecraftVersion() { return dependencies.getOrDefault("minecraft", "?"); }

    public String fabricLoaderVersion() { return dependencies.get("fabric-loader"); }

    public long totalDownloadSize() {
        return files.values().stream().filter(f -> f.source() == PackFile.Source.DOWNLOAD).mapToLong(PackFile::size).sum();
    }
}
