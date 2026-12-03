package com.qqqlink.updater;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/**
 * Validation of relative paths that come from remote content (the pack manifest, archive entries)
 * or from the plan file. Nothing outside the game directory, nothing inside QQQ-LINK's own data
 * directory, and nothing that Windows would interpret specially is accepted.
 */
public final class SafePaths {
    private static final Set<String> WINDOWS_RESERVED = Set.of(
            "con", "prn", "aux", "nul",
            "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8", "com9",
            "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9");

    private SafePaths() {}

    /** Thrown for any path that must not be written. */
    public static final class UnsafePathException extends RuntimeException {
        public UnsafePathException(String path, String reason) {
            super("Unsafe path '" + printable(path) + "': " + reason);
        }
    }

    /**
     * Checks a '/'-separated relative path and returns it unchanged if it is safe to create
     * below {@code root}.
     */
    public static String requireSafe(String path, Path root) {
        if (path == null || path.isEmpty()) throw new UnsafePathException(String.valueOf(path), "empty");
        if (path.length() > 512) throw new UnsafePathException(path, "too long");
        if (path.startsWith("/") || path.startsWith("~")) throw new UnsafePathException(path, "absolute");
        if (path.indexOf('\\') >= 0) throw new UnsafePathException(path, "backslash");
        if (path.indexOf(':') >= 0) throw new UnsafePathException(path, "drive letter or stream");
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c < 0x20 || c == 0x7f || c == '<' || c == '>' || c == '"' || c == '|' || c == '?' || c == '*') {
                throw new UnsafePathException(path, "illegal character");
            }
        }
        String[] segments = path.split("/", -1);
        for (String segment : segments) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new UnsafePathException(path, "empty, '.' or '..' segment");
            }
            if (segment.endsWith(".") || segment.endsWith(" ")) {
                throw new UnsafePathException(path, "segment ends with dot or space");
            }
            String base = segment.toLowerCase(Locale.ROOT);
            int dot = base.indexOf('.');
            if (dot >= 0) base = base.substring(0, dot);
            if (WINDOWS_RESERVED.contains(base)) throw new UnsafePathException(path, "reserved device name");
        }
        if (segments[0].equalsIgnoreCase(Layout.DATA_DIR_NAME)) {
            throw new UnsafePathException(path, "targets QQQ-LINK's own data directory");
        }
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path resolved = normalizedRoot.resolve(path).normalize();
        if (!resolved.startsWith(normalizedRoot) || resolved.equals(normalizedRoot)) {
            throw new UnsafePathException(path, "escapes the instance directory");
        }
        return path;
    }

    public static boolean isSafe(String path, Path root) {
        try {
            requireSafe(path, root);
            return true;
        } catch (UnsafePathException e) {
            return false;
        }
    }

    private static String printable(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) b.append(c < 0x20 ? '?' : c);
        return b.length() > 120 ? b.substring(0, 120) + "..." : b.toString();
    }
}
