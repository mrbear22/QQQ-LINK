package com.qqqlink;

import com.qqqlink.core.Change;
import com.qqqlink.core.ChangeReport;
import com.qqqlink.core.Downloader;
import com.qqqlink.core.ManagedState;
import com.qqqlink.core.Stager;
import com.qqqlink.updater.Installer;
import com.qqqlink.sync.SyncController;
import com.qqqlink.updater.Plan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** The synchronization scenarios from the specification, end to end on a real directory. */
class SyncScenarioTest {
    @TempDir Path game;

    private static final byte[] SODIUM_1 = TestPack.modJar("sodium", "0.5.0");
    private static final byte[] SODIUM_2 = TestPack.modJar("sodium", "0.6.0");
    private static final byte[] LITHIUM = TestPack.modJar("lithium", "1.0.0");
    private static final byte[] IRIS = TestPack.modJar("iris", "1.8.0");
    private static final byte[] CLIENT_ONLY = TestPack.modJar("zoomify", "2.0");
    private static final byte[] SERVER_ONLY = TestPack.modJar("servercore", "1.0");

    private TestPack v1(Sim sim) {
        return new TestPack("1.0.0")
                .file(sim.cdn, "mods/sodium-fabric-0.5.0.jar", SODIUM_1, "AAAAAAAA", "required")
                .file(sim.cdn, "mods/lithium-fabric-1.0.0.jar", LITHIUM, "BBBBBBBB", "required")
                .file(sim.cdn, "mods/iris-1.8.0.jar", IRIS, "CCCCCCCC", "required")
                .file(sim.cdn, "mods/zoomify-2.0.jar", CLIENT_ONLY, "DDDDDDDD", "required")
                .file(sim.cdn, "mods/servercore-1.0.jar", SERVER_ONLY, "EEEEEEEE", "unsupported")
                .override("config/sodium.json", "{\"quality\":1}")
                .override("config/lithium.properties", "a=1")
                .override("options.txt", "lang:uk_ua")
                .clientOverride("config/client.toml", "client=true");
    }

    /** v2: sodium updated (new file name), iris removed, lithium config changed. */
    private TestPack v2(Sim sim) {
        return new TestPack("1.1.0")
                .file(sim.cdn, "mods/sodium-fabric-0.6.0.jar", SODIUM_2, "AAAAAAAA", "required")
                .file(sim.cdn, "mods/lithium-fabric-1.0.0.jar", LITHIUM, "BBBBBBBB", "required")
                .file(sim.cdn, "mods/zoomify-2.0.jar", CLIENT_ONLY, "DDDDDDDD", "required")
                .file(sim.cdn, "mods/servercore-1.0.jar", SERVER_ONLY, "EEEEEEEE", "unsupported")
                .override("config/sodium.json", "{\"quality\":1}")
                .override("config/lithium.properties", "a=2")
                .override("options.txt", "lang:uk_ua")
                .clientOverride("config/client.toml", "client=true");
    }

    // 1 + 13: fresh instance, synchronized and installed, then "restarted"
    @Test
    void freshInstance() throws IOException {
        Sim sim = new Sim(game);
        ChangeReport r = sim.check(v1(sim));
        assertEquals(4, r.of(Change.Category.NEW).size(), r.changes::toString);
        assertEquals(4, r.of(Change.Category.CONFIGURATION).size());
        assertTrue(r.of(Change.Category.CONFLICT).isEmpty());
        assertFalse(r.changes.stream().anyMatch(c -> c.path.contains("servercore")), "server-only file must be skipped");

        Stager.Outcome outcome = sim.stage();
        Plan plan = assertInstanceOf(Stager.Ready.class, outcome).plan();
        assertEquals(8, plan.installCount());
        assertFalse(sim.exists("mods/sodium-fabric-0.5.0.jar"), "nothing is applied while the game runs");

        Installer.Result result = sim.install();
        assertEquals(Installer.Status.SUCCESS, result.status(), result.message());
        assertArrayEquals(SODIUM_1, sim.bytes("mods/sodium-fabric-0.5.0.jar"));
        assertEquals("client=true", sim.read("config/client.toml"));
        assertFalse(sim.exists("mods/servercore-1.0.jar"));
        assertFalse(Files.exists(sim.layout.planFile));
        assertFalse(Files.exists(sim.layout.journalFile));
        assertTrue(Files.exists(sim.layout.resultFile));

        ManagedState state = ManagedState.load(sim.layout.managedFile);
        assertEquals("1.0.0", state.packVersion);
        assertEquals("sodium", state.files.get("mods/sodium-fabric-0.5.0.jar").modId);
        assertEquals(8, state.files.size());
        // 13: next launch is in sync
        assertFalse(sim.check(v1(sim)).hasChanges());
    }

    // 2: some required mods already present (installed by hand or another launcher)
    @Test
    void existingIdenticalModsAreAdopted() throws IOException {
        Sim sim = new Sim(game);
        sim.write("mods/sodium-fabric-0.5.0.jar", SODIUM_1);
        sim.write("mods/lithium-fabric-1.0.0.jar", LITHIUM);
        ChangeReport r = sim.check(v1(sim));
        assertEquals(2, r.upToDate);
        assertEquals(2, r.of(Change.Category.NEW).size());
        assertTrue(r.adopted.containsKey("mods/sodium-fabric-0.5.0.jar"));
        sim.stage();
        sim.install();
        assertTrue(ManagedState.load(sim.layout.managedFile).files.containsKey("mods/sodium-fabric-0.5.0.jar"));
    }

    // 3 + 4 + 5 + 6: outdated pack -> update a mod (renamed), remove a mod, update a config
    @Test
    void outdatedPackIsUpdated() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(v1(sim));

        ChangeReport r = sim.check(v2(sim));
        Change sodium = r.of(Change.Category.UPDATED).get(0);
        assertEquals("mods/sodium-fabric-0.6.0.jar", sodium.path);
        assertEquals("mods/sodium-fabric-0.5.0.jar", sodium.oldPath);
        assertEquals("0.5.0", sodium.currentVersion);
        assertEquals("0.6.0", sodium.targetVersion);
        assertEquals("SODIUM Mod", sodium.displayName);
        assertEquals(List.of("mods/iris-1.8.0.jar"), r.of(Change.Category.REMOVED).stream().map(c -> c.path).toList());
        assertEquals(List.of("config/lithium.properties"), r.of(Change.Category.CONFIGURATION).stream().map(c -> c.path).toList());

        sim.stage();
        Installer.Result result = sim.install();
        assertEquals(Installer.Status.SUCCESS, result.status(), result.message());
        assertEquals(2, result.removed(), "iris, plus the old sodium file name");
        assertFalse(sim.exists("mods/sodium-fabric-0.5.0.jar"));
        assertFalse(sim.exists("mods/iris-1.8.0.jar"));
        assertArrayEquals(SODIUM_2, sim.bytes("mods/sodium-fabric-0.6.0.jar"));
        assertEquals("a=2", sim.read("config/lithium.properties"));
        // the removed and replaced files are in the backup
        Path backup = Path.of(result.backupDir());
        assertTrue(Files.exists(backup.resolve("mods/iris-1.8.0.jar")));
        assertTrue(Files.exists(backup.resolve("mods/sodium-fabric-0.5.0.jar")));
        assertTrue(Files.exists(backup.resolve("config/lithium.properties")));
        assertFalse(sim.check(v2(sim)).hasChanges());
    }

    // 6: configuration edits by the player
    @Test
    void configurationEditsAreOfferedForRestoreOrKept() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(v1(sim));
        sim.write("config/sodium.json", "{\"quality\":3}"); // player tuned it; the pack did not change it
        sim.write("config/lithium.properties", "a=mine"); // player tuned it; the pack changes it in v2
        sim.write("options.txt", "lang:en_us\nfov:90"); // personal settings, rewritten by the game

        ChangeReport r = sim.check(v1(sim));
        assertEquals(2, r.changes.size(), "the edited pack configs are offered, options.txt is not: " + r.changes);
        for (Change edited : r.changes) {
            assertEquals(Change.Kind.CONFLICT_EDITED, edited.kind);
            assertEquals(Change.Resolution.REPLACE, edited.resolution, "restoring the pack's version is preselected");
            edited.resolution = Change.Resolution.KEEP;
        }
        assertEquals(1, r.preserved);
        sim.stage();
        assertFalse(sim.check(v1(sim)).hasChanges(), "a kept edit is not asked again");

        r = sim.check(v2(sim));
        Change conflict = r.of(Change.Category.CONFLICT).get(0);
        assertEquals("config/lithium.properties", conflict.path);
        assertEquals(Change.Kind.CONFLICT_MODIFIED, conflict.kind);
        assertEquals(2, r.preserved);
        conflict.resolution = Change.Resolution.KEEP;
        sim.stage();
        sim.install();
        assertEquals("a=mine", sim.read("config/lithium.properties"));
        assertEquals("{\"quality\":3}", sim.read("config/sodium.json"));
        assertEquals("lang:en_us\nfov:90", sim.read("options.txt"));
        assertFalse(sim.check(v2(sim)).hasChanges(), "a kept conflict is not asked again");
    }

    @Test
    void restoringAnEditedConfigNeedsNoRestart() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(v1(sim));
        sim.write("config/sodium.json", "{\"quality\":3}");
        sim.check(v1(sim));
        Stager.Outcome outcome = sim.stage();
        Plan plan = assertInstanceOf(Stager.Ready.class, outcome).plan();
        assertFalse(SyncController.needsRestart(plan), "configs are applied while the game runs");
        assertEquals(Installer.Status.SUCCESS, sim.install().status());
        assertEquals("{\"quality\":1}", sim.read("config/sodium.json"));
        assertFalse(sim.check(v1(sim)).hasChanges());

        sim.check(v2(sim));
        Plan update = assertInstanceOf(Stager.Ready.class, sim.stage()).plan();
        assertTrue(SyncController.needsRestart(update), "mod jars are locked by the running game");
    }

    @Test
    void personalFilesAreLeftAloneUntilThePackChangesThem() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(v1(sim));
        sim.write("options.txt", "lang:en_us");
        sim.write("config/xaero/minimap/client.cfg", "mine");
        assertFalse(sim.check(v1(sim)).hasChanges(), "personal settings never trigger a sync");

        TestPack v3 = v1(sim).override("options.txt", "lang:uk_ua\nguiScale:2");
        ChangeReport r = sim.check(v3);
        Change c = r.changes.get(0);
        assertEquals(1, r.changes.size());
        assertEquals(Change.Kind.CONFLICT_MODIFIED, c.kind);
        assertEquals(Change.Resolution.KEEP, c.resolution, "keeping personal settings is preselected");
        sim.stage();
        assertFalse(sim.check(v3).hasChanges());
        assertEquals("lang:en_us", sim.read("options.txt"));
    }

    @Test
    void playerIgnoreListIsHonoured() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(v1(sim));
        sim.write(".qqq-link/ignore.txt", "# my tweaks\nconfig/sodium.json\n");
        sim.write("config/sodium.json", "{\"quality\":3}");
        assertFalse(sim.check(v1(sim)).hasChanges());
        assertTrue(new com.qqqlink.core.PersonalFiles(java.util.List.of("config/xaero/", "shaders/*.txt"))
                .matches("config/xaero/minimap/client.cfg"));
        assertFalse(new com.qqqlink.core.PersonalFiles(java.util.List.of("shaders/*.txt")).matches("shaders/a/b.txt"));
    }

    // 7: personal mods, shader packs, saves, screenshots are never touched
    @Test
    void unrelatedUserContentIsPreserved() throws IOException {
        Sim sim = new Sim(game);
        byte[] myMod = TestPack.modJar("minimap", "3.0");
        sim.write("mods/minimap-3.0.jar", myMod);
        sim.write("shaderpacks/MyShader.zip", "shader");
        sim.write("resourcepacks/Faithful.zip", "rp");
        sim.write("saves/World/level.dat", "level");
        sim.write("screenshots/a.png", "png");
        sim.write("config/minimap.json", "{}");
        sim.sync(v1(sim));
        sim.sync(v2(sim));
        assertArrayEquals(myMod, sim.bytes("mods/minimap-3.0.jar"));
        assertEquals("shader", sim.read("shaderpacks/MyShader.zip"));
        assertEquals("rp", sim.read("resourcepacks/Faithful.zip"));
        assertEquals("level", sim.read("saves/World/level.dat"));
        assertEquals("png", sim.read("screenshots/a.png"));
        assertEquals("{}", sim.read("config/minimap.json"));
        assertFalse(ManagedState.load(sim.layout.managedFile).files.containsKey("mods/minimap-3.0.jar"));
    }

    // 8: unmanaged files in the way of target files
    @Test
    void conflictingUnmanagedFiles() throws IOException {
        Sim sim = new Sim(game);
        sim.write("options.txt", "lang:en_us"); // personal settings: never a conflict
        sim.write("config/lithium.properties", "a=9");
        sim.write("config/sodium.json", "{\"quality\":9}");
        ChangeReport r = sim.check(v1(sim));
        List<Change> conflicts = r.of(Change.Category.CONFLICT);
        assertEquals(2, conflicts.size());
        assertTrue(conflicts.stream().allMatch(c -> c.kind == Change.Kind.CONFLICT_UNMANAGED));
        Change lithium = conflicts.stream().filter(c -> c.path.equals("config/lithium.properties")).findFirst().orElseThrow();
        lithium.resolution = Change.Resolution.KEEP;
        sim.stage();
        Installer.Result result = sim.install();
        assertEquals("a=9", sim.read("config/lithium.properties"), "kept file is untouched");
        assertEquals("lang:en_us", sim.read("options.txt"), "personal file is untouched");
        assertEquals("{\"quality\":1}", sim.read("config/sodium.json"), "replaced file has the pack's content");
        assertEquals("{\"quality\":9}", Files.readString(Path.of(result.backupDir()).resolve("config/sodium.json")), "and the player's file is backed up");
        assertFalse(sim.check(v1(sim)).hasChanges());
    }

    // 8: a different version of a pack mod installed by the player under another file name
    @Test
    void duplicateModByFileName() throws IOException {
        Sim sim = new Sim(game);
        sim.write("mods/sodium-fabric-0.4.0.jar", TestPack.modJar("sodium", "0.4.0"));
        ChangeReport r = sim.check(v1(sim));
        Change dup = r.of(Change.Category.CONFLICT).get(0);
        assertEquals(Change.Kind.CONFLICT_DUPLICATE, dup.kind);
        assertEquals("mods/sodium-fabric-0.4.0.jar", dup.oldPath);
        assertEquals("0.4.0", dup.currentVersion);
        sim.stage();
        sim.install();
        assertFalse(sim.exists("mods/sodium-fabric-0.4.0.jar"));
        assertTrue(sim.exists("mods/sodium-fabric-0.5.0.jar"));
    }

    // 8: duplicate only detectable from fabric.mod.json -> found after download, sent back to review
    @Test
    void duplicateModByModIdIsFoundAfterDownload() throws IOException {
        Sim sim = new Sim(game);
        sim.write("mods/rubidium-renamed.jar", TestPack.modJar("lithium", "0.9.0"));
        sim.check(v1(sim));
        assertTrue(sim.report.of(Change.Category.CONFLICT).isEmpty());
        Stager.Outcome outcome = sim.stage();
        List<Change> conflicts = assertInstanceOf(Stager.NeedsReview.class, outcome).conflicts();
        assertEquals("mods/rubidium-renamed.jar", conflicts.get(0).oldPath);
        assertEquals("mods/lithium-fabric-1.0.0.jar", conflicts.get(0).path);

        // what SyncController does: merge and let the player decide
        sim.report.changes.removeIf(c -> !c.isConflict() && c.path.equals(conflicts.get(0).path));
        sim.report.changes.addAll(conflicts);
        int before = sim.cdn.requests.get();
        assertInstanceOf(Stager.Ready.class, sim.stage());
        assertEquals(before, sim.cdn.requests.get(), "verified files are not downloaded twice");
        sim.install();
        assertFalse(sim.exists("mods/rubidium-renamed.jar"));
    }

    // 9: interrupted downloads are retried; nothing partial is ever used
    @Test
    void interruptedDownloadIsRetried() throws IOException {
        Sim sim = new Sim(game);
        TestPack pack = v1(sim);
        String url = sim.cdn.content.keySet().stream().filter(u -> u.contains("sodium")).findFirst().orElseThrow();
        sim.cdn.interrupt.put(url, new AtomicInteger(2));
        sim.sync(pack);
        assertArrayEquals(SODIUM_1, sim.bytes("mods/sodium-fabric-0.5.0.jar"));
    }

    // 9: a download that keeps failing fails the run without touching the instance; a later run resumes
    @Test
    void failedDownloadLeavesInstanceUntouchedAndResumes() throws IOException {
        Sim sim = new Sim(game);
        TestPack pack = v1(sim);
        String url = sim.cdn.content.keySet().stream().filter(u -> u.contains("iris")).findFirst().orElseThrow();
        sim.cdn.interrupt.put(url, new AtomicInteger(100));
        sim.check(pack);
        IOException e = assertThrows(IOException.class, sim::stage);
        assertTrue(e.getMessage().contains("iris"), e.getMessage());
        assertFalse(Files.exists(sim.layout.planFile));
        assertFalse(sim.exists("mods"));
        try (Stream<Path> s = Files.list(sim.layout.stagingDir)) {
            assertTrue(s.noneMatch(p -> p.toString().endsWith(".part")), "no partial files left");
        }
        sim.cdn.interrupt.clear();
        sim.sync(pack);
    }

    // 11: corrupted download (hash mismatch) is rejected
    @Test
    void hashMismatchIsRejected() throws IOException {
        Sim sim = new Sim(game);
        TestPack pack = v1(sim);
        String url = sim.cdn.content.keySet().stream().filter(u -> u.contains("lithium")).findFirst().orElseThrow();
        byte[] evil = TestPack.modJar("lithium", "1.0.0", "tampered");
        sim.cdn.corrupt.put(url, java.util.Arrays.copyOf(evil, LITHIUM.length));
        sim.check(pack);
        IOException e = assertThrows(IOException.class, sim::stage);
        assertTrue(e.getMessage().contains("mismatch"), e.getMessage());
        assertFalse(Files.exists(sim.layout.planFile));
    }

    // 11: a staged file modified after verification is rejected by the updater
    @Test
    void updaterReverifiesStagedFiles() throws IOException {
        Sim sim = new Sim(game);
        sim.check(v1(sim));
        Plan plan = ((Stager.Ready) sim.stage()).plan();
        Plan.Install first = (Plan.Install) plan.ops.get(0);
        Files.writeString(sim.layout.staged(first.stagedName()), "tampered");
        Installer.Result r = sim.install();
        assertEquals(Installer.Status.FAILED, r.status());
        assertFalse(sim.exists("mods"), "nothing was applied");
    }

    // 12: failure in the middle of applying -> complete rollback
    @Test
    void failedInstallationIsRolledBack() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(v1(sim));
        sim.check(v2(sim));
        sim.stage();
        // make one destination impossible to write: a directory where the new sodium jar goes
        Files.createDirectories(sim.layout.game("mods/sodium-fabric-0.6.0.jar/blocker"));
        Installer.Result r = sim.install();
        assertEquals(Installer.Status.FAILED, r.status());
        assertTrue(r.message().contains("rolled back"), r.message());
        assertArrayEquals(SODIUM_1, sim.bytes("mods/sodium-fabric-0.5.0.jar"));
        assertArrayEquals(IRIS, sim.bytes("mods/iris-1.8.0.jar"));
        assertEquals("a=1", sim.read("config/lithium.properties"));
        assertEquals("1.0.0", ManagedState.load(sim.layout.managedFile).packVersion);
        assertFalse(Files.exists(sim.layout.journalFile));
        assertFalse(Files.exists(sim.layout.planFile), "a failed plan is not retried blindly");

        // the next launch offers the update again and it succeeds once the problem is gone
        Files.delete(sim.layout.game("mods/sodium-fabric-0.6.0.jar/blocker"));
        Files.delete(sim.layout.game("mods/sodium-fabric-0.6.0.jar"));
        sim.sync(v2(sim));
    }

    // 12: the updater process dies half-way (power loss); the next run rolls back and re-applies
    @Test
    void interruptedInstallationIsRecovered() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(v1(sim));
        sim.check(v2(sim));
        Plan plan = ((Stager.Ready) sim.stage()).plan();

        // Simulate a crash after the first backup move and one placement, journaled as the Installer does.
        Plan.Remove iris = plan.ops.stream().filter(o -> o instanceof Plan.Remove r && r.dest().contains("iris"))
                .map(o -> (Plan.Remove) o).findFirst().orElseThrow();
        Plan.Install sodium = plan.ops.stream().filter(o -> o instanceof Plan.Install i && i.dest().contains("sodium"))
                .map(o -> (Plan.Install) o).findFirst().orElseThrow();
        Path backup = sim.layout.backupsDir.resolve("crash/" + iris.dest());
        Files.createDirectories(backup.getParent());
        Files.move(sim.layout.game(iris.dest()), backup);
        Files.move(sim.layout.staged(sodium.stagedName()), sim.layout.game(sodium.dest()));
        Files.writeString(sim.layout.journalFile, "JOURNAL\t1\tcrash\nBACKUP\t" + iris.dest() + "\tcrash/" + iris.dest()
                + "\nPLACE\t" + sodium.dest() + "\t" + sodium.stagedName() + "\n", StandardCharsets.UTF_8);

        Installer.Result r = sim.install();
        assertEquals(Installer.Status.SUCCESS, r.status(), r.message());
        assertFalse(sim.exists("mods/iris-1.8.0.jar"));
        assertArrayEquals(SODIUM_2, sim.bytes("mods/sodium-fabric-0.6.0.jar"));
        assertFalse(sim.check(v2(sim)).hasChanges());
    }

    // 12: crash after COMMIT: the run is completed, never rolled back
    @Test
    void committedInstallationIsFinishedNotRolledBack() throws IOException {
        Sim sim = new Sim(game);
        sim.check(v1(sim));
        sim.stage();
        assertEquals(Installer.Status.SUCCESS, sim.install().status());
        // pretend the bookkeeping after COMMIT was interrupted
        Files.writeString(sim.layout.journalFile, "JOURNAL\t1\tx\nCOMMIT\n");
        Installer.Result r = sim.install();
        assertEquals(Installer.Status.NOTHING_TO_DO, r.status());
        assertTrue(sim.exists("mods/sodium-fabric-0.5.0.jar"));
        assertFalse(Files.exists(sim.layout.journalFile));
    }

    // Regression (found in-game): two pack files with identical content share one staged file.
    @Test
    void identicalFilesAtSeveralPaths() throws IOException {
        Sim sim = new Sim(game);
        TestPack pack = v1(sim).override("config/a/same.json", "{}").override("config/b/same.json", "{}")
                .override("config/c/same.json", "{}");
        sim.sync(pack);
        assertEquals("{}", sim.read("config/a/same.json"));
        assertEquals("{}", sim.read("config/c/same.json"));
    }

    // Rollback also removes copies of shared staged files.
    @Test
    void rollbackRemovesCopiedFiles() throws IOException {
        Sim sim = new Sim(game);
        TestPack pack = v1(sim).override("config/a/same.json", "{}").override("config/b/same.json", "{}");
        sim.check(pack);
        sim.stage();
        Files.createDirectories(sim.layout.game("config/client.toml/blocker")); // the last install fails, after the copies
        assertEquals(Installer.Status.FAILED, sim.install().status());
        assertFalse(sim.exists("config/a/same.json"));
        assertFalse(sim.exists("config/b/same.json"));
        assertFalse(sim.exists("mods/sodium-fabric-0.5.0.jar"));
    }

    // 14 + 15: already synchronized, repeated launches never ask again (no loops)
    @Test
    void repeatedLaunchesDoNotResync() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(v1(sim));
        // A mod that rewrites its config on start: offered once, then kept.
        sim.write("config/sodium.json", "{\"quality\":1, \"rewritten\": -1}");
        ChangeReport first = sim.check(v1(sim));
        assertEquals(1, first.changes.size());
        first.changes.get(0).resolution = Change.Resolution.KEEP;
        assertInstanceOf(Stager.AppliedWithoutRestart.class, sim.stage());
        for (int launch = 0; launch < 3; launch++) {
            sim.write("config/sodium.json", "{\"quality\":1, \"rewritten\": " + launch + "}");
            sim.write("options.txt", "lang:uk_ua\nlaunch:" + launch); // the game rewrites its options
            ChangeReport r = sim.check(v1(sim));
            assertFalse(r.hasChanges(), "launch " + launch + ": " + r.changes);
            assertInstanceOf(Stager.AppliedWithoutRestart.class, sim.stage());
            assertFalse(Files.exists(sim.layout.planFile));
        }
    }

    // Keep-mine for a duplicate: the pack's jar is not installed, and the question is not repeated.
    @Test
    void keptDuplicateIsNotAskedAgain() throws IOException {
        Sim sim = new Sim(game);
        sim.write("mods/sodium-fabric-0.4.0.jar", TestPack.modJar("sodium", "0.4.0"));
        sim.check(v1(sim));
        sim.report.of(Change.Category.CONFLICT).get(0).resolution = Change.Resolution.KEEP;
        sim.stage();
        sim.install();
        assertTrue(sim.exists("mods/sodium-fabric-0.4.0.jar"));
        assertFalse(sim.exists("mods/sodium-fabric-0.5.0.jar"));
        assertFalse(sim.check(v1(sim)).hasChanges());
    }

    // 9: cancelling while files are downloading leaves no plan and no changes
    @Test
    void cancelledStagingChangesNothing() throws IOException {
        Sim sim = new Sim(game);
        sim.check(v1(sim));
        assertThrows(Downloader.CancelledException.class,
                () -> new Stager(sim.layout, sim.state, sim.local, sim.downloader, sim.layout.packCache)
                        .stage(sim.report, new com.qqqlink.sync.StagingProgress(), () -> true));
        assertFalse(Files.exists(sim.layout.planFile));
        assertFalse(sim.exists("mods"));
    }
}
