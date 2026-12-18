package com.jerbe.jianyin;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.jerbe.jianyin.ime.DictionaryStore;
import com.jerbe.jianyin.ime.DictionaryStore.Installed;
import com.jerbe.jianyin.ime.DictionaryStore.Pack;
import com.jerbe.jianyin.ime.DictionaryStore.Source;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class DictionaryActivity extends Activity {
    private Source source = Source.WANXIANG;
    private LinearLayout sections;
    private final Map<Source, TextView> buttons = new EnumMap<>(Source.class);
    private static final int PICK = 100;
    private final SettingsViews ui = new SettingsViews(this);
    private final Map<Pack, TextView> labels = new EnumMap<>(Pack.class);
    private DictionaryStore store;
    private JianYinPreferences.Palette colors;
    private TextView status, cancel;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) source = Source.valueOf(state.getString("source", source.name()));
        store = DictionaryStore.get(this);
        colors = JianYinPreferences.palette(this);
        LinearLayout panel = ui.column();
        panel.setBackgroundColor(colors.surface);
        panel.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), 0);
        LinearLayout bar = ui.row();
        TextView back = ui.text("‹ 返回", 16, colors.accent, true);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setOnClickListener(view -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(ui.dp(72), ui.dp(48)));
        bar.addView(ui.text("词库管理", 20, colors.text, true), ui.weighted());
        panel.addView(bar);
        LinearLayout feedback = ui.row();
        status = ui.text("", 14, colors.accent, true);
        feedback.addView(status, ui.weighted());
        cancel = ui.text("取消", 15, colors.accent, true);
        cancel.setGravity(Gravity.CENTER);
        cancel.setOnClickListener(view -> store.cancelDownload());
        feedback.addView(cancel, new LinearLayout.LayoutParams(ui.dp(64), ui.dp(44)));
        panel.addView(feedback);
        ScrollView scroll = new ScrollView(this);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = ui.column();
        content.setPadding(0, 0, 0, ui.dp(24));
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));
        content.addView(ui.text("基础词典 · 已内置", 14, colors.muted, false), ui.below(8));
        LinearLayout line = null;
        for (Source item : Source.values()) {
            if (item.ordinal() % 3 == 0) line = ui.row();
            if (line.getParent() == null) content.addView(line, ui.below(8));
            TextView tab = ui.text(item.title, 14, colors.text, true);
            tab.setMinHeight(ui.dp(44));
            tab.setGravity(Gravity.CENTER);
            tab.setOnClickListener(view -> { source = item; renderSource(); });
            buttons.put(item, tab);
            LinearLayout.LayoutParams params = ui.weighted();
            params.setMargins(ui.dp(2), 0, ui.dp(2), 0);
            line.addView(tab, params);
        }
        sections = ui.column();
        content.addView(sections, ui.below(6));
        renderSource();
        setContentView(panel);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("source", source.name());
    }

    private void renderSource() {
        buttons.forEach((item, tab) -> {
            tab.setTextColor(item == source ? colors.onAccent : colors.text);
            GradientDrawable tabBg = ui.rounded(item == source ? colors.accent : colors.key, 12);
            if (item != source) tabBg.setStroke(ui.dp(1), colors.special);
            tab.setBackground(ui.ripple(tabBg, colors));
        });
        labels.clear();
        sections.removeAllViews();
        for (Pack pack : Pack.values()) {
            if (pack.source != source) continue;
            LinearLayout row = ui.row();
            GradientDrawable rowBg = ui.rounded(colors.key, 14);
            rowBg.setStroke(ui.dp(1), colors.special);
            row.setBackground(ui.ripple(rowBg, colors));
            row.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
            LinearLayout details = ui.column();
            LinearLayout heading = ui.row();
            heading.addView(ui.text(pack.title, 16, colors.text, true));
            if (pack.source != Source.LOCAL) {
                TextView size = ui.text(pack.sizeLabel, 13, colors.muted, false);
                size.setPaddingRelative(ui.dp(10), 0, 0, 0);
                heading.addView(size);
            }
            details.addView(heading);
            TextView info = ui.text("", 13, colors.muted, false);
            labels.put(pack, info);
            details.addView(info, ui.below(5));
            row.addView(details, ui.weighted());
            row.addView(ui.text("管理 ›", 15, colors.accent, true));
            row.setOnClickListener(view -> manage(pack));
            sections.addView(row, ui.below(10));
        }
        if (source != Source.LOCAL) {
            TextView link = ui.text("来源与许可 ↗", 14, colors.accent, true);
            link.setMinHeight(ui.dp(48));
            link.setGravity(Gravity.CENTER_VERTICAL);
            link.setOnClickListener(view -> browser(source.repo));
            sections.addView(link, ui.below(10));
        }
        refresh();
    }

    @Override protected void onStart() {
        super.onStart();
        store.observe(this::refresh);
        refresh();
    }

    @Override protected void onStop() {
        store.observe(null);
        super.onStop();
    }

    private void refresh() {
        status.setText(store.message());
        status.setVisibility(store.message().isEmpty() ? View.GONE : View.VISIBLE);
        cancel.setVisibility(store.canCancel() ? View.VISIBLE : View.GONE);
        labels.forEach((pack, label) -> {
            Installed info = store.installed(pack);
            String state = info == null ? pack == Pack.LOCAL ? "Rime · .dict.yaml" : "未安装"
                    : (info.enabled() ? "已启用" : "已停用") + " · " + info.version() + " · " + info.count() + " 条";
            label.setText(state);
        });
    }

    private AlertDialog.Builder dialog() {
        int theme = Color.luminance(colors.surface) < 0.5f
                ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert;
        return new AlertDialog.Builder(this, theme);
    }

    private void manage(Pack pack) {
        if (store.busy()) return;
        Installed installed = store.installed(pack);
        List<String> actions = new ArrayList<>();
        List<Runnable> handlers = new ArrayList<>();
        if (source != Source.LOCAL) {
            actions.add((installed == null ? "下载词库" : "下载最新版") + " · " + pack.sizeLabel);
            handlers.add(() -> store.download(pack));
        }
        actions.add(installed == null ? "导入本地文件" : "导入更新文件");
        handlers.add(() -> pickFile(pack));
        if (installed != null) {
            if (source != Source.LOCAL) {
                actions.add("查看更新记录");
                handlers.add(() -> browser(pack.source.repo + "/commits/" + pack.source.path + pack.filename()));
            }
            actions.add(installed.enabled() ? "停用" : "启用");
            handlers.add(() -> store.setEnabled(pack, !installed.enabled()));
            actions.add("移除此词库");
            handlers.add(() -> dialog().setTitle("移除" + pack.title + "词库？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("移除", (confirm, button) -> store.remove(pack)).show());
        }
        String title = source == Source.LOCAL ? pack.title : pack.title + " · " + pack.filename();
        dialog().setTitle(title).setItems(actions.toArray(new String[0]), (d, which) -> handlers.get(which).run())
                .setNegativeButton("取消", null).show();
    }

    private void browser(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException missing) {
            TextView address = ui.text(url, 14, colors.text, false);
            address.setTextIsSelectable(true);
            address.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(12));
            dialog().setTitle("未找到浏览器，可复制地址").setView(address).setPositiveButton("关闭", null).show();
        }
    }

    private void pickFile(Pack pack) {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK + pack.ordinal());
        } catch (ActivityNotFoundException missing) {
            dialog().setMessage("未找到系统文件选择器").setPositiveButton("关闭", null).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        int index = requestCode - PICK;
        if (resultCode != RESULT_OK || data == null || data.getData() == null || index < 0 || index >= Pack.values().length) return;
        Pack pack = Pack.values()[index];
        Uri file = data.getData();
        if (store.installed(pack) == null) store.install(pack, file);
        else dialog().setTitle("更新" + pack.title + "词库？")
                .setNegativeButton("取消", null)
                .setPositiveButton("更新", (d, which) -> store.install(pack, file)).show();
    }
}
