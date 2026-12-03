package com.qqqlink.updater;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** SHA-1 / SHA-512 helpers. */
public final class Hashes {
    private static final Pattern SHA1 = Pattern.compile("[0-9a-f]{40}");
    private static final Pattern SHA512 = Pattern.compile("[0-9a-f]{128}");

    private Hashes() {}

    public static boolean isSha1(String s) { return s != null && SHA1.matcher(s).matches(); }

    public static boolean isSha512(String s) { return s != null && SHA512.matcher(s).matches(); }

    public static MessageDigest sha1() { return digest("SHA-1"); }

    public static MessageDigest sha512() { return digest("SHA-512"); }

    public static MessageDigest sha256() { return digest("SHA-256"); }

    private static MessageDigest digest(String alg) {
        try {
            return MessageDigest.getInstance(alg);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(alg + " unavailable", e);
        }
    }

    public static String hex(byte[] bytes) { return HexFormat.of().formatHex(bytes); }

    /** Both digests of a file, computed in one pass. */
    public record Pair(String sha1, String sha512, long size) {}

    public static Pair hashFile(Path file) throws IOException {
        MessageDigest s1 = sha1();
        MessageDigest s512 = sha512();
        long size = 0;
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(file)) {
            int n;
            while ((n = in.read(buffer)) > 0) {
                s1.update(buffer, 0, n);
                s512.update(buffer, 0, n);
                size += n;
            }
        }
        return new Pair(hex(s1.digest()), hex(s512.digest()), size);
    }

    public static String sha512(Path file) throws IOException {
        return hashFile(file).sha512();
    }

    public static String sha256(Path file) throws IOException {
        MessageDigest d = sha256();
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(file)) {
            int n;
            while ((n = in.read(buffer)) > 0) d.update(buffer, 0, n);
        }
        return hex(d.digest());
    }
}
