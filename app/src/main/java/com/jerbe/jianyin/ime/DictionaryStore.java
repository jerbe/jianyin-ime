package com.jerbe.jianyin.ime;

import com.jerbe.jianyin.AndroidCompat;

import android.content.Context;
import android.content.ContentResolver;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.OpenableColumns;

import com.jerbe.jianyin.download.DownloadProvider;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class DictionaryStore {
    public enum Source {
        WANXIANG("万象词库", "amzxyz/rime-wanxiang-data", "wanxiang", "dicts/"),
        ICE("雾凇拼音", "iDvel/rime-ice", "main", "cn_dicts/"),
        RIME("袖珍拼音", "rime/rime-pinyin-simp", "master", ""),
        WUBI("五笔 86", "rime/rime-wubi", "master", ""),
        LOCAL("本地导入", "", "", "");

        public final String title, repo, path;
        private final String raw, contents, branch;

        Source(String title, String repo, String branch, String directory) {
            this.title = title;
            this.repo = repo.isEmpty() ? "" : "https://github.com/" + repo;
            this.branch = branch;
            path = branch.isEmpty() ? "" : branch + "/" + directory;
            raw = "https://raw.githubusercontent.com/" + repo + "/" + path;
            contents = "https://api.github.com/repos/" + repo + "/contents/" + directory;
        }
    }

    public enum Pack {
        JICHU(Source.WANXIANG, "基础词", 51_191_723),
        ZI(Source.WANXIANG, "单字", 616_595),
        DUOYIN(Source.WANXIANG, "多音字", 129_104),
        DIMING(Source.WANXIANG, "地名", 3_308_576),
        CUOYIN(Source.WANXIANG, "常见错音", 8_189),
        MINGREN(Source.WANXIANG, "名人", 671_508),
        YIREN(Source.WANXIANG, "艺人", 424_001),
        BASE(Source.ICE, "基础词", 16_609_293),
        EXT(Source.ICE, "扩展词", 11_923_708),
        PINYIN_SIMP(Source.RIME, "简体拼音", 1_266_216),
        WUBI86(Source.WUBI, "完整五笔码表", 2_289_545),
        LOCAL(Source.LOCAL, "自定义拼音", 0);

        public final String title;
        public final Source source;
        public final String id;
        private final int estimatedBytes;
        public final String sizeLabel;

        Pack(Source source, String title, int estimatedBytes) {
            this.title = title;
            this.source = source;
            this.estimatedBytes = estimatedBytes;
            sizeLabel = estimatedBytes > 0 ? "约 " + formatSize(estimatedBytes) : "";
            id = name().toLowerCase(Locale.ROOT);
        }

        private static String formatSize(long bytes) {
            if (bytes < 1024) return bytes + " B";
            if (bytes < 1024 * 1024) return Math.round(bytes / 1024.0) + " KiB";
            return String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576.0);
        }

        String downloadProgress(int received, long expected) {
            String total = expected > 0 ? formatSize(expected) : received <= estimatedBytes ? sizeLabel : "";
            return formatSize(received) + (total.isEmpty() ? "" : " / " + total);
        }

        public String filename() { return id + RimeReader.SUFFIX; }

        public String downloadUrl() {
            if (source == Source.LOCAL) throw new IllegalStateException();
            return source.raw + filename();
        }

        public String contentsUrl() {
            if (source == Source.LOCAL) throw new IllegalStateException();
            return source.contents + filename() + "?ref=" + source.branch;
        }
    }

    public record Installed(String version, int count, String hash, boolean enabled) {}
    private static final String DATABASE = "extensions.db";
    private static DictionaryStore instance;
    private final File temp;
    private final ContentResolver resolver;
    private final SQLiteOpenHelper helper;
    private final Executor main;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(task -> new Thread(() -> {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        task.run();
    }, "dictionary-import"));
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private final AtomicLong request = new AtomicLong();
    private Map<Pack, Installed> installed = AndroidCompat.map();
    private Runnable observer;
    private boolean busy;
    private CancellationSignal download;
    private String message = "";

    public static synchronized DictionaryStore get(Context context) {
        if (instance == null) instance = new DictionaryStore(context.getApplicationContext());
        return instance;
    }

    private DictionaryStore(Context context) {
        temp = new File(context.getCacheDir(), "pending" + RimeReader.SUFFIX);
        resolver = context.getContentResolver();
        main = new Handler(Looper.getMainLooper())::post;
        helper = new SQLiteOpenHelper(context, DATABASE, null, 2) {
            @Override public void onCreate(SQLiteDatabase db) {
                db.execSQL("CREATE TABLE packs(id TEXT PRIMARY KEY, version TEXT, count INTEGER, hash TEXT, enabled INTEGER)");
                db.execSQL("CREATE TABLE words(pack TEXT, word TEXT, code TEXT, letters TEXT, digits TEXT, initials TEXT, weight INTEGER, initial_digits TEXT)");
                for (String field : AndroidCompat.list("letters", "digits", "initials")) {
                    db.execSQL("CREATE INDEX by_" + field + " ON words(" + field + ",weight DESC)");
                }
                db.execSQL("CREATE INDEX by_pack ON words(pack)");
                indexInitialDigits(db);
            }

            @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
                db.execSQL("ALTER TABLE words ADD COLUMN initial_digits TEXT");
                try (Cursor rows = db.rawQuery("SELECT rowid,initials FROM words WHERE initials<>''", null);
                     SQLiteStatement update = db.compileStatement("UPDATE words SET initial_digits=? WHERE rowid=?")) {
                    while (rows.moveToNext()) {
                        update.bindString(1, PinyinDictionary.encode(rows.getString(1)));
                        update.bindLong(2, rows.getLong(0));
                        update.executeUpdateDelete();
                    }
                }
                indexInitialDigits(db);
            }

            private void indexInitialDigits(SQLiteDatabase db) {
                db.execSQL("CREATE INDEX by_initial_digits ON words(initial_digits,weight DESC) WHERE initial_digits IS NOT NULL");
            }
        };
        helper.setWriteAheadLoggingEnabled(true);
        if (context.getDatabasePath(DATABASE).isFile()) {
            busy = true;
            writer.execute(() -> {
                try { publish(""); }
                catch (RuntimeException error) { finish("扩展词库读取失败，已使用默认词库", AndroidCompat.map()); }
            });
        }
    }

    public void observe(Runnable listener) { observer = listener; }
    public Installed installed(Pack pack) { return installed.get(pack); }
    public boolean busy() { return busy; }
    public boolean canCancel() { return download != null && !download.isCanceled(); }
    public String message() { return message; }

    private void notifyChange() {
        if (observer != null) observer.run();
    }

    private void finish(String status, Map<Pack, Installed> packs) {
        main.execute(() -> {
            if (packs != null) installed = packs;
            cancelSearch();
            message = status;
            busy = false;
            download = null;
            notifyChange();
        });
    }

    private void publish(String status) {
        Map<Pack, Installed> packs = new EnumMap<>(Pack.class);
        try (Cursor cursor = helper.getReadableDatabase().rawQuery("SELECT id,version,count,hash,enabled FROM packs", null)) {
            while (cursor.moveToNext()) {
                Pack pack = Pack.valueOf(cursor.getString(0).toUpperCase(Locale.ROOT));
                packs.put(pack, new Installed(cursor.getString(1), cursor.getInt(2), cursor.getString(3), cursor.getInt(4) != 0));
            }
        }
        finish(status, packs);
    }

    public void install(Pack pack, Uri uri) {
        if (!"content".equals(uri.getScheme()) || DownloadProvider.AUTHORITY.equals(uri.getHost())) {
            message = "请通过系统文件选择器选择词库";
            notifyChange();
            return;
        }
        change(pack, uri);
    }

    public void download(Pack pack) {
        if (pack.source != Source.LOCAL) change(pack, DownloadProvider.uri(pack));
    }

    public void cancelDownload() {
        if (!canCancel()) return;
        download.cancel();
        message = "正在取消";
        notifyChange();
    }

    private void progress(String text) {
        main.execute(() -> {
            if (download != null && download.isCanceled()) return;
            message = text;
            notifyChange();
        });
    }

    private void checkCancelled() {
        if (download != null) download.throwIfCanceled();
    }

    public void setEnabled(Pack pack, boolean enabled) {
        if (busy) return;
        busy = true;
        message = "正在切换词库";
        notifyChange();
        writer.execute(() -> {
            try {
                helper.getWritableDatabase().execSQL("UPDATE packs SET enabled=? WHERE id=?",
                        new Object[]{enabled ? 1 : 0, pack.id});
                publish(pack.title + (enabled ? "已启用" : "已停用"));
            } catch (RuntimeException error) {
                finish("词库切换失败", null);
            }
        });
    }

    public void remove(Pack pack) { change(pack, null); }

    private void change(Pack pack, Uri uri) {
        if (busy) return;
        busy = true;
        boolean remote = uri != null && DownloadProvider.AUTHORITY.equals(uri.getAuthority());
        download = remote ? new CancellationSignal() : null;
        message = remote ? "正在下载" + pack.title + " · " + pack.sizeLabel
                : (uri == null ? "正在移除" : "正在导入") + pack.title;
        notifyChange();
        Installed old = installed.get(pack);
        boolean removingLast = uri == null && old != null && installed.size() == 1;
        writer.execute(() -> {
            boolean fetching = remote;
            try {
                String hash = uri == null ? null : copy(uri, remote ? pack : null);
                fetching = false;
                checkCancelled();
                if (old != null && old.hash.equals(hash)) {
                    finish(pack.title + "内容未变", null);
                    return;
                }
                if (uri != null) progress("正在建立索引 · " + pack.title);
                replace(pack, hash, old == null || old.enabled);
                if (removingLast) reclaimEmptyDatabase();
                publish(pack.title + (uri == null ? "已移除" : old == null ? "已安装" : "已更新"));
            } catch (CharacterCodingException error) {
                finish("文件编码错误，请使用 UTF-8 词库", null);
            } catch (IOException | RuntimeException error) {
                if (remote && download.isCanceled()) finish("已取消", null);
                else if (fetching) finish("下载失败，请检查网络或导入本地文件", null);
                else if (error.getClass() == IOException.class) finish(error.getMessage(), null);
                else finish("操作失败，请检查文件和存储空间", null);
            } finally {
                if (temp.exists()) temp.delete();
            }
        });
    }

    private String copy(Uri uri, Pack remote) throws IOException {
        if (remote == null) {
            try (Cursor file = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (file != null && file.moveToFirst()) {
                    int column = file.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (column >= 0 && !file.isNull(column)) RimeReader.checkFilename(file.getString(column));
                }
            }
        }
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        try (InputStream in = remote == null ? resolver.openInputStream(uri) : DownloadProvider.open(resolver, uri, download);
             FileOutputStream out = new FileOutputStream(temp)) {
            if (in == null) throw new IOException("无法打开文件");
            long expected = remote == null ? -1 : new DataInputStream(in).readLong();
            byte[] bytes = new byte[65536];
            int total = 0, length = 0, n;
            long lastUpdate = 0;
            while ((n = in.read(bytes)) != -1) {
                checkCancelled();
                total += n;
                if (total > DownloadProvider.MAX_BYTES) throw new IOException("文件超过 96 MiB");
                if (remote != null && SystemClock.elapsedRealtime() - lastUpdate > 350) {
                    lastUpdate = SystemClock.elapsedRealtime();
                    progress(remote.title + " · " + remote.downloadProgress(total, expected));
                }
                for (int i = 0; i < n; i++) {
                    if (bytes[i] == '\n') length = 0;
                    else if (++length > 4096 || bytes[i] == 0) throw new IOException("词库行格式异常");
                }
                digest.update(bytes, 0, n);
                out.write(bytes, 0, n);
            }
            if (total == 0) throw new IOException("文件为空");
            if (expected >= 0 && expected != total) throw new IOException("下载不完整");
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
        return hex.toString();
    }

    private void reclaimEmptyDatabase() {
        SQLiteDatabase db = helper.getWritableDatabase();
        try {
            db.execSQL("VACUUM");
            try (Cursor checkpoint = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
                checkpoint.moveToFirst();
            }
        } catch (SQLiteException ignored) {}
    }

    private void replace(Pack pack, String hash, boolean enabled) throws IOException {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransactionNonExclusive();
        try {
            db.delete("words", "pack=?", new String[]{pack.id});
            db.delete("packs", "id=?", new String[]{pack.id});
            if (hash != null) {
                try (SQLiteStatement insert = db.compileStatement("INSERT INTO words VALUES(?,?,?,?,?,?,?,?)")) {
                    insert.bindString(1, pack.id);
                    int[] count = {0};
                    RimeReader.Info info = RimeReader.read(new FileInputStream(temp), pack == Pack.LOCAL ? null : pack.id,
                            (word, code, letters, initials, weight) -> {
                                checkCancelled();
                                if (++count[0] % 20000 == 0) progress("正在建立索引 · " + count[0] + " 条");
                                insert.bindString(2, word);
                                insert.bindString(3, code);
                                insert.bindString(4, pack == Pack.WUBI86 ? ":" + letters : letters);
                                insert.bindString(5, pack == Pack.WUBI86 ? "" : PinyinDictionary.encode(letters));
                                insert.bindString(6, initials);
                                insert.bindLong(7, weight);
                                if (initials.isEmpty()) insert.bindNull(8);
                                else insert.bindString(8, PinyinDictionary.encode(initials));
                                insert.executeInsert();
                            });
                    db.execSQL("INSERT INTO packs VALUES(?,?,?,?,?)", new Object[]{pack.id, info.version(), info.count(), hash, enabled ? 1 : 0});
                }
            }
            checkCancelled();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void cancelSearch() { request.incrementAndGet(); }

    void search(String input, boolean nineKey, boolean wubi, boolean singles, boolean correct, List<String> prefixes,
                Consumer<List<PinyinDictionary.Word>> callback) {
        long token = request.incrementAndGet();
        if (input.isEmpty() || installed.isEmpty()) return;
        boolean enabled = false;
        for (var entry : installed.entrySet()) {
            if (entry.getValue().enabled && (entry.getKey() == Pack.WUBI86) == wubi) { enabled = true; break; }
        }
        if (!enabled) return;
        reader.execute(() -> {
            if (request.get() != token) return;
            String raw = input.replace("'", "");
            boolean digits = nineKey && raw.chars().anyMatch(Character::isDigit);
            String key = wubi ? ":" + raw : digits ? PinyinDictionary.encode(raw) : raw;
            String field = digits ? "digits" : "letters";
            List<PinyinDictionary.Word> matches = new ArrayList<>();
            try {
                if (singles) {
                    String column = Character.isDigit(input.charAt(0)) ? "digits" : "letters";
                    for (int n = PinyinDictionary.firstSyllableLimit(input); n > 0; n--) {
                        if (request.get() != token) return;
                        find(matches, column, input.substring(0, n), false, "");
                        if (nineKey && column.equals("letters")) break;
                    }
                } else {
                    String locked = digits ? input.substring(0, NineKey.lockedLength(input)) : "";
                    find(matches, field, key, false, locked);
                    if (request.get() != token) return;
                    String initials = digits ? "initial_digits" : "initials";
                    if (!wubi && PinyinDictionary.allowInitials(input, nineKey)) {
                        find(matches, initials, key, false, locked);
                    }
                    // An indexed hit can still conflict with a locked T9 reading or a separator.
                    // The decoder validates these after the asynchronous query returns.
                    boolean searchPrefixes = !prefixes.isEmpty() && (matches.isEmpty() || !input.equals(key));
                    if (request.get() != token) return;
                    if (wubi ? raw.length() < 4 : !input.endsWith("'") && key.length() >= 4) {
                        find(matches, field, key, true, locked);
                    }
                    if (correct && !wubi && matches.isEmpty() && request.get() == token
                            && !PinyinDictionary.hasExactCode(input)) {
                        String[] keys = SpellingCorrection.lookupKeys(input, nineKey);
                        if (keys.length > 0 && request.get() == token) {
                            query(matches, field, field + " IN (?" + repeatPlaceholder(keys.length - 1) + ")",
                                    keys, "weight DESC", "");
                        }
                    }
                    if (searchPrefixes && request.get() == token) {
                        String[] keys = prefixes.toArray(new String[0]);
                        findPrefixes(matches, field, keys, locked);
                        if (keys[0].length() > 1 && request.get() == token) findPrefixes(matches, initials, keys, locked);
                    }
                }
            } catch (RuntimeException error) {
                return;
            }
            if (!matches.isEmpty() && request.get() == token) main.execute(() -> {
                if (request.get() == token) callback.accept(matches);
            });
        });
    }

    private void find(List<PinyinDictionary.Word> out, String field, String key, boolean prefix, String locked) {
        String where = prefix ? field + ">? AND " + field + "<?" : field + "=?";
        String[] args = prefix ? new String[]{key, key + "{"} : new String[]{key};
        query(out, field, where, args, field + ",weight DESC", locked);
    }

    private void findPrefixes(List<PinyinDictionary.Word> out, String field, String[] keys, String locked) {
        // All keys start at the same position, so descending order keeps the longest matches before LIMIT.
        query(out, field, field + " IN (?" + repeatPlaceholder(keys.length - 1) + ")", keys,
                field + " DESC,weight DESC", locked);
    }

    private static String repeatPlaceholder(int count) {
        StringBuilder result = new StringBuilder(count * 2);
        for (int i = 0; i < count; i++) result.append(",?");
        return result.toString();
    }

    private void query(List<PinyinDictionary.Word> out, String field, String where, String[] args, String order,
                       String locked) {
        if (!locked.isEmpty()) {
            // Filter before LIMIT so higher-weight T9 collisions cannot crowd out a locked reading.
            // A word can extend the lock, or end at an earlier locked syllable on prefix fallback.
            boolean initials = field.equals("initial_digits");
            String column = initials ? "initials" : "code";
            String boundary = initials ? "" : "'";
            String prefix = initials ? locked.replace("'", "") : locked + boundary;
            where += " AND (" + column + " GLOB ? OR instr(?, " + column + " || ?) = 1)";
            int offset = args.length;
            args = Arrays.copyOf(args, offset + 3);
            args[offset] = prefix + "*";
            args[offset + 1] = prefix;
            args[offset + 2] = boundary;
        }
        String sql = "SELECT code,word,weight FROM words INDEXED BY by_" + field
                + " WHERE " + where + " AND pack IN (SELECT id FROM packs WHERE enabled=1)"
                + " ORDER BY " + order + " LIMIT 96";
        try (Cursor cursor = helper.getReadableDatabase().rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                out.add(new PinyinDictionary.Word(cursor.getString(0), cursor.getString(1),
                        (int) (Math.log1p(cursor.getLong(2)) * 9)));
            }
        }
    }
}
