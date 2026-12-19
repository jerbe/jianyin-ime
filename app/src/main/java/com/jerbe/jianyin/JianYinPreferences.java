package com.jerbe.jianyin;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class JianYinPreferences {
    public static final String LAYOUT_26 = "26";
    public static final String LAYOUT_9 = "9";
    public static final String LAYOUT_WUBI = "wubi86";
    public static final int MIN_HEIGHT_DP = 200;
    public static final int MAX_HEIGHT_DP = 360;
    public static final int HEIGHT_STEP_DP = 10;
    public static final int DEFAULT_HEIGHT_DP = 300;
    public static final int MIN_CANDIDATE_SIZE = 14;
    public static final int MAX_CANDIDATE_SIZE = 30;
    public static final int DEFAULT_CANDIDATE_SIZE = 21;

    private static final String PREFERENCES_NAME = "jianyin_preferences";
    private static final String KEY_LAYOUT = "keyboard_layout";
    private static final String KEY_ENGLISH_LAYOUT = "english_keyboard_layout";
    private static final String KEY_ENGLISH_LETTERS = "english_letter_mode";
    private static final String KEY_LANGUAGE = "chinese_mode";
    private static final String KEY_ENGLISH_PUNCTUATION = "english_punctuation_in_chinese";
    private static final String KEY_KEYBOARD_HEIGHT = "keyboard_height_dp";
    private static final String KEY_CANDIDATE_SIZE = "candidate_text_size";
    private static final String KEY_THEME = "keyboard_theme";
    private static final String KEY_TRADITIONAL_INPUT = "traditional_input";
    private static final String KEY_HIDDEN_TOOLS = "hidden_toolbar_tools";
    private static final String KEY_HAPTIC = "haptic";
    private static final String KEY_SOUND = "key_sound";
    private static final String KEY_ASSOCIATION = "word_association";
    private static final String KEY_CORRECTION = "spelling_correction";
    private static final String KEY_PRIVACY_MODE = "privacy_mode";

    public enum Learning {
        RECENT("local_candidate_learning", "jianyin_user_dictionary"),
        FREQUENCY("automatic_frequency", "jianyin_candidate_frequencies");

        private final String key, file;

        Learning(String key, String file) {
            this.key = key;
            this.file = file;
        }

        public boolean selected(Context context) {
            return preferences(context).getBoolean(key, false);
        }

        public void setSelected(Context context, boolean selected) {
            preferences(context).edit().putBoolean(key, selected).apply();
        }

        public SharedPreferences records(Context context) {
            return context.getSharedPreferences(file, Context.MODE_PRIVATE);
        }
    }

    public enum Palette {
        BLUE("经典蓝", 0xFFE7EBF1, 0xFFFFFFFF, 0xFFCFD7E4, 0xFF202B3C, 0xFF586980, 0xFF2268DC, 0xFFFFFFFF),
        DARK("夜幕蓝", 0xFF1B1E25, 0xFF363B45, 0xFF282D36, 0xFFF3F5FC, 0xFFB2BDCC, 0xFF85B6FF, 0xFF102540),
        CORAL("珊瑚红", 0xFFFFE8E5, 0xFFFFFCFB, 0xFFF7CBC8, 0xFF472D33, 0xFF85595E, 0xFFCA3F52, 0xFFFFFFFF),
        GOLD("尊贵金", 0xFF17140F, 0xFF302A20, 0xFF50402A, 0xFFFFF0D0, 0xFFD8BC87, 0xFFFFC85C, 0xFF2B1B03),
        BLACK("深渊黑", 0xFF000000, 0xFF1C1C1F, 0xFF333337, 0xFFF5F5F7, 0xFFB0B0B8, 0xFFB1BCF8, 0xFF101013),
        SILVER("雪浪银", 0xFFD9E0E5, 0xFFFCFDFE, 0xFFBCC8D1, 0xFF1C2B37, 0xFF4B5D69, 0xFF315B71, 0xFFFFFFFF);

        private final String id = name().toLowerCase(Locale.ROOT);
        public final String label;
        public final int surface, key, special, text, muted, accent, onAccent;

        Palette(String label, int surface, int key, int special, int text, int muted, int accent, int onAccent) {
            this.label = label;
            this.surface = surface;
            this.key = key;
            this.special = special;
            this.text = text;
            this.muted = muted;
            this.accent = accent;
            this.onAccent = onAccent;
        }
    }

    public static final List<Palette> THEMES = AndroidCompat.list(Palette.values());

    private JianYinPreferences() {
    }

    public static String getLayout(Context context) {
        return getLayout(context, isChinese(context));
    }

    public static String getLayout(Context context, boolean chinese) {
        return preferences(context).getString(chinese ? KEY_LAYOUT : KEY_ENGLISH_LAYOUT, LAYOUT_26);
    }

    public static void setLayout(Context context, String layout, boolean chinese) {
        preferences(context).edit().putString(chinese ? KEY_LAYOUT : KEY_ENGLISH_LAYOUT, layout)
                .putBoolean(KEY_LANGUAGE, chinese).apply();
    }

    public static boolean isChinese(Context context) {
        return preferences(context).getBoolean(KEY_LANGUAGE, true);
    }

    public static boolean isEnglishLetterMode(Context context) {
        return preferences(context).getBoolean(KEY_ENGLISH_LETTERS, false);
    }

    public static void setEnglishLetterMode(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_ENGLISH_LETTERS, enabled).apply();
    }

    public static void setChinese(Context context, boolean useChinese) {
        preferences(context).edit().putBoolean(KEY_LANGUAGE, useChinese).apply();
    }

    public static void setTheme(Context context, Palette theme) {
        preferences(context).edit().putString(KEY_THEME, theme.id).apply();
    }

    public static boolean isTraditionalInputEnabled(Context context) {
        return preferences(context).getBoolean(KEY_TRADITIONAL_INPUT, false);
    }

    public static void setTraditionalInputEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_TRADITIONAL_INPUT, enabled).apply();
    }

    public static Set<String> hiddenToolbarTools(Context context) {
        return preferences(context).getStringSet(KEY_HIDDEN_TOOLS, AndroidCompat.set());
    }

    public static void setToolbarToolVisible(Context context, String tool, boolean visible) {
        Set<String> hidden = new HashSet<>(hiddenToolbarTools(context));
        if (visible) hidden.remove(tool);
        else hidden.add(tool);
        preferences(context).edit().putStringSet(KEY_HIDDEN_TOOLS, hidden).apply();
    }

    public static Palette palette(Context context) {
        String id = preferences(context).getString(KEY_THEME, Palette.BLUE.id);
        for (Palette theme : THEMES) if (theme.id.equals(id)) return theme;
        return Palette.BLUE;
    }

    public static boolean isHapticEnabled(Context context) {
        return preferences(context).getBoolean(KEY_HAPTIC, false);
    }

    public static void setHapticEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_HAPTIC, enabled).apply();
    }

    public static boolean isSoundEnabled(Context context) {
        return preferences(context).getBoolean(KEY_SOUND, false);
    }

    public static void setSoundEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_SOUND, enabled).apply();
    }

    public static boolean isAssociationEnabled(Context context) {
        return preferences(context).getBoolean(KEY_ASSOCIATION, true);
    }

    public static void setAssociationEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_ASSOCIATION, enabled).apply();
    }

    public static boolean isCorrectionEnabled(Context context) {
        return preferences(context).getBoolean(KEY_CORRECTION, true);
    }

    public static void setCorrectionEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_CORRECTION, enabled).apply();
    }

    public static boolean isPrivacyModeEnabled(Context context) {
        return preferences(context).getBoolean(KEY_PRIVACY_MODE, false);
    }

    public static void setPrivacyModeEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_PRIVACY_MODE, enabled).apply();
    }

    public static void clearLocalRecords(Context context) {
        SharedPreferences.Editor settings = preferences(context).edit().putBoolean(KEY_PRIVACY_MODE, true);
        for (Learning mode : Learning.values()) settings.putBoolean(mode.key, false);
        settings.apply();
        for (Learning mode : Learning.values()) mode.records(context).edit().clear().apply();
    }

    public static boolean usesEnglishPunctuation(Context context) {
        return preferences(context).getBoolean(KEY_ENGLISH_PUNCTUATION, false);
    }

    public static void setEnglishPunctuation(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_ENGLISH_PUNCTUATION, enabled).apply();
    }

    static boolean isSizePreference(String key) {
        return KEY_KEYBOARD_HEIGHT.equals(key) || KEY_CANDIDATE_SIZE.equals(key);
    }

    static boolean isLayoutPreference(String key) {
        return KEY_LAYOUT.equals(key) || KEY_ENGLISH_LAYOUT.equals(key) || KEY_LANGUAGE.equals(key);
    }

    public static int getKeyboardHeight(Context context) {
        return normalizedHeight(preferences(context).getInt(KEY_KEYBOARD_HEIGHT, DEFAULT_HEIGHT_DP));
    }

    private static int normalizedHeight(int height) {
        int clampedHeight = Math.max(MIN_HEIGHT_DP, Math.min(MAX_HEIGHT_DP, height));
        int steps = Math.round((clampedHeight - MIN_HEIGHT_DP) / (float) HEIGHT_STEP_DP);
        return MIN_HEIGHT_DP + steps * HEIGHT_STEP_DP;
    }

    public static void setKeyboardHeight(Context context, int heightDp) {
        preferences(context).edit().putInt(KEY_KEYBOARD_HEIGHT, normalizedHeight(heightDp)).apply();
    }

    private static int normalizedCandidateSize(int size) {
        return Math.max(MIN_CANDIDATE_SIZE, Math.min(MAX_CANDIDATE_SIZE, size));
    }

    public static int getCandidateSize(Context context) {
        return normalizedCandidateSize(preferences(context).getInt(KEY_CANDIDATE_SIZE, DEFAULT_CANDIDATE_SIZE));
    }

    public static void setCandidateSize(Context context, int size) {
        preferences(context).edit().putInt(KEY_CANDIDATE_SIZE, normalizedCandidateSize(size)).apply();
    }

    public static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
    }
}
