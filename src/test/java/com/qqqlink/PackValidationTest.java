package com.qqqlink;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.qqqlink.core.Differ;
import com.qqqlink.core.Downloader;
import com.qqqlink.core.LocalFiles;
import com.qqqlink.core.ManagedState;
import com.qqqlink.core.ModMeta;
import com.qqqlink.core.MrpackReader;
import com.qqqlink.core.PackFile;
import com.qqqlink.core.PackIndex;
import com.qqqlink.updater.Layout;
import com.qqqlink.updater.Plan;
import com.qqqlink.updater.SafePaths;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Scenario 10 (invalid archives) plus path-safety and parsing details. */
class PackValidationTest {
    @TempDir Path dir;

    private Path game() throws IOException {
        return Files.createDirectories(dir.resolve("game"));
    }

    private MrpackReader.InvalidPackException invalid(TestPack pack) throws IOException {
        Path file = pack.write(dir.resolve("p.mrpack"));
        return assertThrows(MrpackReader.InvalidPackException.class, () -> MrpackReader.read(file, game()));
    }

    @Test
    void notAZip() throws IOException {
        Path file = Files.writeString(dir.resolve("p.mrpack"), "<html>404</html>");
        assertThrows(IOException.class, () -> MrpackReader.read(file, game()));
    }

    @Test
    void missingIndex() throws IOException {
        Path file = new TestPack("1").writeWithIndex(dir.resolve("p.mrpack"), null);
        assertThrows(MrpackReader.InvalidPackException.class, () -> MrpackReader.read(file, game()));
    }

    @Test
    void malformedJson() throws IOException {
        Path file = new TestPack("1").writeWithIndex(dir.resolve("p.mrpack"), "{\"formatVersion\": 1, \"files\": [");
        assertThrows(MrpackReader.InvalidPackException.class, () -> MrpackReader.read(file, game()));
    }

    @Test
    void unsupportedFormatVersion() throws IOException {
        TestPack pack = new TestPack("1");
        JsonObject index = pack.index();
        index.addProperty("formatVersion", 2);
        Path file = pack.writeWithIndex(dir.resolve("p.mrpack"), index.toString());
        assertThrows(MrpackReader.InvalidPackException.class, () -> MrpackReader.read(file, game()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../evil.jar", "mods/../../evil.jar", "/etc/passwd", "C:/Windows/evil.dll", "mods\\evil.jar",
            "mods//x.jar", ".qqq-link/plan.txt", "mods/CON.jar", "mods/x.jar.", "./mods/x.jar", "mods/x:stream"})
    void traversalInManifestIsRejected(String path) throws IOException {
        invalid(new TestPack("1").file(path, new byte[]{1}, "https://cdn.modrinth.com/data/AAAAAAAA/versions/x/a.jar", null));
    }

    @Test
    void traversalInOverridesIsRejected() throws IOException {
        invalid(new TestPack("1").rawEntry("overrides/../../evil.txt", new byte[]{1}));
    }

    @Test
    void nonHttpsOrForeignDownloadIsRejected() throws IOException {
        invalid(new TestPack("1").file("mods/a.jar", new byte[]{1}, "http://cdn.modrinth.com/data/AAAAAAAA/versions/x/a.jar", null));
        invalid(new TestPack("1").file("mods/a.jar", new byte[]{1}, "https://evil.example.com/a.jar", null));
    }

    @Test
    void malformedHashIsRejected() throws IOException {
        JsonObject f = new JsonObject();
        f.addProperty("path", "mods/a.jar");
        JsonObject h = new JsonObject();
        h.addProperty("sha1", "abc");
        h.addProperty("sha512", "def");
        f.add("hashes", h);
        JsonArray dl = new JsonArray();
        dl.add("https://cdn.modrinth.com/data/AAAAAAAA/versions/x/a.jar");
        f.add("downloads", dl);
        f.addProperty("fileSize", 1);
        invalid(new TestPack("1").raw("mods/a.jar", f));
    }

    @Test
    void clientOverridesWinAndServerOnlyIsSkipped() throws IOException {
        TestPack pack = new TestPack("1")
                .file("mods/server.jar", new byte[]{1}, "https://cdn.modrinth.com/data/AAAAAAAA/versions/x/s.jar", "unsupported")
                .file("mods/opt.jar", new byte[]{2}, "https://cdn.modrinth.com/data/BBBBBBBB/versions/x/o.jar", "optional")
                .override("config/a.toml", "server")
                .clientOverride("config/a.toml", "client")
                .rawEntry("server-overrides/config/b.toml", "x".getBytes());
        PackIndex index = MrpackReader.read(pack.write(dir.resolve("p.mrpack")), game());
        assertFalse(index.files().containsKey("mods/server.jar"));
        assertEquals(1, index.skippedServerOnly());
        assertTrue(index.files().get("mods/opt.jar").optional());
        assertEquals(TestPack.sha512("client".getBytes()), index.files().get("config/a.toml").sha512());
        assertFalse(index.files().containsKey("config/b.toml"));
        assertEquals("BBBBBBBB", index.files().get("mods/opt.jar").projectId());
    }

    @Test
    void safePaths() throws IOException {
        Path g = game();
        assertTrue(SafePaths.isSafe("mods/sodium.jar", g));
        assertTrue(SafePaths.isSafe("config/sub dir/x.json5", g));
        assertTrue(SafePaths.isSafe("resourcepacks/qqq-ukrainian.zip", g));
        assertFalse(SafePaths.isSafe("..", g));
        assertFalse(SafePaths.isSafe("", g));
        assertFalse(SafePaths.isSafe("mods/a\u0000.jar", g));
    }

    @Test
    void planRoundTripAndTamperedPlanIsRejected() throws IOException {
        Layout layout = new Layout(game());
        Plan plan = new Plan("P", "1", List.of(new Plan.Install("a".repeat(128), "a".repeat(48), "mods/a.jar"), new Plan.Remove("mods/b.jar")));
        plan.write(layout.planFile);
        Plan read = Plan.read(layout.planFile, layout);
        assertEquals(plan.ops, read.ops);

        Files.writeString(layout.planFile, "QQQLINK-PLAN\t1\nREMOVE\t../../outside.txt\nEND\n", StandardCharsets.UTF_8);
        assertThrows(SafePaths.UnsafePathException.class, () -> Plan.read(layout.planFile, layout));
        Files.writeString(layout.planFile, "QQQLINK-PLAN\t1\nREMOVE\tmods/a.jar\n", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> Plan.read(layout.planFile, layout), "truncated plan");
    }

    @Test
    void fileNameGuesses() {
        ModMeta.NameGuess g = ModMeta.guessFromFileName("accessories-fabric-1.1.0-beta.53+1.21.1.jar");
        assertEquals("Accessories", g.name());
        assertEquals("1.1.0-beta.53+1.21.1", g.version());
        assertEquals("appleskin", ModMeta.guessFromFileName("appleskin-fabric-mc1.21-3.0.6.jar").stem());
        assertEquals(ModMeta.guessFromFileName("sodium-fabric-0.5.0.jar").stem(), ModMeta.guessFromFileName("sodium-fabric-0.6.0+mc1.21.1.jar").stem());
        assertEquals("Fabric api", ModMeta.guessFromFileName("fabric-api-0.116.18+1.21.1.jar").name());
        assertTrue(PackFile.isConfigLike("options.txt"));
        assertFalse(PackFile.isConfigLike("shaderpacks/x.zip"));
    }

    /** Reads the real official pack (network). Skipped when offline. */
    @Test
    void officialPackParsesAndDiffs() throws IOException {
        Path game = game();
        Layout layout = new Layout(game);
        Downloader d = new Downloader(Downloader.https(), "QQQ-LINK-test");
        try {
            d.fetchPack(QqqLink.PACK_URL, layout.packCache, layout.packEtag);
        } catch (IOException e) {
            Assumptions.abort("offline: " + e.getMessage());
        }
        PackIndex pack = MrpackReader.read(layout.packCache, game);
        assertEquals("1.21.1", pack.minecraftVersion());
        assertTrue(pack.files().size() > 100);
        assertTrue(pack.files().values().stream().filter(f -> f.source() == PackFile.Source.DOWNLOAD).allMatch(f -> f.projectId() != null));
        // a second fetch is answered from the cache when the server supports ETags
        d.fetchPack(QqqLink.PACK_URL, layout.packCache, layout.packEtag);

        ManagedState state = new ManagedState();
        var report = new Differ(new LocalFiles(layout, state), state).diff(pack);
        assertEquals(pack.files().size(), report.changes.size());
        assertTrue(report.of(com.qqqlink.core.Change.Category.CONFLICT).isEmpty());
        System.out.println("Official pack " + pack.name() + " " + pack.versionId() + ": " + report.counts()
                + ", " + pack.skippedServerOnly() + " server-only skipped, download " + report.downloadBytes() / 1_000_000 + " MB");
    }
}
