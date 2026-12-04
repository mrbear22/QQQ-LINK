package com.qqqlink.sync;

import com.qqqlink.QqqLink;
import com.qqqlink.core.Change;
import com.qqqlink.core.ChangeReport;
import com.qqqlink.core.Differ;
import com.qqqlink.core.Downloader;
import com.qqqlink.core.LocalFiles;
import com.qqqlink.core.ManagedState;
import com.qqqlink.core.MrpackReader;
import com.qqqlink.core.OptionsMerge;
import com.qqqlink.core.PackIndex;
import com.qqqlink.core.Stager;
import com.qqqlink.updater.Installer;
import com.qqqlink.updater.Layout;
import com.qqqlink.updater.Plan;
import com.qqqlink.updater.Updater;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The synchronization lifecycle. Started from the preLaunch entrypoint, long before the title
 * screen, so that in the common "already synchronized" case the result is known before the player
 * could click anything. Deliberately free of Minecraft classes: screens poll its state.
 */
public final class SyncController {
    public enum Phase {
        /** Downloading and comparing the pack. */
        CHECKING,
        /** The pack could not be downloaded or is invalid. */
        CHECK_FAILED,
        /** Changes are waiting for the player's review. */
        REVIEW,
        /** Downloading and verifying files after the player confirmed. */
        STAGING,
        /** Staging failed (download, hash, disk...). */
        STAGE_FAILED,
        /** Everything is staged; the game has to close so the updater can apply it. */
        READY_TO_RESTART,
        /** A plan from an earlier session was never applied (or an installation was interrupted). */
        PENDING_INSTALL,
        /** An updater process is still working on this instance. */
        UPDATER_BUSY,
        /** Synchronized (or the player chose to continue): normal gameplay. */
        PASSED
    }

    private static final SyncController INSTANCE = new SyncController();

    public static SyncController get() { return INSTANCE; }

    private volatile Phase phase = Phase.CHECKING;
    private volatile String error;
    private volatile ChangeReport report;
    private volatile Installer.Result previousResult;
    private volatile boolean showPreviousResult;
    private volatile boolean escapeAllowed;
    private volatile boolean newConflictsFound;
    private volatile String compatibilityWarning;
    private volatile StagingProgress progress;
    private volatile boolean cancelRequested;
    private volatile boolean started;
    private volatile Installer.Result appliedInGame;
    private volatile boolean resourcePacksChanged;
    private volatile long lastCheck = System.currentTimeMillis();
    /** The player chose to play without synchronizing: no re-checks for the rest of the session. */
    private volatile boolean playingUnsynced;
    private static final long RECHECK_INTERVAL_MS = 10_000;

    private Layout layout;
    private ManagedState state;
    private LocalFiles local;
    private Downloader downloader;

    private SyncController() {}

    // ---------------------------------------------------------------- lifecycle

    public synchronized void start() {
        if (started) return;
        started = true;
        layout = new Layout(FabricLoader.getInstance().getGameDir());
        downloader = new Downloader(Downloader.https(), "QQQ-LINK/" + modVersion() + " (Minecraft mod; +" + QqqLink.PACK_URL + ")");
        runAsync("QQQ-LINK check", this::check);
    }

    /**
     * After the player was disconnected (for example by the server's mod check after a pack
     * release), checks the pack again; when it changed, the next screen is the review.
     */
    public void recheck() {
        if (!started || phase != Phase.PASSED || playingUnsynced || System.currentTimeMillis() - lastCheck < RECHECK_INTERVAL_MS
                || Files.exists(layout.launcherManifest)) return;
        lastCheck = System.currentTimeMillis();
        runAsync("QQQ-LINK check", () -> {
            phase = Phase.CHECKING;
            check(true);
        });
    }

    public void retryCheck() {
        if (phase != Phase.CHECK_FAILED && phase != Phase.STAGE_FAILED && phase != Phase.REVIEW) return;
        phase = Phase.CHECKING;
        error = null;
        runAsync("QQQ-LINK check", this::check);
    }

    private void check() {
        check(false);
    }

    /** @param quiet a failed re-check keeps the game playable (the disconnect may itself have been the network) */
    private void check(boolean quiet) {
        try {
            if (Files.exists(layout.launcherManifest)) {
                QqqLink.LOG.info("The qqq-craft launcher keeps this instance up to date; nothing to synchronize");
                phase = Phase.PASSED;
                return;
            }
            Files.createDirectories(layout.dataDir);
            if (Updater.isRunning(layout)) {
                phase = Phase.UPDATER_BUSY;
                return;
            }
            consumeUpdaterResult();
            if (Files.exists(layout.planFile) || Files.exists(layout.journalFile)) {
                state = loadStateSafely();
                escapeAllowed = attemptsFor(state.packSha256Pending()) >= QqqLink.MAX_ATTEMPTS_BEFORE_ESCAPE;
                phase = Phase.PENDING_INSTALL;
                return;
            }
            Files.deleteIfExists(layout.managedNextFile); // left over from a failed installation
            state = loadStateSafely();
            local = new LocalFiles(layout, state);

            QqqLink.LOG.info("Checking {}", QqqLink.PACK_URL);
            boolean fresh = downloader.fetchPack(QqqLink.PACK_URL, layout.packCache, layout.packEtag);
            PackIndex pack;
            try {
                pack = MrpackReader.read(layout.packCache, layout.gameDir);
            } catch (IOException e) {
                Downloader.invalidate(layout.packEtag);
                Files.deleteIfExists(layout.packCache);
                throw e;
            }
            QqqLink.LOG.info("Pack '{}' {} ({} files{}), Minecraft {}", pack.name(), pack.versionId(), pack.files().size(),
                    fresh ? ", downloaded" : ", unchanged", pack.minecraftVersion());
            compatibilityWarning = compatibility(pack);

            ChangeReport r = new Differ(local, state).diff(pack);
            local.pruneCache();
            report = r;
            newConflictsFound = false;
            if (!r.hasChanges()) {
                Stager stager = new Stager(layout, state, local, downloader, layout.packCache);
                Stager.Outcome outcome = stager.stage(r, new StagingProgress(), () -> false);
                if (!(outcome instanceof Stager.AppliedWithoutRestart)) throw new IllegalStateException("Unexpected " + outcome);
                state = ManagedState.load(layout.managedFile);
                QqqLink.LOG.info("Instance is synchronized with {} {}", pack.name(), pack.versionId());
                phase = Phase.PASSED;
                return;
            }
            state.save(layout.managedFile); // hash cache
            escapeAllowed = attemptsFor(pack.archiveSha256()) >= QqqLink.MAX_ATTEMPTS_BEFORE_ESCAPE;
            QqqLink.LOG.info("{} change(s) to review", r.changes.size());
            phase = Phase.REVIEW;
        } catch (Exception e) {
            QqqLink.LOG.error("Modpack check failed", e);
            if (quiet) {
                phase = Phase.PASSED;
                return;
            }
            error = describe(e);
            phase = Phase.CHECK_FAILED;
        }
    }

    private ManagedState loadStateSafely() throws IOException {
        try {
            return ManagedState.load(layout.managedFile);
        } catch (IOException e) {
            Path broken = layout.managedFile.resolveSibling("managed.corrupt.json");
            Files.move(layout.managedFile, broken, StandardCopyOption.REPLACE_EXISTING);
            QqqLink.LOG.error("Ownership manifest was corrupted and has been moved to {}; starting fresh", broken, e);
            return new ManagedState();
        }
    }

    private void consumeUpdaterResult() {
        try {
            if (Files.exists(layout.resultFile)) {
                previousResult = Installer.readResult(layout.resultFile);
                showPreviousResult = true;
                Files.move(layout.resultFile, layout.lastResultFile, StandardCopyOption.REPLACE_EXISTING);
                QqqLink.LOG.info("Previous installation: {} — {}", previousResult.status(), previousResult.message());
            }
        } catch (IOException e) {
            QqqLink.LOG.warn("Could not read the updater result", e);
        }
    }

    private int attemptsFor(String packSha) {
        return packSha == null || state == null ? 0 : state.attempts.getOrDefault(packSha, 0);
    }

    // ---------------------------------------------------------------- player actions

    /** SYNCHRONIZE: stage everything for the current report. */
    public void confirm() {
        ChangeReport r = report;
        if (phase != Phase.REVIEW || r == null) return;
        cancelRequested = false;
        StagingProgress p = new StagingProgress();
        progress = p;
        phase = Phase.STAGING;
        runAsync("QQQ-LINK staging", () -> {
            try {
                Stager stager = new Stager(layout, state, local, downloader, layout.packCache);
                Stager.Outcome outcome = stager.stage(r, p, () -> cancelRequested);
                if (outcome instanceof Stager.NeedsReview review) {
                    mergeConflicts(r, review.conflicts());
                    newConflictsFound = true;
                    phase = Phase.REVIEW;
                } else if (outcome instanceof Stager.AppliedWithoutRestart) {
                    state = ManagedState.load(layout.managedFile);
                    phase = Phase.PASSED;
                } else if (outcome instanceof Stager.Ready ready && !needsRestart(ready.plan())) {
                    applyInGame(ready.plan(), p);
                } else {
                    state.attempts.merge(r.pack.archiveSha256(), 1, Integer::sum);
                    state.pendingPackSha256 = r.pack.archiveSha256();
                    state.save(layout.managedFile);
                    // the plan's managed.next.json does not carry the counter forward: keep it there too
                    phase = Phase.READY_TO_RESTART;
                }
            } catch (Downloader.CancelledException e) {
                QqqLink.LOG.info("Synchronization cancelled");
            } catch (Exception e) {
                QqqLink.LOG.error("Synchronization failed", e);
                error = describe(e);
                p.message(error);
                phase = Phase.STAGE_FAILED;
            }
        });
    }

    /**
     * Only mod jars are held open by the running game. A plan that touches nothing in {@code mods/}
     * (configs, resource and shader packs, options) is applied right away, without a restart.
     */
    public static boolean needsRestart(Plan plan) {
        for (Plan.Op op : plan.ops) {
            String dest = op.dest().toLowerCase(java.util.Locale.ROOT);
            // The running game keeps its options in memory and would write them over the new options.txt.
            if (dest.startsWith("mods/") || dest.equals(OptionsMerge.FILE)) return true;
        }
        return false;
    }

    private void applyInGame(Plan plan, StagingProgress p) throws IOException {
        QqqLink.LOG.info("No mod jars change: applying {} operation(s) without a restart", plan.ops.size());
        p.phase(Stager.Phase.PLANNING);
        Installer.Result result = new Installer(layout, (message, done, total) -> QqqLink.LOG.debug(message)).run();
        Files.move(layout.resultFile, layout.lastResultFile, StandardCopyOption.REPLACE_EXISTING);
        QqqLink.LOG.info("In-game installation: {} — {}", result.status(), result.message());
        if (result.status() != Installer.Status.SUCCESS) {
            // A clean rollback leaves no journal: drop the prepared manifest so the next check starts fresh.
            if (!Files.exists(layout.journalFile)) Files.deleteIfExists(layout.managedNextFile);
            throw new IOException(result.message());
        }
        state = ManagedState.load(layout.managedFile);
        resourcePacksChanged = plan.ops.stream().anyMatch(op -> op.dest().startsWith("resourcepacks/"));
        appliedInGame = result;
        phase = Phase.PASSED;
    }

    private static void mergeConflicts(ChangeReport r, List<Change> conflicts) {
        for (Change conflict : conflicts) {
            r.changes.removeIf(c -> !c.isConflict() && c.path.equals(conflict.path)
                    || c.kind == Change.Kind.CONFLICT_EXTRA && c.path.equals(conflict.oldPath)); // the duplicate decision replaces it
            r.changes.add(conflict);
        }
    }

    /** Back from a failed staging run to the review list. */
    public void backToReview() {
        if (phase == Phase.STAGE_FAILED && report != null) phase = Phase.REVIEW;
    }

    public void requestCancel() { cancelRequested = true; }

    /** The player continues without synchronizing (offline, or after repeated failures). */
    public void continueWithoutSync() {
        QqqLink.LOG.warn("Continuing without synchronizing the modpack");
        playingUnsynced = true;
        if (phase == Phase.PENDING_INSTALL && !Files.exists(layout.journalFile)) {
            try {
                // Discard the unapplied plan; the next launch compares and offers it again.
                Files.deleteIfExists(layout.planFile);
                Files.deleteIfExists(layout.managedNextFile);
            } catch (IOException e) {
                QqqLink.LOG.warn("Could not discard the pending plan", e);
            }
        }
        phase = Phase.PASSED;
    }

    /** Starts the updater for the plan on disk. The caller closes the game afterwards. */
    public void launchUpdater() throws IOException {
        if (phase == Phase.PENDING_INSTALL && state != null) {
            String key = state.packSha256Pending();
            if (key != null) {
                state.attempts.merge(key, 1, Integer::sum);
                state.save(layout.managedFile);
            }
        }
        UpdaterLauncher.launch(layout, modOrigin());
    }

    public void dismissPreviousResult() { showPreviousResult = false; }

    // ---------------------------------------------------------------- queries

    public Phase phase() { return phase; }

    public boolean isPassed() { return phase == Phase.PASSED; }

    public String error() { return error; }

    public ChangeReport report() { return report; }

    public StagingProgress progress() { return progress; }

    public Installer.Result previousResult() { return showPreviousResult ? previousResult : null; }

    public Installer.Result lastResultAnyway() { return previousResult; }

    /** The result of changes applied during this session without a restart, or null. */
    public Installer.Result appliedInGame() { return appliedInGame; }

    /** True once after in-game changes touched resource packs (the caller reloads resources). */
    public boolean takeResourcePacksChanged() {
        boolean b = resourcePacksChanged;
        resourcePacksChanged = false;
        return b;
    }

    public boolean escapeAllowed() { return escapeAllowed; }

    public boolean newConflictsFound() { return newConflictsFound; }

    public String compatibilityWarning() { return compatibilityWarning; }

    public String installedPackVersion() { return state == null ? null : state.packVersion; }

    public Layout layout() { return layout; }

    // ---------------------------------------------------------------- helpers

    private static String compatibility(PackIndex pack) {
        List<String> warnings = new ArrayList<>();
        Optional<ModContainer> mc = FabricLoader.getInstance().getModContainer("minecraft");
        if (mc.isPresent() && !mc.get().getMetadata().getVersion().getFriendlyString().equals(pack.minecraftVersion())) {
            warnings.add("This instance runs Minecraft " + mc.get().getMetadata().getVersion().getFriendlyString()
                    + ", the pack is made for " + pack.minecraftVersion() + ".");
        }
        String wanted = pack.fabricLoaderVersion();
        Optional<ModContainer> loader = FabricLoader.getInstance().getModContainer("fabricloader");
        if (wanted != null && loader.isPresent()) {
            try {
                Version have = loader.get().getMetadata().getVersion();
                if (have.compareTo(SemanticVersion.parse(wanted)) < 0) {
                    warnings.add("Fabric Loader " + have.getFriendlyString() + " is older than the pack's " + wanted
                            + ". Update Fabric Loader in your launcher.");
                }
            } catch (Exception ignored) {
                // unparsable version: nothing to compare
            }
        }
        return warnings.isEmpty() ? null : String.join(" ", warnings);
    }

    private static List<Path> modOrigin() {
        ModContainer self = FabricLoader.getInstance().getModContainer(QqqLink.MOD_ID).orElseThrow();
        try {
            return self.getOrigin().getPaths();
        } catch (Throwable t) {
            return self.getRootPaths();
        }
    }

    private static String modVersion() {
        return FabricLoader.getInstance().getModContainer(QqqLink.MOD_ID)
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
    }

    static String describe(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }

    private static void runAsync(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }
}
