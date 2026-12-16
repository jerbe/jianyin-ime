package com.jerbe.jianyin;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

public final class JianYinPreferences {
    public static final String LAYOUT_26 = "26";
    public static final String LAYOUT_9 = "9";
    public static final String LAYOUT_WUBI = "wubi86";
    public static final String THEME_BLUE = "blue";
    public static final String THEME_DARK = "dark";
    public static final String THEME_CORAL = "coral";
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
    private static final String KEY_LEARNING = "local_candidate_learning";
    private static final String KEY_PRIVACY_MODE = "privacy_mode";
    private static final String USER_DICTIONARY = "jianyin_user_dictionary";

    public static final class Palette {
        public final String label;
        public final int surface, key, special, text, muted, accent, onAccent;

        private Palette(String label, int surface, int key, int special, int text,
                        int muted, int accent, int onAccent) {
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

    private static final Palette BLUE = new Palette("经典蓝", 0xFFE7EBF1, 0xFFFFFFFF,
            0xFFCFD7E4, 0xFF202B3C, 0xFF586980, 0xFF2268DC, 0xFFFFFFFF);
    private static final Palette DARK = new Palette("夜间", 0xFF1B1E25, 0xFF363B45,
            0xFF282D36, 0xFFF3F5FC, 0xFFB2BDCC, 0xFF85B6FF, 0xFF102540);
    private static final Palette CORAL = new Palette("珊瑚红", 0xFFFFE8E5, 0xFFFFFCFB,
            0xFFF7CBC8, 0xFF472D33, 0xFF85595E, 0xFFCA3F52, 0xFFFFFFFF);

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

    public static void setChinese(Context context, boolean useChinese) {
        preferences(context).edit().putBoolean(KEY_LANGUAGE, useChinese).apply();
    }

    public static String getTheme(Context context) {
        return preferences(context).getString(KEY_THEME, THEME_BLUE);
    }

    public static void setTheme(Context context, String theme) {
        preferences(context).edit().putString(KEY_THEME, theme).apply();
    }

    public static boolean isTraditionalInputEnabled(Context context) {
        return preferences(context).getBoolean(KEY_TRADITIONAL_INPUT, false);
    }

    public static void setTraditionalInputEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_TRADITIONAL_INPUT, enabled).apply();
    }

    public static Set<String> hiddenToolbarTools(Context context) {
        return preferences(context).getStringSet(KEY_HIDDEN_TOOLS, Set.of());
    }

    public static void setToolbarToolVisible(Context context, String tool, boolean visible) {
        Set<String> hidden = new HashSet<>(hiddenToolbarTools(context));
        if (visible) hidden.remove(tool);
        else hidden.add(tool);
        preferences(context).edit().putStringSet(KEY_HIDDEN_TOOLS, hidden).apply();
    }

    public static Palette palette(Context context) {
        return paletteForTheme(getTheme(context));
    }

    public static Palette paletteForTheme(String theme) {
        return switch (theme) {
            case THEME_DARK -> DARK;
            case THEME_CORAL -> CORAL;
            default -> BLUE;
        };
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

    public static boolean isLearningEnabled(Context context) {
        return !isPrivacyModeEnabled(context) && isLearningPreferenceEnabled(context);
    }

    public static boolean isLearningPreferenceEnabled(Context context) {
        return preferences(context).getBoolean(KEY_LEARNING, false);
    }

    public static void setLearningEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_LEARNING, enabled).apply();
    }

    public static boolean isPrivacyModeEnabled(Context context) {
        return preferences(context).getBoolean(KEY_PRIVACY_MODE, true);
    }

    public static void setPrivacyModeEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_PRIVACY_MODE, enabled).apply();
    }

    public static SharedPreferences userDictionary(Context context) {
        return context.getSharedPreferences(USER_DICTIONARY, Context.MODE_PRIVATE);
    }

    public static void clearLocalRecords(Context context) {
        preferences(context).edit().putBoolean(KEY_PRIVACY_MODE, true).putBoolean(KEY_LEARNING, false).apply();
        userDictionary(context).edit().clear().apply();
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
