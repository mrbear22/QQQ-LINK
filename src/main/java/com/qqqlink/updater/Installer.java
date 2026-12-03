package com.qqqlink.updater;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * Applies a {@link Plan} while Minecraft is not running.
 *
 * <p>Every file operation is a rename inside the instance directory and is written to a journal
 * (and flushed to disk) before it happens. A failure rolls every journaled operation back; an
 * interrupted run (crash, power loss) is rolled back by the next run. Once all files are in place
 * a COMMIT line is journaled, after which the remaining bookkeeping is idempotent and the change is
 * never rolled back.
 */
public final class Installer {
    public enum Status { SUCCESS, FAILED, NOTHING_TO_DO }

    public record Result(Status status, String message, String packVersion, long installed, long removed, String backupDir) {
        public static Result nothing(String message) { return new Result(Status.NOTHING_TO_DO, message, "", 0, 0, ""); }
    }

    public interface Listener {
        void progress(String message, int done, int total);

        Listener NONE = (m, d, t) -> {};
    }

    /** Replaceable for tests: how long to keep retrying a move that fails because a file is locked. */
    long lockRetryMillis = 30_000;

    private final Layout layout;
    private final Listener listener;
    private final List<String> log = new ArrayList<>();

    public Installer(Layout layout, Listener listener) {
        this.layout = layout;
        this.listener = listener;
    }

    public List<String> log() { return log; }

    /** Finishes or rolls back an interrupted run, then applies the pending plan if there is one. */
    public Result run() {
        try {
            String recovery = recoverInterrupted();
            if (!Files.exists(layout.planFile)) {
                if (recovery != null) {
                    Result r = new Result(Status.FAILED, recovery, "", 0, 0, "");
                    writeResult(r);
                    return r;
                }
                return Result.nothing("No pending plan");
            }
            Result r = apply(Plan.read(layout.planFile, layout));
            writeResult(r);
            return r;
        } catch (Exception e) {
            Result r = new Result(Status.FAILED, describe(e), "", 0, 0, "");
            info("FAILED: " + r.message());
            try {
                // A plan that cannot even be read must not be retried forever.
                if (!Files.exists(layout.journalFile)) Files.deleteIfExists(layout.planFile);
                writeResult(r);
            } catch (IOException ignored) {
                // Nothing more we can do; the log has the details.
            }
            return r;
        }
    }

    /**
     * Handles a journal left behind by an interrupted run. Returns null when nothing needed doing
     * or the interrupted run had committed, otherwise a message describing the rollback.
     */
    String recoverInterrupted() throws IOException {
        if (!Files.exists(layout.journalFile)) return null;
        List<String> lines = Files.readAllLines(layout.journalFile, StandardCharsets.UTF_8);
        if (lines.contains("COMMIT")) {
            info("Previous run committed; finishing bookkeeping");
            finishCommit(null);
            return null;
        }
        info("Previous run was interrupted; rolling back");
        List<String> errors = rollback(lines);
        if (!errors.isEmpty()) {
            throw new IOException("Rollback of an interrupted installation is incomplete: " + String.join("; ", errors)
                    + ". Backups are kept in " + layout.backupsDir);
        }
        Files.deleteIfExists(layout.journalFile);
        return "A previous installation was interrupted and has been rolled back";
    }

    Result apply(Plan plan) throws IOException {
        List<Plan.Install> installs = new ArrayList<>();
        List<String> displaced = new ArrayList<>();
        for (Plan.Op op : plan.ops) {
            if (op instanceof Plan.Install i) installs.add(i);
            displaced.add(op.dest());
        }
        int total = installs.size() + displaced.size();
        int done = 0;

        // Identical files share one staged copy: every use but the last one copies it.
        java.util.Map<String, Integer> usesLeft = new java.util.HashMap<>();
        for (Plan.Install i : installs) usesLeft.merge(i.stagedName(), 1, Integer::sum);

        // 1. Verify every staged file before touching the instance.
        for (Plan.Install i : installs) {
            Path staged = layout.staged(i.stagedName());
            listener.progress("Verifying " + i.dest(), done, total);
            if (!Files.isRegularFile(staged)) throw new IOException("Staged file for " + i.dest() + " is missing");
            String actual = Hashes.sha512(staged);
            if (!actual.equals(i.sha512())) throw new IOException("Staged file for " + i.dest() + " failed SHA-512 verification");
        }

        String backupSet = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        Path backupRoot = layout.backupsDir.resolve(backupSet);
        Files.createDirectories(layout.dataDir);
        long removed = 0;
        try (FileChannel journal = FileChannel.open(layout.journalFile, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            journal(journal, "JOURNAL\t1\t" + backupSet);
            try {
                // 2. Move every file that will be replaced or removed into the backup set.
                for (String dest : displaced) {
                    Path target = layout.game(dest);
                    if (Files.isDirectory(target)) throw new IOException(dest + " is a directory, refusing to replace it");
                    if (!Files.exists(target)) continue;
                    listener.progress("Backing up " + dest, done++, total);
                    journal(journal, "BACKUP\t" + dest + "\t" + backupSet + "/" + dest);
                    Path backup = layout.backupsDir.resolve(backupSet + "/" + dest).normalize();
                    Files.createDirectories(backup.getParent());
                    move(target, backup);
                    if (plan.ops.stream().anyMatch(o -> o instanceof Plan.Remove r && r.dest().equals(dest))) removed++;
                }
                // 3. Move the verified files into place.
                for (Plan.Install i : installs) {
                    listener.progress("Installing " + i.dest(), done++, total);
                    Path target = layout.game(i.dest());
                    boolean shared = usesLeft.merge(i.stagedName(), -1, Integer::sum) > 0;
                    if (shared) {
                        journal(journal, "COPY\t" + i.dest() + "\t" + i.stagedName());
                        Files.createDirectories(target.getParent());
                        Files.copy(layout.staged(i.stagedName()), target);
                    } else {
                        journal(journal, "PLACE\t" + i.dest() + "\t" + i.stagedName());
                        Files.createDirectories(target.getParent());
                        move(layout.staged(i.stagedName()), target);
                    }
                }
                journal(journal, "COMMIT");
            } catch (IOException | RuntimeException e) {
                info("Apply failed: " + describe(e) + "; rolling back");
                journal.close();
                List<String> errors = rollback(Files.readAllLines(layout.journalFile, StandardCharsets.UTF_8));
                if (errors.isEmpty()) {
                    Files.deleteIfExists(layout.journalFile);
                    Files.deleteIfExists(layout.planFile);
                    return new Result(Status.FAILED, describe(e) + " (all changes were rolled back)", plan.packVersion, 0, 0,
                            backupRoot.toString());
                }
                return new Result(Status.FAILED, describe(e) + "; rollback incomplete: " + String.join("; ", errors)
                        + ". Backups are kept in " + backupRoot, plan.packVersion, 0, 0, backupRoot.toString());
            }
        }
        listener.progress("Finishing", total, total);
        Result result = new Result(Status.SUCCESS, "Installed " + installs.size() + " file(s), removed " + removed,
                plan.packVersion, installs.size(), removed, Files.exists(backupRoot) ? backupRoot.toString() : "");
        finishCommit(result);
        return result;
    }

    /** Idempotent post-commit bookkeeping. */
    private void finishCommit(Result result) throws IOException {
        if (Files.exists(layout.managedNextFile)) {
            moveReplacing(layout.managedNextFile, layout.managedFile);
        }
        Files.deleteIfExists(layout.planFile);
        if (result != null) writeResult(result);
        else if (!Files.exists(layout.resultFile)) {
            writeResult(new Result(Status.SUCCESS, "Installation completed after an interruption", "", 0, 0, ""));
        }
        Files.deleteIfExists(layout.journalFile);
        deleteTree(layout.stagingDir);
        pruneBackups(3);
    }

    /** Undoes journaled operations in reverse order; returns the problems it could not fix. */
    List<String> rollback(List<String> journalLines) {
        List<String> errors = new ArrayList<>();
        for (int n = journalLines.size() - 1; n >= 0; n--) {
            String[] f = journalLines.get(n).split("\t", -1);
            try {
                switch (f[0]) {
                    case "PLACE" -> {
                        Path dest = layout.game(SafePaths.requireSafe(f[1], layout.gameDir));
                        Path staged = layout.staged(f[2]);
                        if (Files.exists(dest) && !Files.exists(staged)) {
                            Files.createDirectories(staged.getParent());
                            move(dest, staged);
                        }
                    }
                    case "COPY" -> {
                        Files.deleteIfExists(layout.game(SafePaths.requireSafe(f[1], layout.gameDir)));
                    }
                    case "BACKUP" -> {
                        Path dest = layout.game(SafePaths.requireSafe(f[1], layout.gameDir));
                        Path backup = layout.backupsDir.resolve(f[2]).normalize();
                        if (!backup.startsWith(layout.backupsDir)) throw new IOException("bad backup path");
                        if (Files.exists(backup)) {
                            if (Files.exists(dest)) {
                                errors.add(f[1] + " exists and its backup could not be restored");
                            } else {
                                Files.createDirectories(dest.getParent());
                                move(backup, dest);
                            }
                        }
                    }
                    default -> { /* header or unknown */ }
                }
            } catch (Exception e) {
                errors.add(f.length > 1 ? f[1] + ": " + describe(e) : describe(e));
            }
        }
        return errors;
    }

    private void journal(FileChannel journal, String line) throws IOException {
        journal.write(ByteBuffer.wrap((line + "\n").getBytes(StandardCharsets.UTF_8)));
        journal.force(true);
    }

    /** Rename with retries: on Windows a file can stay locked for a moment after its process exits. */
    void move(Path from, Path to) throws IOException {
        long deadline = System.currentTimeMillis() + lockRetryMillis;
        while (true) {
            try {
                try {
                    Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.copy(from, to, StandardCopyOption.COPY_ATTRIBUTES);
                    Files.delete(from);
                }
                return;
            } catch (NoSuchFileException e) {
                throw e;
            } catch (FileSystemException e) {
                if (System.currentTimeMillis() > deadline || Files.exists(to)) throw e;
                info("Waiting for a locked file: " + from.getFileName());
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    private void moveReplacing(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    void writeResult(Result r) throws IOException {
        Properties p = new Properties();
        p.setProperty("status", r.status().name());
        p.setProperty("message", r.message());
        p.setProperty("packVersion", r.packVersion());
        p.setProperty("installed", Long.toString(r.installed()));
        p.setProperty("removed", Long.toString(r.removed()));
        p.setProperty("backupDir", r.backupDir());
        p.setProperty("time", LocalDateTime.now().toString());
        Files.createDirectories(layout.dataDir);
        Path tmp = layout.resultFile.resolveSibling("result.tmp");
        try (OutputStream out = Files.newOutputStream(tmp)) {
            p.store(out, "QQQ-LINK updater result");
        }
        moveReplacing(tmp, layout.resultFile);
    }

    public static Result readResult(Path file) throws IOException {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        }
        Status status;
        try {
            status = Status.valueOf(p.getProperty("status", "FAILED"));
        } catch (IllegalArgumentException e) {
            status = Status.FAILED;
        }
        return new Result(status, p.getProperty("message", ""), p.getProperty("packVersion", ""),
                parseLong(p.getProperty("installed")), parseLong(p.getProperty("removed")), p.getProperty("backupDir", ""));
    }

    private static long parseLong(String s) {
        try {
            return s == null ? 0 : Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void pruneBackups(int keep) {
        if (!Files.isDirectory(layout.backupsDir)) return;
        try (Stream<Path> sets = Files.list(layout.backupsDir)) {
            List<Path> sorted = sets.filter(Files::isDirectory).sorted(Comparator.comparing(Path::getFileName).reversed()).toList();
            for (int i = keep; i < sorted.size(); i++) deleteTree(sorted.get(i));
        } catch (IOException e) {
            info("Could not prune old backups: " + e.getMessage());
        }
    }

    static void deleteTree(Path root) {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // Leftovers are harmless; they are cleaned on the next run.
                }
            });
        } catch (IOException ignored) {
            // Same as above.
        }
    }

    private void info(String message) {
        log.add(message);
        System.out.println("[QQQ-LINK updater] " + message);
    }

    static String describe(Throwable e) {
        String m = e.getMessage();
        String type = e.getClass().getSimpleName();
        return m == null || m.isBlank() ? type : type + ": " + m;
    }
}
