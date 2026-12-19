package com.jerbe.jianyin.ime;

import com.jerbe.jianyin.AndroidCompat;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Build;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.jerbe.jianyin.R;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PhraseEditorActivity extends Activity {
    private static final String STORE = "phrases";

    static Map<String, List<String>> groups(Context context) {
        var prefs = context.getSharedPreferences(STORE, MODE_PRIVATE);
        var groups = new LinkedHashMap<>(KeyboardCollections.PHRASES);
        for (String group : groups.keySet()) {
            String saved = prefs.getString(group, null);
            if (saved == null) continue;
            try {
                JSONArray array = new JSONArray(saved);
                List<String> entries = new ArrayList<>();
                for (int i = 0; i < array.length(); i++) entries.add(array.getString(i));
                groups.put(group, entries);
            } catch (JSONException ignored) {
                continue;
            }
        }
        return groups;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String group = getIntent().getStringExtra("group");
        int index = getIntent().getIntExtra("index", -1);
        List<String> entries = new ArrayList<>(groups(this).get(group));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setFinishOnTouchOutside(false);
        int gap = Math.round(16 * getResources().getDisplayMetrics().density);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(gap, gap, gap, gap);
        TextView title = new TextView(this);
        title.setText(getString(index < 0 ? R.string.phrase_add_title : R.string.phrase_edit_title, group));
        title.setTextSize(18);
        panel.addView(title);
        EditText input = new EditText(this);
        input.setId(android.R.id.edit);
        input.setHint("输入常用语");
        input.setSingleLine();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            input.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
        }
        input.setImeOptions(JianYinImeService.NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_DONE);
        if (index >= 0) input.setText(entries.get(index));
        input.setSelection(input.length());
        panel.addView(input);
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(android.view.Gravity.END);
        panel.addView(actions);
        if (index >= 0) button(actions, "删除", () -> new AlertDialog.Builder(this)
                .setMessage("删除这条常用语？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    entries.remove(index);
                    save(group, entries);
                }).show());
        button(actions, "取消", this::finish);
        Runnable submit = () -> {
            String value = AndroidCompat.trimUnicode(input.getText().toString());
            if (value.isEmpty()) {
                input.setError("请输入常用语");
                return;
            }
            if (index < 0) entries.add(0, value);
            else entries.set(index, value);
            save(group, entries);
        };
        button(actions, "保存", submit);
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            submit.run();
            return true;
        });
        setContentView(panel);
        getWindow().setLayout(Math.min(24 * gap, getResources().getDisplayMetrics().widthPixels - 2 * gap),
                WindowManager.LayoutParams.WRAP_CONTENT);
        input.requestFocus();
    }

    private void button(LinearLayout row, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setMinWidth(0);
        button.setOnClickListener(view -> action.run());
        row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void save(String group, List<String> entries) {
        getSharedPreferences(STORE, MODE_PRIVATE).edit()
                .putString(group, new JSONArray(entries).toString()).apply();
        finish();
    }
}
