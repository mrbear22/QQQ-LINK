package com.qqqlink.sync;

import com.qqqlink.QqqLink;
import com.qqqlink.updater.Layout;
import com.qqqlink.updater.Updater;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Starts the updater as a separate, detached Java process running from a copy of the QQQ-LINK jar
 * (so the jar in mods/ is not held open and can itself be updated by the pack).
 */
final class UpdaterLauncher {
    private UpdaterLauncher() {}

    static void launch(Layout layout, List<Path> origin) throws IOException {
        Files.createDirectories(layout.updaterDir);
        String classpath;
        if (origin.size() == 1 && Files.isRegularFile(origin.get(0))) {
            Path copy = layout.updaterDir.resolve("qqq-link-updater.jar");
            Files.copy(origin.get(0), copy, StandardCopyOption.REPLACE_EXISTING);
            classpath = copy.toString();
        } else {
            // Development environment: classes directories.
            List<String> parts = new ArrayList<>();
            for (Path p : origin) parts.add(p.toAbsolutePath().toString());
            classpath = String.join(File.pathSeparator, parts);
        }
        List<String> command = new ArrayList<>();
        command.add(javaExecutable());
        command.add("-Xmx256m");
        command.add("-Dfile.encoding=UTF-8");
        command.add("-cp");
        command.add(classpath);
        command.add(Updater.class.getName());
        command.add(layout.gameDir.toString());
        command.add(Long.toString(ProcessHandle.current().pid()));
        QqqLink.LOG.info("Starting updater: {}", command);
        ProcessBuilder pb = new ProcessBuilder(command)
                .directory(layout.gameDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(layout.logsDir.resolve("updater-launch.log").toFile()));
        Files.createDirectories(layout.logsDir);
        pb.environment().remove("_JAVA_OPTIONS");
        pb.start();
    }

    /** The Java runtime the game itself runs on; javaw on Windows so no console window appears. */
    static String javaExecutable() {
        String current = ProcessHandle.current().info().command().orElse(null);
        Path java = current != null ? Path.of(current) : Path.of(System.getProperty("java.home"), "bin", "java");
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        if (windows) {
            Path javaw = java.resolveSibling("javaw.exe");
            if (Files.isRegularFile(javaw)) return javaw.toString();
            Path fallback = Path.of(System.getProperty("java.home"), "bin", "javaw.exe");
            if (Files.isRegularFile(fallback)) return fallback.toString();
        }
        if (Files.isRegularFile(java)) return java.toString();
        return Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java").toString();
    }
}
