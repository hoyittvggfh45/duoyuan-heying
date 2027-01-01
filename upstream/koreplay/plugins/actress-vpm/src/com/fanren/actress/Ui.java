package com.fanren.actress;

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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import com.fongmi.vodplus.module.PageHost;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 代码建 View 的版式基础件（无资源文件）：深色底、粉色
 * 强调（逼近现行 Dart 版演员库），网格封面卡/女优卡/
 * 行列表/页签条/搜索框。封面异步加载走 PageHost.image
 * （宿主防串图），插件不自带图片管线。
 */
final class Ui {

    private Ui() {
    }

    static final int BG = 0xFF141118;
    static final int SURFACE = 0xFF211C28;
    static final int SURFACE2 = 0xFF2B2436;
    static final int TEXT = 0xFFF2EDF5;
    static final int MUTED = 0xFFA79FB3;
    static final int ACCENT = 0xFFE75480;
    static final int ACCENT2 = 0xFF8E6CC8;
    static final int LINE = 0xFF352D42;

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
        if (action != null) b.setOnClickListener(v -> action.run());
        return b;
    }

    /**
     * 海报墙主播放键：海报中央大圆键（半透明深底+粉圈+白三角），
     * 整张海报可点。cover 为空也出占位海报，保证主入口常驻。
     */
    static View posterPlay(Context c, String cover,
            PageHost host, int heightDp, Runnable action) {
        FrameLayout frame = new FrameLayout(c);
        frame.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(c, heightDp)));
        frame.setBackground(round(SURFACE2, 0, c));
        if (cover != null && !cover.isEmpty()) {
            ImageView image = new ImageView(c);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            host.image(cover, image);
            frame.addView(image);
        }
        TextView play = text(c, "▶", 34, Color.WHITE, true);
        play.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xB3141118);
        circle.setStroke(dp(c, 3), ACCENT);
        play.setBackground(circle);
        int size = dp(c, 76);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(size, size);
        pp.gravity = Gravity.CENTER;
        play.setLayoutParams(pp);
        play.setContentDescription("播放");
        frame.addView(play);
        if (action != null) {
            frame.setOnClickListener(v -> action.run());
            play.setOnClickListener(v -> action.run());
        }
        return frame;
    }

    /** 头像右下播放徽标（女优详情点播其作品）。 */
    static View avatarPlay(Context c, String avatar, PageHost host,
            int sizeDp, Runnable action) {
        FrameLayout frame = new FrameLayout(c);
        int size = dp(c, sizeDp);
        frame.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        ImageView image = new ImageView(c);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(round(SURFACE2, 36, c));
        image.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        if (avatar != null && !avatar.isEmpty()) {
            host.image(avatar, image);
        }
        frame.addView(image);
        TextView badge = text(c, "▶", 13, Color.WHITE, true);
        badge.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(ACCENT);
        badge.setBackground(circle);
        int badgeSize = dp(c, 26);
        FrameLayout.LayoutParams bp =
                new FrameLayout.LayoutParams(badgeSize, badgeSize);
        bp.gravity = Gravity.BOTTOM | Gravity.END;
        badge.setLayoutParams(bp);
        badge.setContentDescription("播放其作品");
        frame.addView(badge);
        if (action != null) {
            frame.setOnClickListener(v -> action.run());
        }
        return frame;
    }

    /** 横滑页签条：titles/current/onSelect，选中粉底。 */
    static View tabs(Context c, List<String> titles, int current,
            Consumer<Integer> onSelect) {
        LinearLayout row = row(c);
        row.setPadding(dp(c, 8), dp(c, 6), dp(c, 8), dp(c, 6));
        for (int i = 0; i < titles.size(); i++) {
            final int index = i;
            TextView chip = text(c, titles.get(i), 14,
                    i == current ? Color.WHITE : MUTED, i == current);
            chip.setBackground(round(
                    i == current ? ACCENT : SURFACE, 16, c));
            chip.setPadding(dp(c, 14), dp(c, 7), dp(c, 14), dp(c, 7));
            LinearLayout.LayoutParams p =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            p.setMargins(dp(c, 4), 0, dp(c, 4), 0);
            chip.setLayoutParams(p);
            chip.setOnClickListener(v -> onSelect.accept(index));
            row.addView(chip);
        }
        android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(c);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(row);
        return scroll;
    }

    /**
     * 下钻页页内返回条：当前页签内逐级回退上一层（宿主页栈弹栈；
     * 独立页打开时 host.back 关本页），不跳页、底栏常驻。
     */
    static View backBar(Context c, Runnable action) {
        LinearLayout bar = row(c);
        bar.setPadding(dp(c, 8), dp(c, 6), dp(c, 8), dp(c, 2));
        TextView back = text(c, "‹ 返回", 15, TEXT, true);
        back.setBackground(round(SURFACE, 10, c));
        back.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        back.setContentDescription("返回上一层");
        if (action != null) {
            back.setOnClickListener(v -> action.run());
        }
        bar.addView(back);
        return bar;
    }

    /** 分区标题行：左标题、右小字入口（剧照「全部 N >」同款）。 */
    static View sectionHeader(Context c, String title,
            String right, Runnable action) {
        LinearLayout row = row(c);
        row.setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 8));
        TextView t = text(c, title, 16, TEXT, true);
        row.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (right != null && !right.isEmpty()) {
            TextView r = text(c, right, 13, MUTED, false);
            r.setPadding(dp(c, 8), dp(c, 2), 0, dp(c, 2));
            if (action != null) {
                r.setOnClickListener(v -> action.run());
            }
            row.addView(r);
        }
        return row;
    }

    /** 胶囊标签（相关分类）：点按进标签列表。 */
    static TextView chip(Context c, String label, Runnable action) {
        TextView chip = text(c, label, 13, TEXT, false);
        chip.setBackground(round(SURFACE2, 16, c));
        chip.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        chip.setMaxLines(1);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        if (action != null) chip.setOnClickListener(v -> action.run());
        return chip;
    }

    /** 自动换行容器（鸿蒙视界相关分类 Wrap 同款排法）。 */
    static final class FlowLayout extends ViewGroup {
        FlowLayout(Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int x = getPaddingLeft();
            int y = getPaddingTop();
            int rowHeight = 0;
            int gap = dp(getContext(), 6);
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                measureChild(child, widthSpec, heightSpec);
                int w = child.getMeasuredWidth();
                int h = child.getMeasuredHeight();
                if (x + w > width - getPaddingRight()
                        && x > getPaddingLeft()) {
                    x = getPaddingLeft();
                    y += rowHeight + gap;
                    rowHeight = 0;
                }
                x += w + gap;
                rowHeight = Math.max(rowHeight, h);
            }
            setMeasuredDimension(width,
                    y + rowHeight + getPaddingBottom());
        }

        @Override
        protected void onLayout(boolean changed, int l, int t,
                int r, int b) {
            int x = getPaddingLeft();
            int y = getPaddingTop();
            int rowHeight = 0;
            int gap = dp(getContext(), 6);
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                int w = child.getMeasuredWidth();
                int h = child.getMeasuredHeight();
                if (x + w > r - l - getPaddingRight()
                        && x > getPaddingLeft()) {
                    x = getPaddingLeft();
                    y += rowHeight + gap;
                    rowHeight = 0;
                }
                child.layout(x, y, x + w, y + h);
                x += w + gap;
                rowHeight = Math.max(rowHeight, h);
            }
        }
    }

    /**
     * 演员照片卡（鸿蒙视界详情演员区同款）：白卡 92 宽、内边距
     * 4、照片 84x84、名字 13sp 深字居中；无头像出首字占位。
     */
    static View castCard(Context c, String name, String avatar,
            PageHost host, Runnable action) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(round(0xFFFFFFFF, 10, c));
        card.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 6));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                dp(c, 92), ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(c, 5), 0, dp(c, 5), 0);
        card.setLayoutParams(p);
        FrameLayout photo = new FrameLayout(c);
        photo.setLayoutParams(new LinearLayout.LayoutParams(
                dp(c, 84), dp(c, 84)));
        photo.setBackground(round(0xFFF1F1F3, 6, c));
        if (avatar != null && !avatar.isEmpty()) {
            ImageView image = new ImageView(c);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            host.image(avatar, image);
            photo.addView(image);
        } else {
            TextView initial = text(c,
                    name == null || name.isEmpty() ? "?"
                            : name.substring(0, 1),
                    26, 0xFF8E8E93, true);
            initial.setGravity(Gravity.CENTER);
            initial.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            photo.addView(initial);
        }
        card.addView(photo);
        TextView label = text(c, name, 13, 0xFF191919, true);
        label.setMaxLines(1);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, dp(c, 4), 0, 0);
        card.addView(label);
        if (action != null) card.setOnClickListener(v -> action.run());
        return card;
    }

    /** 信息卡一行：左标签定宽 72、右值（番号行可点复制）。 */
    static View infoRow(Context c, String label, String value,
            Runnable action) {
        LinearLayout row = row(c);
        row.setPadding(0, dp(c, 5), 0, dp(c, 5));
        TextView name = text(c, label + "：", 13, MUTED, false);
        name.setLayoutParams(new LinearLayout.LayoutParams(
                dp(c, 72), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(name);
        TextView val = text(c, value, 13, TEXT, false);
        if (action != null) {
            val.setPaintFlags(val.getPaintFlags()
                    | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
            val.setOnClickListener(v -> action.run());
        }
        row.addView(val, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    static EditText searchBox(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(15);
        e.setSingleLine(true);
        e.setBackground(round(SURFACE, 12, c));
        e.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        e.setLayoutParams(p);
        return e;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        p.setMargins(dp(c, 16), dp(c, 6), dp(c, 16), dp(c, 6));
        v.setLayoutParams(p);
        return v;
    }

    /** 一行可点条目（左标题右副文）。 */
    static View listRow(Context c, String title, String sub,
            Runnable action) {
        LinearLayout row = row(c);
        row.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        row.setBackground(round(SURFACE, 10, c));
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(c, title, 15, TEXT, false);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = text(c, sub, 12, MUTED, false);
            s.setMaxLines(2);
            s.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(s);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView arrow = text(c, "›", 20, MUTED, false);
        row.addView(arrow);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(c, 12), dp(c, 4), dp(c, 12), dp(c, 4));
        row.setLayoutParams(p);
        if (action != null) row.setOnClickListener(v -> action.run());
        return row;
    }

    static View empty(Context c, String message, String buttonLabel,
            Runnable action) {
        LinearLayout col = column(c);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(c, 24), dp(c, 24), dp(c, 24), dp(c, 24));
        TextView t = text(c, message, 15, MUTED, false);
        t.setGravity(Gravity.CENTER);
        col.addView(t);
        if (buttonLabel != null && action != null) {
            col.addView(button(c, buttonLabel, true, action));
        }
        return col;
    }

    static View loading(Context c, String message) {
        LinearLayout col = column(c);
        col.setGravity(Gravity.CENTER);
        android.widget.ProgressBar bar =
                new android.widget.ProgressBar(c);
        col.addView(bar);
        TextView t = text(c, message, 14, MUTED, false);
        t.setPadding(0, dp(c, 12), 0, 0);
        col.addView(t);
        return col;
    }

    // ---------- 作品网格 ----------

    interface WorkClick {
        void onWork(Db.Work work);
    }

    static final class WorkAdapter extends BaseAdapter {
        final PageHost host;
        final List<Db.Work> items = new ArrayList<>();
        final WorkClick click;
        boolean showActress = true;

        WorkAdapter(PageHost host, WorkClick click) {
            this.host = host;
            this.click = click;
        }

        void setItems(List<Db.Work> works) {
            items.clear();
            items.addAll(works);
            notifyDataSetChanged();
        }

        void addItems(List<Db.Work> works) {
            items.addAll(works);
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int i) {
            return items.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            Context c = parent.getContext();
            LinearLayout card;
            ImageView cover;
            TextView title;
            TextView sub;
            if (convert instanceof LinearLayout) {
                card = (LinearLayout) convert;
                cover = (ImageView) card.getChildAt(0);
                title = (TextView) card.getChildAt(1);
                sub = (TextView) card.getChildAt(2);
            } else {
                card = new LinearLayout(c);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 8));
                cover = new ImageView(c);
                cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                cover.setBackground(round(SURFACE2, 8, c));
                int width = parent.getWidth() > 0
                        ? parent.getWidth() / 3 : dp(c, 120);
                cover.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (int) (width * 0.72f)));
                card.addView(cover);
                title = text(c, "", 12, TEXT, false);
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                title.setPadding(0, dp(c, 4), 0, 0);
                card.addView(title);
                sub = text(c, "", 11, ACCENT, false);
                sub.setMaxLines(1);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                card.addView(sub);
            }
            Db.Work w = items.get(i);
            cover.setImageDrawable(null);
            if (w.pic != null && !w.pic.isEmpty()) {
                host.image(w.pic, cover);
            }
            title.setText(w.title);
            StringBuilder sb = new StringBuilder(w.code());
            if (showActress && !w.actress.isEmpty()) {
                sb.append(" · ").append(w.actress);
            }
            if (!w.source.isEmpty()) {
                sb.append(" · ").append(w.source);
            }
            sub.setText(sb.toString());
            card.setOnClickListener(v -> {
                if (click != null) click.onWork(w);
            });
            return card;
        }
    }

    static GridView workGrid(Context c, WorkAdapter adapter) {
        GridView grid = new GridView(c);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(c, 4));
        grid.setVerticalSpacing(dp(c, 4));
        grid.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), dp(c, 16));
        grid.setBackgroundColor(BG);
        grid.setAdapter(adapter);
        return grid;
    }

    // ---------- 女优网格 ----------

    interface ActressClick {
        void onActress(Db.Actress actress);
    }

    static final class ActressAdapter extends BaseAdapter {
        final PageHost host;
        final List<Db.Actress> items = new ArrayList<>();
        final ActressClick click;

        ActressAdapter(PageHost host, ActressClick click) {
            this.host = host;
            this.click = click;
        }

        void setItems(List<Db.Actress> list) {
            items.clear();
            items.addAll(list);
            notifyDataSetChanged();
        }

        void addItems(List<Db.Actress> list) {
            items.addAll(list);
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int i) {
            return items.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            Context c = parent.getContext();
            LinearLayout card;
            ImageView avatar;
            TextView name;
            TextView sub;
            if (convert instanceof LinearLayout) {
                card = (LinearLayout) convert;
                avatar = (ImageView) card.getChildAt(0);
                name = (TextView) card.getChildAt(1);
                sub = (TextView) card.getChildAt(2);
            } else {
                card = new LinearLayout(c);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setGravity(Gravity.CENTER_HORIZONTAL);
                card.setPadding(dp(c, 4), dp(c, 6), dp(c, 4), dp(c, 8));
                avatar = new ImageView(c);
                avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
                avatar.setBackground(round(SURFACE2, 40, c));
                int size = dp(c, 76);
                avatar.setLayoutParams(
                        new LinearLayout.LayoutParams(size, size));
                card.addView(avatar);
                name = text(c, "", 13, TEXT, true);
                name.setMaxLines(1);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setGravity(Gravity.CENTER);
                name.setPadding(0, dp(c, 6), 0, 0);
                card.addView(name);
                sub = text(c, "", 11, MUTED, false);
                sub.setMaxLines(1);
                sub.setGravity(Gravity.CENTER);
                card.addView(sub);
            }
            Db.Actress a = items.get(i);
            avatar.setImageDrawable(null);
            if (a.avatar != null && !a.avatar.isEmpty()) {
                host.image(a.avatar, avatar);
            }
            name.setText(a.name);
            sub.setText(a.worksCount + " 部");
            card.setOnClickListener(v -> {
                if (click != null) click.onActress(a);
            });
            return card;
        }
    }

    static GridView actressGrid(Context c, ActressAdapter adapter) {
        GridView grid = new GridView(c);
        grid.setNumColumns(4);
        grid.setHorizontalSpacing(dp(c, 4));
        grid.setVerticalSpacing(dp(c, 4));
        grid.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), dp(c, 16));
        grid.setBackgroundColor(BG);
        grid.setAdapter(adapter);
        return grid;
    }

    /** 网格触底加载更多（防抖：同一页只触发一次由调用方管）。 */
    static void onGridBottom(GridView grid, Runnable loadMore) {
        grid.setOnScrollListener(
                new android.widget.AbsListView.OnScrollListener() {
                    @Override
                    public void onScrollStateChanged(
                            android.widget.AbsListView view, int state) {
                    }

                    @Override
                    public void onScroll(
                            android.widget.AbsListView view,
                            int first, int visible, int total) {
                        if (total > 0
                                && first + visible >= total - 6) {
                            loadMore.run();
                        }
                    }
                });
    }

    static ListView list(Context c) {
        ListView list = new ListView(c);
        list.setBackgroundColor(BG);
        list.setDivider(null);
        list.setPadding(0, dp(c, 4), 0, dp(c, 16));
        return list;
    }

    static String fmtCount(long n) {
        if (n >= 10000) {
            return String.format("%.1f万", n / 10000.0);
        }
        return String.valueOf(n);
    }

    static String fmtBytes(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format("%.2f GB", bytes / 1073741824.0);
        }
        if (bytes >= 1024L * 1024) {
            return String.format("%.1f MB", bytes / 1048576.0);
        }
        if (bytes >= 1024) {
            return String.format("%.1f KB", bytes / 1024.0);
        }
        return bytes + " B";
    }
}
