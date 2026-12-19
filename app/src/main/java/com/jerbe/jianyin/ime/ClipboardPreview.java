package com.jerbe.jianyin.ime;

import com.jerbe.jianyin.AndroidCompat;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.PersistableBundle;

import java.util.ArrayList;
import java.util.List;

/** Reads plain-text clipboard items only while a user-requested preview is open. */
final class ClipboardPreview {
    private static final int MAX_ITEMS = 20;

    private ClipboardPreview() {}

    static List<String> read(Context context, boolean sensitive) {
        if (sensitive) return AndroidCompat.list();
        try {
            ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
            if (clipboard == null || isHidden(clipboard.getPrimaryClipDescription())) return AndroidCompat.list();
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || isHidden(clip.getDescription())) return AndroidCompat.list();
            int count = Math.min(clip.getItemCount(), MAX_ITEMS);
            List<String> items = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                CharSequence text = clip.getItemAt(index).getText();
                if (text != null && text.length() > 0) items.add(text.toString());
            }
            return AndroidCompat.copyList(items);
        } catch (SecurityException | IllegalStateException exception) {
            return AndroidCompat.list();
        }
    }

    // Apps can set this inlined key on any version with ClipDescription extras (API 24+).
    @SuppressLint("InlinedApi")
    private static boolean isHidden(ClipDescription description) {
        if (description == null || !description.hasMimeType("text/*")) return true;
        PersistableBundle extras = description.getExtras();
        return extras != null && extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE);
    }
}
