package com.jerbe.jianyin.ime;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.icu.text.Transliterator;
import android.media.AudioManager;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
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

import com.jerbe.jianyin.AboutDialog;
import com.jerbe.jianyin.JianYinPreferences;
import com.jerbe.jianyin.JianYinPreferences.Palette;
import com.jerbe.jianyin.MainActivity;
import com.jerbe.jianyin.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@SuppressLint("ViewConstructor")
final class KeyboardView extends LinearLayout {
    private enum Page { LETTERS, NUMBERS, SYMBOLS, EMOJI, PHRASES, TOOLS, TOOLBAR, EDIT, LAYOUT, THEMES, CLIPBOARD, MORE }
    private record ToolbarTool(String icon, String label, Runnable click) {}
    private final List<ToolbarTool> toolbarTools = List.of(
            new ToolbarTool("theme", "皮肤", () -> show(Page.THEMES)),
            new ToolbarTool("emoji", "表情", () -> show(Page.EMOJI)),
            new ToolbarTool("keyboard", "键盘选择", () -> show(Page.LAYOUT)),
            new ToolbarTool("edit", "文本编辑", () -> show(Page.EDIT)),
            new ToolbarTool("traditional", "繁体输入", this::toggleTraditional),
            new ToolbarTool("clipboard", "剪贴板", () -> show(Page.CLIPBOARD)));
    private static final String[] GROUPS = {"", "", "abc", "def", "ghi", "jkl", "mno", "pqrs", "tuv", "wxyz"};
    private static final int CODE_SIZE = 13, RAW_SIZE = 16;
    private static final int TOOL_WIDTH_DP = 44;
    private static final int MAX_CONTENT_WIDTH_DP = 720;
    private static final int EXPANDED_COLUMNS = 6;
    private static final int EXPANDED_CONTROLS_DP = 46;
    private final JianYinImeService service;
    private final DictionaryStore extensions;
    private final int touchSlop;
    private AboutDialog aboutDialog;
    private final LinearLayout header, body;
    private LinearLayout toolbar;
    private CandidateStrip strip;
    private final List<Runnable> caseUpdates = new ArrayList<>();
    private final Paint candidatePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Palette colors;
    private Page page = Page.LETTERS;
    private String layout;
    private boolean chinese = true, preferredChinese = true, sensitive, numeric, englishMarks, ascii;
    private boolean shift, caps, sound, haptic, learnComposition;
    private boolean traditional;
    private Transliterator converter;
    private long shiftTime, tapTime;
    private int lastDigit = -1, tapIndex;
    private boolean tapUpper;
    private String composing = "", spelling = "", locked = "", lastWord = "";
    private List<String> choices = List.of();
    private PinyinDictionary.Decoder decoder;
    private LinearLayout nineRail;
    private SpellingAdapter spellings;
    private TextView nineAction;
    private final Runnable finishMultiTap = this::finishTap;
    private String tab;
    private final int codeHeightPx, rawHeightPx;
    private int height, candidateSize, candidateHeightPx, hintSize, hintHeightPx;
    private EditorInfo editor;
    private View heldDelete, space;
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceChange = (prefs, name) -> {
        if (page != Page.LETTERS && page != Page.NUMBERS && page != Page.MORE && page != Page.TOOLS) return;
        String nextLayout = JianYinPreferences.getLayout(getContext());
        boolean nextChinese = JianYinPreferences.isChinese(getContext());
        if (!layout.equals(nextLayout) || preferredChinese != nextChinese) {
            acceptFirst();
            clearCandidates();
            layout = nextLayout;
            preferredChinese = nextChinese;
            chinese = !ascii && preferredChinese;
            shift = caps = false;
            page = home();
        }
        readSettings();
        if (!composing.isEmpty()) {
            learnComposition &= canLearn();
            refreshChoices();
        } else if (!canPredict()) {
            lastWord = "";
            choices = List.of();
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
        traditional = JianYinPreferences.isTraditionalInputEnabled(service) && prepareConverter();
        englishMarks = JianYinPreferences.usesEnglishPunctuation(service);
        int screen = getResources().getConfiguration().screenHeightDp;
        int limit = Math.max(JianYinPreferences.MIN_HEIGHT_DP, screen * 2 / 3);
        if (screen > 0) limit = Math.min(limit, Math.max(160, screen - 64));
        height = Math.min(JianYinPreferences.getKeyboardHeight(service), limit);
        candidateSize = JianYinPreferences.getCandidateSize(service);
        candidatePaint.setTextSize(pixels(candidateSize));
        candidateHeightPx = Math.max(rawHeightPx, candidateLineHeight()) + dp(4);
        hintSize = height < 250 ? 9 : 10;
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
            case MORE, TOOLS, TOOLBAR, LAYOUT, SYMBOLS, EMOJI, PHRASES -> post(this::rebuild);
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
        String sample = "输入國語";
        Paint.FontMetricsInt metrics = new Paint.FontMetricsInt();
        candidatePaint.getFontMetricsInt(sample, 0, sample.length(), 0, sample.length(), false, metrics);
        return Math.max(candidatePaint.getFontMetricsInt(null), metrics.descent - metrics.ascent);
    }

    void startInput() {
        JianYinPreferences.preferences(service).registerOnSharedPreferenceChangeListener(preferenceChange);
        editor = service.getCurrentInputEditorInfo();
        int type = editor == null ? 0 : editor.inputType;
        int kind = type & InputType.TYPE_MASK_CLASS;
        int variation = type & InputType.TYPE_MASK_VARIATION;
        numeric = kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE
                || kind == InputType.TYPE_CLASS_DATETIME;
        boolean password = kind == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                || kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        sensitive = password || editor != null && (editor.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
        ascii = password || (kind == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_URI));
        layout = JianYinPreferences.getLayout(service);
        preferredChinese = JianYinPreferences.isChinese(service);
        chinese = !ascii && preferredChinese;
        readSettings();
        clearState();
        page = home();
        rebuild();
    }

    void finishInput() {
        if (aboutDialog != null) aboutDialog.dismiss();
        JianYinPreferences.preferences(service).unregisterOnSharedPreferenceChangeListener(preferenceChange);
        stopDelete();
        if (connection() != null) connection().finishComposingText();
        clearState();
        if (page == Page.MORE || page == Page.CLIPBOARD) body.removeAllViews();
        resetHeader();
    }

    private void clearState() {
        removeCallbacks(finishMultiTap);
        resetCandidates();
        shift = caps = false;
        shiftTime = 0;
        lastDigit = -1;
    }

    void setLanguage(boolean useChinese) {
        preferredChinese = useChinese;
        if (chinese == useChinese) return;
        acceptFirst();
        chinese = useChinese;
        if (!sensitive) JianYinPreferences.setChinese(service, chinese);
        shift = caps = false;
        show(home());
    }

    void selectionChanged(int start, int end, int composingEnd) {
        if (lastDigit >= 0 && (start != end || end != composingEnd)) finishTap();
        if (!composing.isEmpty() && (start != end || (composingEnd >= 0 && end != composingEnd))) {
            if (connection() != null) connection().finishComposingText();
            clearCandidates();
            if (page == Page.MORE) show(home());
        }
    }

    private boolean nineKeysActive() { return !ascii && JianYinPreferences.LAYOUT_9.equals(layout); }
    private boolean wubiActive() { return chinese && JianYinPreferences.LAYOUT_WUBI.equals(layout); }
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
        label.setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_DIP);
        return label;
    }

    private void feedback(View v) {
        if (haptic) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        if (sound) {
            AudioManager audio = service.getSystemService(AudioManager.class);
            if (audio != null) audio.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD);
        }
    }

    private void action(View v, int background, Runnable click) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(6));
        if ((page == Page.LETTERS || page == Page.NUMBERS)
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
        v.setOnClickListener(view -> { feedback(view); click.run(); });
    }

    private void add(LinearLayout row, View key, float weight, int color, Runnable click) {
        action(key, color, click);
        if (page == Page.LETTERS || page == Page.NUMBERS || key == space) {
            key.setOnTouchListener(new KeyPress(key));
        }
        LayoutParams params = new LayoutParams(0, -1, weight);
        int gap = dp(2);
        int vertical = dp(height < 250 || page == Page.LAYOUT ? 2 : 3);
        if (height <= 210 && page == Page.LETTERS) vertical = dp(1);
        params.setMargins(gap, vertical, gap, vertical);
        if (color != Color.TRANSPARENT) key.setElevation(dp(1));
        row.addView(key, params);
    }

    private TextView key(LinearLayout row, String label, float weight, int size, int color, Runnable click) {
        TextView button = fittingText(label, size, color == colors.accent ? colors.onAccent : colors.text);
        add(row, button, weight, color, click);
        return button;
    }

    private void control(LinearLayout row, String label, float weight, Runnable click) {
        key(row, label, weight, 16, colors.special, click);
    }

    private void icon(LinearLayout row, String name, Runnable click) {
        boolean script = name.equals("traditional");
        int tint = name.equals("menu") || (script && traditional) ? colors.accent : colors.text;
        KeyboardIcon v = new KeyboardIcon(service, script && !traditional ? "simplified" : name, tint);
        if (script) v.setStateDescription(traditional ? "已开启" : "已关闭");
        if (name.equals("down")) v.setContentDescription("收起键盘");
        action(v, Color.TRANSPARENT, click);
        row.addView(v, new LayoutParams(dp(TOOL_WIDTH_DP), -1));
    }

    private void show(Page next) {
        if (next == home()) finishTap();
        else acceptFirst();
        if (composing.isEmpty()) resetCandidates();
        page = next;
        tab = null;
        rebuild();
    }

    private void rebuild() {
        int barHeightPx = dp(Math.max(40, Math.min(50, height / 6)));
        if (page == Page.MORE || (page == Page.LETTERS && chinese)) {
            barHeightPx = Math.max(barHeightPx, codeHeightPx + candidateHeightPx);
        }
        header.setLayoutParams(new LayoutParams(-1, barHeightPx));
        body.setLayoutParams(new LayoutParams(-1, dp(height) - barHeightPx - getPaddingBottom()));
        resetHeader();
        renderHeader();
        stopDelete();
        caseUpdates.clear();
        space = null;
        body.removeAllViews();
        nineRail = null;
        spellings = null;
        nineAction = null;
        switch (page) {
            case LETTERS -> {
                int rowHeight = body.getLayoutParams().height / 4;
                hintHeightPx = rowHeight < dp(28) ? 0 : fontHeight(hintSize) + dp(1);
                if (nineKeysActive()) nineKeys(); else qwerty();
            }
            case NUMBERS -> numbers();
            case EMOJI -> collection(KeyboardCollections.EMOJI);
            case PHRASES -> collection(PhraseEditorActivity.groups(service));
            case SYMBOLS -> collection(KeyboardCollections.SYMBOLS);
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
        if (page != Page.LETTERS && page != Page.NUMBERS && page != Page.TOOLBAR) {
            icon(bar, "back", () -> show(home()));
            String title = switch (page) {
                case LAYOUT -> "键盘选择";
                case CLIPBOARD -> "剪贴板";
                case THEMES -> "键盘皮肤";
                case EDIT -> "文本编辑";
                case TOOLS -> "工具箱";
                case EMOJI -> "表情";
                case SYMBOLS -> "符号";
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

    private void showAbout() {
        if (aboutDialog != null || !isAttachedToWindow()) return;
        aboutDialog = new AboutDialog(service);
        aboutDialog.setOnDismissListener(dialog -> aboutDialog = null);
        aboutDialog.showOnKeyboard(getWindowToken());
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
        private final KeyboardIcon more;

        CandidateStrip() {
            code.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            code.setEllipsize(TextUtils.TruncateAt.START);
            code.setPadding(dp(10), 0, dp(6), 0);
            header.addView(code, new LayoutParams(-1, codeHeightPx));
            bar = row(header);
            list = horizontalList(bar, false);
            raw.setPadding(dp(10), 0, dp(10), 0);
            action(raw, Color.TRANSPARENT, () -> literal(composing));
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
        }

        void update() {
            bar.setVisibility(VISIBLE);
            boolean predicting = composing.isEmpty();
            code.setVisibility(predicting ? GONE : VISIBLE);
            raw.setVisibility(predicting ? GONE : VISIBLE);
            close.setVisibility(predicting ? VISIBLE : GONE);
            more.setVisibility(choices.isEmpty() ? GONE : VISIBLE);
            code.setText(spelling);
            raw.setText(composing);
            for (int i = 0; i < words.length; i++) {
                if (i >= choices.size()) {
                    if (words[i] == null) break;
                    words[i].setVisibility(GONE);
                    continue;
                }
                if (words[i] == null) {
                    words[i] = new CandidateWord(i);
                    list.addView(words[i], i, new LayoutParams(0, -1));
                }
                words[i].setVisibility(VISIBLE);
                words[i].bind(outputText(choices.get(i)));
            }
            ((HorizontalScrollView) list.getParent()).scrollTo(0, 0);
        }
    }

    @SuppressLint("ViewConstructor")
    private final class CandidateWord extends View {
        private final int color;
        private final int inset = dp(11);
        private String value = "";

        CandidateWord(int index) {
            super(service);
            color = index == 0 ? colors.accent : colors.text;
            action(this, Color.TRANSPARENT, () -> {
                if (index < choices.size()) select(choices.get(index));
            });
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
        rebuild();
    }

    private void expanded() {
        LinearLayout list = scroller(body);
        int available = contentWidth();
        int minRow = Math.max(dp(42), candidateHeightPx + 2 * dp(3));
        int controlsHeight = Math.min(dp(EXPANDED_CONTROLS_DP), Math.max(dp(32), body.getLayoutParams().height - minRow));
        int listHeight = body.getLayoutParams().height - controlsHeight;
        int rows = Math.max(1, listHeight / minRow);
        int rowHeight = Math.max(minRow, listHeight / rows);
        LinearLayout line = null;
        int cells = 0;
        for (String option : choices) {
            String displayed = outputText(option);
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
                if (rows == 1) controlsHeight = dp(32);
            }
            add(line, word, width, colors.key, () -> select(option));
            cells += width;
        }
        LinearLayout controls = fixedRowPx(body, controlsHeight);
        control(controls, "返回", 1, this::toggleExpanded);
        if (!composing.isEmpty()) control(controls, wubiActive() ? "清空编码" : "清空拼音", 1.5f, () -> literal(""));
        deleteKey(controls, 1);
    }

    private void qwerty() {
        letters(row(body), "qwertyuiop", "1234567890");
        LinearLayout middle = row(body);
        middle.addView(new View(service), new LayoutParams(0, -1, .5f));
        letters(middle, "asdfghjkl", "@#$%&-+()");
        middle.addView(new View(service), new LayoutParams(0, -1, .5f));
        LinearLayout last = row(body);
        shiftKey(last, 1.5f);
        letters(last, "zxcvbnm", "*!?:;/~");
        deleteKey(last, 1.5f);
        bottom();
    }

    private void letters(LinearLayout row, String letters, String hints) {
        for (int i = 0; i < letters.length(); i++) {
            String letter = letters.substring(i, i + 1);
            String alternate = punctuation(hints.substring(i, i + 1));
            hinted(row, letter, alternate, () -> type(letter));
        }
    }

    private void hinted(LinearLayout row, String title, String hint, Runnable click) {
        FrameLayout box = new FrameLayout(service);
        TextView main = fittingText(title, title.length() > 1 ? 18 : 21, colors.text);
        main.setPadding(0, hintHeightPx, 0, 0);
        box.addView(main, new FrameLayout.LayoutParams(-1, -1));
        if (hintHeightPx > 0) {
            TextView corner = text(hint, hintSize, colors.muted);
            FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(-2, hintHeightPx, Gravity.TOP | Gravity.END);
            position.setMarginEnd(dp(3));
            box.addView(corner, position);
        }
        String upper = title.toUpperCase(Locale.ROOT);
        Runnable update = () -> {
            String label = chinese || shift ? upper : title;
            main.setText(label);
            box.setContentDescription(label + "，长按输入" + hint);
        };
        update.run();
        if (!chinese && !upper.equals(title)) caseUpdates.add(update);
        add(row, box, 1, colors.key, click);
        hold(box, () -> insert(hint));
    }

    private void nineKeys() {
        LinearLayout top = row(body);
        ((LayoutParams) top.getLayoutParams()).weight = 3;
        nineRail = column();
        LayoutParams railParams = new LayoutParams(0, -1, 1.1f);
        railParams.setMargins(dp(2), dp(3), dp(2), dp(3));
        top.addView(nineRail, railParams);
        GradientDrawable background = new GradientDrawable();
        background.setColor(colors.special);
        background.setCornerRadius(dp(6));
        nineRail.setBackground(background);
        LinearLayout grid = column();
        top.addView(grid, new LayoutParams(0, -1, 5));
        for (int i = 0; i < 3; i++) {
            LinearLayout row = row(grid);
            for (int j = 0; j < 3; j++) {
                int digit = 1 + i * 3 + j;
                if (digit == 1) {
                    hinted(row, chinese ? "分词" : ".,?!", "1", () -> {
                        if (chinese) separator(); else multiTap(1);
                    });
                } else {
                    hinted(row, GROUPS[digit], String.valueOf(digit), () -> {
                        if (chinese) compose(String.valueOf(digit)); else multiTap(digit);
                    });
                }
            }
        }
        LinearLayout sideKeys = column();
        top.addView(sideKeys, new LayoutParams(0, -1, 1.1f));
        deleteKey(row(sideKeys), 1);
        if (chinese) nineAction = key(row(sideKeys), "常用语", 1, 14, colors.special, () -> {
            if (!composing.isEmpty()) literal(""); else show(Page.PHRASES);
        });
        else shiftKey(row(sideKeys), 1);
        key(row(sideKeys), "0", 1, 19, colors.special, () -> insert("0"));
        renderRail();
        bottom();
    }

    private void renderRail() {
        if (nineRail == null) return;
        String label = composing.isEmpty() ? "常用语" : "重输";
        if (nineAction != null && !label.contentEquals(nineAction.getText())) nineAction.setText(label);
        int offset = Math.max(locked.length(), composing.lastIndexOf('\'') + 1);
        String digits = composing.substring(Math.min(offset, composing.length()));
        List<String> options = chinese && !digits.isEmpty() ? PinyinDictionary.spellings(digits) : List.of();
        if (options.isEmpty()) {
            if (spellings == null && nineRail.getChildCount() > 0) return;
            spellings = null;
            nineRail.removeAllViews();
            for (String mark : new String[]{",", ".", "?", "!", "、"}) {
                String value = punctuation(mark);
                TextView item = fittingText(value, 18, colors.text);
                action(item, Color.TRANSPARENT, () -> insert(value));
                nineRail.addView(item, new LayoutParams(-1, 0, 1));
            }
        } else {
            if (spellings == null) spellings = new SpellingAdapter();
            spellings.update(options, offset);
        }
    }

    private final class SpellingAdapter extends BaseAdapter {
        private final ListView list = new ListView(service);
        private List<String> options = List.of();
        private int offset;

        SpellingAdapter() {
            list.setDivider(null);
            list.setSoundEffectsEnabled(false);
            list.setVerticalScrollBarEnabled(false);
            list.setAdapter(this);
            list.setOnItemClickListener((parent, view, position, id) -> {
                feedback(view);
                String option = getItem(position);
                String rest = composing.substring(Math.min(composing.length(), offset + option.length()));
                locked = composing.substring(0, offset) + option;
                composing = locked + (rest.isEmpty() ? "" : "'" + rest);
                updateComposition();
            });
            nineRail.removeAllViews();
            nineRail.addView(list, new LayoutParams(-1, -1));
        }

        void update(List<String> values, int start) {
            offset = start;
            if (options.equals(values)) return;
            options = values;
            notifyDataSetChanged();
            list.setSelection(0);
        }

        @Override public int getCount() { return options.size(); }
        @Override public String getItem(int position) { return options.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            TextView item = (TextView) recycled;
            if (item == null) {
                item = fittingText("", 15, colors.text);
                item.setLayoutParams(new AbsListView.LayoutParams(-1, dp(40)));
            }
            item.setText(getItem(position));
            return item;
        }
    }

    private void bottom() {
        LinearLayout bottom = row(body);
        control(bottom, "符", 1.15f, () -> show(Page.SYMBOLS));
        control(bottom, "123", 1.35f, () -> show(Page.NUMBERS));
        String comma = punctuation(","), period = punctuation(".");
        int markSize = Math.max(12, Math.min(22, getResources().getConfiguration().screenWidthDp / 15));
        hold(key(bottom, comma, .92f, markSize, colors.key, () -> insert(comma)), this::separator);
        spaceKey(bottom, 3.4f);
        hold(key(bottom, period, .92f, markSize, colors.key, () -> insert(period)), () -> show(Page.SYMBOLS));
        String mode = JianYinPreferences.LAYOUT_WUBI.equals(layout) ? "五" : "中";
        TextView language = key(bottom, chinese ? mode + "/英" : "英/" + mode, 1.35f, 15, colors.special, () -> setLanguage(!chinese));
        hold(language, () -> show(Page.LAYOUT));
        enterKey(bottom, 1.55f);
    }

    private void shiftKey(LinearLayout row, float weight) {
        KeyboardIcon key = new KeyboardIcon(service, caps ? "caps" : "shift", shift ? colors.onAccent : colors.text);
        caseUpdates.add(() -> {
            key.setIcon(caps ? "caps" : "shift", shift ? colors.onAccent : colors.text);
            key.setBackgroundTintList(ColorStateList.valueOf(shift ? colors.accent : colors.special));
        });
        add(row, key, weight, shift ? colors.accent : colors.special, () -> {
            long now = SystemClock.uptimeMillis();
            caps = !caps && shift && now - shiftTime < 450;
            shift = caps || !shift;
            shiftTime = now;
            finishTap();
            caseUpdates.forEach(Runnable::run);
        });
        hold(key, () -> { shift = caps = !caps; caseUpdates.forEach(Runnable::run); });
    }

    private final class KeyPress implements OnTouchListener, Runnable {
        private final View key;
        private boolean consumed;
        private float x;

        KeyPress(View key) {
            this.key = key;
        }

        @Override public void run() {
            if (key.isPressed() && key.isShown()) consumed = key.performLongClick();
        }

        @Override public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    consumed = false;
                    x = event.getX();
                    key.setPressed(true);
                    if (key.isLongClickable()) key.postDelayed(this, ViewConfiguration.getLongPressTimeout());
                }
                case MotionEvent.ACTION_MOVE -> {
                    float delta = event.getX() - x;
                    if (key == space && Math.abs(delta) >= dp(15)) {
                        consumed = true;
                        acceptFirst();
                        arrow(delta < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
                        x = event.getX();
                    } else if (event.getY() < -touchSlop || event.getY() >= key.getHeight() + touchSlop
                            || event.getX() < -touchSlop || event.getX() >= key.getWidth() + touchSlop) {
                        cancel();
                    }
                }
                case MotionEvent.ACTION_UP -> {
                    boolean click = !consumed && key.isPressed();
                    cancel();
                    if (click) view.performClick();
                }
                case MotionEvent.ACTION_CANCEL -> cancel();
            }
            return true;
        }

        private void cancel() {
            key.removeCallbacks(this);
            key.setPressed(false);
            if (key == heldDelete) stopDelete();
        }
    }

    private void hold(View v, Runnable click) {
        v.setHapticFeedbackEnabled(haptic);
        v.setOnLongClickListener(key -> { feedback(key); click.run(); return true; });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void deleteKey(LinearLayout row, float weight) {
        KeyboardIcon key = new KeyboardIcon(service, "backspace", colors.text);
        add(row, key, weight, colors.special, this::backspace);
        hold(key, () -> { heldDelete = key; repeatDelete.run(); });
        if (page != Page.LETTERS && page != Page.NUMBERS) key.setOnTouchListener(new KeyPress(key));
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
                if (numeric) control(row, "00", 1.3f, () -> literal("00"));
                else control(row, "返回", 1.3f, () -> show(home()));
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

    private void collection(Map<String, List<String>> groups) {
        if (tab == null) tab = page == Page.SYMBOLS && (!chinese || englishMarks) ? "英文" : groups.keySet().iterator().next();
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
        if (page != Page.SYMBOLS) control(footer, "符号", 1, () -> show(Page.SYMBOLS));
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

    private void fillCollection(LinearLayout tabs, LinearLayout items, List<String> values) {
        for (int i = 0; i < tabs.getChildCount(); i++) {
            TextView v = (TextView) tabs.getChildAt(i);
            boolean current = tab.contentEquals(v.getText());
            v.setTextColor(current ? colors.accent : colors.muted);
            v.setBackgroundColor(current ? colors.key : Color.TRANSPARENT);
        }
        items.removeAllViews();
        LinearLayout grid = scroller(items);
        boolean phrases = page == Page.PHRASES;
        int target = phrases ? 1 : tab.equals("颜文字") ? 2 : page == Page.SYMBOLS ? 6 : 7;
        int cols = Math.min(target, Math.max(1, (contentWidth() - dp(64)) / dp(target == 2 ? 96 : 34)));
        LinearLayout line = null;
        for (int i = 0; i < values.size(); i++) {
            if (i % cols == 0) {
                line = fixedRow(grid, 45);
                if (!phrases) line.setWeightSum(cols);
            }
            String value = phrases ? outputText(values.get(i)) : values.get(i);
            TextView item = key(line, value, 1, cols <= 2 ? 15 : 23,
                    page == Page.EMOJI ? Color.TRANSPARENT : colors.key, () -> {
                        literal(value);
                        if (phrases) show(home());
                    });
            if (phrases) {
                int index = i;
                TextView edit = fittingText("编辑", 14, colors.accent);
                line.addView(edit, new LayoutParams(dp(52), -1));
                action(edit, Color.TRANSPARENT, () -> editPhrase(index));
                item.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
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
            list.setImportantForContentCapture(IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
            list.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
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
        LinearLayout grid = body.getLayoutParams().height < dp(153) ? scroller(body) : body;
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
        toolButton(grid, "about", service.getString(R.string.about), colors.text, this::showAbout);
        toolButton(grid, "settings", "更多设置", colors.text, () -> {
            service.requestHideSelf(0);
            service.startActivity(new Intent(service, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        });
    }

    private void toolButton(LinearLayout grid, String icon, String label, int tint, Runnable click) {
        tileButton(gridRow(grid, 3, 60), icon, label, tint, false, click);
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
        params.topMargin = dp(height < 180 || (page == Page.TOOLS && height <= 220) ? 2 : 6);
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

    private boolean prepareConverter() {
        if (converter != null) return true;
        try {
            converter = Transliterator.getInstance("Simplified-Traditional");
            return true;
        } catch (IllegalArgumentException unavailable) {
            return false;
        }
    }

    private void toggleTraditional() {
        if (!traditional && !prepareConverter()) {
            Toast.makeText(service, "当前系统不支持繁体转换", Toast.LENGTH_SHORT).show();
            return;
        }
        traditional = !traditional;
        JianYinPreferences.setTraditionalInputEnabled(service, traditional);
        if (page == Page.TOOLBAR) renderHeader();
    }

    private String outputText(String value) {
        return traditional ? converter.transliterate(value) : value;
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
            shift = caps = numeric = ascii = false;
            if (!sensitive) JianYinPreferences.setLayout(service, layout, chinese);
            show(Page.LETTERS);
        });
    }

    private void themes() {
        LinearLayout options = row(body);
        boolean compact = height < 190;
        int padding = dp(compact ? 4 : 8);
        for (String name : List.of(JianYinPreferences.THEME_BLUE, JianYinPreferences.THEME_DARK, JianYinPreferences.THEME_CORAL)) {
            Palette p = JianYinPreferences.paletteForTheme(name);
            LinearLayout preview = column();
            preview.setPadding(dp(6), padding, dp(6), padding);
            for (String letters : compact ? List.of("QWE") : List.of("QWE", "ASD")) {
                LinearLayout line = row(preview);
                for (String value : letters.split("")) {
                    TextView letter = fittingText(value, 13, p.text);
                    letter.setBackgroundColor(p.key);
                    LayoutParams params = new LayoutParams(0, -1, 1);
                    params.setMargins(dp(2), dp(2), dp(2), dp(2));
                    line.addView(letter, params);
                }
            }
            TextView title = fittingText(p.label, 14, p.onAccent);
            title.setBackgroundColor(p.accent);
            preview.addView(title, new LayoutParams(-1, dp(compact ? 26 : 37)));
            preview.setContentDescription(p.label);
            add(options, preview, 1, p.special, () -> {
                JianYinPreferences.setTheme(service, name);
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
        if (chinese && !shift) compose(letter);
        else {
            insert(shift ? letter.toUpperCase(Locale.ROOT) : letter);
            releaseShift();
        }
    }

    private void releaseShift() {
        if (shift && !caps) { shift = false; caseUpdates.forEach(Runnable::run); }
    }

    private void multiTap(int digit) {
        InputConnection ic = connection();
        if (ic == null) return;
        long now = SystemClock.uptimeMillis();
        String letters = digit == 1 ? ".,?!" : GROUPS[digit];
        boolean cycle = lastDigit == digit && now - tapTime < 800;
        if (!cycle) {
            tapIndex = 0;
            tapUpper = shift;
        } else tapIndex = (tapIndex + 1) % letters.length();
        String value = letters.substring(tapIndex, tapIndex + 1);
        if (!cycle) ic.finishComposingText();
        ic.setComposingText(tapUpper ? value.toUpperCase(Locale.ROOT) : value, 1);
        lastDigit = digit;
        tapTime = now;
        removeCallbacks(finishMultiTap);
        postDelayed(finishMultiTap, 800);
        releaseShift();
    }

    private void finishTap() {
        removeCallbacks(finishMultiTap);
        if (lastDigit >= 0 && connection() != null) connection().finishComposingText();
        lastDigit = -1;
    }

    private String punctuation(String value) {
        if (!chinese || englishMarks) return value.equals("、") ? ";" : value;
        return switch (value) {
            case "," -> "，";
            case "." -> "。";
            case "!" -> "！";
            case "?" -> "？";
            case ":" -> "：";
            case ";" -> "；";
            case "(" -> "（";
            case ")" -> "）";
            default -> value;
        };
    }

    private void separator() {
        if (wubiActive()) insert("'");
        else if (chinese && !composing.isEmpty()) {
            if (!composing.endsWith("'")) compose("'");
        } else literal("'");
    }

    private void compose(String next) {
        if (composing.length() >= (wubiActive() ? WubiDictionary.MAX_CODE_LENGTH : 63)) acceptFirst();
        if (composing.isEmpty()) learnComposition = canLearn();
        if (!locked.isEmpty() && composing.equals(locked) && !next.equals("'")) composing += "'";
        composing += next;
        lastWord = "";
        updateComposition();
    }

    private boolean canLearn() {
        return !sensitive && JianYinPreferences.isLearningEnabled(service);
    }

    private boolean canPredict() {
        return !sensitive && !JianYinPreferences.isPrivacyModeEnabled(service)
                && JianYinPreferences.isAssociationEnabled(service);
    }

    private String learningKey() {
        return wubiActive() ? JianYinPreferences.LAYOUT_WUBI + ":" + composing : composing;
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
        boolean wubi = wubiActive(), nineKey = nineKeysActive();
        if (wubi) {
            WubiDictionary dictionary = service.wubiDictionary();
            spelling = composing;
            choices = dictionary == null ? List.of() : dictionary.lookup(composing);
            if (!choices.isEmpty()) choices.removeIf(this::missingGlyph);
        } else {
            if (decoder == null) decoder = new PinyinDictionary.Decoder();
            PinyinDictionary.Result result = PinyinDictionary.lookup(composing, nineKey, decoder);
            spelling = result.spelling;
            choices = result.choices;
        }
        preferLearned();
        extensions.search(composing, nineKey, wubi, extra -> {
            if (wubi && service.wubiDictionary() == null) return;
            List<String> merged = wubi ? service.wubiDictionary().merge(composing, choices, extra)
                    : PinyinDictionary.merge(composing, nineKey, choices, extra);
            if (wubi) merged.removeIf(this::missingGlyph);
            if (merged.equals(choices)) return;
            choices = merged;
            preferLearned();
            if (page == Page.MORE) rebuild();
            else if (page == Page.LETTERS) renderHeader();
        });
    }

    private void preferLearned() {
        if (!choices.isEmpty() && learnComposition && canLearn()) {
            String chosen = JianYinPreferences.userDictionary(service).getString(learningKey(), null);
            if (chosen != null && choices.remove(chosen)) choices.add(0, chosen);
        }
    }

    private void updateComposition() {
        refreshChoices();
        if (connection() != null) connection().setComposingText(spelling, 1);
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
        composing = spelling = locked = "";
        decoder = null;
        learnComposition = false;
    }

    private void resetCandidates() {
        finishComposition();
        lastWord = "";
        choices = List.of();
    }

    private void clearCandidates() {
        resetCandidates();
        renderHeader();
        renderRail();
    }

    private void select(String word) {
        InputConnection ic = connection();
        if (ic == null || !ic.commitText(outputText(word), 1)) return;
        if (!composing.isEmpty() && learnComposition && canLearn()) {
            SharedPreferences learning = JianYinPreferences.userDictionary(service);
            SharedPreferences.Editor edit = learning.edit();
            String key = learningKey();
            if (!learning.contains(key)) {
                Map<String, ?> entries = learning.getAll();
                if (entries.size() >= 512) edit.remove(entries.keySet().iterator().next());
            }
            edit.putString(key, word).apply();
        }
        finishComposition();
        lastWord = canPredict() ? lastWord + word : "";
        if (lastWord.length() > 8) lastWord = lastWord.substring(lastWord.length() - 8);
        choices = lastWord.isEmpty() ? List.of() : PinyinDictionary.associations(lastWord);
        if (page == Page.MORE) { page = home(); rebuild(); }
        else { renderHeader(); renderRail(); }
    }

    private void acceptFirst() {
        finishTap();
        if (composing.isEmpty()) return;
        if (!choices.isEmpty()) select(choices.get(0)); else literal(composing);
    }

    private void insert(String value) {
        acceptFirst();
        literal(value);
    }

    private void literal(String value) {
        finishTap();
        if (connection() != null) connection().commitText(value, 1);
        if (!composing.isEmpty() || !choices.isEmpty() || !lastWord.isEmpty()) clearCandidates();
        if (page == Page.MORE) show(home());
    }

    private void backspace() {
        InputConnection ic = connection();
        if (ic == null) return;
        if (!composing.isEmpty()) {
            if (composing.length() == 1) { literal(""); return; }
            composing = composing.substring(0, composing.length() - 1);
            if (!locked.isEmpty() && composing.equals(locked + "'")) composing = locked;
            if (locked.length() > composing.length()) locked = composing;
            updateComposition();
            return;
        }
        finishTap();
        if (!choices.isEmpty()) clearCandidates();
        if (page == Page.MORE) show(home());
        if (!TextUtils.isEmpty(ic.getSelectedText(0))) ic.commitText("", 1);
        else if (!ic.deleteSurroundingTextInCodePoints(1, 0)) service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
    }

    private void arrow(int keyCode) {
        finishTap();
        if (!choices.isEmpty()) clearCandidates();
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
        if (label == null) add(row, new KeyboardIcon(service, "enter", colors.onAccent), weight, colors.accent, this::enter);
        else key(row, label, weight, 16, colors.accent, this::enter);
    }

    private void enter() {
        if (!composing.isEmpty()) { literal(composing); return; }
        finishTap();
        if (!choices.isEmpty()) clearCandidates();
        if (editor != null && editor.actionLabel != null && connection() != null
                && (editor.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0) {
            connection().performEditorAction(editor.actionId);
        } else if (!service.sendDefaultEditorAction(true)) service.sendKeyChar('\n');
    }

    @Override protected void onDetachedFromWindow() {
        if (page == Page.CLIPBOARD) body.removeAllViews();
        JianYinPreferences.preferences(service).unregisterOnSharedPreferenceChangeListener(preferenceChange);
        removeCallbacks(finishMultiTap);
        stopDelete();
        super.onDetachedFromWindow();
    }
}
