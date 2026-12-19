package com.jerbe.jianyin.ime;

import android.annotation.SuppressLint;
import android.inputmethodservice.InputMethodService;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodSubtype;

import java.io.IOException;

public class JianYinImeService extends InputMethodService {
    // An inlined bit in imeOptions. Our own editor and IME honor it on API 24 and 25 too.
    @SuppressLint("InlinedApi")
    static final int NO_PERSONALIZED_LEARNING = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;

    private static final String TAG = "JianYinIme";
    private KeyboardView keyboardView;
    private static WubiDictionary wubi;
    private static EnglishDictionary english;

    EnglishDictionary englishDictionary() {
        return english;
    }

    WubiDictionary wubiDictionary() {
        return wubi;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (wubi != null) return;
        try {
            BaseDictionary base = BaseDictionary.read(getAssets()::open);
            PinyinDictionary.load(base);
            english = new EnglishDictionary(base);
            wubi = new WubiDictionary(base);
        } catch (IOException failure) {
            Log.w(TAG, "Base dictionary unavailable", failure);
        }
    }

    @Override
    public void onUpdateSelection(int oldStart, int oldEnd, int start, int end, int composingStart, int composingEnd) {
        super.onUpdateSelection(oldStart, oldEnd, start, end, composingStart, composingEnd);
        if (keyboardView != null) keyboardView.selectionChanged(start, end, composingEnd);
    }

    @Override
    public View onCreateInputView() {
        keyboardView = new KeyboardView(this);
        return keyboardView;
    }

    @Override
    public void onCurrentInputMethodSubtypeChanged(InputMethodSubtype newSubtype) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype);
        updateLanguageFromSubtype(newSubtype);
    }

    @Override
    public void onStartInputView(android.view.inputmethod.EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (keyboardView != null) {
            keyboardView.startInput();
        }
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        if (keyboardView != null) {
            keyboardView.finishInput();
        }
        super.onFinishInputView(finishingInput);
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    private void updateLanguageFromSubtype(InputMethodSubtype subtype) {
        if (keyboardView == null || subtype == null) {
            return;
        }
        String locale = subtype.getLocale();
        keyboardView.setLanguage(locale != null && locale.toLowerCase(java.util.Locale.ROOT).startsWith("zh"));
    }
}
