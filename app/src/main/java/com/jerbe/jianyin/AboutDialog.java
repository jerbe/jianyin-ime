package com.jerbe.jianyin;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.IBinder;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class AboutDialog extends Dialog {
    private final SettingsViews ui = new SettingsViews(getContext());
    private final JianYinPreferences.Palette colors;
    private final int padding;

    public AboutDialog(Context context) {
        super(context, android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        colors = JianYinPreferences.palette(context);
        Configuration screen = context.getResources().getConfiguration();
        int width = Math.min(520, screen.screenWidthDp - 24);
        int height = Math.min(760, screen.screenHeightDp - (screen.screenHeightDp < 400 ? 16 : 56));
        padding = ui.dp(width < 300 ? 12 : 18);
        setTitle(R.string.about);
        setCanceledOnTouchOutside(true);

        LinearLayout panel = ui.column();
        panel.setBackground(ui.rounded(colors.key, 20));
        panel.setClipToOutline(true);
        panel.addView(header(), new LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(getContext());
        scroll.setId(R.id.about_scroll);
        panel.addView(scroll, new LayoutParams(-1, 0, 1));
        LinearLayout content = ui.column();
        content.setPadding(padding, ui.dp(8), padding, ui.dp(24));
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));

        TextView purpose = ui.text(context.getString(R.string.about_purpose), 15, colors.accent, true);
        purpose.setLineSpacing(ui.dp(2), 1);
        content.addView(purpose, ui.below(0));
        addParagraph(content, R.string.about_local_data);
        addHeading(content, R.string.repository, 18);
        TextView link = ui.text(context.getString(R.string.repository_url), 14, colors.accent, false);
        link.setTextIsSelectable(true);
        link.setMinHeight(ui.dp(48));
        link.setGravity(Gravity.CENTER_VERTICAL);
        link.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
        link.setBackground(ui.ripple(ui.rounded(colors.surface, 10), colors));
        link.setOnClickListener(view -> openRepository());
        content.addView(link, ui.below(8));

        addHeading(content, R.string.about_privacy_title, 20);
        addParagraph(content, R.string.about_privacy_intro);
        addParagraph(content, R.string.about_privacy_risks);
        addHeading(content, R.string.advantages, 20);
        for (String advantage : context.getResources().getStringArray(R.array.advantage_list)) {
            LinearLayout item = new LinearLayout(getContext());
            TextView bullet = ui.text("•", 15, colors.accent, true);
            bullet.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(bullet, new LayoutParams(ui.dp(16), -2));
            item.addView(ui.text(advantage, 14, colors.text, false), ui.weighted());
            content.addView(item, ui.below(8));
        }
        addHeading(content, R.string.donate, 20);
        content.addView(ui.text(context.getString(R.string.donate_hint), 14, colors.muted, false), ui.below(6));
        LinearLayout codes = ui.column();
        boolean sideBySide = width >= 440 || (width >= 360 && width > height);
        if (sideBySide) codes.setOrientation(LinearLayout.HORIZONTAL);
        codes.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        int maxWidth = sideBySide ? (ui.dp(width - 12) - padding * 2) / 2 : ui.dp(264);
        int maxHeight = ui.dp(Math.max(144, height - 100));
        addCode(codes, R.drawable.zfb, R.string.donate_alipay, maxWidth, maxHeight);
        addCode(codes, R.drawable.wx, R.string.donate_wechat, maxWidth, maxHeight);
        content.addView(codes, ui.below(14));

        setContentView(panel);
        Window window = getWindow();
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setLayout(ui.dp(width), ui.dp(height));
        window.setDimAmount(0.46f);
    }

    public void showOnKeyboard(IBinder token) {
        if (token == null) return;
        Window window = getWindow();
        WindowManager.LayoutParams params = window.getAttributes();
        params.token = token;
        params.type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG;
        params.flags |= WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        window.setAttributes(params);
        show();
    }

    private LinearLayout header() {
        LinearLayout row = ui.row();
        row.setPadding(padding, ui.dp(10), padding, ui.dp(10));
        ImageView icon = new ImageView(getContext());
        icon.setImageResource(R.drawable.ic_jianyin);
        row.addView(icon, new LayoutParams(ui.dp(34), ui.dp(34)));
        LinearLayout identity = ui.column();
        identity.setPaddingRelative(ui.dp(10), 0, ui.dp(4), 0);
        identity.addView(ui.text(getContext().getString(R.string.app_name), 18, colors.text, true));
        identity.addView(ui.text(getContext().getString(R.string.app_version), 13, colors.muted, false));
        row.addView(identity, ui.weighted());
        TextView close = ui.text(getContext().getString(R.string.close), 15, colors.accent, true);
        close.setGravity(Gravity.CENTER);
        close.setMinWidth(ui.dp(48));
        close.setMinHeight(ui.dp(48));
        close.setBackground(ui.ripple(ui.rounded(colors.key, 10), colors));
        close.setOnClickListener(view -> dismiss());
        row.addView(close);
        return row;
    }

    private void addHeading(LinearLayout content, int title, int margin) {
        TextView heading = ui.text(getContext().getString(title), 16, colors.text, true);
        heading.setAccessibilityHeading(true);
        content.addView(heading, ui.below(margin));
    }

    private void addParagraph(LinearLayout content, int resource) {
        TextView paragraph = ui.text(getContext().getString(resource), 14, colors.text, false);
        paragraph.setLineSpacing(ui.dp(2), 1);
        content.addView(paragraph, ui.below(8));
    }

    private void addCode(LinearLayout parent, int drawable, int description, int maxWidth, int maxHeight) {
        ImageView image = new ImageView(getContext());
        image.setContentDescription(getContext().getString(description));
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setMaxWidth(maxWidth);
        image.setMaxHeight(maxHeight);
        image.setImageResource(drawable);
        LayoutParams params = new LayoutParams(-2, -2);
        if (parent.getChildCount() > 0) {
            if (parent.getOrientation() == LinearLayout.HORIZONTAL) params.setMarginStart(ui.dp(12));
            else params.topMargin = ui.dp(16);
        }
        parent.addView(image, params);
    }

    private void openRepository() {
        Uri url = Uri.parse(getContext().getString(R.string.repository_url));
        try {
            getContext().startActivity(new Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(getContext(), R.string.no_browser, Toast.LENGTH_LONG).show();
        }
    }
}
