package com.jerbe.jianyin.download;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Looper;
import android.os.MessageQueue;
import android.os.ParcelFileDescriptor;

import com.jerbe.jianyin.BuildConfig;
import com.jerbe.jianyin.ime.DictionaryStore.Pack;
import com.jerbe.jianyin.ime.DictionaryStore.Source;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileDescriptor;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.HttpsURLConnection;

public final class DownloadProvider extends ContentProvider {
    public static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".downloads";
    public static final int MAX_BYTES = 96 * 1024 * 1024;
    public static final Uri CHECK = endpoint("latest");
    private static final Uri APK = endpoint("apk");
    private static final String REPO = "jerbe/jianyin-ime";

    private static Uri endpoint(String path) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(path).build();
    }

    public static Uri uri(Pack pack) { return endpoint(pack.id); }

    public static Uri update(AppRelease release) {
        return APK.buildUpon().appendPath(release.tag()).appendPath(Integer.toString(release.size()))
                .appendQueryParameter("id", Long.toString(release.assetId()))
                .appendQueryParameter("digest", release.digest()).build();
    }

    public static DataInputStream open(ContentResolver resolver, Uri uri, CancellationSignal cancellation) throws IOException {
        cancellation.throwIfCanceled();
        ParcelFileDescriptor reader = resolver.openFileDescriptor(uri, "r", cancellation);
        if (reader == null) throw new IOException("无法打开下载通道");
        cancellation.setOnCancelListener(() -> {
            try { reader.close(); }
            catch (IOException ignored) {}
        });
        return new DataInputStream(new ParcelFileDescriptor.AutoCloseInputStream(reader));
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if ("r".equals(mode)) {
            if (CHECK.equals(uri)) return stream((task, out) -> task.release().write(out));
            if (uri.getPathSegments().size() == 3 && "apk".equals(uri.getPathSegments().get(0))) {
                return stream((task, out) -> task.downloadUpdate(uri, out));
            }
            for (Pack pack : Pack.values()) {
                if (pack.source != Source.LOCAL && uri(pack).equals(uri)) {
                    return stream((task, out) -> task.downloadDictionary(pack, out));
                }
            }
        }
        throw new FileNotFoundException("无效下载请求");
    }

    private interface Request {
        void send(Transfer task, DataOutputStream out) throws IOException, JSONException;
    }

    private static ParcelFileDescriptor stream(Request request) throws FileNotFoundException {
        try {
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createReliablePipe();
            new Transfer(request, pipe[1]).start();
            return pipe[0];
        } catch (IOException error) {
            throw new FileNotFoundException("无法开始下载");
        }
    }

    private static final class Transfer extends Thread {
        private final Request request;
        private final ParcelFileDescriptor writer;
        private volatile boolean cancelled;
        private final AtomicReference<HttpsURLConnection> active = new AtomicReference<>();

        Transfer(Request request, ParcelFileDescriptor writer) {
            super("jianyin-download");
            this.request = request;
            this.writer = writer;
        }

        @Override public void run() {
            MessageQueue queue = Looper.getMainLooper().getQueue();
            FileDescriptor fd = writer.getFileDescriptor();
            queue.addOnFileDescriptorEventListener(fd, MessageQueue.OnFileDescriptorEventListener.EVENT_ERROR,
                    (descriptor, events) -> {
                        cancelled = true;
                        HttpsURLConnection connection = active.getAndSet(null);
                        interrupt();
                        if (connection != null) new Thread(connection::disconnect, "jianyin-disconnect").start();
                        return 0;
                    });
            DataOutputStream out = new DataOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(writer));
            boolean success = false;
            try {
                checkCancelled();
                request.send(this, out);
                success = true;
            } catch (IOException | JSONException | RuntimeException ignored) {
            } finally {
                queue.removeOnFileDescriptorEventListener(fd);
                try {
                    if (success) out.close();
                    else writer.closeWithError("下载失败");
                } catch (IOException ignored) {}
            }
        }

        private void checkCancelled() throws InterruptedIOException {
            if (cancelled || isInterrupted()) throw new InterruptedIOException();
        }

        private void disconnect(HttpsURLConnection connection) {
            if (active.compareAndSet(connection, null)) connection.disconnect();
        }

        private HttpsURLConnection connect(String address, boolean contents, boolean releaseAsset) throws IOException {
            checkCancelled();
            HttpsURLConnection connection = (HttpsURLConnection) new URL(address).openConnection();
            active.set(connection);
            try {
                checkCancelled();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(7000);
                connection.setReadTimeout(20000);
                connection.setUseCaches(false);
                if (contents) {
                    connection.setRequestProperty("Accept", "application/vnd.github.raw+json");
                }
                int status = connection.getResponseCode();
                checkCancelled();
                if (releaseAsset && status == 302) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException();
                    URL redirect = new URL(location);
                    if (!"https".equals(redirect.getProtocol()) || redirect.getUserInfo() != null
                            || redirect.getPort() != -1 || !"release-assets.githubusercontent.com".equals(redirect.getHost())) {
                        throw new IOException();
                    }
                    disconnect(connection);
                    return connect(location, false, false);
                }
                if (status != 200) throw new IOException();
                return connection;
            } catch (IOException | RuntimeException error) {
                disconnect(connection);
                throw error;
            }
        }

        private void downloadDictionary(Pack pack, DataOutputStream out) throws IOException {
            HttpsURLConnection connection;
            try {
                connection = connect(pack.contentsUrl(), true, false);
            } catch (IOException unavailable) {
                checkCancelled();
                connection = connect(pack.downloadUrl(), false, false);
            }
            transfer(connection, MAX_BYTES, true, out);
        }

        private void transfer(HttpsURLConnection connection, int limit, boolean prefixLength, DataOutputStream out)
                throws IOException {
            try {
                long size = connection.getContentLengthLong();
                if (size == 0 || size > limit) throw new IOException();
                if (prefixLength) out.writeLong(size);
                try (InputStream in = connection.getInputStream()) {
                    byte[] buffer = new byte[65536];
                    int total = 0, n;
                    while ((n = in.read(buffer)) != -1) {
                        checkCancelled();
                        total += n;
                        if (total > limit) throw new IOException();
                        out.write(buffer, 0, n);
                    }
                    if (total == 0 || (size >= 0 && total != size)) throw new IOException();
                }
            } finally {
                disconnect(connection);
            }
        }

        private String text(String address, int limit, boolean asset) throws IOException {
            HttpsURLConnection connection = connect(address, false, asset);
            try (InputStream in = connection.getInputStream()) {
                byte[] data = readLimited(in, limit + 1);
                checkCancelled();
                if (data.length == 0 || data.length > limit) throw new IOException();
                return new String(data, StandardCharsets.UTF_8);
            } finally {
                disconnect(connection);
            }
        }

        private byte[] readLimited(InputStream in, int limit) throws IOException {
            byte[] data = new byte[limit];
            int offset = 0;
            while (offset < data.length) {
                int count = in.read(data, offset, data.length - offset);
                if (count < 0) break;
                if (count == 0) continue;
                offset += count;
            }
            return offset == data.length ? data : java.util.Arrays.copyOf(data, offset);
        }

        private AppRelease release() throws IOException, JSONException {
            JSONObject json = new JSONObject(text("https://api.github.com/repos/" + REPO + "/releases/latest", 262144, false));
            if (json.getBoolean("draft") || json.getBoolean("prerelease")) throw new IOException();
            String tag = json.getString("tag_name");
            AppRelease.versionCode(tag);
            String filename = AppRelease.filename(tag);
            JSONArray assets = json.getJSONArray("assets");
            AppRelease release = null;
            boolean checksum = false;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                if (!"uploaded".equals(asset.optString("state"))) continue;
                String name = asset.getString("name");
                if (filename.equals(name)) {
                    release = new AppRelease(tag, asset.getLong("id"), Math.toIntExact(asset.getLong("size")),
                            asset.isNull("digest") ? "" : asset.getString("digest"));
                } else if ((filename + ".sha256").equals(name)) {
                    checksum = asset.getLong("size") > 0 && asset.getLong("size") <= 256;
                }
            }
            if (release == null || !checksum) throw new IOException();
            return release;
        }

        private void downloadUpdate(Uri expected, DataOutputStream out) throws IOException, JSONException {
            AppRelease release = release();
            release.write(out);
            if (!expected.equals(update(release))) return;
            String url = "https://github.com/" + REPO + "/releases/download/" + release.tag()
                    + "/" + AppRelease.filename(release.tag());
            String checksum = text(url + ".sha256", 256, true);
            out.writeUTF(checksum);
            if (!release.acceptsChecksum(checksum)) return;
            checkCancelled();
            transfer(connect(url, false, true), release.size(), false, out);
        }
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new UnsupportedOperationException(); }
}
