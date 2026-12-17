package com.jerbe.jianyin.download;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.DigestException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public record PendingUpdate(File file, AppRelease release, String checksum) {
    private static final Pattern NAME = Pattern.compile("update-[a-zA-Z0-9-]+\\.apk");
    private static final long MAX_AGE = TimeUnit.HOURS.toMillis(24);

    public static PendingUpdate stage(File cache, AppRelease release, String checksum, byte[] apk)
            throws IOException, DigestException {
        if (!release.verifies(apk, checksum)) throw new DigestException("更新包校验失败");
        File file = File.createTempFile("update-", ".apk", cache);
        try {
            Files.write(file.toPath(), apk);
            return new PendingUpdate(file, release, checksum);
        } catch (IOException | RuntimeException failure) {
            discard(file);
            throw failure;
        }
    }

    public static PendingUpdate restore(File cache, String name, AppRelease release, String checksum) {
        if (name == null || !NAME.matcher(name).matches() || checksum == null) {
            throw new IllegalArgumentException("无效的更新缓存");
        }
        return new PendingUpdate(new File(cache, name), release, checksum);
    }

    public byte[] readVerified() throws IOException {
        if (expired(file) || file.length() != release.size()) throw new IOException("更新包已过期或不完整");
        try (InputStream in = Files.newInputStream(file.toPath())) {
            byte[] apk = in.readNBytes(release.size() + 1);
            if (!release.verifies(apk, checksum)) throw new IOException("更新包校验失败");
            return apk;
        }
    }

    public static void prune(File cache) {
        File[] files = cache.listFiles((dir, name) -> NAME.matcher(name).matches());
        if (files != null) for (File file : files) if (expired(file)) discard(file);
    }

    private static boolean expired(File file) {
        long age = System.currentTimeMillis() - file.lastModified();
        return age < 0 || age >= MAX_AGE;
    }

    public void discard() {
        discard(file);
    }

    private static void discard(File file) {
        try { Files.deleteIfExists(file.toPath()); }
        catch (IOException ignored) {}
    }
}
