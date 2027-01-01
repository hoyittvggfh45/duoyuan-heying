package com.fanren.core;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.fongmi.vodplus.module.PageHost;

import java.util.List;

/** 代码建 View 基础件：深色底、封面网格、分类条、按钮。 */
final class Ui {

    private Ui() {
    }

    static final int BG = 0xFF12141A;
    static final int SURFACE = 0xFF1D2029;
    static final int SURFACE2 = 0xFF282C38;
    static final int TEXT = 0xFFF0F2F7;
    static final int MUTED = 0xFF9AA1B5;
    static final int ACCENT = 0xFF4C8DFF;
    static final int LINE = 0xFF313645;

    static int dp(Context c, int v) {
        return Math.round(v * c.getResources()
                .getDisplayMetrics().density);
    }

    static GradientDrawable round(int color, float radiusDp,
            Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, Math.round(radiusDp)));
        return d;
    }

    static TextView text(Context c, String s, float sizeSp,
            int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s == null ? "" : s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView title(Context c, String s) {
        TextView t = text(c, s, 20, TEXT, true);
        t.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 4));
        return t;
    }

    static TextView section(Context c, String s) {
        TextView t = text(c, s, 16, TEXT, true);
        t.setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 8));
        return t;
    }

    static TextView caption(Context c, String s) {
        TextView t = text(c, s, 12, MUTED, false);
        t.setPadding(dp(c, 16), dp(c, 2), dp(c, 16), dp(c, 8));
        return t;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(BG);
        l.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static ScrollView scroll(Context c, View child) {
        ScrollView s = new ScrollView(c);
        s.setBackgroundColor(BG);
        s.setFillViewport(true);
        s.addView(child, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return s;
    }

    static Button button(Context c, String label, boolean primary,
            Runnable action) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(primary ? Color.WHITE : TEXT);
        b.setBackground(round(primary ? ACCENT : SURFACE2, 10, c));
        b.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
        b.setLayoutParams(p);
        if (action != null) {
            b.setOnClickListener(v -> action.run());
        }
        return b;
    }

    static Button chip(Context c, String label, boolean selected,
            Runnable action) {
        Button b = button(c, label, selected, action);
        b.setTextSize(13);
        return b;
    }

    static View chipBar(Context c, List<String> labels,
            int selected, java.util.function.IntConsumer onPick) {
        LinearLayout bar = row(c);
        bar.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), dp(c, 4));
        for (int i = 0; i < labels.size(); i++) {
            final int index = i;
            bar.addView(chip(c, labels.get(i), i == selected,
                    () -> onPick.accept(index)));
        }
        HorizontalScrollView scroll = new HorizontalScrollView(c);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(bar);
        return scroll;
    }

    static EditText searchBox(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setBackground(round(SURFACE, 10, c));
        e.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.setMargins(dp(c, 12), dp(c, 8), dp(c, 4), dp(c, 8));
        e.setLayoutParams(p);
        return e;
    }

    static View loading(Context c, String message) {
        LinearLayout col = column(c);
        col.setGravity(Gravity.CENTER);
        col.addView(text(c, message, 15, MUTED, false));
        return col;
    }

    static View empty(Context c, String message, String actionLabel,
            Runnable action) {
        LinearLayout col = column(c);
        col.setGravity(Gravity.CENTER);
        TextView t = text(c, message, 15, MUTED, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 24), dp(c, 12), dp(c, 24), dp(c, 12));
        col.addView(t);
        if (actionLabel != null && action != null) {
            col.addView(button(c, actionLabel, true, action));
        }
        return col;
    }

    /** 封面卡数据。 */
    static final class Card {
        String id = "";
        String title = "";
        String cover = "";
        String remark = "";
    }

    interface CardClick {
        void onClick(Card card);
    }

    /** 三列封面网格；coverLoader 为空走宿主 image。 */
    static GridView cardGrid(Context c, PageHost host,
            List<Card> cards, CardClick click,
            java.util.function.BiConsumer<Card, ImageView>
                    coverLoader) {
        GridView grid = new GridView(c);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(c, 10));
        grid.setVerticalSpacing(dp(c, 14));
        grid.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 16));
        grid.setBackgroundColor(BG);
        grid.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return cards.size();
            }

            @Override
            public Object getItem(int i) {
                return cards.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View convert,
                    ViewGroup parent) {
                Card card = cards.get(i);
                LinearLayout cell = new LinearLayout(c);
                cell.setOrientation(LinearLayout.VERTICAL);
                FrameLayout frame = new FrameLayout(c);
                int width = (c.getResources().getDisplayMetrics()
                        .widthPixels - dp(c, 44)) / 3;
                frame.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.round(width * 1.35f)));
                frame.setBackground(round(SURFACE2, 8, c));
                ImageView image = new ImageView(c);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                if (coverLoader != null) {
                    coverLoader.accept(card, image);
                } else if (!card.cover.isEmpty()) {
                    host.image(card.cover, image);
                }
                frame.addView(image);
                if (!card.remark.isEmpty()) {
                    TextView badge = text(c, card.remark, 10,
                            Color.WHITE, false);
                    badge.setBackground(round(0xB312141A, 6, c));
                    badge.setPadding(dp(c, 6), dp(c, 2),
                            dp(c, 6), dp(c, 2));
                    badge.setMaxLines(1);
                    badge.setEllipsize(TextUtils.TruncateAt.END);
                    FrameLayout.LayoutParams bp =
                            new FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams
                                            .WRAP_CONTENT,
                                    ViewGroup.LayoutParams
                                            .WRAP_CONTENT);
                    bp.gravity = Gravity.BOTTOM | Gravity.START;
                    bp.setMargins(dp(c, 4), 0, dp(c, 4), dp(c, 4));
                    badge.setLayoutParams(bp);
                    frame.addView(badge);
                }
                cell.addView(frame);
                TextView name = text(c, card.title, 13, TEXT, false);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setPadding(dp(c, 2), dp(c, 6), dp(c, 2), 0);
                cell.addView(name);
                cell.setOnClickListener(v -> click.onClick(card));
                return cell;
            }
        });
        return grid;
    }

    /** 详情海报区（整宽，中央播放键可选）。 */
    static FrameLayout posterBox(Context c, int heightDp) {
        FrameLayout frame = new FrameLayout(c);
        frame.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(c, heightDp)));
        frame.setBackgroundColor(Color.BLACK);
        return frame;
    }

    static void fillPoster(Context c, PageHost host,
            FrameLayout box, String cover, boolean playBadge,
            Runnable action,
            java.util.function.BiConsumer<String, ImageView>
                    coverLoader) {
        box.removeAllViews();
        if (cover != null && !cover.isEmpty()) {
            ImageView image = new ImageView(c);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            if (coverLoader != null) {
                coverLoader.accept(cover, image);
            } else {
                host.image(cover, image);
            }
            box.addView(image);
        }
        if (playBadge) {
            TextView play = text(c, "▶", 32, Color.WHITE, true);
            play.setGravity(Gravity.CENTER);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(0xB312141A);
            circle.setStroke(dp(c, 3), ACCENT);
            play.setBackground(circle);
            int size = dp(c, 72);
            FrameLayout.LayoutParams pp =
                    new FrameLayout.LayoutParams(size, size);
            pp.gravity = Gravity.CENTER;
            play.setLayoutParams(pp);
            play.setContentDescription("播放");
            box.addView(play);
        }
        if (action != null) {
            box.setOnClickListener(v -> action.run());
        }
    }
}
