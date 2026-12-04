package com.qqqlink.core;

import com.qqqlink.updater.Hashes;
import com.qqqlink.updater.Layout;
import com.qqqlink.updater.Plan;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Turns a confirmed {@link ChangeReport} into a ready-to-apply installation: downloads and
 * verifies every needed file into the staging directory, checks the result for duplicate mods,
 * and writes the plan plus the next ownership manifest. Nothing in the instance itself changes here.
 */
public final class Stager {
    public enum Phase { DOWNLOADING, EXTRACTING, CHECKING, PLANNING }

    public interface Listener {
        void phase(Phase phase);

        void totals(int files, long bytes);

        void fileStarted(String path, long size);

        /** Bytes of {@code path} received (negative when a failed attempt is discarded). */
        void fileProgress(String path, long delta);

        void fileFinished(String path);
    }

    public sealed interface Outcome permits Ready, NeedsReview, AppliedWithoutRestart {}

    /** The plan is written; the updater has to apply it after the game exits. */
    public record Ready(Plan plan) implements Outcome {}

    /** Staging found duplicate mods the player has not decided on yet. */
    public record NeedsReview(List<Change> conflicts) implements Outcome {}

    /** Only bookkeeping was needed (adopted files, kept conflicts); the manifest is already saved. */
    public record AppliedWithoutRestart() implements Outcome {}

    public static final int PARALLEL_DOWNLOADS = 4;

    private final Layout layout;
    private final ManagedState state;
    private final LocalFiles local;
    private final Downloader downloader;
    private final Path packArchive;

    public Stager(Layout layout, ManagedState state, LocalFiles local, Downloader downloader, Path packArchive) {
        this.layout = layout;
        this.state = state;
        this.local = local;
        this.downloader = downloader;
        this.packArchive = packArchive;
    }

    public static String stagedName(PackFile f) { return f.sha512().substring(0, 48); }

    public Outcome stage(ChangeReport report, Listener listener, BooleanSupplier cancelled) throws IOException {
        Path filesDir = layout.stagingDir;
        Files.createDirectories(filesDir);

        List<PackFile> needed = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Change c : report.changes) {
            if (c.installsTarget() && !c.target.sha512().equals(local.sha512(c.path)) && seen.add(c.target.sha512())) {
                needed.add(c.target);
            }
        }
        List<PackFile> downloads = needed.stream().filter(f -> f.source() == PackFile.Source.DOWNLOAD).toList();
        List<PackFile> overrides = needed.stream().filter(f -> f.source() == PackFile.Source.OVERRIDE).toList();
        List<PackFile> generated = needed.stream().filter(f -> f.source() == PackFile.Source.GENERATED).toList();

        listener.totals(needed.size(), needed.stream().mapToLong(PackFile::size).sum());
        listener.phase(Phase.DOWNLOADING);
        downloadAll(downloads, listener, cancelled);

        listener.phase(Phase.EXTRACTING);
        extractOverrides(overrides, listener, cancelled);
        writeGenerated(generated, listener);

        listener.phase(Phase.CHECKING);
        List<Change> duplicates = findDuplicates(report);
        if (!duplicates.isEmpty()) return new NeedsReview(duplicates);

        listener.phase(Phase.PLANNING);
        List<Plan.Op> ops = new ArrayList<>();
        Set<String> dests = new HashSet<>();
        for (Change c : report.changes) {
            if (c.installsTarget() && !c.target.sha512().equals(local.sha512(c.path))) {
                addOp(ops, dests, new Plan.Install(c.target.sha512(), stagedName(c.target), c.path));
            }
            if (c.removesOldPath()) addOp(ops, dests, new Plan.Remove(c.oldPath));
            if (c.kind == Change.Kind.REMOVE) addOp(ops, dests, new Plan.Remove(c.path));
        }
        ManagedState next = nextState(report);
        if (ops.isEmpty()) {
            next.save(layout.managedFile);
            return new AppliedWithoutRestart();
        }
        next.save(layout.managedNextFile);
        Plan plan = new Plan(report.pack.name(), report.pack.versionId(), ops);
        plan.write(layout.planFile);
        return new Ready(plan);
    }

    private static void addOp(List<Plan.Op> ops, Set<String> dests, Plan.Op op) {
        if (!dests.add(op.dest().toLowerCase(Locale.ROOT))) throw new IllegalStateException("Two changes target " + op.dest());
        ops.add(op);
    }

    private void downloadAll(List<PackFile> files, Listener listener, BooleanSupplier cancelled) throws IOException {
        AtomicBoolean failed = new AtomicBoolean();
        BooleanSupplier stop = () -> failed.get() || cancelled.getAsBoolean();
        ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_DOWNLOADS, r -> {
            Thread t = new Thread(r, "QQQ-LINK download");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (PackFile f : files) {
                futures.add(pool.submit(() -> {
                    if (stop.getAsBoolean()) return null;
                    Path dest = layout.staged(stagedName(f));
                    listener.fileStarted(f.path(), f.size());
                    if (isStaged(dest, f)) {
                        listener.fileProgress(f.path(), f.size());
                    } else {
                        try {
                            downloader.download(f, dest, d -> listener.fileProgress(f.path(), d), stop);
                        } catch (IOException | RuntimeException e) {
                            failed.set(true);
                            throw e;
                        }
                    }
                    listener.fileFinished(f.path());
                    return null;
                }));
            }
            IOException first = null;
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (java.util.concurrent.ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (first == null || (first instanceof Downloader.CancelledException && !(cause instanceof Downloader.CancelledException))) {
                        first = cause instanceof IOException io ? io : new IOException(cause);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new Downloader.CancelledException();
                }
            }
            if (first != null) throw first;
            if (cancelled.getAsBoolean()) throw new Downloader.CancelledException();
        } finally {
            pool.shutdownNow();
        }
    }

    /** A file staged by an earlier, interrupted run is reused only if it still verifies. */
    private static boolean isStaged(Path dest, PackFile f) {
        try {
            return Files.isRegularFile(dest) && Files.size(dest) == f.size() && Hashes.sha512(dest).equals(f.sha512());
        } catch (IOException e) {
            return false;
        }
    }

    private void extractOverrides(List<PackFile> files, Listener listener, BooleanSupplier cancelled) throws IOException {
        if (files.isEmpty()) return;
        try (ZipFile zip = new ZipFile(packArchive.toFile(), java.nio.charset.StandardCharsets.UTF_8)) {
            for (PackFile f : files) {
                if (cancelled.getAsBoolean()) throw new Downloader.CancelledException();
                listener.fileStarted(f.path(), f.size());
                Path dest = layout.staged(stagedName(f));
                if (!isStaged(dest, f)) {
                    ZipEntry entry = zip.getEntry(f.archiveEntry());
                    if (entry == null) throw new IOException("The modpack archive changed while staging (" + f.archiveEntry() + " is missing)");
                    Path part = dest.resolveSibling(dest.getFileName() + ".part");
                    MessageDigest d = Hashes.sha512();
                    try (InputStream in = new MrpackReader.LimitedInputStream(zip.getInputStream(entry), MrpackReader.MAX_ENTRY_BYTES);
                         OutputStream out = Files.newOutputStream(part)) {
                        byte[] buf = new byte[1 << 16];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                            d.update(buf, 0, n);
                        }
                    }
                    if (!Hashes.hex(d.digest()).equals(f.sha512())) {
                        Files.deleteIfExists(part);
                        throw new IOException("Override " + f.path() + " failed verification");
                    }
                    Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING);
                }
                listener.fileProgress(f.path(), f.size());
                listener.fileFinished(f.path());
            }
        }
    }

    private void writeGenerated(List<PackFile> files, Listener listener) throws IOException {
        for (PackFile f : files) {
            listener.fileStarted(f.path(), f.size());
            Path dest = layout.staged(stagedName(f));
            Path part = dest.resolveSibling(dest.getFileName() + ".part");
            Files.write(part, f.content());
            Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING);
            listener.fileProgress(f.path(), f.size());
            listener.fileFinished(f.path());
        }
    }

    /**
     * Exact duplicate check with real mod ids: after the plan, no two jars in mods/ may provide the
     * same mod. Jars the pack installs win only if the player agrees.
     */
    List<Change> findDuplicates(ChangeReport report) throws IOException {
        Map<String, String> targetIdToPath = new HashMap<>();
        Map<String, PackFile> targetByPath = new HashMap<>();
        Set<String> notInstalled = new HashSet<>();
        Set<String> leaving = new HashSet<>();
        Set<String> resolvedOld = new HashSet<>();
        for (Change c : report.changes) {
            if (c.target != null && !c.installsTarget()) notInstalled.add(c.path);
            if (c.removesOldPath()) leaving.add(c.oldPath);
            if (c.oldPath != null && (c.kind != Change.Kind.CONFLICT_EXTRA || c.removesOldPath())) resolvedOld.add(c.oldPath);
            if (c.kind == Change.Kind.REMOVE) leaving.add(c.path);
        }
        for (PackFile t : report.pack.all()) {
            if (!t.isModJar() || notInstalled.contains(t.path())) continue;
            Path jar = local.exists(t.path()) && t.sha512().equals(local.sha512(t.path())) ? layout.game(t.path()) : layout.staged(stagedName(t));
            ModMeta meta = Files.exists(jar) ? ModMeta.read(jar) : null;
            if (meta == null) continue;
            for (String id : meta.allIds()) targetIdToPath.putIfAbsent(id, t.path());
            targetByPath.put(t.path(), t);
        }
        List<Change> found = new ArrayList<>();
        Map<String, String> already = new LinkedHashMap<>();
        Path mods = layout.game("mods");
        if (!Files.isDirectory(mods)) return found;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(mods)) {
            for (Path f : stream) {
                String name = f.getFileName().toString();
                if (!Files.isRegularFile(f) || !name.toLowerCase(Locale.ROOT).endsWith(".jar")) continue;
                String rel = "mods/" + name;
                if (report.pack.files().containsKey(rel) || leaving.contains(rel) || resolvedOld.contains(rel)) continue;
                ModMeta meta = local.modMeta(rel);
                if (meta == null) continue;
                for (String id : meta.allIds()) {
                    String targetPath = targetIdToPath.get(id);
                    if (targetPath == null || already.containsKey(rel)) continue;
                    already.put(rel, targetPath);
                    PackFile t = targetByPath.get(targetPath);
                    ModMeta.NameGuess guess = ModMeta.guessFromFileName(t.fileName());
                    found.add(new Change(Change.Category.CONFLICT, Change.Kind.CONFLICT_DUPLICATE, targetPath, rel, t,
                            meta.name(), meta.version(), guess.version()));
                }
            }
        }
        return found;
    }

    ManagedState nextState(ChangeReport report) throws IOException {
        ManagedState next = state.copy();
        next.packName = report.pack.name();
        next.packVersion = report.pack.versionId();
        next.packSha256 = report.pack.archiveSha256();
        next.syncedAt = Instant.now().toString();
        next.attempts.clear();
        next.pendingPackSha256 = null;
        report.adopted.forEach((path, entry) -> {
            ManagedState.Entry previous = next.files.get(path);
            if (previous != null && entry.sha512.equals(previous.sha512) && entry.modId == null) {
                entry.modId = previous.modId;
                entry.name = previous.name;
                entry.version = previous.version;
            }
            if (entry.modId == null && PackFile.isModJar(path)) fillMeta(entry, layout.game(path));
            next.files.put(path, entry);
        });
        for (Change c : report.changes) {
            if (c.installsTarget()) {
                ManagedState.Entry e = new ManagedState.Entry(c.target.sha512(), c.target.size());
                e.project = c.target.projectId();
                if (c.target.isModJar()) {
                    Path staged = layout.staged(stagedName(c.target));
                    fillMeta(e, Files.exists(staged) ? staged : layout.game(c.path));
                }
                next.files.put(c.path, e);
                next.decisions.remove(c.path);
                next.hashCache.remove(c.path);
            } else if (c.isConflict() && c.resolution == Change.Resolution.KEEP) {
                // A kept mod the server refuses is not asked about again until the jar changes.
                String kept = c.kind == Change.Kind.CONFLICT_EXTRA ? local.sha512(c.path) : c.target.sha512();
                next.decisions.put(c.path, new ManagedState.Decision(kept));
            }
            if (c.removesOldPath()) {
                next.files.remove(c.oldPath);
                next.hashCache.remove(c.oldPath);
            }
            if (c.kind == Change.Kind.REMOVE || c.kind == Change.Kind.RELEASE) {
                next.files.remove(c.path);
                if (c.kind == Change.Kind.REMOVE) next.hashCache.remove(c.path);
            }
        }
        report.forgotten.forEach(next.files::remove);
        next.decisions.keySet().removeIf(p -> !report.pack.files().containsKey(p) && !(PackFile.isModJar(p) && local.exists(p)));
        return next;
    }

    private static void fillMeta(ManagedState.Entry e, Path jar) {
        ModMeta meta = ModMeta.read(jar);
        if (meta != null) {
            e.modId = meta.id();
            e.name = meta.name();
            e.version = meta.version();
        }
    }
}
