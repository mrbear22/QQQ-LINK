package com.qqqlink.core;

import com.qqqlink.updater.Layout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Files that belong to the player once they exist: game options, keybinds, graphics and minimap
 * settings, and configs that mods rewrite on every launch. The pack's copy is installed when the
 * file is missing; after that QQQ-LINK never overwrites it on its own. Only when the pack ships a
 * new version of such a file is it shown in the review, with "keep mine" preselected.
 *
 * <p>Players can add their own patterns to {@code .qqq-link/ignore.txt}, one per line: {@code *}
 * matches within a folder, {@code **} across folders, {@code #} starts a comment.
 */
public final class PersonalFiles {
    /** Built-in patterns. Measured on the QQQ Craft pack: these files change by themselves in play. */
    static final List<String> BUILT_IN = List.of(
            // vanilla game settings, keybinds, server list
            "options.txt", "optionsof.txt", "optionsshaders.txt", "servers.dat",
            // client configs of any mod (DAP's own settings screen writes config/coopmoves_client.json; its
            // config/coopmoves.json switches moves and network payloads on both sides, so it stays the pack's)
            "config/**-client.*", "config/**-client-*", "config/**_client.*", "config/**.client.*", "config/**/client.*",
            // graphics
            "config/sodium-options.json", "config/sodium-extra-options.json", "config/sodium-extra.properties",
            "config/sodium-fingerprint.json", "config/iris.properties", "config/fabric/indigo-renderer.properties",
            // client-only mods
            "config/MouseTweaks.cfg", "config/WalksyLib/**", "config/badoptimizations.txt", "config/bobby.conf", "config/brb.toml",
            "config/chat_heads.json5", "config/dynamic_fps.json", "config/f5zoom.toml", "config/fallingleaves.json",
            "config/immediatelyfast.json", "config/lambdynlights.toml", "config/modmenu.json", "config/moreculling.toml",
            "config/shieldfixes.json", "config/zoomify.json",
            // maps and waypoints
            "config/xaero/**/profiles/**", "config/xaero*.txt", "xaero/**", "XaeroWaypoints/**", "journeymap/**",
            // HUD, audio, voice chat and other per-player settings
            "config/jade/**", "config/sound_physics_remastered/**",
            "config/voicechat/category-volumes.properties", "config/voicechat/player-volumes.properties",
            "config/voicechat/username-cache.json", "config/appleskin.json5", "config/emi.css", "config/entityculling.json",
            "config/fzzy_config/keybinds.toml", "config/inventorymanagement.toml", "config/libgui.json5",
            "config/notenoughanimations.json", "config/simple-rpc/**", "config/simplytooltips/**", "config/skinlayers.json",
            "config/talkbubbles.json5", "config/trender.json", "config/voicemouth.json",
            // rewritten by their mods on every launch
            "config/c2me.toml", "config/vmp.properties", "config/naturalist-*.properties");

    private final List<Pattern> patterns = new ArrayList<>();

    public PersonalFiles(List<String> globs) {
        for (String g : globs) add(g);
    }

    /** Built-in patterns plus the player's {@code .qqq-link/ignore.txt}, if present. */
    public static PersonalFiles load(Layout layout) {
        List<String> globs = new ArrayList<>(BUILT_IN);
        Path file = layout.ignoreFile;
        if (Files.isRegularFile(file)) {
            try {
                globs.addAll(Files.readAllLines(file, StandardCharsets.UTF_8));
            } catch (IOException e) {
                // unreadable list: the built-in patterns still apply
            }
        }
        return new PersonalFiles(globs);
    }

    private void add(String glob) {
        String g = glob.strip().replace('\\', '/');
        if (g.isEmpty() || g.startsWith("#")) return;
        while (g.startsWith("/")) g = g.substring(1);
        if (g.endsWith("/")) g += "**";
        patterns.add(Pattern.compile(toRegex(g), Pattern.CASE_INSENSITIVE));
    }

    public boolean matches(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        for (Pattern pattern : patterns) if (pattern.matcher(p).matches()) return true;
        return false;
    }

    static String toRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                    sb.append(".*");
                    i++;
                } else {
                    sb.append("[^/]*");
                }
            } else if (c == '?') {
                sb.append("[^/]");
            } else {
                sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return sb.toString();
    }
}
