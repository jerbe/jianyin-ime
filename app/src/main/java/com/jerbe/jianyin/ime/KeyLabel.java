package com.jerbe.jianyin.ime;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import android.view.Gravity;
import android.view.View;

@SuppressLint("ViewConstructor")
final class KeyLabel extends View {
    private final float density = getResources().getDisplayMetrics().density;
    private final Glyph main, hint;
    private final float maxSize;
    private final int placement;
    private boolean showHint, modeHint;

    KeyLabel(Context context, String label, int size, int color) {
        this(context, label, size, color, null, 0);
    }

    KeyLabel(Context context, String label, int size, int color, String alternate, int muted) {
        this(context, label, size, color, alternate, muted, Gravity.TOP);
    }

    private KeyLabel(Context context, String label, int size, int color, String alternate, int muted, int placement) {
        super(context);
        this.placement = placement;
        maxSize = size * density;
        main = new Glyph(color);
        hint = alternate == null ? null : new Glyph(muted);
        if (hint != null) hint.text = alternate;
        setLabel(label);
    }

    static KeyLabel language(Context context, String mode, boolean chinese, int color, int gray) {
        KeyLabel key = new KeyLabel(context, chinese ? mode : "英", 15, color,
                chinese ? "/英" : mode + "/", gray, chinese ? Gravity.END : Gravity.START);
        key.setContentDescription(mode + "/英");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            key.setStateDescription(chinese ? ("五".equals(mode) ? "五笔" : "中文") : "英文");
        }
        return key;
    }

    static KeyLabel englishComma(Context context, boolean letters, int color, int accent) {
        KeyLabel key = new KeyLabel(context, ",", 22, color, "A", accent);
        key.modeHint = true;
        key.hint.paint.setUnderlineText(!letters);
        key.setContentDescription(letters ? "逗号，当前字母模式，长按切换到单词模式" : "逗号，当前单词模式，长按切换到字母模式");
        return key;
    }

    void setTextColor(int color) {
        main.paint.setColor(color);
        invalidate();
    }

    static boolean isLetterKey(String label) {
        char ch = label.charAt(0);
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z');
    }

    void setLabel(String label) {
        if (label.equals(main.text)) return;
        main.text = label;
        if (placement == Gravity.TOP) {
            String description = label;
            if (hint != null) {
                description += "，长按默认选中" + hint.text
                        + (isLetterKey(label) ? "，左滑选小写，右滑选大写" : "，左右滑选标点");
            }
            setContentDescription(description);
        }
        position(getWidth(), getHeight());
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
        position(w, h);
    }

    private void position(int width, int height) {
        if (width <= 0 || height <= 0) return;
        if (placement != Gravity.TOP) {
            positionLanguage(width, height);
            return;
        }
        showHint = hint != null && (modeHint || height >= 24 * density);
        float available = Math.max(1, width - 2 * density);
        float size = showHint ? Math.min(maxSize, height * .58f) : maxSize;
        main.center(width / 2f, height / 2f, size, available, height - 2 * density);
        if (!showHint) return;
        float topSpace = (height - main.bounds.height()) / 2f;
        float center = Math.min(height * (modeHint ? .2f : .14f), (topSpace - density) / 2f);
        float hintSize = modeHint ? Math.min(11 * density, height * .36f) : Math.min(9 * density, height * .26f);
        hint.center(width / 2f, center, hintSize,
                available, Math.max(1, 2 * (center - density)));
    }

    private void positionLanguage(int width, int height) {
        showHint = true;
        float size = Math.min(maxSize, Math.min(width / 2f, height * .85f));
        main.measure(size);
        hint.measure(size / 2);
        float gap = size / 10;
        int direction = placement == Gravity.END ? 1 : -1;
        main.place((width - direction * (hint.bounds.width() + gap)) / 2f, height / 2f);
        hint.place((width + direction * (main.bounds.width() + gap)) / 2f, height / 2f);
    }

    @Override protected void onDraw(Canvas canvas) {
        main.draw(canvas);
        if (showHint) hint.draw(canvas);
    }

    private static final class Glyph {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Rect bounds = new Rect();
        String text;
        float x, y;

        Glyph(int color) {
            paint.setColor(color);
        }

        void measure(float size) {
            paint.setTextSize(size);
            paint.getTextBounds(text, 0, text.length(), bounds);
        }

        void center(float cx, float cy, float size, float width, float height) {
            measure(size);
            if (bounds.width() > width || bounds.height() > height) {
                float scale = Math.min(width / bounds.width(), height / bounds.height());
                measure(Math.max(1, size * scale));
            }
            place(cx, cy);
        }

        void place(float cx, float cy) {
            x = cx - bounds.exactCenterX();
            y = cy - bounds.exactCenterY();
        }

        void draw(Canvas canvas) {
            canvas.drawText(text, x, y, paint);
        }
    }
}
