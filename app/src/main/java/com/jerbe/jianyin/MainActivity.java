package com.jerbe.jianyin;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.jerbe.jianyin.JianYinPreferences.Learning;
import com.jerbe.jianyin.ime.JianYinImeService;

import java.util.function.Consumer;
import java.util.function.IntConsumer;

public class MainActivity extends Activity {
    private static final String ABOUT_STATE = "about_dialog";
    private final SettingsViews ui = new SettingsViews(this);
    private AboutDialog aboutDialog;
    private JianYinPreferences.Palette palette;
    private ScrollView page;
    private EditText trial;
    private TextView status, candidatePreview;
    private Button enableButton, pickerButton;
    private LinearLayout layoutChoice;
    private Switch punctuation, haptic, sound, association, correction, learning, frequency, privacyMode;
    private boolean syncingSwitches;
    private SeekBar height, candidateSize;
    private int sidePadding;
    private final ContentObserver inputMethodChange = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override
        public void onChange(boolean selfChange) {
            refreshStatus();
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (preferences, key) -> {
        if (palette != JianYinPreferences.palette(this)) {
            boolean wasTyping = trial.hasFocus();
            renderPage();
            if (wasTyping) {
                trial.requestFocus();
                trial.post(() -> getSystemService(InputMethodManager.class).showSoftInput(trial, 0));
            }
        } else if (JianYinPreferences.isSizePreference(key)) {
            refreshSizes();
        } else if (JianYinPreferences.isLayoutPreference(key)) {
            refreshLayout();
        } else refreshSwitches();
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        renderPage();
        if (savedInstanceState != null && savedInstanceState.containsKey(ABOUT_STATE)) {
            showAbout(savedInstanceState.getBundle(ABOUT_STATE));
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (aboutDialog != null && aboutDialog.isShowing()) {
            state.putBundle(ABOUT_STATE, aboutDialog.onSaveInstanceState());
        }
    }

    @Override
    protected void onDestroy() {
        if (aboutDialog != null) aboutDialog.dismiss();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        getContentResolver().registerContentObserver(Settings.Secure.getUriFor(
                Settings.Secure.DEFAULT_INPUT_METHOD), false, inputMethodChange);
        if (palette != JianYinPreferences.palette(this)) renderPage();
        else refreshSettings();
        JianYinPreferences.preferences(this).registerOnSharedPreferenceChangeListener(changes);
    }

    @Override
    protected void onPause() {
        getContentResolver().unregisterContentObserver(inputMethodChange);
        JianYinPreferences.preferences(this).unregisterOnSharedPreferenceChangeListener(changes);
        super.onPause();
    }

    private void renderPage() {
        int previousScroll = page == null ? 0 : page.getScrollY();
        String previousText = trial == null ? "" : trial.getText().toString();
        palette = JianYinPreferences.palette(this);
        getWindow().setStatusBarColor(palette.surface);
        boolean light = Color.luminance(palette.surface) > 0.5f;
        // Before API 26 the navigation buttons are always light.
        getWindow().setNavigationBarColor(light && Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                ? Color.BLACK : palette.surface);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController bars = getWindow().getDecorView().getWindowInsetsController();
            if (bars != null) {
                int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                bars.setSystemBarsAppearance(light ? lightBars : 0, lightBars);
            }
        } else {
            int flags = light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0;
            if (light && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
        page = new ScrollView(this);
        page.setId(R.id.settings_scroll);
        page.setFillViewport(true);
        page.setBackgroundColor(palette.surface);
        int width = getResources().getConfiguration().screenWidthDp;
        sidePadding = width < 340 ? 8 : 16;
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(sidePadding), ui.dp(18), ui.dp(sidePadding), ui.dp(26));
        content.setFocusableInTouchMode(true);
        page.addView(content, new FrameLayout.LayoutParams(width > 640 ? ui.dp(640) : -1, -2, Gravity.CENTER_HORIZONTAL));
        String appName = getString(R.string.app_name);
        LinearLayout brand = ui.row();
        brand.setPadding(0, ui.dp(2), 0, ui.dp(6));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_jianyin);
        brand.addView(logo, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)));
        LinearLayout brandText = ui.column();
        brandText.setPaddingRelative(ui.dp(12), 0, 0, 0);
        brandText.addView(ui.text(appName, 22, palette.text, true));
        brandText.addView(ui.text("离线隐私输入法 · " + getString(R.string.app_version), 12, palette.muted, false));
        brand.addView(brandText, ui.weighted());
        content.addView(brand);

        LinearLayout test = card(content);
        LinearLayout heading = ui.row();
        test.addView(heading);
        heading.addView(ui.text("试打", 17, palette.text, true), ui.weighted());
        status = ui.text("", 12, palette.accent, true);
        status.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3));
        heading.addView(status);
        trial = new EditText(this);
        trial.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            trial.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            trial.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
        }
        trial.setSaveEnabled(false);
        trial.setFreezesText(false);
        trial.setTextColor(palette.text);
        trial.setHintTextColor(palette.muted);
        trial.setTextSize(16);
        trial.setMinLines(2);
        trial.setMaxLines(4);
        trial.setHint("点这里试试输入「你好」");
        trial.setGravity(Gravity.TOP | Gravity.START);
        trial.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        GradientDrawable field = ui.rounded(palette.surface, 11);
        field.setStroke(ui.dp(1), palette.special);
        trial.setBackground(field);
        trial.setOnFocusChangeListener((view, focused) ->
                field.setStroke(ui.dp(1), focused ? palette.accent : palette.special));
        trial.setText(previousText);
        trial.setSelection(previousText.length());
        test.addView(trial, ui.below(12));
        enableButton = button(getString(R.string.enable_ime, appName), true);
        enableButton.setOnClickListener(view -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        test.addView(enableButton, ui.below(12));
        pickerButton = button(getString(R.string.select_ime, appName), true);
        pickerButton.setOnClickListener(view -> getSystemService(InputMethodManager.class).showInputMethodPicker());
        test.addView(pickerButton, ui.below(12));

        LinearLayout keyboard = card(content);
        keyboard.addView(ui.text("键盘布局", 17, palette.text, true));
        layoutChoice = ui.row();
        keyboard.addView(layoutChoice, ui.below(12));
        keyboard.addView(ui.text("键盘皮肤", 15, palette.text, true), ui.below(18));
        int columns = width - 4 * sidePadding < 228 ? 2 : 3;
        LinearLayout skins = null;
        for (JianYinPreferences.Palette theme : JianYinPreferences.THEMES) {
            if (skins == null || skins.getChildCount() == columns) {
                skins = ui.row();
                skins.setWeightSum(columns);
                keyboard.addView(skins, ui.below(8));
            }
            addTheme(skins, theme);
        }
        height = addSlider(keyboard, "键盘高度", JianYinPreferences.MIN_HEIGHT_DP,
                JianYinPreferences.MAX_HEIGHT_DP, JianYinPreferences.HEIGHT_STEP_DP,
                value -> JianYinPreferences.setKeyboardHeight(this, value));
        candidateSize = addSlider(keyboard, "候选字号", JianYinPreferences.MIN_CANDIDATE_SIZE,
                JianYinPreferences.MAX_CANDIDATE_SIZE, 1,
                value -> JianYinPreferences.setCandidateSize(this, value));
        String sample = width - 4 * sidePadding < JianYinPreferences.MAX_CANDIDATE_SIZE * 8 ? "你好　中国" : "你好　中国　输入";
        candidatePreview = ui.text(sample, JianYinPreferences.DEFAULT_CANDIDATE_SIZE, palette.text, false);
        candidatePreview.setGravity(Gravity.CENTER);
        candidatePreview.setMinHeight(ui.dp(52));
        GradientDrawable previewBg = ui.rounded(palette.surface, 11);
        previewBg.setStroke(ui.dp(1), palette.special);
        candidatePreview.setBackground(previewBg);
        keyboard.addView(candidatePreview, ui.below(8));
        keyboard.addView(ui.text(getString(R.string.candidate_size_hint, JianYinPreferences.DEFAULT_CANDIDATE_SIZE),
                13, palette.muted, false), ui.below(8));

        LinearLayout input = card(content);
        input.addView(ui.text("输入偏好", 17, palette.text, true));
        association = toggle(input, "词语联想", "选词后推荐常用接续词",
                checked -> JianYinPreferences.setAssociationEnabled(this, checked));
        correction = toggle(input, "拼写纠错", "为拼音、九键和英文单词提供纠错候选，保留原文",
                checked -> JianYinPreferences.setCorrectionEnabled(this, checked));
        punctuation = toggle(input, "中文时使用英文标点", "关闭时使用中文标点，例如 ，。！？",
                checked -> JianYinPreferences.setEnglishPunctuation(this, checked));
        haptic = toggle(input, "按键触感", "轻触按键时振动",
                checked -> JianYinPreferences.setHapticEnabled(this, checked));
        sound = toggle(input, "按键音效", "轻触按键时播放提示音",
                checked -> JianYinPreferences.setSoundEnabled(this, checked));

        LinearLayout privacy = card(content);
        privacy.addView(ui.text("词库与隐私", 17, palette.text, true));
        privacyMode = toggle(privacy, "隐私模式", "暂停记忆、调频和联想，保留已有记录",
                checked -> JianYinPreferences.setPrivacyModeEnabled(this, checked));
        learning = toggle(privacy, "本机选词记忆", "记住同一编码上次选中的词",
                checked -> Learning.RECENT.setSelected(this, checked));
        frequency = toggle(privacy, "自动调频", "仅在本机统计选词次数，常用词优先，次数相同则最近选的优先",
                checked -> Learning.FREQUENCY.setSelected(this, checked));
        addLink(privacy, "词库管理", "内置与扩展词库",
                () -> startActivity(new Intent(this, DictionaryActivity.class)));
        Button clear = button("清空本机记录并开启隐私模式", false);
        clear.setOnClickListener(view -> confirmClear());
        privacy.addView(clear, ui.below(10));

        LinearLayout other = card(content);
        other.addView(ui.text("其他设置", 17, palette.text, true));
        addLink(other, getString(R.string.about), getString(R.string.app_version), () -> showAbout(null));
        addLink(other, getString(R.string.check_update), null,
                () -> startActivity(new Intent(this, UpdateActivity.class)));

        setContentView(page);
        content.requestFocus();
        refreshSettings();
        if (previousScroll > 0) page.post(() -> page.scrollTo(0, previousScroll));
    }

    private void addLink(LinearLayout parent, String label, String detail, Runnable click) {
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(48));
        row.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        GradientDrawable bg = ui.rounded(palette.surface, 10);
        bg.setStroke(ui.dp(1), palette.special);
        row.setBackground(ui.ripple(bg, palette));
        row.setFocusable(true);
        row.addView(ui.text(label, 15, palette.text, true), ui.weighted());
        if (detail != null) row.addView(ui.text(detail, 14, palette.muted, false));
        TextView arrow = ui.text("›", 20, palette.muted, false);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        arrow.setPaddingRelative(ui.dp(8), 0, 0, 0);
        row.addView(arrow);
        row.setOnClickListener(view -> click.run());
        parent.addView(row, ui.below(8));
    }

    private void showAbout(Bundle savedState) {
        if (aboutDialog != null) return;
        aboutDialog = new AboutDialog(this);
        aboutDialog.setOnDismissListener(dialog -> aboutDialog = null);
        if (savedState == null) aboutDialog.show();
        else aboutDialog.onRestoreInstanceState(savedState);
    }

    private void confirmClear() {
        int dialogTheme = Color.luminance(palette.surface) < 0.5f
                ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert;
        new AlertDialog.Builder(this, dialogTheme)
                .setTitle("清空本机记录？")
                .setMessage("将永久删除选词记忆和调频记录，关闭这两项功能并开启隐私模式。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (dialog, which) -> {
                    JianYinPreferences.clearLocalRecords(this);
                    Toast.makeText(this, "已清空本机记录", Toast.LENGTH_SHORT).show();
                }).show();
    }

    private void refreshStatus() {
        InputMethodManager manager = getSystemService(InputMethodManager.class);
        String ownId = new ComponentName(this, JianYinImeService.class).flattenToShortString();
        boolean selected = ownId.equals(Settings.Secure.getString(getContentResolver(),
                Settings.Secure.DEFAULT_INPUT_METHOD));
        boolean enabled = selected || manager.getEnabledInputMethodList().stream()
                .anyMatch(method -> method.getId().equals(ownId));
        status.setText(selected ? getString(R.string.active_ime, getString(R.string.app_name))
                : enabled ? "已启用，待切换" : "尚未启用");
        status.setTextColor(selected ? palette.accent : palette.muted);
        GradientDrawable statusBg = ui.rounded(palette.surface, 8);
        statusBg.setStroke(ui.dp(1), selected ? palette.accent : palette.special);
        status.setBackground(statusBg);
        enableButton.setVisibility(enabled ? View.GONE : View.VISIBLE);
        pickerButton.setVisibility(enabled && !selected ? View.VISIBLE : View.GONE);
    }

    private void refreshSettings() {
        refreshStatus();
        refreshLayout();
        refreshSizes();
        refreshSwitches();
    }

    private void refreshSwitches() {
        syncingSwitches = true;
        punctuation.setChecked(JianYinPreferences.usesEnglishPunctuation(this));
        haptic.setChecked(JianYinPreferences.isHapticEnabled(this));
        sound.setChecked(JianYinPreferences.isSoundEnabled(this));
        association.setChecked(JianYinPreferences.isAssociationEnabled(this));
        correction.setChecked(JianYinPreferences.isCorrectionEnabled(this));
        boolean privateModeEnabled = JianYinPreferences.isPrivacyModeEnabled(this);
        privacyMode.setChecked(privateModeEnabled);
        refreshLearning(learning, Learning.RECENT, privateModeEnabled);
        refreshLearning(frequency, Learning.FREQUENCY, privateModeEnabled);
        syncingSwitches = false;
    }

    private void refreshLearning(Switch toggle, Learning mode, boolean paused) {
        toggle.setChecked(mode.selected(this));
        toggle.setEnabled(!paused);
        toggle.setAlpha(paused ? 0.45f : 1f);
    }

    private void refreshSizes() {
        height.setProgress((JianYinPreferences.getKeyboardHeight(this) - JianYinPreferences.MIN_HEIGHT_DP)
                / JianYinPreferences.HEIGHT_STEP_DP);
        int size = JianYinPreferences.getCandidateSize(this);
        candidateSize.setProgress(size - JianYinPreferences.MIN_CANDIDATE_SIZE);
        candidatePreview.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
    }

    private void refreshLayout() {
        layoutChoice.removeAllViews();
        addLayout(JianYinPreferences.LAYOUT_26, "26 键");
        addLayout(JianYinPreferences.LAYOUT_9, "九宫格");
        addLayout(JianYinPreferences.LAYOUT_WUBI, "86 五笔");
        trial.setHint(JianYinPreferences.LAYOUT_WUBI.equals(JianYinPreferences.getLayout(this))
                ? "试试输入 WQVB，按空格选「你好」" : "点这里试试输入「你好」");
    }

    private void addLayout(String value, String label) {
        boolean selected = value.equals(JianYinPreferences.getLayout(this));
        Button option = button(label, selected);
        option.setSelected(selected);
        option.setOnClickListener(view -> JianYinPreferences.setLayout(this, value,
                JianYinPreferences.LAYOUT_WUBI.equals(value) || JianYinPreferences.isChinese(this)));
        addOption(layoutChoice, option);
    }

    private void addTheme(LinearLayout skins, JianYinPreferences.Palette swatch) {
        boolean selected = swatch == palette;
        Button option = button(swatch.label, selected);
        option.setSelected(selected);
        option.setTextColor(selected ? swatch.onAccent : swatch.text);
        option.setTextSize(14);
        GradientDrawable background = ui.rounded(selected ? swatch.accent : swatch.surface, 11);
        if (!selected) background.setStroke(ui.dp(1), swatch.special);
        option.setBackground(ui.ripple(background, swatch));
        option.setOnClickListener(view -> {
            if (!selected) JianYinPreferences.setTheme(this, swatch);
        });
        addOption(skins, option);
    }

    private void addOption(LinearLayout parent, Button option) {
        option.setMaxLines(1);
        option.setHorizontallyScrolling(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            option.setAutoSizeTextTypeUniformWithConfiguration(ui.dp(10), Math.max(ui.dp(11), Math.round(option.getTextSize())),
                    Math.max(1, ui.dp(1)), TypedValue.COMPLEX_UNIT_PX);
        }
        LinearLayout.LayoutParams params = ui.weighted();
        if (parent.getChildCount() != 0) params.setMarginStart(ui.dp(8));
        parent.addView(option, params);
    }

    private SeekBar addSlider(LinearLayout card, String label, int min, int max, int step, IntConsumer save) {
        LinearLayout title = ui.row();
        title.addView(ui.text(label, 15, palette.text, true), ui.weighted());
        TextView valueLabel = ui.text(getString(R.string.size_dp, min), 14, palette.accent, true);
        title.addView(valueLabel);
        card.addView(title, ui.below(18));
        SeekBar slider = new SeekBar(this);
        slider.setContentDescription(label);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            slider.setStateDescription(valueLabel.getText());
        }
        slider.setMax((max - min) / step);
        slider.setThumbTintList(ColorStateList.valueOf(palette.accent));
        slider.setProgressTintList(ColorStateList.valueOf(palette.accent));
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(palette.special));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int value = min + progress * step;
                valueLabel.setText(getString(R.string.size_dp, value));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    bar.setStateDescription(valueLabel.getText());
                }
                if (fromUser) save.accept(value);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {}

            @Override
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        card.addView(slider, ui.below(8));
        return slider;
    }

    private Switch toggle(LinearLayout parent, String title, String hint, Consumer<Boolean> onChanged) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(6));
        row.setBackground(ui.ripple(ui.rounded(Color.TRANSPARENT, 8), palette));
        LinearLayout labels = ui.column();
        labels.setPadding(0, 0, ui.dp(12), 0);
        labels.addView(ui.text(title, 15, palette.text, true));
        labels.addView(ui.text(hint, 13, palette.muted, false), ui.below(3));
        row.addView(labels, ui.weighted());
        Switch toggle = new Switch(this);
        toggle.setContentDescription(title);
        toggle.setMinHeight(ui.dp(48));
        toggle.setMinWidth(ui.dp(48));
        int[][] states = {{android.R.attr.state_checked}, {}};
        toggle.setThumbTintList(new ColorStateList(states, new int[]{palette.accent, palette.muted}));
        int track = (palette.accent & 0x00ffffff) | 0x64000000;
        toggle.setTrackTintList(new ColorStateList(states, new int[]{track, palette.special}));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (!syncingSwitches) onChanged.accept(checked);
        });
        row.addView(toggle);
        row.setOnClickListener(view -> {
            if (toggle.isEnabled()) toggle.toggle();
        });
        parent.addView(row, ui.below(10));
        return toggle;
    }

    private LinearLayout card(LinearLayout content) {
        LinearLayout card = ui.column();
        card.setPadding(ui.dp(sidePadding), ui.dp(16), ui.dp(sidePadding), ui.dp(16));
        GradientDrawable cardBg = ui.rounded(palette.key, 16);
        cardBg.setStroke(ui.dp(1), palette.special);
        card.setBackground(cardBg);
        card.setElevation(ui.dp(1));
        content.addView(card, ui.below(14));
        return card;
    }

    private Button button(String label, boolean primary) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextSize(15);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setMinWidth(0);
        button.setMinHeight(ui.dp(48));
        button.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        button.setTextColor(primary ? palette.onAccent : palette.text);
        GradientDrawable bg = ui.rounded(primary ? palette.accent : palette.surface, 11);
        if (!primary) bg.setStroke(ui.dp(1), palette.special);
        button.setBackground(ui.ripple(bg, palette));
        button.setStateListAnimator(null);
        return button;
    }
}
