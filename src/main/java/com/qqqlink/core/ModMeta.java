package com.qqqlink.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Identity of a Fabric mod jar, read from its {@code fabric.mod.json}. */
public record ModMeta(String id, String name, String version, List<String> provides, String environment) {

    /** Loaded on both sides ({@code "*"}), so the server's mod check counts it; client- and server-only mods are skipped there. */
    public boolean onBothSides() {
        return environment == null || environment.equals("*");
    }


    /** Returns null when the file is not a readable Fabric mod. Never throws. */
    public static ModMeta read(Path jar) {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry e = zip.getEntry("fabric.mod.json");
            if (e == null || e.getSize() > (4 << 20)) return null;
            try (InputStream in = new MrpackReader.LimitedInputStream(zip.getInputStream(e), 4 << 20)) {
                JsonObject o = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                String id = str(o, "id");
                if (id == null) return null;
                List<String> provides = new ArrayList<>();
                if (o.has("provides") && o.get("provides").isJsonArray()) {
                    for (JsonElement p : o.getAsJsonArray("provides")) if (p.isJsonPrimitive()) provides.add(p.getAsString());
                }
                String name = str(o, "name");
                return new ModMeta(id, name == null ? id : name, str(o, "version"), List.copyOf(provides), str(o, "environment"));
            }
        } catch (Exception ex) {
            return null;
        }
    }

    public List<String> allIds() {
        List<String> ids = new ArrayList<>(provides.size() + 1);
        ids.add(id);
        ids.addAll(provides);
        return ids;
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    /** Best-effort split of a jar file name like {@code sodium-fabric-0.6.0+mc1.21.1.jar}. */
    public record NameGuess(String name, String version, String stem) {}

    public static NameGuess guessFromFileName(String fileName) {
        String base = fileName;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        String[] tokens = base.split("[-_ ]");
        List<String> nameTokens = new ArrayList<>();
        int i = 0;
        for (; i < tokens.length; i++) {
            String t = tokens[i];
            if (!t.isEmpty() && (Character.isDigit(t.charAt(0)) || (t.length() > 1 && (t.charAt(0) == 'v' || t.charAt(0) == 'V') && Character.isDigit(t.charAt(1)))
                    || t.toLowerCase(Locale.ROOT).startsWith("mc1"))) break;
            String lower = t.toLowerCase(Locale.ROOT);
            boolean loaderToken = lower.equals("fabric") || lower.equals("quilt") || lower.equals("forge") || lower.equals("neoforge");
            if (lower.isEmpty() || (loaderToken && i > 0)) continue;
            nameTokens.add(t);
        }
        StringBuilder version = new StringBuilder();
        for (int j = i; j < tokens.length; j++) {
            if (version.length() > 0) version.append('-');
            version.append(tokens[j]);
        }
        String name = nameTokens.isEmpty() ? base : String.join(" ", nameTokens);
        if (!name.isEmpty()) name = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        String stem = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return new NameGuess(name, version.length() == 0 ? null : version.toString(), stem);
    }
}
