package com.jerbe.jianyin.download;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record AppRelease(String tag, long assetId, int size, String digest) {
    private static final Pattern CHECKSUM = Pattern.compile("([0-9a-f]{64})  ([^\\r\\n]+)\\r?\\n?");
    private static final Pattern TAG = Pattern.compile("v(0|[1-9][0-9]{0,5})\\.(0|[1-9][0-9]?)\\.(0|[1-9][0-9]?)");

    public AppRelease {
        versionCode(tag);
        if (assetId <= 0 || size <= 0 || size > 1_000_000 || (!digest.isEmpty() && !digest.matches("sha256:[0-9a-f]{64}"))) {
            throw new IllegalArgumentException("Invalid release asset");
        }
    }

    public static int versionCode(String tag) {
        Matcher match = TAG.matcher(tag);
        if (!match.matches()) throw new IllegalArgumentException("Invalid release tag");
        long code = Long.parseLong(match.group(1)) * 10000 + Integer.parseInt(match.group(2)) * 100
                + Integer.parseInt(match.group(3));
        if (code < 1 || code > 2_100_000_000) throw new IllegalArgumentException("Invalid version code");
        return (int) code;
    }

    public static String filename(String tag) {
        return "JianYin-ime-" + tag + ".apk";
    }

    public boolean matches(String name, long code, long installedCode) {
        return tag.equals("v" + name) && code == versionCode(tag) && code > installedCode;
    }

    public boolean acceptsChecksum(String checksum) {
        Matcher match = CHECKSUM.matcher(checksum);
        return match.matches() && filename(tag).equals(match.group(2))
                && (digest.isEmpty() || digest.equals("sha256:" + match.group(1)));
    }

    public boolean verifies(byte[] apk, String checksum) {
        if (apk.length != size || !acceptsChecksum(checksum)) return false;
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(apk);
            String hash = String.format(Locale.ROOT, "%064x", new BigInteger(1, bytes));
            return checksum.startsWith(hash);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    void write(DataOutput out) throws IOException {
        out.writeUTF(tag);
        out.writeLong(assetId);
        out.writeInt(size);
        out.writeUTF(digest);
    }

    public static AppRelease read(DataInput in) throws IOException {
        return new AppRelease(in.readUTF(), in.readLong(), in.readInt(), in.readUTF());
    }
}
