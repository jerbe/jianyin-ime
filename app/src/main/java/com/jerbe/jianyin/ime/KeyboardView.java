package com.jerbe.jianyin.ime;

import com.jerbe.jianyin.AndroidCompat;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioManager;
import android.os.SystemClock;
import android.os.Build;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.UnderlineSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.jerbe.jianyin.JianYinPreferences;
import com.jerbe.jianyin.JianYinPreferences.Learning;
import com.jerbe.jianyin.JianYinPreferences.Palette;
import com.jerbe.jianyin.MainActivity;
import com.jerbe.jianyin.R;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@SuppressLint("ViewConstructor")
final class KeyboardView extends LinearLayout {
    private enum Page { LETTERS, NUMBERS, QUICK, SYMBOLS, EMOJI, PHRASES, TOOLS, TOOLBAR, EDIT, LAYOUT, THEMES, CLIPBOARD, MORE }
    private record Segment(String input, String remaining, String word) {}
    private final ArrayDeque<Segment> segments = new ArrayDeque<>();
    private final ArrayDeque<String> pausedInput = new ArrayDeque<>();
    private String pausedSuffix = "";
    private boolean singleMode;
    private Map<String, String> remaining = AndroidCompat.map();
    private boolean temporaryPinyin, symbolsLocked;
    private int symbolPage;
    private Page symbolReturn;
    private record ToolbarTool(String icon, String label, Runnable click) {}
    private final List<ToolbarTool> toolbarTools = AndroidCompat.list(
            new ToolbarTool("theme", "皮肤", () -> show(Page.THEMES)),
            new ToolbarTool("emoji", "表情", () -> show(Page.EMOJI)),
            new ToolbarTool("keyboard", "键盘选择", () -> show(Page.LAYOUT)),
            new ToolbarTool("edit", "文本编辑", () -> show(Page.EDIT)),
            new ToolbarTool("traditional", "繁体输入", this::toggleTraditional),
            new ToolbarTool("clipboard", "剪贴板", () -> show(Page.CLIPBOARD)));
    private static final String DIGIT_ROW = "1234567890";
    private static final int CODE_SIZE = 13, RAW_SIZE = 16;
    private static final int TOOL_WIDTH_DP = 44;
    private static final int MAX_CONTENT_WIDTH_DP = 720;
    private static final int EXPANDED_COLUMNS = 6;
    private static final int MAX_LEARNED_CODES = 512;
    private final JianYinImeService service;
    private final AudioManager audio;
    private final DictionaryStore extensions;
    private final int touchSlop;
    private final KeyPress keyPress = new KeyPress();
    private final List<View> typingKeys = new ArrayList<>();
    private final Rect touchBounds = new Rect();
    private final LinearLayout header, body;
    private LinearLayout toolbar;
    private CandidateStrip strip;
    private final List<Runnable> caseUpdates = new ArrayList<>();
    private final Paint candidatePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Palette colors;
    private Page page = Page.LETTERS;
    private String layout;
    private boolean chinese = true, preferredChinese = true, sensitive, password, numeric, englishMarks, ascii;
    private boolean englishDraft, englishLetters, correction;
    private boolean shift, caps, sound, haptic;
    private final EnumSet<Learning> learning = EnumSet.noneOf(Learning.class);
    private boolean traditional;
    private long shiftTime;
    private final NineKey.MultiTap multiTap = new NineKey.MultiTap();
    private int cursor, tapEnd;
    private String composing = "", spelling = "", pendingSuffix = "", lastWord = "";
    private List<String> choices = AndroidCompat.list();
    private PinyinDictionary.Decoder decoder;
    private SpellingAdapter spellings;
    private KeyboardIcon pinyinShift;
    private KeyLabel returnKey, pinyinKey;
    private boolean showSeparator;
    private String enterLabel;
    private String tab;
    private final int codeHeightPx, rawHeightPx;
    private int height, candidateSize, candidateHeightPx;
    private int keyGapX, keyGapY;
    private EditorInfo editor;
    private View heldDelete;
    private KeyboardIcon space;
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceChange = (prefs, name) -> {
        restrictLearning();
        if (page != Page.LETTERS && page != Page.NUMBERS && page != Page.MORE && page != Page.TOOLS) return;
        String nextLayout = JianYinPreferences.getLayout(getContext());
        boolean nextChinese = JianYinPreferences.isChinese(getContext());
        if (!layout.equals(nextLayout) || preferredChinese != nextChinese) {
            resetCandidates();
            layout = nextLayout;
            preferredChinese = nextChinese;
            chinese = !ascii && preferredChinese;
            temporaryPinyin = shift = caps = false;
            page = home();
        }
        readSettings();
        if (!composing.isEmpty()) {
            refreshChoices();
        } else if (!canPredict()) {
            lastWord = "";
            choices = AndroidCompat.list();
        }
        if (page == Page.MORE && choices.isEmpty()) page = home();
        rebuild();
    };
    private final Runnable repeatDelete = new Runnable() {
        @Override public void run() {
            if (heldDelete == null || !heldDelete.isPressed() || !heldDelete.isAttachedToWindow()) {
                stopDelete();
                return;
            }
            backspace();
            if (heldDelete != null) postDelayed(this, 65);
        }
    };

    KeyboardView(JianYinImeService service) {
        super(service);
        this.service = service;
        audio = service.getSystemService(AudioManager.class);
        extensions = DictionaryStore.get(service);
        touchSlop = ViewConfiguration.get(service).getScaledTouchSlop();
        layout = JianYinPreferences.getLayout(service);
        chinese = preferredChinese = JianYinPreferences.isChinese(service);
        setOrientation(VERTICAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        header = column();
        body = column();
        addView(header);
        addView(body);
        setPadding(dp(3), 0, dp(3), dp(5));
        codeHeightPx = fontHeight(CODE_SIZE) + dp(2);
        rawHeightPx = fontHeight(RAW_SIZE);
        readSettings();
        rebuild();
    }

    private void readSettings() {
        colors = JianYinPreferences.palette(service);
        sound = JianYinPreferences.isSoundEnabled(service);
        haptic = JianYinPreferences.isHapticEnabled(service);
        traditional = JianYinPreferences.isTraditionalInputEnabled(service) && ChineseConverter.available();
        englishMarks = JianYinPreferences.usesEnglishPunctuation(service);
        englishLetters = JianYinPreferences.isEnglishLetterMode(service);
        correction = !sensitive && !ascii && editor != null
                && (editor.inputType & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) == 0
                && JianYinPreferences.isCorrectionEnabled(service);
        int screen = getResources().getConfiguration().screenHeightDp;
        int limit = Math.max(JianYinPreferences.MIN_HEIGHT_DP, screen * 2 / 3);
        if (screen > 0) limit = Math.min(limit, Math.max(160, screen - 64));
        height = Math.min(JianYinPreferences.getKeyboardHeight(service), limit);
        candidateSize = JianYinPreferences.getCandidateSize(service);
        candidatePaint.setTextSize(pixels(candidateSize));
        candidateHeightPx = Math.max(rawHeightPx, candidateLineHeight()) + dp(4);
        setBackgroundColor(colors.surface);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int inset = Math.max(dp(3), (MeasureSpec.getSize(widthSpec) - dp(MAX_CONTENT_WIDTH_DP)) / 2);
        if (getPaddingLeft() != inset) setPadding(inset, 0, inset, getPaddingBottom());
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (width == oldWidth || oldWidth == 0) return;
        switch (page) {
            case LETTERS, NUMBERS, QUICK, MORE, TOOLS, TOOLBAR, LAYOUT, THEMES, SYMBOLS, EMOJI, PHRASES -> post(this::rebuild);
            default -> {}
        }
    }

    private int contentWidth() {
        return Math.max(1, getWidth() - getPaddingLeft() - getPaddingRight());
    }

    private int fontHeight(int size) {
        Paint paint = new Paint();
        paint.setTextSize(pixels(size));
        return paint.getFontMetricsInt(null);
    }

    private int candidateLineHeight() {
        int height = candidatePaint.getFontMetricsInt(null);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return height;
        String sample = "输入國語";
        Paint.FontMetricsInt metrics = new Paint.FontMetricsInt();
        candidatePaint.getFontMetricsInt(sample, 0, sample.length(), 0, sample.length(), false, metrics);
        return Math.max(height, metrics.descent - metrics.ascent);
    }

    void startInput() {
        JianYinPreferences.preferences(service).registerOnSharedPreferenceChangeListener(preferenceChange);
        editor = service.getCurrentInputEditorInfo();
        cursor = editor == null ? -1 : Math.min(editor.initialSelStart, editor.initialSelEnd);
        int type = editor == null ? 0 : editor.inputType;
        int kind = type & InputType.TYPE_MASK_CLASS;
        int variation = type & InputType.TYPE_MASK_VARIATION;
        numeric = kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE
                || kind == InputType.TYPE_CLASS_DATETIME;
        password = kind == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                || kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        sensitive = password || editor != null && (editor.imeOptions & JianYinImeService.NO_PERSONALIZED_LEARNING) != 0;
        ascii = password || (kind == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_URI));
        pausedInput.clear();
        pausedSuffix = "";
        layout = JianYinPreferences.getLayout(service);
        preferredChinese = JianYinPreferences.isChinese(service);
        chinese = !ascii && preferredChinese;
        readSettings();
        clearState();
        page = home();
        rebuild();
    }

    void finishInput() {
        JianYinPreferences.preferences(service).unregisterOnSharedPreferenceChangeListener(preferenceChange);
        keyPress.cancel();
        clearState();
        pausedInput.clear();
        pausedSuffix = "";
        if (page == Page.MORE || page == Page.CLIPBOARD) body.removeAllViews();
        resetHeader();
    }

    private void clearState() {
        resetCandidates();
        temporaryPinyin = symbolsLocked = false;
        shift = caps = false;
        shiftTime = 0;
    }

    void setLanguage(boolean useChinese) {
        preferredChinese = useChinese;
        if (chinese == useChinese) return;
        endTyping();
        temporaryPinyin = false;
        chinese = useChinese;
        layout = JianYinPreferences.getLayout(service, useChinese);
        if (!sensitive) JianYinPreferences.setChinese(service, chinese);
        shift = caps = false;
        show(home());
    }

    void selectionChanged(int start, int end, int composingEnd) {
        cursor = Math.min(start, end);
        if (!chinese && englishLetters && (start != end || end != tapEnd)) multiTap.reset();
        if (!composing.isEmpty() && (start != end || (composingEnd >= 0 && end != composingEnd))) {
            cancelComposition();
        }
        if (keyPress.drag != null) keyPress.drag.selectionChanged();
    }

    private boolean nineKeysActive() { return !ascii && JianYinPreferences.LAYOUT_9.equals(layout); }
    private boolean wubiLayout() { return chinese && JianYinPreferences.LAYOUT_WUBI.equals(layout); }
    private boolean wubiActive() { return wubiLayout() && !temporaryPinyin; }
    private boolean typingPage() { return page == Page.LETTERS || page == Page.NUMBERS || page == Page.QUICK; }
    private Page home() { return numeric ? Page.NUMBERS : Page.LETTERS; }
    private InputConnection connection() { return service.getCurrentInputConnection(); }
    private float pixels(float dp) { return dp * getResources().getDisplayMetrics().density; }
    private int dp(float value) { return Math.round(pixels(value)); }
    private LinearLayout column() {
        LinearLayout box = new LinearLayout(service);
        box.setOrientation(VERTICAL);
        return box;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(service);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, new LayoutParams(-1, 0, 1));
        return row;
    }

    private TextView text(String value, int size, int color) {
        TextView label = new TextView(service);
        label.setText(value);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        label.setIncludeFontPadding(false);
        label.setTextColor(color);
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        return label;
    }

    private TextView fittingText(String value, int size, int color) {
        TextView label = text(value, size, color);
        label.setHorizontallyScrolling(false);
        if (value.length() == 1) label.setEllipsize(null);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            label.setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_DIP);
        }
        return label;
    }

    private void feedback(View v) {
        if (haptic) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        if (sound && audio != null && audio.getRingerMode() == AudioManager.RINGER_MODE_NORMAL) {
            audio.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, 1f);
        }
    }

    private void activate(View key, Runnable click) {
        if (keyPress.key != key) feedback(key);
        click.run();
    }

    private void action(View v, int background, Runnable click) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(6));
        if (typingPage()
                && (background == colors.key || background == colors.special)) {
            int pressed = background == colors.key ? colors.special : colors.key;
            shape.setColor(new ColorStateList(new int[][]{{android.R.attr.state_pressed}, {}},
                    new int[]{pressed, background}));
            v.setBackground(shape);
        } else {
            shape.setColor(background);
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(Color.WHITE);
            mask.setCornerRadius(dp(6));
            v.setBackground(new RippleDrawable(ColorStateList.valueOf((colors.text & 0xffffff) | 0x30000000), shape, mask));
        }
        v.setSoundEffectsEnabled(false);
        v.setOnClickListener(view -> activate(view, click));
    }

    private void bindKey(View key, int color, Runnable click) {
        action(key, color, click);
        if (typingPage() || page == Page.SYMBOLS || key == space) {
            key.setOnTouchListener(keyPress);
        }
    }

    private void add(LinearLayout row, View key, float weight, int color, Runnable click) {
        bindKey(key, color, click);
        if (typingPage()) typingKeys.add(key);
        LayoutParams params = new LayoutParams(0, -1, weight);
        applyKeyMargins(params);
        if (color != Color.TRANSPARENT) key.setElevation(dp(1));
        row.addView(key, params);
    }

    private void applyKeyMargins(LayoutParams params) {
        int left = keyGapX / 2, top = keyGapY / 2;
        params.setMargins(left, top, keyGapX - left, keyGapY - top);
    }

    private KeyLabel key(LinearLayout row, String label, float weight, int size, int color, Runnable click) {
        KeyLabel button = new KeyLabel(service, label, size, color == colors.accent ? colors.onAccent : colors.text);
        add(row, button, weight, color, click);
        return button;
    }

    private void control(LinearLayout row, String label, float weight, Runnable click) {
        key(row, label, weight, 16, colors.special, click);
    }

    private void icon(LinearLayout row, String name, Runnable click) {
        boolean script = name.equals("traditional");
        int tint = name.equals("menu") || (script && traditional) ? colors.accent : colors.text;
        KeyboardIcon v = new KeyboardIcon(service, script && !traditional ? "simplified" : name, tint, 2f / 3f);
        if (script && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            v.setStateDescription(traditional ? "已开启" : "已关闭");
        }
        if (name.equals("down")) v.setContentDescription("收起键盘");
        action(v, Color.TRANSPARENT, click);
        row.addView(v, new LayoutParams(dp(TOOL_WIDTH_DP), -1));
    }

    private void show(Page next) {
        if (next == Page.SYMBOLS) {
            symbolReturn = page == Page.NUMBERS ? Page.NUMBERS : home();
            symbolPage = 0;
            symbolsLocked = false;
        }
        boolean keyboardPage = next == Page.LETTERS || next == Page.NUMBERS || next == Page.QUICK || next == Page.SYMBOLS;
        boolean oldKeyboardPage = page == Page.LETTERS || page == Page.NUMBERS || page == Page.QUICK || page == Page.SYMBOLS;
        if (!oldKeyboardPage && keyboardPage && composing.isEmpty() && !pausedInput.isEmpty()) restoreTyping();
        if (oldKeyboardPage && !keyboardPage && !composing.isEmpty()) pauseTyping();
        if (keyboardPage) multiTap.reset();
        else if (composing.isEmpty()) resetCandidates();
        page = next;
        tab = null;
        rebuild();
    }

    private void pauseTyping() {
        if (!composing.isEmpty()) pausedInput.addLast(composing);
        pausedSuffix += pendingSuffix;
        temporaryPinyin = false;
        finishComposition();
        choices = AndroidCompat.list();
        decoder = null;
    }

    private void restoreTyping() {
        String resumed = String.join("", pausedInput);
        pausedInput.clear();
        if (resumed.isEmpty()) return;
        composing = resumed;
        pendingSuffix = pausedSuffix;
        pausedSuffix = "";
        decoder = null;
        if (chinese && wubiLayout()) temporaryPinyin = true;
        beginLearning();
        refreshChoices();
    }

    private void rebuild() {
        keyPress.cancel();
        int barHeightPx = dp(Math.max(40, Math.min(50, height / 6)));
        if (page == Page.LETTERS && !chinese) barHeightPx = Math.max(barHeightPx, candidateHeightPx);
        if (page == Page.SYMBOLS) barHeightPx = 0;
        if (page == Page.MORE || (page == Page.LETTERS && chinese)) {
            barHeightPx = Math.max(barHeightPx, codeHeightPx + candidateHeightPx);
        }
        header.setLayoutParams(new LayoutParams(-1, barHeightPx));
        body.setLayoutParams(new LayoutParams(-1, dp(height) - barHeightPx - getPaddingBottom()));
        resetHeader();
        renderHeader();
        caseUpdates.clear();
        space = null;
        body.removeAllViews();
        typingKeys.clear();
        spellings = null;
        pinyinShift = null;
        returnKey = pinyinKey = null;
        showSeparator = false;
        keyGapX = dp(4);
        keyGapY = dp(height < 250 || page == Page.LAYOUT ? 2 : 3) * 2;
        switch (page) {
            case LETTERS, NUMBERS, QUICK -> inputKeys();
            case EMOJI -> collection(KeyboardCollections.EMOJI);
            case PHRASES -> collection(PhraseEditorActivity.groups(service));
            case SYMBOLS -> symbols();
            case TOOLS -> tools();
            case TOOLBAR -> customizeToolbar();
            case LAYOUT -> layouts();
            case CLIPBOARD -> clipboard();
            case THEMES -> themes();
            case EDIT -> editing();
            case MORE -> expanded();
        }
    }

    private void resetHeader() {
        strip = null;
        toolbar = null;
        header.removeAllViews();
    }

    private void renderHeader() {
        if (page == Page.SYMBOLS) return;
        boolean composingPinyin = !composing.isEmpty() && !englishDraft;
        if (returnKey != null) returnKey.setLabel(returnLabel());
        if (pinyinShift != null && showSeparator != composingPinyin) {
            showSeparator = composingPinyin;
            pinyinShift.setIcon(showSeparator ? "separator" : "shift", colors.text);
        }
        if (page == Page.MORE || (page == Page.LETTERS && (!choices.isEmpty() || !composing.isEmpty()))) {
            if (toolbar != null) toolbar.setVisibility(GONE);
            if (strip == null) strip = new CandidateStrip();
            strip.update();
            return;
        }
        if (page == Page.LETTERS) {
            if (strip != null) strip.hide();
            if (toolbar != null) {
                toolbar.setVisibility(VISIBLE);
                return;
            }
        } else {
            resetHeader();
        }
        LinearLayout bar = row(header);
        if (page == Page.LETTERS) toolbar = bar;
        if (!typingPage() && page != Page.TOOLBAR) {
            icon(bar, "back", () -> show(home()));
            String title = switch (page) {
                case LAYOUT -> "键盘选择";
                case CLIPBOARD -> "剪贴板";
                case THEMES -> "键盘皮肤";
                case EDIT -> "文本编辑";
                case TOOLS -> "工具箱";
                case EMOJI -> "表情";
                case PHRASES -> "常用语";
                default -> "";
            };
            bar.addView(text(title, 16, colors.text), new LayoutParams(0, -1, 5));
        } else {
            icon(bar, "menu", () -> show(Page.TOOLS));
            LinearLayout shortcuts = horizontalList(bar, true);
            Set<String> hidden = JianYinPreferences.hiddenToolbarTools(service);
            for (ToolbarTool tool : toolbarTools) {
                if (!hidden.contains(tool.icon())) icon(shortcuts, tool.icon(), tool.click());
            }
        }
        icon(bar, "down", () -> service.requestHideSelf(0));
    }

    private boolean canCompleteEnglish() {
        return !chinese && !sensitive && !ascii && editor != null
                && (editor.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT
                && (editor.inputType & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) == 0;
    }

    private KeyLabel englishComma() {
        String next = englishLetters ? "单词" : "字母";
        KeyLabel comma = KeyLabel.englishComma(service, englishLetters, colors.text, colors.accent);
        hold(comma, () -> {
            resetCandidates();
            JianYinPreferences.setEnglishLetterMode(service, !englishLetters);
            if (space != null) space.showSpaceMode(next + "模式");
        });
        return comma;
    }

    private LinearLayout horizontalList(LinearLayout bar, boolean toolbar) {
        HorizontalScrollView scroll = new HorizontalScrollView(service);
        scroll.setHorizontalScrollBarEnabled(false);
        if (toolbar) {
            int pitch = dp(TOOL_WIDTH_DP);
            scroll.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                int width = right - left;
                view.setPadding(0, 0, width < pitch ? 0 : width % pitch, 0);
            });
        }
        bar.addView(scroll, new LayoutParams(0, -1, 1));
        LinearLayout list = new LinearLayout(service);
        list.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        scroll.addView(list, new FrameLayout.LayoutParams(-2, -1));
        return list;
    }

    private final class CandidateStrip {
        private final TextView code = text("", CODE_SIZE, colors.muted);
        private final TextView raw = text("", RAW_SIZE, colors.muted);
        private final TextView close = text("×", 25, colors.muted);
        private final CandidateWord[] words = new CandidateWord[16];
        private final LinearLayout bar, list;
        private final HorizontalScrollView scroll;
        private final KeyboardIcon more;

        CandidateStrip() {
            code.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            code.setEllipsize(TextUtils.TruncateAt.START);
            code.setPadding(dp(10), 0, dp(6), 0);
            header.addView(code, new LayoutParams(-1, codeHeightPx));
            bar = row(header);
            list = horizontalList(bar, false);
            scroll = (HorizontalScrollView) list.getParent();
            list.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
                if (englishDraft && words[0] != null) scrollToDraft();
            });
            raw.setPadding(dp(10), 0, dp(10), 0);
            action(raw, Color.TRANSPARENT, () -> literal(rawCode()));
            list.addView(raw, new LayoutParams(-2, -1));
            boolean expanded = page == Page.MORE;
            more = new KeyboardIcon(service, expanded ? "up" : "down", colors.text);
            more.setContentDescription(expanded ? "收起候选" : "展开候选");
            action(more, Color.TRANSPARENT, KeyboardView.this::toggleExpanded);
            bar.addView(more, new LayoutParams(dp(TOOL_WIDTH_DP), -1));
            close.setContentDescription("关闭联想");
            action(close, Color.TRANSPARENT, () -> show(home()));
            bar.addView(close, new LayoutParams(dp(40), -1));
        }

        void hide() {
            bar.setVisibility(GONE);
            code.setVisibility(GONE);
            code.setText("");
            raw.setText("");
            hideWordsFrom(0);
        }

        private void hideWordsFrom(int first) {
            for (int i = first; i < words.length && words[i] != null && words[i].getVisibility() == VISIBLE; i++) {
                words[i].clear();
            }
        }

        private void scrollToDraft() {
            scroll.scrollTo(Math.max(0, words[0].getWidth() - scroll.getWidth()), 0);
        }

        void update() {
            bar.setVisibility(VISIBLE);
            boolean predicting = composing.isEmpty() || englishDraft || password;
            code.setVisibility(predicting ? GONE : VISIBLE);
            raw.setVisibility(predicting ? GONE : VISIBLE);
            close.setVisibility(composing.isEmpty() ? VISIBLE : GONE);
            more.setVisibility(choices.isEmpty() ? GONE : VISIBLE);
            int locked = !predicting && nineKeysActive() ? NineKey.lockedLength(composing) : 0;
            String prefix = predicting ? "" : selectedPrefix();
            boolean corrected = !predicting && correction && !wubiActive() && !choices.isEmpty()
                    && SpellingCorrection.eligible(composing, nineKeysActive())
                    && !composing.equals(PinyinDictionary.spellingCode(spelling, nineKeysActive()));
            String displayed = predicting ? "" : prefix + (corrected ? composing + " → " : "")
                    + spelling + pendingSuffix + (corrected ? "  · 纠错" : "");
            if (!predicting && temporaryPinyin && !choices.isEmpty() && service.wubiDictionary() != null) {
                String codeHint = service.wubiDictionary().codeFor(choices.get(0));
                if (codeHint != null) displayed += "   五笔 " + codeHint;
            }
            locked += prefix.length();
            if (locked > 0 && locked <= displayed.length()) {
                SpannableString marked = new SpannableString(displayed);
                marked.setSpan(new UnderlineSpan(), 0, locked, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                code.setText(marked);
            } else code.setText(displayed);
            raw.setText(predicting ? "" : rawCode());
            int visible = Math.min(choices.size(), words.length);
            for (int i = 0; i < visible; i++) {
                if (words[i] == null) {
                    words[i] = new CandidateWord(i);
                    list.addView(words[i], i, new LayoutParams(0, -1));
                }
                words[i].setVisibility(VISIBLE);
                words[i].bind(candidateText(choices.get(i)));
            }
            hideWordsFrom(visible);
            if (englishDraft && visible > 0) scrollToDraft();
            else scroll.scrollTo(0, 0);
        }
    }

    @SuppressLint("ViewConstructor")
    private final class CandidateWord extends View {
        private final int index;
        private final int color;
        private final int inset = dp(11);
        private String value = "";
        private String pressedWord, pressedInput;

        CandidateWord(int index) {
            super(service);
            this.index = index;
            color = index == 0 ? colors.accent : colors.text;
            action(this, Color.TRANSPARENT, () -> {
                if (!isShown() || index >= choices.size()) return;
                String word = pressedWord != null ? pressedWord : choices.get(index);
                boolean valid = pressedInput == null || pressedInput.equals(composing);
                pressedWord = pressedInput = null;
                if (valid) select(word);
            });
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && index < choices.size()) {
                pressedWord = choices.get(index);
                pressedInput = composing;
            } else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                pressedWord = pressedInput = null;
            }
            return super.dispatchTouchEvent(event);
        }

        void clear() {
            setVisibility(GONE);
            value = "";
            pressedWord = pressedInput = null;
            setContentDescription(null);
        }

        void bind(String text) {
            if (value.equals(text)) return;
            value = text;
            setContentDescription(text);
            int width = 2 * inset + (int) Math.ceil(candidatePaint.measureText(text));
            if (getLayoutParams().width != width) {
                getLayoutParams().width = width;
                requestLayout();
            }
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            candidatePaint.setColor(color);
            float baseline = (getHeight() - candidatePaint.ascent() - candidatePaint.descent()) / 2f;
            canvas.drawText(value, inset, baseline, candidatePaint);
        }
    }

    private void toggleExpanded() {
        page = page == Page.MORE ? home() : Page.MORE;
        if (singleMode) {
            singleMode = false;
            refreshChoices();
        }
        rebuild();
    }

    private void expanded() {
        boolean pinyin = chinese && !englishDraft && !wubiActive() && !composing.isEmpty() && composing.indexOf('0') < 0
                && !NineKey.numeric(composing);
        LinearLayout frame = row(body);
        int available = contentWidth();
        int side = Math.max(dp(42), Math.min(dp(62), available / 6));
        if (pinyin && nineKeysActive()) {
            addRail(frame, new LayoutParams(side, -1));
            available -= side;
            renderRail();
        }
        LinearLayout center = column();
        frame.addView(center, new LayoutParams(0, -1, 1));
        LinearLayout list = scroller(center);
        LinearLayout controls = column();
        frame.addView(controls, new LayoutParams(side, -1));
        available = Math.max(1, available - side);
        int minRow = Math.max(dp(42), candidateHeightPx + 2 * dp(3));
        int listHeight = body.getLayoutParams().height;
        int rows = Math.max(1, listHeight / minRow);
        int rowHeight = Math.max(minRow, listHeight / rows);
        LinearLayout line = null;
        int cells = 0;
        for (String option : choices) {
            String displayed = candidateText(option);
            float required = (candidatePaint.measureText(displayed) + dp(8)) / available;
            int width = Math.min(EXPANDED_COLUMNS, (int) Math.ceil(EXPANDED_COLUMNS * required));
            if (line == null || cells + width > EXPANDED_COLUMNS) {
                line = new LinearLayout(service);
                list.addView(line, new LayoutParams(-1, rowHeight));
                cells = 0;
            }
            TextView word = text(displayed, candidateSize, colors.text);
            if (required > 1) {
                word.setSingleLine(false);
                word.setEllipsize(null);
                word.setPadding(0, dp(3), 0, dp(3));
                line.getLayoutParams().height = LayoutParams.WRAP_CONTENT;
                line.setMinimumHeight(Math.min(rows, (int) Math.ceil(required)) * rowHeight);
            }
            add(line, word, width, colors.key, () -> select(option));
            cells += width;
        }
        control(row(controls), "返回", 1, this::toggleExpanded);
        deleteKey(row(controls), 1);
        if (!composing.isEmpty()) control(row(controls), "重输", 1, this::cancelComposition);
        if (pinyin) key(row(controls), singleMode ? "全部" : "单字", 1, 15,
                singleMode ? colors.accent : colors.special, () -> {
                    singleMode = !singleMode;
                    refreshChoices();
                    rebuild();
                });
    }

    private void inputKeys() {
        boolean nine = nineKeysActive();
        int available = body.getLayoutParams().height;
        int digitHeight = page == Page.LETTERS && !chinese && !nine ? Math.min(dp(44), available / 5) : 0;
        int rowHeight = (available - digitHeight) / 4;
        int width = getWidth() > 0 ? contentWidth() : dp(getResources().getConfiguration().screenWidthDp - 6);
        keyGapX = Math.max(dp(4), Math.min(dp(6), width / 10 - dp(30)));
        keyGapY = Math.max(dp(2), Math.min(dp(8), Math.min(rowHeight / 6, rowHeight - dp(28))));
        if (page == Page.QUICK) {
            quickSymbols();
            return;
        }
        if (page == Page.NUMBERS) {
            if (numeric) numbers(); else nineKeys();
            return;
        }
        if (digitHeight > 0) {
            characters(fixedRowPx(body, digitHeight), DIGIT_ROW, 18);
        }
        if (nine) nineKeys(); else qwerty();
    }

    private void qwerty() {
        letters(row(body), "qwertyuiop", chinese ? DIGIT_ROW : "`=+$…\"^[]|");
        LinearLayout middle = staggeredRow();
        middle.addView(new View(service), new LayoutParams(0, -1, .5f));
        letters(middle, "asdfghjkl", chinese && !englishMarks ? "~!@#%“”*?" : "~!@#%'&*?");
        middle.addView(new View(service), new LayoutParams(0, -1, .5f));
        LinearLayout last = staggeredRow();
        if (wubiLayout()) {
            pinyinKey = key(last, "拼", 1.5f, 17, colors.special, () -> {
                boolean next = !temporaryPinyin;
                endTyping();
                setTemporaryPinyin(next);
                clearCandidates();
            });
            setTemporaryPinyin(temporaryPinyin);
        } else shiftKey(last, 1.5f);
        letters(last, "zxcvbnm", "()-_:;/");
        deleteKey(last, 1.5f);
        bottom();
    }

    private void setTemporaryPinyin(boolean enabled) {
        temporaryPinyin = enabled;
        if (pinyinKey == null) return;
        pinyinKey.setSelected(enabled);
        pinyinKey.setContentDescription(enabled ? "返回五笔" : "临时拼音");
        pinyinKey.setTextColor(enabled ? colors.onAccent : colors.text);
        pinyinKey.setBackgroundTintList(enabled ? ColorStateList.valueOf(colors.accent) : null);
    }

    private LinearLayout staggeredRow() {
        LinearLayout line = row(body);
        line.setPadding(keyGapX / 2, 0, keyGapX - keyGapX / 2, 0);
        return line;
    }

    private void letters(LinearLayout row, String letters, String hints) {
        for (int i = 0; i < letters.length(); i++) {
            String letter = letters.substring(i, i + 1);
            String alternate = punctuation(hints.charAt(i));
            hinted(row, letter, alternate, () -> type(letter));
        }
    }

    private void hinted(LinearLayout row, String title, String hint, Runnable click) {
        String upper = title.toUpperCase(Locale.ROOT);
        KeyLabel button = new KeyLabel(service, chinese || shift ? upper : title,
                title.length() > 1 ? 18 : 21, colors.text, hint, colors.muted);
        if (!chinese && !upper.equals(title)) caseUpdates.add(() -> button.setLabel(shift ? upper : title));
        add(row, button, 1, colors.key, click);
        hold(button, () -> {
            String sides = KeyLabel.isLetterKey(title) ? title + upper
                    : chinese && !englishMarks ? "。，？！" : NineKey.PUNCTUATION;
            int middle = sides.length() / 2;
            keyPress.showOptions(button, sides.substring(0, middle) + hint + sides.substring(middle));
        });
    }

    private void chooseKeyOption(String value) {
        if (!chinese && composing.isEmpty()) literal(value);
        else insertHint(value);
        if (KeyLabel.isLetterKey(value)) releaseShift();
    }

    private void insertHint(String hint) {
        if (!composing.isEmpty()) {
            insert(hint);
        } else if (hint.equals("（") || hint.equals("“")) {
            InputConnection ic = connection();
            if (ic == null) return;
            ic.beginBatchEdit();
            try {
                ic.commitText(hint.equals("（") ? "）" : "”", 0);
                literal(hint);
            } finally {
                ic.endBatchEdit();
            }
        } else if ((hint.equals("）") || hint.equals("”")) && !sensitive && connection() != null
                && TextUtils.equals(hint, connection().getTextAfterCursor(1, 0))) {
            arrow(KeyEvent.KEYCODE_DPAD_RIGHT);
        } else insert(hint);
    }

    private void addRail(LinearLayout top, LayoutParams railParams) {
        spellings = new SpellingAdapter();
        applyKeyMargins(railParams);
        top.addView(spellings.list, railParams);
        GradientDrawable background = new GradientDrawable();
        background.setColor(colors.special);
        background.setCornerRadius(dp(6));
        spellings.list.setBackground(background);
    }

    private void nineKeys() {
        boolean digits = page == Page.NUMBERS;
        LinearLayout top = row(body);
        ((LayoutParams) top.getLayoutParams()).weight = 3;
        addRail(top, new LayoutParams(0, -1, 1.1f));
        LinearLayout grid = column();
        top.addView(grid, new LayoutParams(0, -1, 5));
        for (int i = 0; i < 3; i++) {
            LinearLayout row = row(grid);
            for (int j = 0; j < 3; j++) {
                int digit = 1 + i * 3 + j;
                String value = String.valueOf(digit);
                if (digits) key(row, value, 1, 21, colors.key, () -> literal(value));
                else {
                    String title = digit == 1 ? (chinese ? "分词" : NineKey.PUNCTUATION) : NineKey.letters(digit);
                    hinted(row, title, value, () -> nineDigit(digit));
                }
            }
        }
        LinearLayout sideKeys = column();
        top.addView(sideKeys, new LayoutParams(0, -1, 1.1f));
        deleteKey(row(sideKeys), 1);
        if (digits) {
            control(row(sideKeys), ".", 1, () -> literal("."));
            control(row(sideKeys), "@", 1, () -> literal("@"));
            LinearLayout bottom = row(body);
            control(bottom, "符", 1.1f, () -> show(Page.SYMBOLS));
            control(bottom, "返回", 5f / 3, () -> show(home()));
            key(bottom, "0", 5f / 3, 21, colors.key, () -> literal("0"));
            spaceKey(bottom, 5f / 3);
            enterKey(bottom, 1.1f);
            return;
        }
        if (chinese) control(row(sideKeys), "重输", 1, this::cancelComposition);
        else shiftKey(row(sideKeys), 1);
        key(row(sideKeys), "0", 1, 19, colors.special, () -> nineDigit(0));
        renderRail();
        bottom();
    }

    private void nineDigit(int digit) {
        if (!chinese) {
            long now = SystemClock.uptimeMillis();
            if (englishLetters) typeNineLetter(digit, now);
            else updateEnglish(multiTap.type(composing, digit, shift, now));
            if (digit != 0) releaseShift();
            return;
        }
        if (composing.isEmpty()) beginLearning();
        composing = NineKey.append(composing, digit);
        lastWord = "";
        updateComposition();
    }

    private void typeNineLetter(int digit, long now) {
        InputConnection ic = connection();
        if (ic == null) return;
        String previous = multiTap.replaceable(digit, now);
        boolean cycle = !previous.isEmpty() && tapEnd > 0 && cursor == tapEnd
                && TextUtils.equals(previous, ic.getTextBeforeCursor(1, 0));
        if (cycle) ic.beginBatchEdit();
        try {
            boolean replace = cycle && ic.deleteSurroundingTextInCodePoints(1, 0);
            String letter = multiTap.type(replace ? previous : "", digit, shift, now);
            tapEnd = cursor < 0 ? -1 : cursor + (replace ? 0 : 1);
            if (!ic.commitText(letter, 1)) multiTap.reset();
        } finally {
            if (cycle) ic.endBatchEdit();
        }
    }

    private void renderRail() {
        if (spellings != null) spellings.update();
    }

    private final class SpellingAdapter extends BaseAdapter {
        private final ListView list = new ListView(service);
        private final List<String> marks = page == Page.NUMBERS ? AndroidCompat.list("%", "/", "-", "+", "×", "÷", "=", ":")
                : chinese && !englishMarks ? AndroidCompat.list("，", "。", "？", "！", "…", ".", "：", "；", "~", "、")
                : AndroidCompat.list(",", ".", "?", "!", "…", ":", ";", "~", "@", "#");
        private final int itemHeight = Math.max(dp(22), page == Page.MORE
                ? (body.getLayoutParams().height - keyGapY) / 5 : (body.getLayoutParams().height * 3 / 4 - keyGapY) / 4);
        private NineKey.Rail rail;
        private List<String> options = marks;

        SpellingAdapter() {
            list.setDivider(null);
            list.setSoundEffectsEnabled(false);
            list.setVerticalScrollBarEnabled(false);
            list.setAdapter(this);
        }

        private void choose(int position) {
            if (position < 0 || position >= options.size()) return;
            String option = getItem(position);
            if (rail == null) insert(option);
            else if (NineKey.numeric(composing)) literal(composing);
            else if (!Character.isLowerCase(option.charAt(0))) {
                String rest = composing.substring(rail.offset() + 1);
                if (rest.startsWith("'")) rest = rest.substring(1);
                String prefix = composing.substring(0, rail.offset());
                List<String> words = PinyinDictionary.lookup(prefix, true, new PinyinDictionary.Decoder(), false).choices;
                literal((words.isEmpty() ? prefix.replace("'", "") : words.get(0)) + option);
                if (!rest.isEmpty()) compose(rest);
            } else {
                composing = rail.choose(composing, option);
                updateComposition();
            }
        }

        void update() {
            rail = composing.isEmpty() || englishDraft ? null : NineKey.rail(composing);
            List<String> values = rail == null ? marks : rail.options();
            if (options.equals(values)) return;
            options = values;
            notifyDataSetChanged();
            list.setSelection(0);
        }

        @Override public int getCount() { return options.size(); }
        @Override public String getItem(int position) { return options.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) {
            return !chinese && page == Page.LETTERS && ",".equals(getItem(position)) ? 1 : 0;
        }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            if (recycled instanceof KeyLabel item) {
                item.setLabel(getItem(position));
                return item;
            }
            KeyLabel item = getItemViewType(position) == 1 ? englishComma()
                    : new KeyLabel(service, getItem(position), 16, colors.text);
            item.setLayoutParams(new AbsListView.LayoutParams(-1, itemHeight));
            bindKey(item, Color.TRANSPARENT, () -> choose(list.getPositionForView(item)));
            return item;
        }
    }

    private void bottom() {
        LinearLayout bottom = row(body);
        control(bottom, chinese ? "符" : "!?#", 1.15f, () -> show(chinese ? Page.SYMBOLS : Page.QUICK));
        control(bottom, "123", 1.35f, () -> show(Page.NUMBERS));
        if (nineKeysActive()) {
            spaceKey(bottom, 2.6f);
        } else {
            String comma = punctuation(','), period = punctuation('.');
            int markSize = Math.max(12, Math.min(22, getResources().getConfiguration().screenWidthDp / 15));
            if (chinese) hold(key(bottom, comma, .92f, markSize, colors.key, () -> insert(comma)), this::separator);
            else add(bottom, englishComma(), .92f, colors.key, () -> insert(comma));
            spaceKey(bottom, 3.4f);
            hold(key(bottom, period, .92f, markSize, colors.key, () -> insert(period)), () -> show(Page.SYMBOLS));
        }
        String mode = JianYinPreferences.LAYOUT_WUBI.equals(JianYinPreferences.getLayout(service, true)) ? "五" : "中";
        int gray = Color.green(colors.muted);
        KeyLabel language = KeyLabel.language(service, mode, chinese, colors.text, Color.rgb(gray, gray, gray));
        add(bottom, language, 1.35f, colors.special, () -> setLanguage(!chinese));
        hold(language, () -> show(Page.LAYOUT));
        enterKey(bottom, 1.55f);
    }

    private void shiftKey(LinearLayout row, float weight) {
        KeyboardIcon key = new KeyboardIcon(service, caps ? "caps" : "shift", shift ? colors.onAccent : colors.text);
        if (chinese && !wubiActive()) {
            pinyinShift = key;
            showSeparator = !composing.isEmpty() && !englishDraft;
            if (showSeparator) key.setIcon("separator", colors.text);
        }
        caseUpdates.add(() -> {
            key.setIcon(caps ? "caps" : "shift", shift ? colors.onAccent : colors.text);
            key.setBackgroundTintList(ColorStateList.valueOf(shift ? colors.accent : colors.special));
        });
        add(row, key, weight, shift ? colors.accent : colors.special, () -> {
            if (showSeparator) {
                separator();
                return;
            }
            long now = SystemClock.uptimeMillis();
            caps = !caps && shift && now - shiftTime < 450;
            shift = caps || !shift;
            shiftTime = now;
            multiTap.reset();
            caseUpdates.forEach(Runnable::run);
        });
        hold(key, () -> {
            multiTap.reset();
            shift = caps = !caps;
            caseUpdates.forEach(Runnable::run);
        });
    }

    private void boundsOf(View view) {
        view.getDrawingRect(touchBounds);
        offsetDescendantRectToMyCoords(view, touchBounds);
    }

    private boolean inKeyArea(float x, float y) {
        if (y < body.getTop() || x < body.getLeft() - dp(3) || x >= body.getRight() + dp(3)) return false;
        if (spellings == null) return true;
        boundsOf(spellings.list);
        return !touchBounds.contains((int) x, (int) y);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        return typingPage() && event.getActionMasked() == MotionEvent.ACTION_DOWN
                && inKeyArea(event.getX(), event.getY());
    }

    private View keyAt(float x, float y) {
        x = Math.max(body.getLeft() + keyGapX / 2, Math.min(x, body.getRight() - (keyGapX + 1) / 2 - 1));
        y = Math.min(y, body.getBottom() - 1);
        for (View key : typingKeys) {
            boundsOf(key);
            LayoutParams margins = (LayoutParams) key.getLayoutParams();
            if (x >= touchBounds.left - margins.leftMargin && x < touchBounds.right + margins.rightMargin
                    && y >= touchBounds.top - margins.topMargin && y < touchBounds.bottom + margins.bottomMargin) {
                return key;
            }
        }
        return body;
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!typingPage()) return super.onTouchEvent(event);
        int action = event.getActionMasked(), index = event.getActionIndex();
        View target = keyPress.key;
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            float x = event.getX(index), y = event.getY(index);
            if (!inKeyArea(x, y)) return super.onTouchEvent(event);
            target = keyAt(x, y);
        }
        if (target == null) return true;
        boundsOf(target);
        int left = touchBounds.left, top = touchBounds.top;
        event.offsetLocation(-left, -top);
        try {
            return keyPress.onTouch(target, event);
        } finally {
            event.offsetLocation(left, top);
        }
    }

    private final class CursorDrag {
        private final boolean vertical;
        private final int step;
        private float origin;
        private int pendingLines;
        private boolean waitingForSelection;

        CursorDrag(boolean vertical, int step, float origin) {
            this.vertical = vertical;
            this.step = step;
            this.origin = origin;
            space.setIcon(vertical ? "cursor-vertical" : "cursor-horizontal", colors.accent);
        }

        void move(float x, float y) {
            int steps = (int) (((vertical ? y : x) - origin) / step);
            if (steps == 0) return;
            origin += steps * step;
            if (vertical) {
                pendingLines += steps;
                if (!waitingForSelection && pendingLines != 0) nextLine();
            } else {
                int code = steps < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
                for (int i = Math.abs(steps); i > 0; i--) arrow(code);
            }
        }

        void selectionChanged() {
            if (!waitingForSelection) return;
            waitingForSelection = false;
            if (pendingLines != 0) nextLine();
        }

        private void nextLine() {
            boolean down = pendingLines > 0;
            InputConnection ic = connection();
            if (ic == null || TextUtils.isEmpty(down ? ic.getTextAfterCursor(1, 0) : ic.getTextBeforeCursor(1, 0))) {
                pendingLines = 0;
                return;
            }
            pendingLines += down ? -1 : 1;
            waitingForSelection = true;
            arrow(down ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_UP);
        }
    }

    private final class KeyPress implements OnTouchListener, Runnable {
        private View key;
        private LetterPopup popup;
        private CursorDrag drag;
        private int pointerId;
        private boolean consumed, trackSwipe, overlapping;
        private float x, y;

        @Override public void run() {
            if (key != null && key.isPressed() && key.isShown()) consumed = key.performLongClick();
        }

        private void showOptions(View button, String options) {
            if (key != button || popup != null) return;
            popup = new LetterPopup(KeyboardView.this, key, options, colors, x, touchSlop);
            getOverlay().add(popup);
        }

        @Override public boolean onTouch(View view, MotionEvent event) {
            int action = event.getActionMasked();
            boolean down = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN;
            if ((down && drag != null) || (!down && view != key)) return true;
            int index = event.getActionIndex();
            boolean up = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP;
            if (down || (up && event.getPointerId(index) == pointerId)) {
                boolean single = key == null;
                boolean canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0;
                if (up && !canceled && popup == null) swipe(event.getX(index), event.getY(index));
                if (key != null && key.isPressed() && !canceled) {
                    if (popup != null && up) {
                        popup.move(event.getX(index), event.getY(index));
                        String option = popup.choice();
                        cancel();
                        if (option != null) chooseKeyOption(option);
                        return true;
                    }
                    if (!consumed) key.performClick();
                }
                cancel();
                if (down && view.isAttachedToWindow() && view.isEnabled()) {
                    key = view;
                    pointerId = event.getPointerId(index);
                    consumed = false;
                    x = event.getX(index);
                    y = event.getY(index);
                    overlapping = !single;
                    trackSwipe = key == space || typingPage()
                            && (spellings == null || key.getParent() != spellings.list);
                    if (key == body) return true;
                    key.setPressed(true);
                    feedback(key);
                    if (key.isLongClickable()) key.postDelayed(this, ViewConfiguration.getLongPressTimeout());
                }
            } else if (action == MotionEvent.ACTION_MOVE) {
                move(event);
            } else if (action == MotionEvent.ACTION_CANCEL) {
                cancel();
            }
            return true;
        }

        private void move(MotionEvent event) {
            int index = event.findPointerIndex(pointerId);
            if (index < 0) {
                cancel();
                return;
            }
            float currentX = event.getX(index), currentY = event.getY(index);
            if (popup != null) {
                popup.move(currentX, currentY);
                return;
            }
            if (swipe(currentX, currentY)) return;
            if (currentY < -touchSlop || currentY >= key.getHeight() + touchSlop
                    || currentX < -touchSlop || currentX >= key.getWidth() + touchSlop) {
                if (trackSwipe && !consumed) key.removeCallbacks(this);
                else cancel();
            }
        }

        private boolean swipe(float currentX, float currentY) {
            if (!trackSwipe || consumed) return false;
            if (drag == null) {
                float dx = Math.abs(currentX - x), dy = Math.abs(currentY - y);
                if (dx < touchSlop && dy < touchSlop) return false;
                boolean vertical = dy > dx;
                int step = dp(vertical ? 28 : 15);
                int threshold = key == space ? step : Math.max(step, Math.max(dp(20), 2 * touchSlop));
                if (Math.max(dx, dy) < threshold) return false;
                if (overlapping || vertical && (password || editor == null
                        || (editor.inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0)) {
                    cancel();
                    return true;
                }
                releaseKey();
                drag = new CursorDrag(vertical, step, vertical ? y : x);
            }
            drag.move(currentX, currentY);
            return true;
        }

        private void releaseKey() {
            key.removeCallbacks(this);
            key.setPressed(false);
            if (key == heldDelete) stopDelete();
        }

        private void cancel() {
            if (popup != null) {
                getOverlay().remove(popup);
                popup = null;
            }
            if (drag != null) {
                space.setIcon("space", colors.muted);
                drag = null;
            }
            if (key != null) releaseKey();
            key = null;
            trackSwipe = false;
        }
    }

    private void hold(View v, Runnable click) {
        v.setHapticFeedbackEnabled(haptic);
        v.setOnLongClickListener(key -> { activate(key, click); return true; });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void deleteKey(LinearLayout row, float weight) {
        KeyboardIcon key = new KeyboardIcon(service, "backspace", colors.text);
        add(row, key, weight, colors.special, this::backspace);
        hold(key, () -> { heldDelete = key; repeatDelete.run(); });
        if (!typingPage() && page != Page.SYMBOLS) key.setOnTouchListener(keyPress);
    }

    private void stopDelete() {
        heldDelete = null;
        removeCallbacks(repeatDelete);
    }

    private void spaceKey(LinearLayout row, float weight) {
        space = new KeyboardIcon(service, "space", colors.muted);
        add(row, space, weight, colors.key, () -> {
            if (composing.isEmpty()) literal(" "); else acceptFirst();
        });
    }

    private void characters(LinearLayout row, String values, int size) {
        for (int i = 0; i < values.length(); i++) {
            String value = values.substring(i, i + 1);
            key(row, value, 1, size, colors.key, () -> insert(value));
        }
    }

    private void quickSymbols() {
        characters(row(body), DIGIT_ROW, 19);
        characters(row(body), "@#$_&-+()/", 19);
        LinearLayout last = row(body);
        control(last, "更多", 1.5f, () -> show(Page.SYMBOLS));
        characters(last, "*\"':;!?", 19);
        deleteKey(last, 1.5f);
        LinearLayout bottom = row(body);
        control(bottom, "ABC", 1.4f, () -> show(home()));
        control(bottom, "123", 1.25f, () -> show(Page.NUMBERS));
        characters(bottom, ",", 21);
        spaceKey(bottom, 3.8f);
        characters(bottom, ".", 21);
        enterKey(bottom, 1.55f);
    }

    private void numbers() {
        int kind = editor == null ? 0 : editor.inputType & InputType.TYPE_MASK_CLASS;
        String[] side = switch (kind) {
            case InputType.TYPE_CLASS_PHONE -> new String[]{"+", "*", "#", "-"};
            case InputType.TYPE_CLASS_DATETIME -> new String[]{"-", ":", "/", "."};
            default -> new String[]{"+", "-", "×", "÷"};
        };
        for (int i = 0; i < 4; i++) {
            LinearLayout row = row(body);
            String symbol = side[i];
            control(row, symbol, 1, () -> literal(symbol));
            if (i < 3) {
                for (int j = 1; j <= 3; j++) {
                    String digit = String.valueOf(3 * i + j);
                    key(row, digit, 1.3f, 24, colors.key, () -> literal(digit));
                }
            } else {
                control(row, "00", 1.3f, () -> literal("00"));
                key(row, "0", 1.3f, 24, colors.key, () -> literal("0"));
                String dot = String.valueOf(java.text.DecimalFormatSymbols.getInstance().getDecimalSeparator());
                key(row, dot, 1.3f, 22, colors.key, () -> literal(dot));
            }
            switch (i) {
                case 0 -> deleteKey(row, 1);
                case 1 -> control(row, "符", 1, () -> show(Page.SYMBOLS));
                case 2 -> spaceKey(row, 1);
                default -> enterKey(row, 1);
            }
        }
    }

    private LinearLayout scroller(LinearLayout parent) {
        ScrollView scroll = new ScrollView(service);
        parent.addView(scroll, new LayoutParams(-1, 0, 1));
        LinearLayout list = column();
        scroll.addView(list, new FrameLayout.LayoutParams(-1, -2));
        return list;
    }

    private LinearLayout fixedRow(LinearLayout list, int heightDp) {
        return fixedRowPx(list, dp(heightDp));
    }

    private LinearLayout fixedRowPx(LinearLayout list, int heightPx) {
        LinearLayout line = new LinearLayout(service);
        list.addView(line, new LayoutParams(-1, heightPx));
        return line;
    }

    private void symbols() {
        if (tab == null) tab = chinese && englishMarks ? "英文" : "常用";
        LinearLayout area = row(body);
        SymbolGrid grid = new SymbolGrid();
        area.addView(grid, new LayoutParams(0, -1, 1));
        LinearLayout side = column();
        area.addView(side, new LayoutParams(dp(58), -1));
        control(row(side), "返回", 1, () -> show(symbolReturn));
        for (int delta : new int[]{-1, 1}) {
            KeyboardIcon arrow = new KeyboardIcon(service, delta < 0 ? "up" : "down", colors.text);
            arrow.setContentDescription(delta < 0 ? "上一页" : "下一页");
            add(row(side), arrow, 1, colors.special, () -> grid.turn(delta));
            if (delta < 0) grid.previous = arrow; else grid.next = arrow;
        }
        KeyboardIcon lock = new KeyboardIcon(service, symbolsLocked ? "lock" : "unlock",
                symbolsLocked ? colors.accent : colors.text);
        add(row(side), lock, 1, colors.special, () -> {
            symbolsLocked = !symbolsLocked;
            lock.setIcon(symbolsLocked ? "lock" : "unlock", symbolsLocked ? colors.accent : colors.text);
        });
        LinearLayout tabs = horizontalList(fixedRow(body, height < 250 ? 36 : 46), false);
        for (String group : KeyboardCollections.SYMBOLS.keySet()) {
            TextView label = text(group, 15, colors.text);
            tabs.addView(label, new LayoutParams(dp(64), -1));
            action(label, Color.TRANSPARENT, () -> {
                tab = group;
                symbolPage = 0;
                grid.fill();
                highlight(tabs);
            });
            if (tab.equals(group)) label.post(() -> ((HorizontalScrollView) tabs.getParent()).scrollTo(
                    Math.max(0, label.getLeft() - dp(64)), 0));
        }
        highlight(tabs);
        grid.fill();
    }

    @SuppressLint("ViewConstructor")
    private final class SymbolGrid extends LinearLayout {
        private static final int COUNT = 16;
        private View previous, next;
        private float startY;

        SymbolGrid() {
            super(service);
            setOrientation(VERTICAL);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) startY = event.getY();
            return event.getActionMasked() == MotionEvent.ACTION_MOVE && Math.abs(event.getY() - startY) > touchSlop;
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            super.dispatchTouchEvent(event);
            if (event.getActionMasked() != MotionEvent.ACTION_UP || Math.abs(event.getY() - startY) <= dp(25)) return true;
            View arrow = event.getY() < startY ? next : previous;
            if (arrow.isEnabled()) arrow.performClick();
            return true;
        }

        void turn(int delta) {
            int pageCount = (KeyboardCollections.SYMBOLS.get(tab).size() + COUNT - 1) / COUNT;
            if (symbolPage + delta < 0 || symbolPage + delta >= pageCount) return;
            symbolPage += delta;
            fill();
        }

        void fill() {
            removeAllViews();
            List<String> symbols = KeyboardCollections.SYMBOLS.get(tab);
            previous.setEnabled(symbolPage > 0);
            next.setEnabled((symbolPage + 1) * COUNT < symbols.size());
            previous.setAlpha(previous.isEnabled() ? 1f : .35f);
            next.setAlpha(next.isEnabled() ? 1f : .35f);
            for (int r = 0; r < 4; r++) {
                LinearLayout line = row(this);
                line.setWeightSum(4);
                for (int c = 0; c < 4; c++) {
                    int index = symbolPage * COUNT + r * 4 + c;
                    if (index >= symbols.size()) break;
                    String value = symbols.get(index);
                    key(line, value, 1, 21, colors.key, () -> {
                        insertHint(value);
                        if (!symbolsLocked) show(symbolReturn);
                    });
                }
            }
        }
    }

    private void collection(Map<String, List<String>> groups) {
        if (tab == null) tab = groups.keySet().iterator().next();
        LinearLayout main = row(body);
        LinearLayout tabColumn = column();
        main.addView(tabColumn, new LayoutParams(dp(64), -1));
        LinearLayout tabs = scroller(tabColumn);
        LinearLayout items = column();
        main.addView(items, new LayoutParams(0, -1, 1));
        for (String name : groups.keySet()) {
            TextView title = fittingText(name, 14, colors.muted);
            tabs.addView(title, new LayoutParams(-1, dp(39)));
            action(title, Color.TRANSPARENT, () -> { tab = name; fillCollection(tabs, items, groups.get(name)); });
        }
        fillCollection(tabs, items, groups.get(tab));
        LinearLayout footer = fixedRow(body, 46);
        control(footer, "返回", 1, () -> show(home()));
        if (page != Page.EMOJI) control(footer, "表情", 1, () -> show(Page.EMOJI));
        control(footer, "符号", 1, () -> show(Page.SYMBOLS));
        if (page != Page.PHRASES) control(footer, "常用语", 1, () -> show(Page.PHRASES));
        else control(footer, "新增", 1, () -> editPhrase(-1));
        deleteKey(footer, 1);
        enterKey(footer, 1);
    }

    private void editPhrase(int index) {
        service.startActivity(new Intent(service, PhraseEditorActivity.class)
                .putExtra("group", tab).putExtra("index", index)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void highlight(LinearLayout tabs) {
        for (int i = 0; i < tabs.getChildCount(); i++) {
            TextView v = (TextView) tabs.getChildAt(i);
            boolean current = tab.contentEquals(v.getText());
            v.setTextColor(current ? colors.accent : colors.muted);
            v.setBackgroundColor(current ? colors.key : Color.TRANSPARENT);
        }
    }

    private void fillCollection(LinearLayout tabs, LinearLayout items, List<String> values) {
        highlight(tabs);
        items.removeAllViews();
        LinearLayout grid = scroller(items);
        boolean phrases = page == Page.PHRASES;
        int target = phrases ? 1 : tab.equals("颜文字") ? 2 : 7;
        int cols = Math.min(target, Math.max(1, (contentWidth() - dp(64)) / dp(target == 2 ? 96 : 34)));
        LinearLayout line = null;
        for (int i = 0; i < values.size(); i++) {
            if (i % cols == 0) {
                line = fixedRow(grid, 45);
                if (!phrases) line.setWeightSum(cols);
            }
            String value = phrases ? outputText(values.get(i)) : values.get(i);
            TextView item = fittingText(value, cols <= 2 ? 15 : 23, colors.text);
            add(line, item, 1, phrases ? colors.key : Color.TRANSPARENT, () -> {
                literal(value);
                if (phrases) show(home());
            });
            if (phrases) {
                int index = i;
                TextView edit = fittingText("编辑", 14, colors.accent);
                line.addView(edit, new LayoutParams(dp(52), -1));
                action(edit, Color.TRANSPARENT, () -> editPhrase(index));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    item.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
                }
                item.setEllipsize(android.text.TextUtils.TruncateAt.END);
                item.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                item.setPadding(dp(10), 0, dp(6), 0);
            }
        }
    }

    private void clipboard() {
        List<String> items = ClipboardPreview.read(service, sensitive);
        if (items.isEmpty()) {
            String message = sensitive ? "当前输入框已停用剪贴板预览" : "剪贴板暂无可预览的文本";
            body.addView(text(message, 15, colors.muted), new LayoutParams(-1, 0, 1));
        } else {
            LinearLayout list = scroller(body);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                list.setImportantForContentCapture(IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                list.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            }
            for (String value : items) {
                String preview = value.length() > 160 ? value.substring(0, 160) + "…" : value;
                TextView item = text(preview, 15, colors.text);
                item.setSingleLine(false);
                item.setMaxLines(2);
                item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                item.setPadding(dp(12), 0, dp(12), 0);
                add(fixedRow(list, 58), item, 1, colors.key, () -> {
                    literal(value);
                    show(home());
                });
            }
            String hint = service.getString(R.string.clipboard_hint, service.getString(R.string.app_name));
            body.addView(fittingText(hint, 13, colors.muted), new LayoutParams(-1, dp(28)));
        }
        LinearLayout footer = fixedRow(body, 46);
        control(footer, "返回", 1, () -> show(home()));
        if (!sensitive) control(footer, "刷新", 1, this::rebuild);
    }

    private void tools() {
        LinearLayout grid = body.getLayoutParams().height < 2 * dp(56) ? scroller(body) : body;
        toolButton(grid, "toolbar", "定制工具栏", colors.accent, () -> show(Page.TOOLBAR));
        toolButton(grid, "phrases", "常用语", colors.text, () -> show(Page.PHRASES));
        boolean privacy = JianYinPreferences.isPrivacyModeEnabled(service);
        toolButton(grid, privacy ? "privacy-on" : "privacy", privacy ? "隐私模式 · 开" : "隐私模式 · 关",
                privacy ? colors.accent : colors.muted, () -> JianYinPreferences.setPrivacyModeEnabled(service, !privacy));
        toolButton(grid, "switch", "切换输入法", colors.text, this::pickInputMethod);
        toolButton(grid, sound ? "sound" : "mute", sound ? "音效 · 开" : "音效 · 关",
                sound ? colors.accent : colors.muted, () -> JianYinPreferences.setSoundEnabled(service, !sound));
        toolButton(grid, "haptic", haptic ? "触感 · 开" : "触感 · 关",
                haptic ? colors.accent : colors.muted, () -> JianYinPreferences.setHapticEnabled(service, !haptic));
        toolButton(grid, "punctuation", englishMarks ? "英文标点" : "中文标点", colors.text,
                () -> JianYinPreferences.setEnglishPunctuation(service, !englishMarks));
        toolButton(grid, "settings", "更多设置", colors.text, () -> {
            service.requestHideSelf(0);
            service.startActivity(new Intent(service, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        });
    }

    private void toolButton(LinearLayout grid, String icon, String label, int tint, Runnable click) {
        tileButton(gridRow(grid, 4, 60), icon, label, tint, false, click);
    }

    private LinearLayout gridRow(LinearLayout grid, int columns, int rowHeight) {
        LinearLayout line = (LinearLayout) grid.getChildAt(grid.getChildCount() - 1);
        if (line == null || line.getWeightSum() != columns || line.getChildCount() == columns) {
            line = grid == body ? row(grid) : fixedRow(grid, rowHeight);
            line.setWeightSum(columns);
        }
        return line;
    }

    private void tileButton(LinearLayout row, String icon, String label, int tint, boolean selected, Runnable click) {
        LinearLayout tile = column();
        tile.setGravity(Gravity.CENTER);
        tile.setSelected(selected);
        tile.setContentDescription(label);
        KeyboardIcon symbol = new KeyboardIcon(service, icon, tint);
        symbol.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.addView(symbol, new LayoutParams(dp(24), dp(24)));
        TextView caption = fittingText(label, 14, selected ? colors.onAccent : colors.text);
        caption.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams params = new LayoutParams(-1, dp(20));
        params.topMargin = dp(height < 180 ? 2 : 6);
        tile.addView(caption, params);
        add(row, tile, 1, selected ? colors.accent : colors.key, click);
    }

    private void customizeToolbar() {
        LinearLayout heading = fixedRow(body, 42);
        TextView title = text("定制工具栏", 16, colors.text);
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        title.setPaddingRelative(dp(10), 0, 0, 0);
        heading.addView(title, new LayoutParams(0, -1, 1));
        TextView done = text("完成", 15, colors.accent);
        action(done, Color.TRANSPARENT, () -> show(home()));
        heading.addView(done, new LayoutParams(dp(64), -1));

        Set<String> hidden = JianYinPreferences.hiddenToolbarTools(service);
        int columns = contentWidth() >= dp(480) ? 3 : contentWidth() >= dp(262) ? 2 : 1;
        int rows = (toolbarTools.size() + columns - 1) / columns;
        LinearLayout grid = body.getLayoutParams().height - dp(42) < rows * dp(36) ? scroller(body) : body;
        boolean compact = contentWidth() / columns < dp(156);
        for (ToolbarTool tool : toolbarTools) {
            toolbarSwitch(gridRow(grid, columns, 44), tool, !hidden.contains(tool.icon()), compact);
        }
    }

    private void toolbarSwitch(LinearLayout line, ToolbarTool tool, boolean visible, boolean compact) {
        LinearLayout tile = new LinearLayout(service);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setPaddingRelative(dp(compact ? 3 : 9), 0, dp(compact ? 2 : 6), 0);
        tile.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        KeyboardIcon symbol = new KeyboardIcon(service, tool.icon(), colors.text);
        symbol.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.addView(symbol, new LayoutParams(dp(20), dp(20)));
        Switch toggle = new Switch(service);
        toggle.setText(tool.label());
        toggle.setTextColor(colors.text);
        toggle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, compact ? 12 : 14);
        toggle.setSingleLine();
        toggle.setPaddingRelative(dp(compact ? 3 : 7), 0, 0, 0);
        toggle.setChecked(visible);
        toggle.setSoundEffectsEnabled(false);
        toggle.setHapticFeedbackEnabled(false);
        int[][] states = {{android.R.attr.state_checked}, {}};
        toggle.setThumbTintList(new ColorStateList(states, new int[]{colors.accent, colors.muted}));
        toggle.setTrackTintList(new ColorStateList(states, new int[]{(colors.accent & 0xffffff) | 0x64000000, colors.special}));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            JianYinPreferences.setToolbarToolVisible(service, tool.icon(), checked);
            renderHeader();
        });
        tile.addView(toggle, new LayoutParams(0, -1, 1));
        add(line, tile, 1, colors.key, toggle::toggle);
    }

    private void toggleTraditional() {
        if (!traditional && !ChineseConverter.available()) {
            Toast.makeText(service, "当前系统不支持繁体转换", Toast.LENGTH_SHORT).show();
            return;
        }
        traditional = !traditional;
        JianYinPreferences.setTraditionalInputEnabled(service, traditional);
        if (page == Page.TOOLBAR) renderHeader();
    }

    private String outputText(String value) {
        return traditional ? ChineseConverter.toTraditional(value) : value;
    }

    private String candidateOutput(String value) {
        if (englishDraft) return value;
        String text = outputText(value);
        if (pendingSuffix.isEmpty() || !remaining.getOrDefault(value, "").isEmpty()) return text;
        return text + pendingSuffix;
    }

    private String candidateText(String value) {
        String text = candidateOutput(value);
        return password ? AndroidCompat.repeat("•", text.codePointCount(0, text.length())) : text;
    }

    private void pickInputMethod() {
        service.getSystemService(android.view.inputmethod.InputMethodManager.class).showInputMethodPicker();
    }

    private void layouts() {
        LinearLayout grid = column();
        grid.setGravity(Gravity.CENTER_VERTICAL);
        int cellWidth = Math.min(dp(108), contentWidth() / 3);
        int cellHeight = Math.min(dp(76), body.getLayoutParams().height / 2);
        LayoutParams size = new LayoutParams(cellWidth * 3, -1);
        size.gravity = Gravity.CENTER_HORIZONTAL;
        body.addView(grid, size);
        LinearLayout chineseRow = fixedRowPx(grid, cellHeight);
        layoutKey(chineseRow, "nine", "拼音九键", JianYinPreferences.LAYOUT_9, true);
        layoutKey(chineseRow, "keyboard", "拼音全键", JianYinPreferences.LAYOUT_26, true);
        layoutKey(chineseRow, "wubi", "86 五笔", JianYinPreferences.LAYOUT_WUBI, true);
        LinearLayout englishRow = fixedRowPx(grid, cellHeight);
        englishRow.getLayoutParams().width = cellWidth * 2;
        layoutKey(englishRow, "nine", "英文九键", JianYinPreferences.LAYOUT_9, false);
        layoutKey(englishRow, "keyboard", "英文全键", JianYinPreferences.LAYOUT_26, false);
    }

    private void layoutKey(LinearLayout row, String icon, String title, String nextLayout, boolean useChinese) {
        boolean selected = !numeric && chinese == useChinese && (useChinese ? layout.equals(nextLayout)
                : nineKeysActive() == JianYinPreferences.LAYOUT_9.equals(nextLayout));
        tileButton(row, icon, title, selected ? colors.onAccent : colors.text, selected, () -> {
            chinese = preferredChinese = useChinese;
            layout = nextLayout;
            temporaryPinyin = shift = caps = numeric = ascii = false;
            if (!sensitive) JianYinPreferences.setLayout(service, layout, chinese);
            show(Page.LETTERS);
        });
    }

    private void themes() {
        int columns = contentWidth() >= dp(600) ? 6 : contentWidth() >= dp(228) ? 3 : 2;
        int rows = (JianYinPreferences.THEMES.size() + columns - 1) / columns;
        int rowHeight = (body.getLayoutParams().height - dp(51)) / rows;
        LinearLayout grid = rowHeight < dp(50) ? scroller(body) : body;
        boolean compact = rowHeight < dp(82);
        int padding = dp(compact ? 3 : 6);
        for (Palette p : JianYinPreferences.THEMES) {
            LinearLayout preview = column();
            preview.setPadding(dp(4), padding, dp(4), padding);
            for (String letters : compact ? AndroidCompat.list("QWE") : AndroidCompat.list("QWE", "ASD")) {
                LinearLayout line = row(preview);
                for (String value : letters.split("")) {
                    TextView letter = fittingText(value, 13, p.text);
                    letter.setBackgroundColor(p.key);
                    LayoutParams params = new LayoutParams(0, -1, 1);
                    params.setMargins(dp(2), dp(2), dp(2), dp(2));
                    line.addView(letter, params);
                }
            }
            TextView title = fittingText(p == colors ? "✓ " + p.label : p.label, 14, p.onAccent);
            title.setBackgroundColor(p.accent);
            preview.addView(title, new LayoutParams(-1, dp(compact ? 21 : 27)));
            preview.setContentDescription(p.label);
            preview.setSelected(p == colors);
            add(gridRow(grid, columns, 60), preview, 1, p.special, () -> {
                JianYinPreferences.setTheme(service, p);
                colors = p;
                setBackgroundColor(p.surface);
                show(home());
            });
        }
        LinearLayout resize = fixedRow(body, 51);
        control(resize, "降低", 1, () -> adjustHeight(-JianYinPreferences.HEIGHT_STEP_DP));
        key(resize, "高度 " + JianYinPreferences.getKeyboardHeight(service) + " dp", 1.6f, 14, colors.key, () -> adjustHeight(0));
        control(resize, "升高", 1, () -> adjustHeight(JianYinPreferences.HEIGHT_STEP_DP));
    }

    private void adjustHeight(int delta) {
        JianYinPreferences.setKeyboardHeight(service, delta == 0 ? JianYinPreferences.DEFAULT_HEIGHT_DP
                : JianYinPreferences.getKeyboardHeight(service) + delta);
        readSettings();
        rebuild();
    }

    private void editing() {
        LinearLayout first = row(body);
        editKey(first, "全选", android.R.id.selectAll);
        editKey(first, "剪切", android.R.id.cut);
        editKey(first, "复制", android.R.id.copy);
        editKey(first, "粘贴", android.R.id.paste);
        LinearLayout second = row(body);
        editKey(second, "撤销", android.R.id.undo);
        control(second, "↑", 1, () -> arrow(KeyEvent.KEYCODE_DPAD_UP));
        editKey(second, "重做", android.R.id.redo);
        LinearLayout third = row(body);
        control(third, "行首", 1, () -> arrow(KeyEvent.KEYCODE_MOVE_HOME));
        control(third, "←", 1, () -> arrow(KeyEvent.KEYCODE_DPAD_LEFT));
        control(third, "↓", 1, () -> arrow(KeyEvent.KEYCODE_DPAD_DOWN));
        control(third, "→", 1, () -> arrow(KeyEvent.KEYCODE_DPAD_RIGHT));
        control(third, "行尾", 1, () -> arrow(KeyEvent.KEYCODE_MOVE_END));
        LinearLayout bottom = row(body);
        control(bottom, "返回", 1, () -> show(home()));
        spaceKey(bottom, 2);
        deleteKey(bottom, 1);
        enterKey(bottom, 1);
    }

    private void editKey(LinearLayout row, String title, int id) {
        control(row, title, 1, () -> {
            if (connection() != null) connection().performContextMenuAction(id);
        });
    }

    private void type(String letter) {
        if (chinese && !englishDraft && (!shift || !composing.isEmpty())) {
            compose(letter);
            return;
        }
        appendEnglish(shift ? letter.toUpperCase(Locale.ROOT) : letter);
        releaseShift();
    }

    private void releaseShift() {
        if (shift && !caps) { shift = false; caseUpdates.forEach(Runnable::run); }
    }

    private void appendEnglish(String text) {
        multiTap.reset();
        if (!chinese && englishLetters) literal(text);
        else updateEnglish(composing + text);
    }

    private void updateEnglish(String draft) {
        englishDraft = true;
        composing = draft;
        lastWord = "";
        updateComposition();
    }

    private String punctuation(char mark) {
        if (!chinese || englishMarks) return String.valueOf(mark);
        if (mark == '.') return "。";
        if (",!?:;()".indexOf(mark) >= 0) {
            mark += '！' - '!';
        }
        return String.valueOf(mark);
    }

    private void separator() {
        if (wubiActive() || englishDraft) insert("'");
        else if (chinese && !composing.isEmpty()) {
            if (!composing.endsWith("'")) compose("'");
        } else insert("'");
    }

    private void compose(String next) {
        if (wubiActive() && composing.length() == WubiDictionary.MAX_CODE_LENGTH && !choices.isEmpty()) {
            segments.addLast(new Segment(composing, next, choices.get(0)));
            composing = next;
            learning.clear();
            updateComposition();
            return;
        }
        if (composing.isEmpty()) beginLearning();
        composing += next;
        lastWord = "";
        updateComposition();
    }

    private void beginLearning() {
        learning.addAll(EnumSet.allOf(Learning.class));
        restrictLearning();
    }

    private void restrictLearning() {
        if (learning.isEmpty()) return;
        if (!chinese || sensitive || JianYinPreferences.isPrivacyModeEnabled(service)) learning.clear();
        else learning.removeIf(mode -> !mode.selected(service));
    }

    private boolean canPredict() {
        return chinese && !sensitive && !JianYinPreferences.isPrivacyModeEnabled(service)
                && JianYinPreferences.isAssociationEnabled(service);
    }

    private String learningKey() {
        if (wubiActive()) return JianYinPreferences.LAYOUT_WUBI + ":" + composing;
        return nineKeysActive() ? JianYinPreferences.LAYOUT_9 + ":" + composing : composing;
    }

    private boolean missingGlyph(String candidate) {
        for (int offset = 0; offset < candidate.length();) {
            int next = candidate.offsetByCodePoints(offset, 1);
            if (!candidatePaint.hasGlyph(candidate.substring(offset, next))) return true;
            offset = next;
        }
        return false;
    }

    private void refreshChoices() {
        remaining = AndroidCompat.map();
        if (englishDraft) {
            extensions.cancelSearch();
            spelling = "";
            EnglishDictionary dictionary = service.englishDictionary();
            choices = canCompleteEnglish() && dictionary != null
                    ? dictionary.lookup(composing, caps, correction) : AndroidCompat.list(composing);
            return;
        }
        boolean wubi = wubiActive(), nineKey = nineKeysActive();
        if (composing.length() > (wubi ? WubiDictionary.MAX_CODE_LENGTH : PinyinDictionary.MAX_CODE_LENGTH)) {
            extensions.cancelSearch();
            spelling = composing;
            choices = AndroidCompat.list();
            return;
        }
        if (nineKey && (NineKey.numeric(composing) || composing.indexOf('0') >= 0)) {
            extensions.cancelSearch();
            learning.clear();
            if (NineKey.numeric(composing)) {
                spelling = composing;
                choices = AndroidCompat.list(composing);
            } else {
                PinyinDictionary.Result mixed = NineKey.withZero(composing);
                spelling = mixed.spelling;
                choices = mixed.choices;
            }
            return;
        }
        PinyinDictionary.Result base;
        if (singleMode) {
            base = null;
            remaining = PinyinDictionary.singleCharacters(composing, nineKey, AndroidCompat.list());
            choices = AndroidCompat.copyList(remaining.keySet());
        } else if (wubi) {
            base = null;
            WubiDictionary dictionary = service.wubiDictionary();
            spelling = composing;
            choices = dictionary == null ? AndroidCompat.list() : dictionary.lookup(composing);
            if (!choices.isEmpty()) choices.removeIf(this::missingGlyph);
        } else {
            if (decoder == null) decoder = new PinyinDictionary.Decoder();
            base = PinyinDictionary.lookup(composing, nineKey, decoder, correction);
            showPinyin(decoder.forComposition(base, AndroidCompat.list()));
        }
        List<String> original = choices;
        if (wubi) preferLearned(null);
        List<String> prefixes = base == null ? AndroidCompat.list() : base.prefixes;
        extensions.search(composing, nineKey, wubi, singleMode, correction, prefixes, extra -> {
            if (singleMode) {
                remaining = PinyinDictionary.singleCharacters(composing, nineKey, extra);
                choices = AndroidCompat.copyList(remaining.keySet());
                rebuild();
                return;
            }
            String previousSpelling = spelling;
            List<String> previousChoices = choices;
            if (wubi) {
                WubiDictionary dictionary = service.wubiDictionary();
                if (dictionary == null) return;
                choices = dictionary.merge(composing, original, extra);
                choices.removeIf(this::missingGlyph);
                preferLearned(null);
            } else {
                PinyinDictionary.Result merged = PinyinDictionary.merge(composing, nineKey, base, extra, correction);
                showPinyin(decoder.forComposition(merged, extra));
            }
            if (choices.equals(previousChoices) && spelling.equals(previousSpelling)) return;
            if (page == Page.MORE) rebuild();
            else if (page == Page.LETTERS) renderHeader();
        });
    }

    private void showPinyin(PinyinDictionary.Result result) {
        spelling = result.spelling;
        choices = result.choices;
        remaining = result.remaining;
        preferLearned(result);
    }

    private void preferLearned(PinyinDictionary.Result result) {
        if (choices.size() < 2 || learning.isEmpty()) return;
        String key = learningKey();
        choices = CandidateRanking.rank(choices, learned(Learning.RECENT, key), learned(Learning.FREQUENCY, key));
        if (result != null) spelling = result.spellingFor(choices.get(0));
    }

    private String learned(Learning mode, String key) {
        return learning.contains(mode) ? mode.records(service).getString(key, null) : null;
    }

    private void recordSelection(String word) {
        restrictLearning();
        if (learning.isEmpty() || composing.isEmpty()) return;
        String key = learningKey();
        for (Learning mode : learning) {
            SharedPreferences records = mode.records(service);
            String saved = records.getString(key, null);
            String updated = mode == Learning.FREQUENCY ? CandidateRanking.increment(saved, word) : word;
            if (updated.equals(saved)) continue;
            SharedPreferences.Editor edit = records.edit();
            if (saved == null) {
                Map<String, ?> entries = records.getAll();
                if (entries.size() >= MAX_LEARNED_CODES) {
                    edit.remove(mode == Learning.FREQUENCY ? CandidateRanking.leastFrequentCode(entries)
                            : entries.keySet().iterator().next());
                }
            }
            edit.putString(key, updated).apply();
        }
    }

    private void updateComposition() {
        singleMode = false;
        refreshChoices();
        if (page == Page.MORE) {
            if (choices.isEmpty()) page = home();
            rebuild();
        } else {
            renderHeader();
            renderRail();
        }
    }

    private void finishComposition() {
        extensions.cancelSearch();
        multiTap.reset();
        englishDraft = false;
        singleMode = false;
        remaining = AndroidCompat.map();
        segments.clear();
        composing = spelling = pendingSuffix = "";
        decoder = null;
        learning.clear();
    }

    private void resetCandidates() {
        finishComposition();
        lastWord = "";
        choices = AndroidCompat.list();
    }

    private void clearCandidates() {
        resetCandidates();
        renderHeader();
        renderRail();
    }

    private String selectedPrefix() {
        return outputText(selectedPrefixText());
    }

    private String selectedPrefixText() {
        if (segments.isEmpty()) return "";
        StringBuilder text = new StringBuilder();
        for (Segment segment : segments) text.append(segment.word());
        return text.toString();
    }

    private String rawCode() {
        if (!wubiActive() || segments.isEmpty()) return composing + pendingSuffix;
        StringBuilder code = new StringBuilder();
        for (Segment segment : segments) code.append(segment.input());
        return code.append(composing).append(pendingSuffix).toString();
    }

    private void select(String word) {
        if (!choices.contains(word)) return;
        String rest = remaining.getOrDefault(word, "");
        if (!rest.isEmpty()) {
            segments.addLast(new Segment(composing, rest, word));
            composing = rest;
            learning.clear();
            updateComposition();
            return;
        }
        InputConnection ic = connection();
        if (ic == null || !ic.commitText(selectedPrefix() + candidateOutput(word), 1)) return;
        if (!englishDraft) recordSelection(word);
        lastWord = !englishDraft && pendingSuffix.isEmpty() && canPredict()
                ? PinyinDictionary.appendContext(lastWord, selectedPrefixText() + word) : "";
        finishComposition();
        choices = lastWord.isEmpty() ? AndroidCompat.list() : PinyinDictionary.associations(lastWord);
        if (temporaryPinyin) setTemporaryPinyin(false);
        if (page == Page.MORE) {
            page = home();
            rebuild();
        } else { renderHeader(); renderRail(); }
    }

    private void acceptFirst() {
        if (composing.isEmpty()) return;
        if (!choices.isEmpty()) select(choices.get(0));
    }

    private void endTyping() {
        if (!composing.isEmpty()) cancelComposition();
    }

    private void cancelComposition() {
        pausedInput.clear();
        pausedSuffix = "";
        if (temporaryPinyin && !composing.isEmpty()) setTemporaryPinyin(false);
        clearCandidates();
        if (page == Page.MORE) show(home());
    }

    private void insert(String value) {
        if (page == Page.LETTERS && (!chinese || englishDraft)) {
            appendEnglish(value);
        } else if (page == Page.LETTERS && !composing.isEmpty()) {
            pendingSuffix += value;
            renderHeader();
        } else {
            literal(value);
        }
    }

    private void literal(String value) {
        multiTap.reset();
        if (connection() != null) connection().commitText(wubiActive() ? value : selectedPrefix() + value, 1);
        if (temporaryPinyin && !composing.isEmpty()) setTemporaryPinyin(false);
        if (!composing.isEmpty() || !choices.isEmpty() || !lastWord.isEmpty()) clearCandidates();
        if (page == Page.MORE) show(home());
    }

    private void backspace() {
        InputConnection ic = connection();
        if (ic == null) return;
        multiTap.reset();
        if (!composing.isEmpty()) {
            if (!pendingSuffix.isEmpty()) {
                pendingSuffix = pendingSuffix.substring(0, pendingSuffix.offsetByCodePoints(pendingSuffix.length(), -1));
                if (page == Page.MORE) rebuild();
                else renderHeader();
                return;
            }
            if (!segments.isEmpty() && segments.getLast().remaining().equals(composing)) {
                composing = segments.removeLast().input();
                updateComposition();
                return;
            }
            boolean pinyinNine = nineKeysActive() && !englishDraft;
            if (composing.length() == 1 && !(pinyinNine && Character.isLetter(composing.charAt(0)))) {
                cancelComposition();
                return;
            }
            composing = pinyinNine ? NineKey.backspace(composing) : composing.substring(0, composing.length() - 1);
            updateComposition();
            return;
        }
        if (!choices.isEmpty()) clearCandidates();
        if (page == Page.MORE) show(home());
        if (!TextUtils.isEmpty(ic.getSelectedText(0))) ic.commitText("", 1);
        else if (!ic.deleteSurroundingTextInCodePoints(1, 0)) service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
    }

    private void arrow(int keyCode) {
        multiTap.reset();
        if (composing.isEmpty() && (!choices.isEmpty() || !lastWord.isEmpty())) clearCandidates();
        service.sendDownUpKeyEvents(keyCode);
    }

    private void enterKey(LinearLayout row, float weight) {
        String label = null;
        if (editor != null && (editor.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0) {
            label = editor.actionLabel != null ? editor.actionLabel.toString() : switch (editor.imeOptions & EditorInfo.IME_MASK_ACTION) {
                case EditorInfo.IME_ACTION_DONE -> "完成";
                case EditorInfo.IME_ACTION_SEARCH -> "搜索";
                case EditorInfo.IME_ACTION_NEXT -> "下一项";
                case EditorInfo.IME_ACTION_PREVIOUS -> "上一项";
                case EditorInfo.IME_ACTION_SEND -> "发送";
                case EditorInfo.IME_ACTION_GO -> "前往";
                default -> null;
            };
        }
        enterLabel = label == null ? "换行" : label;
        returnKey = key(row, returnLabel(), weight, 16, colors.accent, this::enter);
    }

    private String returnLabel() {
        return composing.isEmpty() ? enterLabel : "确定";
    }

    private void enter() {
        multiTap.reset();
        if (!composing.isEmpty()) {
            if (englishDraft) acceptFirst();
            else literal(rawCode());
            return;
        }
        if (!choices.isEmpty()) clearCandidates();
        if (editor != null && editor.actionLabel != null && connection() != null
                && (editor.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0) {
            connection().performEditorAction(editor.actionId);
        } else if (!service.sendDefaultEditorAction(true)) service.sendKeyChar('\n');
    }

    @Override protected void onDetachedFromWindow() {
        if (page == Page.CLIPBOARD) body.removeAllViews();
        JianYinPreferences.preferences(service).unregisterOnSharedPreferenceChangeListener(preferenceChange);
        resetCandidates();
        keyPress.cancel();
        super.onDetachedFromWindow();
    }
}
