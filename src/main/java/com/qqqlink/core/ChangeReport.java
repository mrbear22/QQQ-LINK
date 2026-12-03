package com.qqqlink.core;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Result of comparing the instance with the target pack. */
public final class ChangeReport {
    public final PackIndex pack;
    public final String currentPackVersion;
    public final List<Change> changes;
    /** Up-to-date files to register as managed (path -> entry). */
    public final Map<String, ManagedState.Entry> adopted;
    /** Managed files that are gone from disk and from the pack; they are simply forgotten. */
    public final List<String> forgotten;
    /** Files kept as the player customised them (local edits of unchanged pack configs, kept conflicts). */
    public final int preserved;
    public final int upToDate;

    public ChangeReport(PackIndex pack, String currentPackVersion, List<Change> changes, Map<String, ManagedState.Entry> adopted,
                        List<String> forgotten, int preserved, int upToDate) {
        this.pack = pack;
        this.currentPackVersion = currentPackVersion;
        this.changes = new ArrayList<>(changes);
        this.adopted = new LinkedHashMap<>(adopted);
        this.forgotten = List.copyOf(forgotten);
        this.preserved = preserved;
        this.upToDate = upToDate;
    }

    /** True when the player has to review something (any file change or conflict). */
    public boolean hasChanges() { return !changes.isEmpty(); }

    public Map<Change.Category, Integer> counts() {
        Map<Change.Category, Integer> m = new EnumMap<>(Change.Category.class);
        for (Change.Category c : Change.Category.values()) m.put(c, 0);
        for (Change c : changes) m.merge(c.category, 1, Integer::sum);
        return m;
    }

    public List<Change> of(Change.Category category) {
        return changes.stream().filter(c -> c.category == category).toList();
    }

    /** Bytes that will be downloaded from the CDN for the currently chosen resolutions. */
    public long downloadBytes() {
        return changes.stream().filter(Change::installsTarget)
                .filter(c -> c.target.source() == PackFile.Source.DOWNLOAD)
                .mapToLong(c -> c.target.size()).sum();
    }

    public boolean requiresFileOperations() {
        return changes.stream().anyMatch(c -> c.installsTarget() || c.removesOldPath() || c.kind == Change.Kind.REMOVE);
    }
}
