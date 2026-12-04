package com.qqqlink.core;

import com.qqqlink.updater.SafePaths;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Compares the instance with a target pack, using three hashes per path: what is on disk, what
 * QQQ-LINK recorded when it installed the file (ownership manifest), and what the pack wants.
 *
 * <ul>
 *   <li>On disk == target: up to date (and registered as managed).</li>
 *   <li>Missing: NEW, or UPDATED when it replaces a managed jar of the same project under another name.</li>
 *   <li>Different, managed and untouched since install: UPDATED / CONFIGURATION.</li>
 *   <li>Different, managed config edited by the player: CONFLICT, so the player can restore the
 *       pack's version or keep their own (a kept file is not asked about again until the pack
 *       changes it).</li>
 *   <li>Personal files ({@link PersonalFiles}: options, keybinds, minimaps, configs that mods
 *       rewrite themselves): installed when missing, otherwise left alone; only a new version in
 *       the pack is offered, with "keep mine" preselected.</li>
 *   <li>Different and unmanaged: CONFLICT (unless the player already chose to keep it).</li>
 *   <li>Managed, no longer in the pack: REMOVED (edited configs are released and kept instead).</li>
 * </ul>
 * Files QQQ-LINK never installed are never removed without a conflict decision by the player.
 * options.txt is merged: the pack only adds the keys the player's file lacks. Mods of the player's
 * that the server would refuse (not in the pack, not in its {@code client_allowed}) are offered for removal.
 */
public final class Differ {
    private final LocalFiles local;
    private final ManagedState state;
    private final PersonalFiles personal;

    public Differ(LocalFiles local, ManagedState state) {
        this(local, state, PersonalFiles.load(local.layout()));
    }

    public Differ(LocalFiles local, ManagedState state, PersonalFiles personal) {
        this.local = local;
        this.state = state;
        this.personal = personal;
    }

    public ChangeReport diff(PackIndex pack) throws IOException {
        Map<String, PackFile> targets = pack.files();
        List<Change> changes = new ArrayList<>();
        Map<String, ManagedState.Entry> adopted = new LinkedHashMap<>();
        List<String> forgotten = new ArrayList<>();
        int preserved = 0;
        int upToDate = 0;

        // Managed files that are no longer target paths: candidates for "renamed" updates.
        Map<String, String> orphanByProject = new HashMap<>();
        Map<String, String> orphanByStem = new HashMap<>();
        for (Map.Entry<String, ManagedState.Entry> e : state.files.entrySet()) {
            if (targets.containsKey(e.getKey()) || !local.exists(e.getKey())) continue;
            if (e.getValue().project != null) orphanByProject.putIfAbsent(e.getValue().project, e.getKey());
            if (PackFile.isModJar(e.getKey())) orphanByStem.putIfAbsent(stemOf(e.getKey()), e.getKey());
        }
        // Unmanaged jars in mods/ that the pack does not ship under the same name.
        Map<String, String> unmanagedJarByStem = new HashMap<>();
        Map<String, String> unmanagedJarByModId = new HashMap<>();
        for (String jar : listModJars()) {
            if (targets.containsKey(jar) || state.files.containsKey(jar)) continue;
            unmanagedJarByStem.putIfAbsent(stemOf(jar), jar);
            ModMeta meta = local.modMeta(jar);
            if (meta != null) for (String id : meta.allIds()) unmanagedJarByModId.putIfAbsent(id, jar);
        }
        Set<String> consumed = new HashSet<>();

        for (PackFile t : targets.values()) {
            String p = t.path();
            String onDisk = local.sha512(p);
            ManagedState.Entry managed = state.files.get(p);
            ManagedState.Decision decision = state.decisions.get(p);
            boolean kept = decision != null && decision.keep && t.sha512().equals(decision.targetSha512);
            boolean config = PackFile.isConfigLike(p);
            boolean own = config && personal.matches(p);

            if (t.sha512().equals(onDisk)) {
                upToDate++;
                adopted.put(p, entryFor(t, managed));
                continue;
            }
            if (onDisk != null && p.equals(OptionsMerge.FILE) && pack.options() != null) {
                // The player's own settings and keys stay; only keys the file lacks are added from the pack.
                String current;
                try {
                    current = local.readString(p);
                } catch (java.nio.charset.CharacterCodingException e) {
                    preserved++; // written by another program in another encoding: not ours to rewrite
                    continue;
                }
                String merged = OptionsMerge.merge(current, pack.options());
                if (merged.equals(current)) {
                    preserved++;
                } else {
                    changes.add(change(Change.Category.CONFIGURATION, Change.Kind.MERGE, p, null,
                            PackFile.generated(p, merged.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
                }
                continue;
            }
            if (onDisk == null) {
                String old = t.projectId() != null ? orphanByProject.get(t.projectId()) : null;
                if (old == null && t.isModJar()) old = orphanByStem.get(stemOf(p));
                if (old != null && consumed.add(old)) {
                    changes.add(change(config ? Change.Category.CONFIGURATION : Change.Category.UPDATED, Change.Kind.REPLACE, p, old, t));
                    continue;
                }
                String dup = null;
                if (t.isModJar()) {
                    dup = unmanagedJarByStem.get(stemOf(p));
                    if (dup == null && managed != null && managed.modId != null) dup = unmanagedJarByModId.get(managed.modId);
                }
                if (dup != null && !consumed.contains(dup)) {
                    consumed.add(dup);
                    if (kept) {
                        preserved++;
                    } else {
                        changes.add(change(Change.Category.CONFLICT, Change.Kind.CONFLICT_DUPLICATE, p, dup, t));
                    }
                    continue;
                }
                changes.add(change(config ? Change.Category.CONFIGURATION : Change.Category.NEW, Change.Kind.INSTALL, p, null, t));
                continue;
            }
            // The file exists and differs from the target.
            if (managed != null) {
                boolean untouched = onDisk.equals(managed.sha512);
                boolean packChanged = !managed.sha512.equals(t.sha512());
                if (untouched || !config) {
                    changes.add(change(config ? Change.Category.CONFIGURATION : Change.Category.UPDATED, Change.Kind.REPLACE, p, null, t));
                } else if (kept || (own && !packChanged)) {
                    preserved++; // the player's settings
                } else if (own) {
                    Change c = change(Change.Category.CONFLICT, Change.Kind.CONFLICT_MODIFIED, p, null, t);
                    c.resolution = Change.Resolution.KEEP;
                    changes.add(c);
                } else {
                    changes.add(change(Change.Category.CONFLICT, packChanged ? Change.Kind.CONFLICT_MODIFIED : Change.Kind.CONFLICT_EDITED, p, null, t));
                }
            } else if (kept || own) {
                preserved++;
            } else {
                changes.add(change(Change.Category.CONFLICT, Change.Kind.CONFLICT_UNMANAGED, p, null, t));
            }
        }

        if (pack.allowedMods() != null) {
            for (String jar : listModJars()) {
                if (targets.containsKey(jar) || state.files.containsKey(jar) || consumed.contains(jar)) continue;
                ModMeta meta = local.modMeta(jar);
                if (meta == null || !meta.onBothSides() || pack.allowedMods().contains(meta.id())) continue; // the server checks the main id only
                ManagedState.Decision decision = state.decisions.get(jar);
                if (decision != null && decision.keep && decision.targetSha512.equals(local.sha512(jar))) {
                    preserved++;
                    continue;
                }
                changes.add(new Change(Change.Category.CONFLICT, Change.Kind.CONFLICT_EXTRA, jar, jar, null, meta.name(), meta.version(), null));
            }
        }

        for (Map.Entry<String, ManagedState.Entry> e : state.files.entrySet()) {
            String p = e.getKey();
            if (targets.containsKey(p) || consumed.contains(p)) continue;
            if (!SafePaths.isSafe(p, local.layout().gameDir)) {
                forgotten.add(p);
                continue;
            }
            String onDisk = local.sha512(p);
            if (onDisk == null || onDisk.equals("<directory>")) {
                forgotten.add(p);
            } else if (!PackFile.isConfigLike(p) || onDisk.equals(e.getValue().sha512)) {
                changes.add(removal(Change.Kind.REMOVE, p, e.getValue()));
            } else {
                changes.add(removal(Change.Kind.RELEASE, p, e.getValue()));
            }
        }
        return new ChangeReport(pack, state.packVersion, changes, adopted, forgotten, preserved, upToDate);
    }

    private Change change(Change.Category category, Change.Kind kind, String path, String oldPath, PackFile t) {
        String existing = oldPath != null ? oldPath : (local.exists(path) ? path : null);
        String name = null;
        String current = null;
        if (existing != null) {
            if (PackFile.isModJar(existing)) {
                ModMeta meta = local.modMeta(existing);
                if (meta != null) {
                    name = meta.name();
                    current = meta.version();
                }
            }
            ManagedState.Entry m = state.files.get(existing);
            if (current == null && m != null) current = m.version;
            if (name == null && m != null) name = m.name;
            if (current == null && PackFile.isModJar(existing)) current = ModMeta.guessFromFileName(fileName(existing)).version();
        }
        String targetVersion = null;
        if (t.isModJar()) {
            ModMeta.NameGuess guess = ModMeta.guessFromFileName(t.fileName());
            targetVersion = guess.version();
            if (name == null) name = guess.name();
        }
        if (name == null) name = t.fileName();
        return new Change(category, kind, path, oldPath, t, name, current, targetVersion);
    }

    private Change removal(Change.Kind kind, String path, ManagedState.Entry entry) {
        String name = entry.name;
        String version = entry.version;
        if (PackFile.isModJar(path)) {
            ModMeta meta = local.modMeta(path);
            if (meta != null) {
                name = meta.name();
                version = meta.version();
            }
            if (name == null) name = ModMeta.guessFromFileName(fileName(path)).name();
        }
        if (name == null) name = fileName(path);
        return new Change(Change.Category.REMOVED, kind, path, null, null, name, version, null);
    }

    private static ManagedState.Entry entryFor(PackFile t, ManagedState.Entry previous) {
        ManagedState.Entry e = new ManagedState.Entry(t.sha512(), t.size());
        e.project = t.projectId();
        if (previous != null && t.sha512().equals(previous.sha512)) {
            e.modId = previous.modId;
            e.name = previous.name;
            e.version = previous.version;
        }
        return e;
    }

    private List<String> listModJars() throws IOException {
        Path mods = local.layout().game("mods");
        List<String> jars = new ArrayList<>();
        if (!Files.isDirectory(mods)) return jars;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(mods)) {
            for (Path f : stream) {
                String name = f.getFileName().toString();
                if (Files.isRegularFile(f) && name.toLowerCase(Locale.ROOT).endsWith(".jar")) jars.add("mods/" + name);
            }
        }
        return jars;
    }

    static String stemOf(String path) {
        return ModMeta.guessFromFileName(fileName(path)).stem();
    }

    static String fileName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }
}
