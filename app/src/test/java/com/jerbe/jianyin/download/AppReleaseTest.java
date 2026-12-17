package com.jerbe.jianyin.download;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.security.DigestException;
import java.util.Arrays;
import java.util.List;

public final class AppReleaseTest {
    private static final long ASSET_ID = 4_000_000_001L;

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    private static void reject(String tag, int size, String digest) {
        try {
            new AppRelease(tag, ASSET_ID, size, digest);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Accepted invalid release: " + tag + " " + size + " " + digest);
    }

    private static void rejectCache(PendingUpdate update) throws IOException {
        try {
            update.readVerified();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("Accepted invalid update cache");
    }

    private static void checkCache(AppRelease release, byte[] apk, String checksum) throws Exception {
        File cache = Files.createTempDirectory("jianyin-update").toFile();
        try {
            try {
                PendingUpdate.stage(cache, release, checksum, new byte[apk.length]);
                throw new AssertionError("Staged a modified update");
            } catch (DigestException expected) {
                check(cache.list().length == 0, "No unverified APK on disk");
            }
            PendingUpdate staged = PendingUpdate.stage(cache, release, checksum, apk);
            String name = staged.file().getName();
            PendingUpdate restored = PendingUpdate.restore(cache, name, release, checksum);
            PendingUpdate.prune(cache);
            check(Arrays.equals(apk, restored.readVerified()), "Offline permission return");
            try {
                PendingUpdate.restore(cache, "../" + name, release, checksum);
                throw new AssertionError("Accepted an external cache path");
            } catch (IllegalArgumentException expected) {
                check(staged.file().exists(), "Cache isolation");
            }
            Files.write(staged.file().toPath(), new byte[apk.length]);
            rejectCache(restored);
            Files.write(staged.file().toPath(), new byte[1]);
            rejectCache(restored);
            staged.discard();
            rejectCache(restored);
            PendingUpdate old = PendingUpdate.stage(cache, release, checksum, apk);
            Files.setLastModifiedTime(old.file().toPath(), FileTime.fromMillis(1000));
            rejectCache(old);
            PendingUpdate.prune(cache);
            check(!old.file().exists(), "Expired cache cleanup");
        } finally {
            for (File file : cache.listFiles()) Files.delete(file.toPath());
            Files.delete(cache.toPath());
        }
    }

    public static void main(String[] args) throws Exception {
        String tag = "v0.1.7";
        check(AppRelease.versionCode("v0.0.1") == 1, "First release");
        check(AppRelease.versionCode(tag) == 107, "Release metadata");
        check(AppRelease.versionCode("v0.1.10") > AppRelease.versionCode("v0.1.9"), "Numeric order");
        check(AppRelease.versionCode("v1.0.0") > AppRelease.versionCode("v0.99.99"), "Major version");
        check(AppRelease.versionCode("v210000.0.0") == 2_100_000_000, "Version limit");
        for (String invalid : List.of("v0.0.0", "0.1.7", "v01.1.7", "v0.1.07", "v0.1.7-rc.1",
                "v0.1.7/other", "v0.100.0", "v1.0.100", "v210000.0.1", "v1000000.0.0")) {
            reject(invalid, 1, "");
        }
        reject(tag, 0, "");
        reject(tag, 1_000_001, "");
        reject(tag, 1_000_000, "sha256:wrong");
        check(new AppRelease(tag, ASSET_ID, 1_000_000, "").size() == 1_000_000, "APK limit");

        String hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        String checksum = hash + "  JianYin-ime-v0.1.7.apk";
        byte[] apk = "abc".getBytes(StandardCharsets.US_ASCII);
        AppRelease release = new AppRelease(tag, ASSET_ID, apk.length, "sha256:" + hash);
        try {
            new AppRelease(tag, 0, apk.length, "");
            throw new AssertionError("Accepted missing asset ID");
        } catch (IllegalArgumentException expected) {
            check(release.assetId() == ASSET_ID, "Full asset ID");
        }
        AppRelease original = new AppRelease(tag, ASSET_ID, apk.length, "");
        AppRelease replacement = new AppRelease(tag, ASSET_ID + 1, apk.length, "");
        check(!original.equals(replacement), "Re-upload with equal size and no API digest");
        check(release.acceptsChecksum(checksum + "\n"), "Published checksum before APK request");
        check(!release.acceptsChecksum(checksum.replace(hash, "0".repeat(64))), "Conflicting API digest");
        check(!original.acceptsChecksum(checksum.replace(hash, "g".repeat(64))), "Invalid hash alphabet");
        check(!original.acceptsChecksum(checksum.replace(".apk", ".zip")), "Invalid file name");
        check(!original.acceptsChecksum(checksum + "\n" + checksum), "Extra checksum");
        check(!original.acceptsChecksum(checksum + "\u0000"), "Unexpected checksum suffix");
        check(release.matches("0.1.7", 107, 106), "New release");
        check(!release.matches("0.1.7", 107, 107), "Same version");
        check(!release.matches("0.1.7", 107, 108), "Downgrade");
        check(!release.matches("0.1.8", 107, 106), "Version name mismatch");
        check(!release.matches("0.1.7", 108, 106), "Version code mismatch");
        check(release.verifies(apk, checksum + "\n"), "Published checksum");
        check(new AppRelease(tag, ASSET_ID, 3, "").verifies(apk, checksum + "\r\n"), "Optional API digest");
        check(!release.verifies(apk, checksum.replace("0.1.7", "0.1.8")), "Wrong file");
        check(!release.verifies(apk, checksum.replace(hash, "0".repeat(64))), "Wrong checksum");
        check(!release.verifies(apk, checksum + "\n" + checksum), "Multiple checksums");
        check(!release.verifies(new byte[] {1, 2, 3}, checksum), "Modified APK");
        check(!new AppRelease(tag, ASSET_ID, 4, "").verifies(apk, checksum), "Truncated APK");
        check(!new AppRelease(tag, ASSET_ID, 3, "sha256:" + "0".repeat(64)).verifies(apk, checksum), "API digest mismatch");

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        release.write(new DataOutputStream(bytes));
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        check(release.equals(AppRelease.read(in)) && in.read() == -1, "Download process metadata");
        checkCache(release, apk, checksum);
        System.out.println("App update version, integrity, transfer and offline recovery checks passed.");
    }
}
