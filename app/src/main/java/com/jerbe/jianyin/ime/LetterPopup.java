package com.jerbe.jianyin.ime;

import android.annotation.SuppressLint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import com.jerbe.jianyin.JianYinPreferences.Palette;

@SuppressLint("ViewConstructor")
final class LetterPopup extends LinearLayout {
    private final Palette colors;
    private final String options;
    private final Rect anchor = new Rect();
    private final GradientDrawable highlight;
    private final float pressX, step;
    private final int center, slop;
    private int selected = -1;

    LetterPopup(ViewGroup keyboard, View key, String options, Palette colors, float pressX, int slop) {
        super(key.getContext());
        this.colors = colors;
        this.pressX = pressX;
        this.slop = slop;
        this.options = options;
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        int inset = dp(3);
        setPadding(inset, inset, inset, inset);
        GradientDrawable bubble = rounded(colors.key, 11);
        bubble.setStroke(Math.max(1, dp(1)), colors.accent);
        setBackground(bubble);
        setElevation(dp(5));
        highlight = rounded(colors.accent, 8);
        for (int i = 0; i < options.length(); i++) {
            KeyLabel label = new KeyLabel(getContext(), options.substring(i, i + 1), 22, colors.text);
            addView(label, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1));
        }

        key.getDrawingRect(anchor);
        keyboard.offsetDescendantRectToMyCoords(key, anchor);
        int start = keyboard.getPaddingLeft(), end = keyboard.getWidth() - keyboard.getPaddingRight();
        int width = Math.min(end - start, dp(46) * options.length() + 2 * inset);
        int left = Math.max(start, Math.min(anchor.centerX() - width / 2, end - width));
        int bottom = anchor.top - inset;
        int height = Math.min(dp(50), bottom - inset);
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        layout(left, bottom - height, left + width, bottom);
        center = options.length() / 2;
        float down = anchor.left + pressX;
        float room = Math.min(down - start, end - down);
        step = Math.min(dp(32), Math.max(2f * slop, room / center));
        select(center);
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int slot(float x) {
        for (int i = 0; i < getChildCount() - 1; i++) {
            if (x < getChildAt(i).getRight()) return i;
        }
        return getChildCount() - 1;
    }

    private int hit(float x, float y) {
        if (anchor.top + y < getTop() || y > anchor.height() + slop) return -1;
        if (anchor.top + y < getBottom()) return slot(anchor.left + x - getLeft());
        float delta = x - pressX;
        int offset = Math.min(center, Math.round(Math.abs(delta) / step));
        return delta < 0 ? center - offset : center + offset;
    }

    void move(float x, float y) {
        select(hit(x, y));
    }

    private void select(int next) {
        if (selected == next) return;
        if (selected >= 0) {
            KeyLabel label = (KeyLabel) getChildAt(selected);
            label.setBackground(null);
            label.setTextColor(colors.text);
        }
        selected = next;
        if (selected >= 0) {
            KeyLabel label = (KeyLabel) getChildAt(selected);
            label.setBackground(highlight);
            label.setTextColor(colors.onAccent);
        }
    }

    String choice() {
        return selected < 0 ? null : options.substring(selected, selected + 1);
    }
}
