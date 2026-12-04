package com.qqqlink.core;

/** One planned change, as shown in the review list. */
public final class Change {
    public enum Category { NEW, UPDATED, REMOVED, CONFIGURATION, CONFLICT }

    public enum Kind {
        /** Target file does not exist yet. */
        INSTALL,
        /** An existing managed file (at {@code path}, or at {@code oldPath} for a renamed jar) is replaced. */
        REPLACE,
        /** A managed file that left the pack is removed (moved to the backup). */
        REMOVE,
        /** A managed file left the pack but was modified locally: it is kept and no longer managed. */
        RELEASE,
        /** An unmanaged file is in the way of a target file. */
        CONFLICT_UNMANAGED,
        /** A managed configuration file was changed locally and the pack ships a new version. */
        CONFLICT_MODIFIED,
        /** A managed configuration file was changed locally; the pack's version is unchanged. */
        CONFLICT_EDITED,
        /** An unmanaged jar ({@code oldPath}) is another copy of a mod the pack installs. */
        CONFLICT_DUPLICATE,
        /** The player's options.txt gets the pack's keys it lacks; the player's values stay. */
        MERGE,
        /** A jar of the player's ({@code path} = {@code oldPath}) is not in the pack, and the server does not accept it. */
        CONFLICT_EXTRA
    }

    public enum Resolution { REPLACE, KEEP }

    public final Category category;
    public final Kind kind;
    /** Destination path (for removals: the removed file). */
    public final String path;
    /** A second existing file that is displaced by this change, or null. */
    public final String oldPath;
    /** The target file, or null for removals. */
    public final PackFile target;
    public final String displayName;
    public final String currentVersion;
    public final String targetVersion;
    public Resolution resolution = Resolution.REPLACE;

    public Change(Category category, Kind kind, String path, String oldPath, PackFile target,
                  String displayName, String currentVersion, String targetVersion) {
        this.category = category;
        this.kind = kind;
        this.path = path;
        this.oldPath = oldPath;
        this.target = target;
        this.displayName = displayName;
        this.currentVersion = currentVersion;
        this.targetVersion = targetVersion;
    }

    public boolean isConflict() { return category == Category.CONFLICT; }

    /** Whether applying this change writes the target file. */
    public boolean installsTarget() {
        return target != null && (!isConflict() || resolution == Resolution.REPLACE);
    }

    /** Whether applying this change displaces {@link #oldPath}. */
    public boolean removesOldPath() {
        return oldPath != null && (!isConflict() || resolution == Resolution.REPLACE);
    }

    @Override public String toString() {
        return category + "/" + kind + " " + path + (oldPath != null ? " (was " + oldPath + ")" : "")
                + (isConflict() ? " -> " + resolution : "");
    }
}
