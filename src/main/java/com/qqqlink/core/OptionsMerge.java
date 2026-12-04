package com.qqqlink.core;

import java.util.HashSet;
import java.util.Set;

/**
 * {@code options.txt} is a list of {@code key:value} lines. The pack never changes a value the
 * player already has; it only adds the keys the player's file lacks, such as the keys of new mods.
 */
public final class OptionsMerge {
    public static final String FILE = "options.txt";

    private OptionsMerge() {}

    /** The player's file plus every pack line whose key it lacks, in the pack's order; equals {@code current} when nothing is missing. */
    public static String merge(String current, String pack) {
        Set<String> have = new HashSet<>();
        for (String line : current.split("\r?\n")) {
            String key = key(line);
            if (key != null) have.add(key);
        }
        String nl = current.contains("\r\n") ? "\r\n" : "\n";
        StringBuilder out = new StringBuilder(current);
        boolean open = !current.isEmpty() && !current.endsWith("\n");
        for (String line : pack.split("\r?\n")) {
            String key = key(line);
            if (key == null || !have.add(key)) continue;
            if (open) {
                out.append(nl);
                open = false;
            }
            out.append(line).append(nl);
        }
        return out.toString();
    }

    private static String key(String line) {
        int colon = line.indexOf(':');
        return colon <= 0 ? null : line.substring(0, colon);
    }
}
