package com.qqqlink.updater;

import java.nio.file.Path;

/**
 * Locations of every file QQQ-LINK keeps inside the instance. Shared by the in-game mod and the
 * standalone updater process, so it must only depend on java.base.
 */
public final class Layout {
    public static final String DATA_DIR_NAME = ".qqq-link";

    public final Path gameDir;
    public final Path dataDir;
    public final Path cacheDir;
    public final Path packCache;
    public final Path packEtag;
    public final Path stagingDir;
    public final Path backupsDir;
    public final Path logsDir;
    public final Path planFile;
    public final Path journalFile;
    public final Path resultFile;
    public final Path lastResultFile;
    public final Path managedFile;
    public final Path managedNextFile;
    public final Path lockFile;
    public final Path updaterDir;
    /** Player-maintained list of extra personal files (see PersonalFiles). */
    public final Path ignoreFile;
    /** Written by the qqq-craft launcher into instances it installs and updates itself. */
    public final Path launcherManifest;

    public Layout(Path gameDir) {
        this.gameDir = gameDir.toAbsolutePath().normalize();
        this.dataDir = this.gameDir.resolve(DATA_DIR_NAME);
        this.cacheDir = dataDir.resolve("cache");
        this.packCache = cacheDir.resolve("pack.mrpack");
        this.packEtag = cacheDir.resolve("pack.etag");
        this.stagingDir = dataDir.resolve("staging");
        this.backupsDir = dataDir.resolve("backups");
        this.logsDir = dataDir.resolve("logs");
        this.planFile = dataDir.resolve("plan.txt");
        this.journalFile = dataDir.resolve("journal.txt");
        this.resultFile = dataDir.resolve("result.properties");
        this.lastResultFile = dataDir.resolve("last-result.properties");
        this.managedFile = dataDir.resolve("managed.json");
        this.managedNextFile = dataDir.resolve("managed.next.json");
        this.lockFile = dataDir.resolve("updater.lock");
        this.updaterDir = dataDir.resolve("updater");
        this.ignoreFile = dataDir.resolve("ignore.txt");
        this.launcherManifest = this.gameDir.resolve(".qqq-pack.json");
    }

    /** Resolves a validated, '/'-separated path relative to the game directory. */
    public Path game(String relative) {
        return gameDir.resolve(relative.replace('/', java.io.File.separatorChar)).normalize();
    }

    public Path staged(String relative) {
        return stagingDir.resolve(relative).normalize();
    }
}
