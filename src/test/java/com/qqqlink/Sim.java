package com.qqqlink;

import com.qqqlink.core.ChangeReport;
import com.qqqlink.core.Differ;
import com.qqqlink.core.Downloader;
import com.qqqlink.core.LocalFiles;
import com.qqqlink.core.ManagedState;
import com.qqqlink.core.MrpackReader;
import com.qqqlink.core.PackIndex;
import com.qqqlink.core.Stager;
import com.qqqlink.sync.StagingProgress;
import com.qqqlink.updater.Installer;
import com.qqqlink.updater.Layout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * Simulates the game's side (check, review, staging) and the updater process against a real
 * directory, exactly as SyncController and Updater do, minus Minecraft and the network.
 */
final class Sim {
    final Path game;
    final Layout layout;
    final TestPack.Cdn cdn = new TestPack.Cdn();
    final Downloader downloader;
    ManagedState state;
    LocalFiles local;
    ChangeReport report;

    Sim(Path game) {
        this.game = game;
        this.layout = new Layout(game);
        this.downloader = new Downloader(cdn, "QQQ-LINK-test").retryDelay(1);
    }

    ChangeReport check(TestPack pack) throws IOException {
        pack.write(layout.packCache);
        PackIndex index = MrpackReader.read(layout.packCache, layout.gameDir);
        Files.deleteIfExists(layout.managedNextFile);
        state = ManagedState.load(layout.managedFile);
        local = new LocalFiles(layout, state);
        report = new Differ(local, state).diff(index);
        return report;
    }

    Stager.Outcome stage() throws IOException {
        return new Stager(layout, state, local, downloader, layout.packCache).stage(report, new StagingProgress(), () -> false);
    }

    Installer.Result install() {
        return new Installer(layout, Installer.Listener.NONE).run();
    }

    /** Full cycle; asserts that the instance is synchronized afterwards. */
    void sync(TestPack pack) throws IOException {
        check(pack);
        Stager.Outcome outcome = stage();
        if (outcome instanceof Stager.Ready) {
            Installer.Result r = install();
            assertEquals(Installer.Status.SUCCESS, r.status(), r.message());
        } else {
            assertInstanceOf(Stager.AppliedWithoutRestart.class, outcome);
        }
        assertEquals(0, check(pack).changes.size(), () -> "still out of sync: " + report.changes);
    }

    void write(String path, String content) throws IOException {
        write(path, content.getBytes(StandardCharsets.UTF_8));
    }

    void write(String path, byte[] content) throws IOException {
        Path p = layout.game(path);
        Files.createDirectories(p.getParent());
        Files.write(p, content);
    }

    String read(String path) throws IOException {
        return Files.readString(layout.game(path), StandardCharsets.UTF_8);
    }

    byte[] bytes(String path) throws IOException {
        return Files.readAllBytes(layout.game(path));
    }

    boolean exists(String path) {
        return Files.exists(layout.game(path));
    }
}
