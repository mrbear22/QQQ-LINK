package com.qqqlink.updater;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Entry point of the lightweight updater process that QQQ-LINK starts just before Minecraft closes.
 * It runs from a copy of the QQQ-LINK jar, waits for the game process to exit (so no mod jar is
 * open any more), applies the plan, and reports the result in {@code .qqq-link/result.properties}.
 *
 * <p>Usage: {@code java -cp qqq-link-updater.jar com.qqqlink.updater.Updater <gameDir> [waitPid]}
 */
public final class Updater {
    private Updater() {}

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("Usage: Updater <gameDir> [waitPid]");
            System.exit(2);
        }
        Layout layout = new Layout(Path.of(args[0]));
        long waitPid = args.length > 1 ? Long.parseLong(args[1]) : -1;
        redirectOutput(layout);
        System.out.println("=== QQQ-LINK updater started " + LocalDateTime.now() + " for " + layout.gameDir);

        UpdaterWindow window = UpdaterWindow.open();
        int exitCode;
        try (FileChannel lockChannel = FileChannel.open(layout.lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            FileLock lock = tryLock(lockChannel);
            if (lock == null) {
                System.out.println("Another updater is already running; exiting");
                window.close();
                System.exit(0);
                return;
            }
            window.status("Waiting for Minecraft to close…", -1);
            waitForExit(waitPid);
            Installer installer = new Installer(layout, (message, done, total) ->
                    window.status(message, total <= 0 ? -1 : (int) (100L * done / total)));
            Installer.Result result = installer.run();
            System.out.println("Result: " + result);
            exitCode = result.status() == Installer.Status.FAILED ? 1 : 0;
            window.finish(result);
            lock.release();
        } catch (Exception e) {
            e.printStackTrace();
            window.finish(new Installer.Result(Installer.Status.FAILED, Installer.describe(e), "", 0, 0, ""));
            exitCode = 1;
        }
        window.awaitClosed();
        System.exit(exitCode);
    }

    /** True when an updater process currently holds the lock (used by the game before touching state). */
    public static boolean isRunning(Layout layout) {
        if (!Files.exists(layout.lockFile)) return false;
        try (FileChannel ch = FileChannel.open(layout.lockFile, StandardOpenOption.WRITE)) {
            FileLock lock = tryLock(ch);
            if (lock == null) return true;
            lock.release();
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    private static FileLock tryLock(FileChannel channel) throws IOException {
        try {
            return channel.tryLock();
        } catch (OverlappingFileLockException e) {
            return null;
        }
    }

    private static void waitForExit(long pid) {
        if (pid <= 0) return;
        Optional<ProcessHandle> handle = ProcessHandle.of(pid);
        if (handle.isEmpty()) return;
        try {
            handle.get().onExit().get(15, TimeUnit.MINUTES);
            // Give the OS a moment to release file handles of the exited process.
            Thread.sleep(750);
        } catch (Exception e) {
            System.out.println("Stopped waiting for Minecraft (" + e + "); continuing, locked files are retried");
        }
    }

    private static void redirectOutput(Layout layout) {
        try {
            Files.createDirectories(layout.logsDir);
            PrintStream out = new PrintStream(Files.newOutputStream(layout.logsDir.resolve("updater.log"),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND), true, StandardCharsets.UTF_8);
            System.setOut(out);
            System.setErr(out);
        } catch (IOException e) {
            // Keep the inherited streams.
        }
    }
}
