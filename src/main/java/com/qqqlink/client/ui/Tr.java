package com.qqqlink.client.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.qqqlink.QqqLink;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Translations for the QQQ-LINK screens. Vanilla Minecraft only loads mod assets through Fabric
 * API's resource loader, which QQQ-LINK deliberately does not require, so the language files are
 * read directly from the mod jar. The game's selected language is used, with English as fallback.
 */
public final class Tr {
    private static final Map<String, Map<String, String>> LANGUAGES = new HashMap<>();

    private Tr() {}

    public static MutableText t(String key, Object... args) {
        String fullKey = QqqLink.MOD_ID + "." + key;
        String template = lookup(currentLanguage(), fullKey);
        if (template == null) template = lookup("en_us", fullKey);
        if (template == null) return Text.literal(fullKey);
        MutableText out = Text.empty();
        int argIndex = 0;
        int pos = 0;
        while (true) {
            int at = template.indexOf("%s", pos);
            if (at < 0) break;
            if (at > pos) out.append(template.substring(pos, at));
            Object arg = argIndex < args.length ? args[argIndex++] : "";
            out.append(arg instanceof Text text ? text : Text.literal(String.valueOf(arg)));
            pos = at + 2;
        }
        if (pos < template.length()) out.append(template.substring(pos));
        return out;
    }

    private static String currentLanguage() {
        try {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client != null && client.getLanguageManager() != null) return client.getLanguageManager().getLanguage();
        } catch (RuntimeException ignored) {
            // too early in startup: fall back to English
        }
        return "en_us";
    }

    private static synchronized String lookup(String language, String key) {
        return LANGUAGES.computeIfAbsent(language, Tr::load).get(key);
    }

    private static Map<String, String> load(String language) {
        Map<String, String> map = new HashMap<>();
        String path = "/assets/" + QqqLink.MOD_ID + "/lang/" + language + ".json";
        try (InputStream in = Tr.class.getResourceAsStream(path)) {
            if (in == null) return map;
            JsonObject json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : json.entrySet()) map.put(e.getKey(), e.getValue().getAsString());
        } catch (Exception e) {
            QqqLink.LOG.warn("Could not read {}", path, e);
        }
        return map;
    }
}
