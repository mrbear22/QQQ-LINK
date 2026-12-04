package com.qqqlink;

import com.qqqlink.core.Change;
import com.qqqlink.core.ChangeReport;
import com.qqqlink.core.OptionsMerge;
import com.qqqlink.core.PersonalFilesAccess;
import com.qqqlink.core.Stager;
import com.qqqlink.sync.SyncController;
import com.qqqlink.updater.Installer;
import com.qqqlink.updater.Plan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Behaviour specific to the QQQ Craft pack: options.txt merging, player settings, mods the server refuses. */
class QqqCraftScenarioTest {
    @TempDir Path game;

    private static final byte[] SHARED = TestPack.modJar("lithium", "1.0.0");

    private TestPack pack(Sim sim, String options) {
        return new TestPack("1.0.0")
                .file(sim.cdn, "mods/lithium-fabric-1.0.0.jar", SHARED, "BBBBBBBB", "required")
                .override("options.txt", options)
                .override("config/coopmoves.json", "{\"enableClap\":false}")
                .override("config/qqq-pack.json", "{\"version\":\"1.0.0\",\"client_allowed\":[\"bobby\",\"entityculling\"],\"server_only\":[\"spark\"]}");
    }

    @Test
    void optionsGetOnlyTheMissingKeys() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(pack(sim, "lang:uk_ua\nkey_key.voice:key.keyboard.caps.lock\n"));
        sim.write("options.txt", "lang:en_us\nkey_key.voice:key.mouse.4\n"); // the player's choices

        TestPack next = pack(sim, "lang:uk_ua\nkey_key.voice:key.keyboard.caps.lock\nkey_key.newmod.use:key.keyboard.home\n");
        ChangeReport r = sim.check(next);
        assertEquals(1, r.changes.size(), r.changes::toString);
        assertEquals(Change.Kind.MERGE, r.changes.get(0).kind);
        Plan plan = assertInstanceOf(Stager.Ready.class, sim.stage()).plan();
        assertTrue(SyncController.needsRestart(plan), "the running game would write its in-memory options over the file");
        assertEquals(Installer.Status.SUCCESS, sim.install().status());
        assertEquals("lang:en_us\nkey_key.voice:key.mouse.4\nkey_key.newmod.use:key.keyboard.home\n", sim.read("options.txt"));
        assertFalse(sim.check(next).hasChanges(), "nothing is missing any more");
    }

    @Test
    void mergeKeepsLineEndingsAndAddsNothingWhenComplete() {
        assertEquals("a:1\r\nb:2\r\n", OptionsMerge.merge("a:1\r\n", "a:9\nb:2"));
        assertEquals("a:1\nb:2\n", OptionsMerge.merge("a:1", "b:2"));
        assertEquals("a:1\nb:2", OptionsMerge.merge("a:1\nb:2", "b:3\na:4"));
    }

    @Test
    void dapAndOtherClientSettingsStayThePlayers() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(pack(sim, "lang:uk_ua\n"));
        sim.write("config/coopmoves_client.json", "{\"cameraShakeEnabled\":false}"); // DAP's own settings screen
        assertFalse(sim.check(pack(sim, "lang:uk_ua\n")).hasChanges(), "the player's DAP settings are not offered for restore");
        sim.write("config/coopmoves.json", "{\"enableClap\":true}"); // switches payload types on both sides
        ChangeReport r = sim.check(pack(sim, "lang:uk_ua\n"));
        assertEquals(1, r.changes.size(), r.changes::toString);
        assertEquals("config/coopmoves.json", r.changes.get(0).path);
        assertEquals(Change.Resolution.REPLACE, r.changes.get(0).resolution, "the pack's version is preselected");
        for (String p : List.of("config/voicechat/voicechat-client.properties", "config/xaero/minimap/client.cfg", "config/obscuria/aquamirae-client.toml",
                "config/camerapture.client.json", "config/soulsweapons/soulsweapons_client.json", "config/dynamic_fps.json", "config/jade/jade.json")) {
            assertTrue(PersonalFilesAccess.builtIn().matches(p), p);
        }
        for (String p : List.of("config/qqq-pack.json", "config/soulsweapons/soulsweapons.json", "config/voicechat/voicechat-server.properties", "mods/x.jar")) {
            assertFalse(PersonalFilesAccess.builtIn().matches(p), p);
        }
    }

    @Test
    void modsTheServerRefusesAreOfferedForRemoval() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(pack(sim, "lang:uk_ua\n"));
        sim.write("mods/extra-1.0.jar", TestPack.modJarFor("extra", "1.0", "*"));
        sim.write("mods/bobby-5.0.jar", TestPack.modJarFor("bobby", "5.0", "*"));
        sim.write("mods/zoom-2.0.jar", TestPack.modJarFor("zoom", "2.0", "client"));
        sim.write("mods/spark-1.10.jar", TestPack.modJarFor("spark", "1.10", "*"));

        ChangeReport r = sim.check(pack(sim, "lang:uk_ua\n"));
        assertEquals(1, r.changes.size(), r.changes::toString);
        Change extra = r.changes.get(0);
        assertEquals(Change.Kind.CONFLICT_EXTRA, extra.kind);
        assertEquals("mods/extra-1.0.jar", extra.path);
        assertEquals(Change.Resolution.REPLACE, extra.resolution, "removal is preselected: the server refuses the mod");
        Plan plan = assertInstanceOf(Stager.Ready.class, sim.stage()).plan();
        assertTrue(SyncController.needsRestart(plan));
        assertEquals(Installer.Status.SUCCESS, sim.install().status());
        assertFalse(sim.exists("mods/extra-1.0.jar"));
        assertTrue(sim.exists("mods/bobby-5.0.jar"), "allowed by the server");
        assertTrue(sim.exists("mods/zoom-2.0.jar"), "client-only mods are not checked by the server");
        assertTrue(sim.exists("mods/spark-1.10.jar"), "the server accepts its server-only mods in any version");
        assertFalse(sim.check(pack(sim, "lang:uk_ua\n")).hasChanges());
    }

    @Test
    void aKeptRefusedModIsNotAskedAgainUntilItChanges() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(pack(sim, "lang:uk_ua\n"));
        sim.write("mods/extra-1.0.jar", TestPack.modJarFor("extra", "1.0", "*"));
        ChangeReport r = sim.check(pack(sim, "lang:uk_ua\n"));
        r.changes.get(0).resolution = Change.Resolution.KEEP;
        assertInstanceOf(Stager.AppliedWithoutRestart.class, sim.stage());
        assertFalse(sim.check(pack(sim, "lang:uk_ua\n")).hasChanges(), "kept");
        assertTrue(sim.exists("mods/extra-1.0.jar"));

        sim.write("mods/extra-1.0.jar", TestPack.modJarFor("extra", "1.1", "*"));
        assertEquals(Change.Kind.CONFLICT_EXTRA, sim.check(pack(sim, "lang:uk_ua\n")).changes.get(0).kind, "a changed jar is asked about again");
    }

    @Test
    void withoutTheServerListNoModIsJudged() throws IOException {
        Sim sim = new Sim(game);
        TestPack plain = new TestPack("1.0.0").file(sim.cdn, "mods/lithium-fabric-1.0.0.jar", SHARED, "BBBBBBBB", "required");
        sim.sync(plain);
        sim.write("mods/extra-1.0.jar", TestPack.modJarFor("extra", "1.0", "*"));
        assertFalse(sim.check(plain).hasChanges());
    }

    @Test
    void aKeptRefusedModThatDuplicatesAPackModIsStillCaught() throws IOException {
        Sim sim = new Sim(game);
        sim.sync(pack(sim, "lang:uk_ua\n"));
        sim.write("mods/m-old.jar", TestPack.modJarFor("m", "1.0", "*"));
        TestPack next = pack(sim, "lang:uk_ua\n").file(sim.cdn, "mods/m-2.0.jar", TestPack.modJarFor("m", "2.0", "*"), "MMMMMMMM", "required");
        ChangeReport r = sim.check(next);
        Change extra = r.changes.stream().filter(c -> c.kind == Change.Kind.CONFLICT_EXTRA).findFirst().orElseThrow();
        extra.resolution = Change.Resolution.KEEP;
        Stager.NeedsReview review = assertInstanceOf(Stager.NeedsReview.class, sim.stage(), "two copies of one mod would stop Fabric");
        assertEquals(1, review.conflicts().size());
        assertEquals(Change.Kind.CONFLICT_DUPLICATE, review.conflicts().get(0).kind);
        assertEquals("mods/m-old.jar", review.conflicts().get(0).oldPath);
    }
}
