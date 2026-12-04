package com.qqqlink.core;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One file the target pack wants in the instance: either a manifest entry downloaded from a CDN,
 * or a file from {@code overrides/} / {@code client-overrides/} inside the archive.
 */
public record PackFile(
        String path,
        String sha1,
        String sha512,
        long size,
        List<String> downloads,
        Source source,
        String archiveEntry,
        boolean optional,
        byte[] content) {

    public enum Source { DOWNLOAD, OVERRIDE, GENERATED }

    public PackFile(String path, String sha1, String sha512, long size, List<String> downloads, Source source, String archiveEntry, boolean optional) {
        this(path, sha1, sha512, size, downloads, source, archiveEntry, optional, null);
    }

    /** A file QQQ-LINK writes itself, such as the player's options.txt with the pack's missing keys added. */
    public static PackFile generated(String path, byte[] content) {
        return new PackFile(path, com.qqqlink.updater.Hashes.hex(com.qqqlink.updater.Hashes.sha1().digest(content)),
                com.qqqlink.updater.Hashes.hex(com.qqqlink.updater.Hashes.sha512().digest(content)), content.length, List.of(),
                Source.GENERATED, null, false, content.clone());
    }

    private static final Pattern MODRINTH_PROJECT = Pattern.compile("^https://cdn\\.modrinth\\.com/data/([A-Za-z0-9]{8})/versions/");

    /** Stable identity of the project across versions, when the file comes from Modrinth. */
    public String projectId() {
        for (String url : downloads) {
            Matcher m = MODRINTH_PROJECT.matcher(url);
            if (m.find()) return m.group(1);
        }
        return null;
    }

    public String fileName() {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    public boolean isModJar() { return isModJar(path); }

    public static boolean isModJar(String path) {
        return path.startsWith("mods/") && path.indexOf('/', 5) < 0 && path.toLowerCase(Locale.ROOT).endsWith(".jar");
    }

    /**
     * Configuration-like files: everything that is not a mod, resource pack, shader pack or data pack.
     * These are reported in the CONFIGURATION category and treated as user-tunable.
     */
    public static boolean isConfigLike(String path) {
        return !(path.startsWith("mods/") || path.startsWith("resourcepacks/") || path.startsWith("shaderpacks/")
                || path.startsWith("datapacks/"));
    }
}
