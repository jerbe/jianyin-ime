package com.jerbe.jianyin.ime;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/** Reads plain-text clipboard items only while a user-requested preview is open. */
final class ClipboardPreview {
    private static final int MAX_ITEMS = 20;

    private ClipboardPreview() {}

    static List<String> read(Context context, boolean sensitive) {
        if (sensitive) return List.of();
        try {
            ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
            if (clipboard == null || isHidden(clipboard.getPrimaryClipDescription())) return List.of();
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || isHidden(clip.getDescription())) return List.of();
            int count = Math.min(clip.getItemCount(), MAX_ITEMS);
            List<String> items = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                CharSequence text = clip.getItemAt(index).getText();
                if (text != null && text.length() > 0) items.add(text.toString());
            }
            return List.copyOf(items);
        } catch (SecurityException | IllegalStateException exception) {
            return List.of();
        }
    }

    private static boolean isHidden(ClipDescription description) {
        return description == null || !description.hasMimeType("text/*")
                || description.getExtras() != null && description.getExtras().getBoolean(ClipDescription.EXTRA_IS_SENSITIVE);
    }
}
