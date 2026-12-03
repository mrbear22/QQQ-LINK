package com.qqqlink.updater;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * The installation plan handed from the game to the updater process. A plain tab-separated text
 * file so the updater needs no JSON library. The trailing END line proves the file is complete.
 *
 * <pre>
 * QQQLINK-PLAN  1
 * PACK          name  version
 * INSTALL       sha512  stagedName  destPath
 * REMOVE        destPath
 * END
 * </pre>
 */
public final class Plan {
    public static final String MAGIC = "QQQLINK-PLAN";
    public static final int FORMAT = 1;

    public sealed interface Op permits Install, Remove {
        String dest();
    }

    /** Move the verified staged file {@code stagedName} to {@code dest}, replacing what is there. */
    public record Install(String sha512, String stagedName, String dest) implements Op {}

    /** Move {@code dest} into the backup directory. */
    public record Remove(String dest) implements Op {}

    public final String packName;
    public final String packVersion;
    public final List<Op> ops;

    public Plan(String packName, String packVersion, List<Op> ops) {
        this.packName = packName;
        this.packVersion = packVersion;
        this.ops = List.copyOf(ops);
    }

    public long installCount() { return ops.stream().filter(o -> o instanceof Install).count(); }

    public long removeCount() { return ops.stream().filter(o -> o instanceof Remove).count(); }

    public void write(Path file) throws IOException {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(file.getParent());
        try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            w.write(MAGIC + "\t" + FORMAT + "\n");
            w.write("PACK\t" + clean(packName) + "\t" + clean(packVersion) + "\n");
            for (Op op : ops) {
                if (op instanceof Install i) {
                    w.write("INSTALL\t" + i.sha512() + "\t" + field(i.stagedName()) + "\t" + field(i.dest()) + "\n");
                } else if (op instanceof Remove r) {
                    w.write("REMOVE\t" + field(r.dest()) + "\n");
                }
            }
            w.write("END\n");
        }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** Reads and fully validates a plan against {@code layout}. */
    public static Plan read(Path file, Layout layout) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (lines.isEmpty() || !lines.get(0).equals(MAGIC + "\t" + FORMAT)) throw new IOException("Not a QQQ-LINK plan (bad header)");
        if (!lines.get(lines.size() - 1).equals("END")) throw new IOException("Plan file is incomplete");
        String name = "?";
        String version = "?";
        List<Op> ops = new ArrayList<>();
        for (int n = 1; n < lines.size() - 1; n++) {
            String[] f = lines.get(n).split("\t", -1);
            switch (f[0]) {
                case "PACK" -> {
                    if (f.length != 3) throw new IOException("Bad PACK line " + n);
                    name = f[1];
                    version = f[2];
                }
                case "INSTALL" -> {
                    if (f.length != 4) throw new IOException("Bad INSTALL line " + n);
                    if (!Hashes.isSha512(f[1])) throw new IOException("Bad hash on line " + n);
                    if (!f[2].matches("[0-9a-f]{16,128}(\\.[a-z0-9]{1,8})?")) throw new IOException("Bad staged name on line " + n);
                    ops.add(new Install(f[1], f[2], SafePaths.requireSafe(f[3], layout.gameDir)));
                }
                case "REMOVE" -> {
                    if (f.length != 2) throw new IOException("Bad REMOVE line " + n);
                    ops.add(new Remove(SafePaths.requireSafe(f[1], layout.gameDir)));
                }
                default -> throw new IOException("Unknown plan line " + n);
            }
        }
        return new Plan(name, version, ops);
    }

    private static String field(String s) {
        if (s.indexOf('\t') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("Path contains a tab or newline: " + s);
        }
        return s;
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("[\\t\\r\\n]", " ");
    }
}
