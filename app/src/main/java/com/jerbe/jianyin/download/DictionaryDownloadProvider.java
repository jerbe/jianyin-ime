package com.jerbe.jianyin.download;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import com.jerbe.jianyin.ime.DictionaryStore.Pack;
import com.jerbe.jianyin.ime.DictionaryStore.Source;

import java.io.DataOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

public final class DictionaryDownloadProvider extends ContentProvider {
    public static final String AUTHORITY = "com.jerbe.jianyin.dictionaries";
    public static final int MAX_BYTES = 96 * 1024 * 1024;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    public static Uri uri(Pack pack) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(pack.id).build();
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if ("r".equals(mode)) {
            for (Pack pack : Pack.values()) {
                if (pack.source == Source.LOCAL || !uri(pack).equals(uri)) continue;
                try {
                    ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createReliablePipe();
                    worker.execute(() -> download(pack, pipe[1]));
                    return pipe[0];
                } catch (IOException error) {
                    throw new FileNotFoundException("无法开始下载");
                }
            }
        }
        throw new FileNotFoundException("无效词库");
    }

    private static HttpsURLConnection connect(String address, boolean contents) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(address).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(7000);
            connection.setReadTimeout(20000);
            connection.setUseCaches(false);
            if (contents) {
                connection.setRequestProperty("Accept", "application/vnd.github.raw+json");
            }
            if (connection.getResponseCode() != 200) throw new IOException();
            return connection;
        } catch (IOException | RuntimeException error) {
            connection.disconnect();
            throw error;
        }
    }

    private static void download(Pack pack, ParcelFileDescriptor destination) {
        HttpsURLConnection connection = null;
        try {
            try {
                connection = connect(pack.contentsUrl(), true);
            } catch (IOException unavailable) {
                connection = connect(pack.downloadUrl(), false);
            }
            long size = connection.getContentLengthLong();
            if (size == 0 || size > MAX_BYTES) throw new IOException();
            DataOutputStream out = new DataOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(destination));
            out.writeLong(size);
            try (InputStream in = connection.getInputStream()) {
                byte[] buffer = new byte[65536];
                int total = 0, n;
                while ((n = in.read(buffer)) != -1) {
                    total += n;
                    if (total > MAX_BYTES) throw new IOException();
                    out.write(buffer, 0, n);
                }
                if (total == 0 || (size >= 0 && total != size)) throw new IOException();
            }
            out.close();
        } catch (IOException | RuntimeException error) {
            try { destination.closeWithError("下载失败"); }
            catch (IOException ignored) {}
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new UnsupportedOperationException(); }
}
