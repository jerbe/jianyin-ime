package com.jerbe.jianyin.ime;

import android.content.res.AssetManager;
import android.inputmethodservice.InputMethodService;
import android.os.Process;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.InputMethodSubtype;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class JianYinImeService extends InputMethodService {
    private static final String TAG = "JianYinIme";
    private KeyboardView keyboardView;
    private static boolean started;
    private static volatile WubiDictionary wubi;

    WubiDictionary wubiDictionary() {
        return wubi;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (started) return;
        started = true;
        AssetManager assets = getApplicationContext().getAssets();
        int workers = Math.min(2, Runtime.getRuntime().availableProcessors());
        ExecutorService loaders = Executors.newFixedThreadPool(workers, task -> new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            task.run();
        }, "jianyin-dictionaries"));
        loaders.execute(() -> {
            try {
                wubi = new WubiDictionary(assets.open("wubi86.tsv"));
                dictionaryReady(true);
            } catch (IOException failure) {
                Log.w(TAG, "Wubi dictionary unavailable", failure);
            }
        });
        loaders.execute(() -> {
            try {
                PinyinDictionary.load(assets.open("pinyin.tsv"));
                dictionaryReady(false);
            } catch (IOException failure) {
                Log.w(TAG, "Using the starter dictionary", failure);
            }
        });
        loaders.shutdown();
    }

    private void dictionaryReady(boolean isWubi) {
        getMainExecutor().execute(() -> {
            if (keyboardView != null && isInputViewShown()) keyboardView.dictionaryReady(isWubi);
        });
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
