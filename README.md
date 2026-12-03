# QQQ-LINK

A client-side Fabric mod that keeps any Fabric instance in sync with the official **QQQ Craft** modpack:

```
https://github.com/mrbear22/qqq-craft/releases/download/packs/modded-smp.mrpack
```

Install the QQQ-LINK jar into a Fabric **Minecraft 1.21.1** instance once (Official Launcher, Prism, Modrinth App, …).
From then on, every launch:

1. downloads the pack (with an ETag cache) and compares it with the instance using SHA-512 hashes;
2. if anything differs, shows the **synchronization screen** instead of the title screen, so you can review new,
   updated, removed and configuration files plus conflicts before anything changes;
3. on **SYNCHRONIZE**, downloads and verifies (SHA-1 + SHA-512) everything into `.qqq-link/staging`;
4. closes Minecraft and starts a tiny updater process that applies the changes once the game has exited;
5. on the next launch the instance is in sync and the game starts normally — no screen at all.

## What it touches

QQQ-LINK records every file it installs in `.qqq-link/managed.json`. Only those files are ever removed automatically.
Your own mods, shader packs, resource packs, worlds, screenshots and configs are left alone. A file of yours that
is in the pack's way is reported as a **conflict**, and you choose *replace (with backup)* or *keep mine*.
Configs you edit stay as you edited them until the pack changes the same file.

Files that are replaced or removed are moved to `.qqq-link/backups/<timestamp>/` (the last 3 sets are kept).
The updater journals every step. A failure rolls everything back, and an interrupted run (crash, power loss) is
rolled back or completed the next time it runs.

## Layout (`<instance>/.qqq-link/`)

| Path | Purpose |
| --- | --- |
| `managed.json` | Ownership manifest, conflict decisions, hash cache |
| `cache/pack.mrpack` | Last downloaded pack and its ETag |
| `staging/` | Verified downloads waiting to be installed |
| `plan.txt`, `journal.txt` | Pending installation and its write-ahead journal |
| `result.properties` | Outcome of the last updater run (read on the next launch) |
| `backups/` | Replaced/removed files |
| `logs/updater.log` | Updater log |

If the updater ever cannot run automatically, it can be started by hand with the game closed:

```
java -cp .qqq-link/updater/qqq-link-updater.jar com.qqqlink.updater.Updater <path-to-instance>
```

## Building

Requires JDK 25 to run Gradle (Fabric Loom 1.19) and JDK 21 for compilation (found automatically as a toolchain).

```
./gradlew build
```

Running Gradle on this kind of Windows setup may need `-Djdk.net.unixdomain.tmpdir=C:/tmp/uds` (in `JAVA_TOOL_OPTIONS`
and `org.gradle.jvmargs`) if the daemon fails with "Unable to establish loopback connection".

The mod jar is written to `build/libs/qqq-link-<version>.jar`. `./gradlew test` runs the synchronization scenario
tests (fresh instance, updates, removals, configs, conflicts, interrupted/corrupted downloads, failed and interrupted
installations, repeated launches).

### End-to-end testing in the real game

`src/devtools` is a development-only helper mod (never part of the release jar). It saves screenshots of every
QQQ-LINK screen to `run/screenshots` and, with `-Dqqqlink.dev.autoplay=true`, clicks through the review and confirms.

- `./gradlew runDevClient` runs it in the development environment.
- `./gradlew prodClient` runs the instance in `run/` in **production mode** (real remapped jars, like a launcher), with
  QQQ-LINK, the helper, and every mod the pack installed. Use this to test the real update cycle, including Windows
  file locks on loaded mod jars.

Note: the development environment cannot load the pack's mods (runtime remapping of Fabric API fails), so only the
first sync works there. Use `prodClient` for the full cycle.

