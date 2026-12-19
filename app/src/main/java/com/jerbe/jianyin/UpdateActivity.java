package com.jerbe.jianyin;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.jerbe.jianyin.download.AppRelease;
import com.jerbe.jianyin.download.DownloadProvider;
import com.jerbe.jianyin.download.PendingUpdate;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestException;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class UpdateActivity extends Activity {
    private static final int INSTALL = 2;
    private final CancellationSignal cancellation = new CancellationSignal();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SettingsViews ui = new SettingsViews(this);
    private TextView title, message, close, action;
    private ProgressBar progress;
    private PendingUpdate pending, savedPending;
    private boolean restoreOnResume;
    private Runnable onReturn;
    private boolean resumed;
    private int sessionId = -1;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        JianYinPreferences.Palette colors = JianYinPreferences.palette(this);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        setFinishOnTouchOutside(true);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(ui.rounded(colors.key, 18));
        LinearLayout panel = ui.column();
        panel.setPadding(ui.dp(22), ui.dp(20), ui.dp(22), ui.dp(12));
        scroll.addView(panel);
        title = ui.text("", 19, colors.text, true);
        message = ui.text("", 15, colors.muted, false);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(title);
        panel.addView(message, ui.below(12));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminateTintList(ColorStateList.valueOf(colors.accent));
        progress.setProgressTintList(ColorStateList.valueOf(colors.accent));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(colors.special));
        panel.addView(progress, ui.below(14));
        LinearLayout actions = ui.row();
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        close = ui.text("取消", 15, colors.muted, true);
        action = ui.text("", 15, colors.accent, true);
        for (TextView button : new TextView[]{close, action}) {
            button.setMinHeight(ui.dp(48));
            button.setGravity(Gravity.CENTER);
            button.setPadding(ui.dp(12), 0, ui.dp(12), 0);
            button.setBackground(ui.ripple(ui.rounded(colors.key, 10), colors));
            actions.addView(button);
        }
        close.setOnClickListener(v -> finish());
        panel.addView(actions, ui.below(12));
        setContentView(scroll);
        if (saved == null) {
            check();
        } else if (saved.containsKey("file")) {
            try {
                AppRelease release = new AppRelease(saved.getString("tag", ""), saved.getLong("asset"),
                        saved.getInt("size"), saved.getString("digest", ""));
                pending = PendingUpdate.restore(getCacheDir(), saved.getString("file"), release, saved.getString("checksum"));
                restoreOnResume = true;
            } catch (IllegalArgumentException invalid) {
                show("更新包不可用", "请重新检查更新。", "重新检查", this::check);
            }
        } else {
            finish();
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        savedPending = pending;
        if (pending == null) return;
        AppRelease release = pending.release();
        state.putString("file", pending.file().getName());
        state.putString("tag", release.tag());
        state.putLong("asset", release.assetId());
        state.putInt("size", release.size());
        state.putString("digest", release.digest());
        state.putString("checksum", pending.checksum());
    }

    private void show(String heading, String detail, String button, Runnable click) {
        title.setText(heading);
        message.setText(detail);
        close.setText(button == null ? "关闭" : "取消");
        action.setVisibility(button == null ? View.GONE : View.VISIBLE);
        action.setText(button);
        action.setOnClickListener(click == null ? null : v -> click.run());
        progress.setVisibility(View.GONE);
    }

    private void busy(String heading, String detail) {
        show(heading, detail, null, null);
        close.setText("取消");
        progress.setIndeterminate(true);
        progress.setVisibility(View.VISIBLE);
    }

    private void display(Runnable update) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (resumed) update.run();
            else onReturn = update;
        });
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        savedPending = null;
        if (restoreOnResume) {
            restoreOnResume = false;
            restorePending();
        } else if (onReturn != null) {
            Runnable update = onReturn;
            onReturn = null;
            update.run();
        }
    }

    @Override protected void onPause() {
        if (isFinishing()) cancellation.cancel();
        resumed = false;
        super.onPause();
    }

    @Override protected void onDestroy() {
        cancellation.cancel();
        worker.shutdownNow();
        if (isFinishing() || savedPending != pending) discardPending();
        abandon();
        super.onDestroy();
    }

    private void discardPending() {
        if (pending != null) pending.discard();
        pending = null;
    }

    private void check() {
        busy(getString(R.string.check_update), "正在查询 GitHub 正式版…");
        worker.execute(() -> {
            PendingUpdate.prune(getCacheDir());
            try (DataInputStream in = DownloadProvider.open(getContentResolver(), DownloadProvider.CHECK, cancellation)) {
                AppRelease next = AppRelease.read(in);
                if (in.read() != -1) throw new IOException();
                display(() -> offer(next, false));
            } catch (IOException | RuntimeException failure) {
                display(() -> show("检查失败", "无法获取正式版信息，请检查网络或稍后重试。", "重试", this::check));
            }
        });
    }

    private void offer(AppRelease next, boolean changed) {
        String current = "当前版本 " + getString(R.string.app_version);
        if (AppRelease.versionCode(next.tag()) <= BuildConfig.VERSION_CODE) {
            show("已是最新版本", current, null, null);
            return;
        }
        show((changed ? "更新包已变化 " : "发现新版本 ") + next.tag(),
                current + "\n更新包 " + Math.round(next.size() / 1024.0) + " KiB  ·  GitHub 正式版",
                "下载并安装", () -> download(next));
    }

    private void download(AppRelease release) {
        busy("正在下载 " + release.tag(), AppRelease.filename(release.tag()));
        worker.execute(() -> {
            try (DataInputStream in = DownloadProvider.open(getContentResolver(), DownloadProvider.update(release), cancellation)) {
                AppRelease next = AppRelease.read(in);
                if (!release.equals(next)) {
                    display(() -> offer(next, true));
                    return;
                }
                String checksum = in.readUTF();
                if (!release.acceptsChecksum(checksum)) throw new DigestException();
                byte[] apk = new byte[release.size()];
                for (int offset = 0, last = -1; offset < apk.length;) {
                    cancellation.throwIfCanceled();
                    int n = in.read(apk, offset, Math.min(65536, apk.length - offset));
                    if (n < 0) throw new IOException();
                    offset += n;
                    int percent = offset * 100 / apk.length;
                    if (percent == last) continue;
                    last = percent;
                    display(() -> {
                        progress.setIndeterminate(false);
                        progress.setProgress(percent);
                        title.setText(percent == 100 ? "正在校验更新包" : getString(R.string.update_progress, release.tag(), percent));
                    });
                }
                if (in.read() != -1) throw new IOException();
                cancellation.throwIfCanceled();
                validate(PendingUpdate.stage(getCacheDir(), release, checksum, apk), apk);
            } catch (DigestException failure) {
                display(() -> show("校验失败", "更新包或校验文件与发布信息不符，已停止更新。", "重新检查", this::check));
            } catch (IOException | RuntimeException failure) {
                display(() -> show("下载失败", "请检查网络和可用空间后重试。", "重新检查", this::check));
            }
        });
    }

    private void restorePending() {
        PendingUpdate saved = pending;
        busy("正在校验更新包", AppRelease.filename(saved.release().tag()));
        worker.execute(() -> validate(saved, null));
    }

    private void validate(PendingUpdate update, byte[] downloaded) {
        try {
            cancellation.throwIfCanceled();
            byte[] apk = downloaded == null ? update.readVerified() : downloaded;
            String error = verifyPackage(update);
            runOnUiThread(() -> validated(update, apk, error));
        } catch (IOException | RuntimeException | PackageManager.NameNotFoundException failure) {
            runOnUiThread(() -> validated(update, null, "缓存已失效或校验失败，请重新检查更新。"));
        }
    }

    private void validated(PendingUpdate update, byte[] apk, String error) {
        if (isFinishing() || isDestroyed()) {
            if (isFinishing() || update != savedPending) update.discard();
            return;
        }
        if (error != null) {
            update.discard();
            pending = null;
            display(() -> {
                if (apk == null) show("更新包不可用", error, "重新检查", this::check);
                else show("无法安装更新", error, null, null);
            });
            return;
        }
        pending = update;
        display(() -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || getPackageManager().canRequestPackageInstalls()) install(apk);
            else requestPermission(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
        });
    }

    private String verifyPackage(PendingUpdate update) throws PackageManager.NameNotFoundException {
        PackageManager manager = getPackageManager();
        PackageInfo current, next;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PackageManager.PackageInfoFlags flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES);
            current = manager.getPackageInfo(getPackageName(), flags);
            next = manager.getPackageArchiveInfo(update.file().getPath(), flags);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            current = manager.getPackageInfo(getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            next = manager.getPackageArchiveInfo(update.file().getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        } else {
            current = manager.getPackageInfo(getPackageName(), PackageManager.GET_SIGNATURES);
            next = manager.getPackageArchiveInfo(update.file().getPath(), PackageManager.GET_SIGNATURES);
        }
        if (next == null) return "安装包的应用标识或版本与本次更新不符。";
        long currentVersion = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? current.getLongVersionCode() : current.versionCode;
        long nextVersion = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? next.getLongVersionCode() : next.versionCode;
        if (!getPackageName().equals(next.packageName)
                || !update.release().matches(next.versionName, nextVersion, currentVersion)) {
            return "安装包的应用标识或版本与本次更新不符。";
        }
        Signature[] signers = packageSigners(current), newSigners = packageSigners(next);
        if (signers == null || signers.length == 0 || newSigners == null || !Arrays.equals(signers, newSigners)) {
            return "安装包与当前应用的签名不同。请使用与当前安装来源一致的版本。";
        }
        return null;
    }

    private Signature[] packageSigners(PackageInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        }
        return info.signatures;
    }

    private void requestPermission(Intent settings) {
        show("允许安装更新", "安装包已通过校验。请在系统设置中允许简隐输入法安装应用，返回后继续安装。", "去设置", () -> {
            try {
                startActivity(settings);
                restoreOnResume = true;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                show("无法打开系统设置", "请在系统设置中允许简隐输入法安装应用后重试。", "重试", this::restorePending);
            }
        });
    }

    private void install(byte[] verified) {
        busy("正在准备安装", "请在系统安装界面确认更新。");
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(getPackageName());
        params.setSize(verified.length);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        worker.execute(() -> {
            try {
                int id = installer.createSession(params);
                try (PackageInstaller.Session session = installer.openSession(id)) {
                    try (OutputStream out = session.openWrite("base.apk", 0, verified.length)) {
                        out.write(verified);
                        session.fsync(out);
                    }
                } catch (IOException | RuntimeException error) {
                    installer.abandonSession(id);
                    throw error;
                }
                runOnUiThread(() -> {
                    sessionId = id;
                    if (isFinishing() || isDestroyed()) abandon();
                    else display(this::commit);
                });
            } catch (IOException | RuntimeException failure) {
                display(this::installFailed);
            }
        });
    }

    private void commit() {
        discardPending();
        try (PackageInstaller.Session session = getPackageManager().getPackageInstaller().openSession(sessionId)) {
            PendingIntent result = createPendingResult(INSTALL, new Intent(this, UpdateActivity.class),
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_CANCEL_CURRENT);
            session.commit(result.getIntentSender());
        } catch (IOException | RuntimeException error) {
            installFailed();
        }
    }

    private void abandon() {
        if (sessionId < 0) return;
        try { getPackageManager().getPackageInstaller().abandonSession(sessionId); }
        catch (SecurityException ignored) {}
        sessionId = -1;
    }

    private void installFailed() {
        abandon();
        show("安装未完成", "请检查安装权限和可用空间后重试。",
                pending != null ? "重试" : "重新检查", pending != null ? this::restorePending : this::check);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == INSTALL && data != null && sessionId >= 0
                && data.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) == sessionId) {
            int status = data.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent prompt;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    prompt = data.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
                } else {
                    prompt = (Intent) data.getParcelableExtra(Intent.EXTRA_INTENT);
                }
                if (prompt == null) installFailed();
                else display(() -> {
                    try { startActivity(prompt); }
                    catch (ActivityNotFoundException | SecurityException missing) { installFailed(); }
                });
            } else if (status == PackageInstaller.STATUS_SUCCESS || status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                sessionId = -1;
                finish();
            } else installFailed();
        }
    }
}
