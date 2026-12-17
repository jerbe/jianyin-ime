package com.jerbe.jianyin.ime;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Keyboard pictograms in a shared 24-unit coordinate space. */
@SuppressLint("ViewConstructor")
final class KeyboardIcon extends View {
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final int size;
    private String glyph;

    KeyboardIcon(Context context, String name, int color) {
        this(context, name, color, 1f);
    }

    KeyboardIcon(Context context, String name, int color, float scale) {
        super(context);
        size = Math.round(23 * scale * getResources().getDisplayMetrics().density);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeWidth(1.8f);
        setIcon(name, color);
    }

    void setIcon(String name, int color) {
        shape.rewind();
        glyph = null;
        stroke.setColor(color);
        setContentDescription(buildShape(name));
        invalidate();
    }

    void showSpaceMode(String mode) {
        shape.rewind();
        glyph = mode;
        setContentDescription("空格，" + mode);
        announceForAccessibility(mode);
        invalidate();
        postDelayed(() -> {
            if (mode.equals(glyph)) setIcon("space", stroke.getColor());
        }, 1100);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = Math.max(getSuggestedMinimumWidth(), size + getPaddingLeft() + getPaddingRight());
        int height = Math.max(getSuggestedMinimumHeight(), size + getPaddingTop() + getPaddingBottom());
        setMeasuredDimension(resolveSize(width, widthSpec), resolveSize(height, heightSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth() - getPaddingLeft() - getPaddingRight();
        int height = getHeight() - getPaddingTop() - getPaddingBottom();
        float side = Math.min(size, Math.min(width, height));
        if (side <= 0) return;
        canvas.save();
        canvas.translate(getPaddingLeft() + (width - side) / 2f, getPaddingTop() + (height - side) / 2f);
        canvas.scale(side / 24f, side / 24f);
        canvas.drawPath(shape, stroke);
        if (glyph != null) {
            stroke.setStyle(Paint.Style.FILL);
            stroke.setTextSize(Math.min(15, (width - 2f) * 24 / side / glyph.length()));
            stroke.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(glyph, 12, 12 - (stroke.ascent() + stroke.descent()) / 2, stroke);
            stroke.setStyle(Paint.Style.STROKE);
        }
        canvas.restore();
    }

    private String buildShape(String name) {
        return switch (name) {
            case "menu" -> {
                for (int x = 3; x <= 13; x += 10) {
                    for (int y = 3; y <= 13; y += 10) {
                        roundedRect(x, y, x + 8, y + 8, 2.2f);
                    }
                }
                yield "工具箱";
            }
            case "toolbar" -> {
                line(2, 5, 6, 5);
                shape.addCircle(8.5f, 5, 2.5f, Path.Direction.CW);
                line(11, 5, 22, 5);
                line(2, 12, 13, 12);
                shape.addCircle(15.5f, 12, 2.5f, Path.Direction.CW);
                line(18, 12, 22, 12);
                line(2, 19, 6, 19);
                shape.addCircle(8.5f, 19, 2.5f, Path.Direction.CW);
                line(11, 19, 22, 19);
                yield "定制工具栏";
            }
            case "simplified", "traditional", "wubi" -> {
                roundedRect(2, 2, 22, 22, 4);
                glyph = switch (name) {
                    case "simplified" -> "简";
                    case "traditional" -> "繁";
                    default -> "五";
                };
                yield name.equals("wubi") ? "86 五笔" : "繁体输入";
            }
            case "clipboard" -> {
                roundedRect(8, 2, 16, 6, 1.5f);
                line(8, 4, 4, 4, 4, 22, 20, 22, 20, 4, 16, 4);
                line(8, 11, 16, 11);
                line(8, 16, 13, 16);
                yield "剪贴板";
            }
            case "privacy", "privacy-on", "lock", "unlock" -> {
                roundedRect(4, 10, 20, 22, 3);
                shape.moveTo(8, 10);
                shape.lineTo(8, 7);
                shape.quadTo(8, 2, 12, 2);
                shape.quadTo(16, 2, 16, 7);
                if (!name.equals("unlock")) shape.lineTo(16, 10);
                if (name.equals("privacy-on")) line(9, 16, 11, 18, 15, 14);
                else shape.addCircle(12, 15, 1, Path.Direction.CW);
                yield name.equals("unlock") ? "锁定符号键盘" : name.equals("lock") ? "解除符号锁定" : "隐私模式";
            }
            case "phrases" -> {
                shape.moveTo(6, 17);
                shape.quadTo(2, 17, 2, 13);
                shape.lineTo(2, 7);
                shape.quadTo(2, 3, 6, 3);
                shape.lineTo(18, 3);
                shape.quadTo(22, 3, 22, 7);
                shape.lineTo(22, 13);
                shape.quadTo(22, 17, 18, 17);
                shape.lineTo(12, 17);
                shape.lineTo(6, 21);
                shape.close();
                line(7, 8, 17, 8);
                line(7, 12, 13, 12);
                yield "常用语";
            }
            case "switch" -> {
                line(3, 7, 21, 7, 17, 3);
                line(21, 17, 3, 17, 7, 21);
                yield "切换输入法";
            }
            case "sound", "mute" -> {
                line(2, 9, 6, 9, 12, 4, 12, 20, 6, 15, 2, 15);
                shape.close();
                if (name.equals("sound")) {
                    shape.moveTo(16, 9);
                    shape.quadTo(19, 12, 16, 15);
                    shape.moveTo(19, 6);
                    shape.quadTo(25, 12, 19, 18);
                } else {
                    line(16, 9, 22, 15);
                    line(16, 15, 22, 9);
                }
                yield "按键音效";
            }
            case "haptic" -> {
                roundedRect(7, 3, 17, 21, 2);
                line(11, 18, 13, 18);
                line(4, 8, 4, 16);
                line(20, 8, 20, 16);
                line(1, 10, 1, 14);
                line(23, 10, 23, 14);
                yield "按键触感";
            }
            case "punctuation" -> {
                shape.addCircle(6, 14, 3, Path.Direction.CW);
                shape.addCircle(17, 11, 3, Path.Direction.CW);
                shape.moveTo(20, 11);
                shape.quadTo(20, 16, 15, 19);
                yield "标点";
            }
            case "theme" -> {
                shape.moveTo(8, 3);
                shape.cubicTo(9, 7.5f, 15, 7.5f, 16, 3);
                shape.lineTo(22.5f, 6.5f);
                shape.lineTo(20, 12);
                shape.lineTo(17.5f, 10.7f);
                shape.lineTo(17.5f, 21);
                shape.lineTo(6.5f, 21);
                shape.lineTo(6.5f, 10.7f);
                shape.lineTo(4, 12);
                shape.lineTo(1.5f, 6.5f);
                shape.close();
                yield "键盘皮肤";
            }
            case "emoji" -> {
                shape.addCircle(12, 12, 9.5f, Path.Direction.CW);
                line(8.5f, 9, 8.5f, 10);
                line(15.5f, 9, 15.5f, 10);
                shape.moveTo(7.8f, 14);
                shape.cubicTo(9.6f, 17.6f, 14.4f, 17.6f, 16.2f, 14);
                yield "表情";
            }
            case "nine" -> {
                for (int x = 3; x <= 17; x += 7) {
                    for (int y = 3; y <= 17; y += 7) {
                        roundedRect(x, y, x + 4, y + 4, 1);
                    }
                }
                yield "九键";
            }
            case "keyboard" -> {
                roundedRect(1.5f, 4.5f, 22.5f, 19.5f, 2.7f);
                for (int i = 0; i < 5; i++) {
                    float x = 5 + i * 3.5f;
                    line(x, 8.5f, x + 0.1f, 8.5f);
                    line(x, 12, x + 0.1f, 12);
                }
                line(8, 15.6f, 16, 15.6f);
                yield "键盘选择";
            }
            case "edit" -> {
                line(3, 21, 4, 16, 17.5f, 2.5f, 21.5f, 6.5f, 8, 20);
                shape.close();
                line(14.5f, 5.5f, 18.5f, 9.5f);
                line(13, 21, 21, 21);
                yield "文本编辑";
            }
            case "down" -> {
                line(5, 9, 12, 16, 19, 9);
                yield "展开";
            }
            case "up" -> {
                line(5, 15, 12, 8, 19, 15);
                yield "收起";
            }
            case "back" -> {
                line(10.5f, 4.5f, 3, 12, 10.5f, 19.5f);
                line(3, 12, 21, 12);
                yield "返回";
            }
            case "backspace" -> {
                line(2, 12, 8, 4, 19.5f, 4);
                shape.quadTo(22, 4, 22, 6.5f);
                shape.lineTo(22, 17.5f);
                shape.quadTo(22, 20, 19.5f, 20);
                shape.lineTo(8, 20);
                shape.close();
                line(11.5f, 9, 17.5f, 15);
                line(17.5f, 9, 11.5f, 15);
                yield "退格";
            }
            case "separator" -> {
                glyph = "分词";
                yield glyph;
            }
            case "shift", "caps" -> {
                boolean caps = name.equals("caps");
                float bottom = caps ? 17 : 20.5f;
                line(12, 3, 22, 12, 16.5f, 12, 16.5f, bottom, 7.5f, bottom, 7.5f, 12, 2, 12);
                shape.close();
                if (caps) line(7.5f, 21, 16.5f, 21);
                yield caps ? "大写锁定" : "切换大小写";
            }
            case "space" -> {
                line(2, 9, 2, 15, 22, 15, 22, 9);
                yield "空格，滑动移动光标";
            }
            case "cursor-horizontal", "cursor-vertical" -> {
                boolean vertical = name.equals("cursor-vertical");
                if (vertical) {
                    line(7, 7, 12, 2, 17, 7);
                    line(12, 2, 12, 22);
                    line(7, 17, 12, 22, 17, 17);
                } else {
                    line(7, 7, 2, 12, 7, 17);
                    line(2, 12, 22, 12);
                    line(17, 7, 22, 12, 17, 17);
                }
                yield vertical ? "上下移动光标" : "左右移动光标";
            }
            case "settings" -> {
                for (int i = 0; i < 8; i++) {
                    // Four points form one tooth, with an inset between teeth.
                    for (int j = 0; j < 4; j++) {
                        double angle = Math.toRadians(i * 45 - 15 + j * 10);
                        float radius = (j == 0 || j == 3) ? 8 : 10.2f;
                        float x = 12 + radius * (float) Math.cos(angle);
                        float y = 12 + radius * (float) Math.sin(angle);
                        if (i == 0 && j == 0) shape.moveTo(x, y);
                        else shape.lineTo(x, y);
                    }
                }
                shape.close();
                shape.addCircle(12, 12, 3.2f, Path.Direction.CW);
                yield "设置";
            }
            default -> throw new IllegalArgumentException("Unknown keyboard icon: " + name);
        };
    }

    private void roundedRect(float left, float top, float right, float bottom, float radius) {
        shape.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW);
    }

    private void line(float... coordinates) {
        shape.moveTo(coordinates[0], coordinates[1]);
        for (int i = 2; i < coordinates.length; i += 2) shape.lineTo(coordinates[i], coordinates[i + 1]);
    }
}
