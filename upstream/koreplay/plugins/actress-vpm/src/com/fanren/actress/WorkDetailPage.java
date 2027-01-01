package com.fanren.actress;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.fongmi.vodplus.module.player.InlinePlayer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 作品详情（与鸿蒙视界播放详情页对齐，2027-01-01 用户令）：
 * 版式顺序照鸿蒙视界 DetailScreen 手机版——16:9 海报墙
 * （背景封面+渐变+左下小海报/标题+中央大播放键）即播放区、
 * 概览行（小海报+标题+来源/番号/分类）、演员照片卡行
 * （导演在标题行右侧）、相关分类胶囊、信息卡（番号可点
 * 复制/发行日期/长度/制作商/系列，评分真值才出缎带）、
 * 剧照（标题+全部 N 横滑、点全部进两列网格页）、播放线路
 * 来源行（只显来源名不显链接、当前线路高亮、死线标注）、
 * 磁力链接、简介（3 行展开/收起）、相关推荐网格。
 * 补不到的字段整行/整区隐藏，不编造。
 *
 * 播放照鸿蒙视界演员库口径：进详情有线路自动页内起播
 * （autoPlayOnOpen），海报区固定在滚动区之上不随内容滑走，
 * 点海报/点线路行页内播/切线，不跳播放器页、不关插件页、
 * 底栏常驻（宿主内嵌页栈）。宿主 VpmInlinePlayerView 只
 * 反射实例化一次，之后强转 InlinePlayer 契约接口编译期
 * 调用（勿回逐方法反射，R8 裁剪教训）；线路带 headers
 * （MissAV surrit 补 Referer、whos 补 Referer、UA 必带），
 * 失败宿主自动换下一条并经事件明示，全部失败明示+记死线
 * +自动补链一轮。返回：全屏先退全屏留在详情，非全屏停播
 * 后逐级回退上一层。磁力在 Koreplay 无边下边播引擎，
 * 详情保留磁力行、点按复制原文并明示。收藏作品/历史
 * 落插件账本（卸载保留）。进详情计 browse、起播计 play。
 * 无可播线路自动补链写回覆盖层，补到自动起播。
 */
final class WorkDetailPage extends Pages.BasePage {

    private final String vodId;
    private final String dbPath;
    private Db.Work work;
    private Db db;
    private List<Db.Line> lines = new ArrayList<>();
    private List<Db.Line> magnets = new ArrayList<>();
    private List<Db.Actress> actresses = new ArrayList<>();
    private List<String> tags = new ArrayList<>();
    private List<Db.Work> related = new ArrayList<>();
    private JSONObject meta = new JSONObject();
    private boolean filling;
    private boolean autoPlayed;
    private boolean autoFillTried;
    private boolean descExpanded;
    private boolean favedWork;
    private Button favButton;
    private long resumePositionMs;
    /** 页内播放器视图（宿主 VpmInlinePlayerView 实例），render 重建时复用不中断播放。 */
    private View inlinePlayerView;
    /** 同一实例的契约接口面，编译期调用不再逐方法反射。 */
    private InlinePlayer inlinePlayer;
    /** 宿主契约不全（旧版）标记，提示升级且不再反复试。 */
    private boolean inlineUnsupported;
    private FrameLayout posterBox;
    private int currentLine = -1;
    /** 用户点选的起播线路；事件回来下标不同即死线自动换线。 */
    private int expectedLine = -1;

    WorkDetailPage(String vodId, String dbPath) {
        this.vodId = vodId;
        this.dbPath = dbPath == null ? "" : dbPath;
    }

    @Override
    void build() {
        gated(() -> {
            loading("正在加载作品详情…");
            Pages.bg(() -> {
                Db.Library lib = Db.library(false);
                Db.Work found = lib.findWork(vodId, dbPath);
                Db owner = found == null ? lib.main : lib.dbOf(found);
                List<Db.Line> dbLines = found == null || owner == null
                        ? new ArrayList<>() : owner.linesOf(found.vodId);
                List<Db.Actress> acts = found == null
                        || owner == null ? new ArrayList<>()
                        : owner.actressesOf(found.vodId);
                List<String> tagList = found == null || owner == null
                        ? new ArrayList<>() : owner.tagsOf(found.vodId);
                List<Db.Work> rel = found == null || owner == null
                        ? new ArrayList<>() : owner.related(found, 18);
                return new Object[]{lib, found, owner, dbLines,
                        acts, tagList, rel};
            }, result -> {
                if (!alive) return;
                work = (Db.Work) result[1];
                db = (Db) result[2];
                @SuppressWarnings("unchecked")
                List<Db.Line> dbLines = (List<Db.Line>) result[3];
                @SuppressWarnings("unchecked")
                List<Db.Actress> acts = (List<Db.Actress>) result[4];
                @SuppressWarnings("unchecked")
                List<String> tagList = (List<String>) result[5];
                @SuppressWarnings("unchecked")
                List<Db.Work> rel = (List<Db.Work>) result[6];
                actresses = acts;
                tags = tagList;
                related = rel;
                if (work == null) {
                    // 库里没这部：建空壳详情走自动补链（2026榜口径）
                    work = new Db.Work();
                    work.vodId = vodId;
                    work.title = Db.canonicalCode(vodId);
                }
                meta = Overlay.metaOf(work.code());
                mergeLines(dbLines);
                render();
                reportCount("browse");
                loadResumePosition();
                loadFavState();
                recordHistory();
                // 鸿蒙视界演员库进详情自动播；无线路自动补链，
                // 补到线路在 fillLines 回来后自动起播。
                if (!lines.isEmpty()) {
                    autoPlayed = true;
                    play(0);
                } else {
                    fillLines(true);
                }
                // 有线路也后台补全字段（只补空，回来重渲染不打断播放）
                if (meta.length() == 0) {
                    Pages.bg(() -> Crawler.fillMeta(work.code()),
                            r -> {
                                if (!alive) return;
                                meta = Overlay.metaOf(work.code());
                                if (meta.length() > 0) render();
                            }, msg -> {
                            });
                }
            }, msg -> {
                if (alive) host.message("加载失败：" + msg);
            });
        });
    }

    /** 线路来源优先级：真链实测能拉清单+分片的排前（whos/hsck），
     * MissAV 次之（surrit 防盗链已补 Referer），其余靠后；
     * 死线恒排最后。自动起播与失败换线都按这个顺序走。 */
    private static int lineRank(Db.Line line) {
        String label = line.label == null ? ""
                : line.label.toLowerCase();
        String url = line.url == null ? "" : line.url.toLowerCase();
        if (label.contains("whos") || url.contains("hersav.me")) {
            return 0;
        }
        if (label.contains("missav") || url.contains("surrit.com")) {
            return 1;
        }
        if (label.contains("hsck")) return 2;
        if (label.contains("8k")) return 3;
        if (label.contains("lyt")) return 4;
        if (label.contains("lsp")) return 5;
        if (label.contains("补链")) return 6;
        return 7;
    }

    private void mergeLines(List<Db.Line> dbLines) {
        lines = new ArrayList<>();
        magnets = new ArrayList<>();
        List<Db.Line> all = new ArrayList<>(dbLines);
        all.addAll(Overlay.linesOf(work.code()));
        for (String magnet : metaList("magnets")) {
            Db.Line line = new Db.Line();
            line.url = magnet;
            line.label = "磁力补位";
            line.from = "magnet";
            if (!line.url.isEmpty()) all.add(line);
        }
        for (Db.Line line : all) {
            boolean dup = false;
            for (Db.Line kept : lines) {
                if (kept.url.equals(line.url)) dup = true;
            }
            for (Db.Line kept : magnets) {
                if (kept.url.equals(line.url)) dup = true;
            }
            if (dup) continue;
            if (line.isMagnet() || "magnet".equals(line.from)) {
                magnets.add(line);
            } else {
                lines.add(line);
            }
        }
        lines.sort((a, b) -> {
            boolean deadA = Overlay.isDead(work.code(), a.url);
            boolean deadB = Overlay.isDead(work.code(), b.url);
            if (deadA != deadB) return deadA ? 1 : -1;
            return Integer.compare(lineRank(a), lineRank(b));
        });
    }

    /** meta 数组字段读取，兼容旧版被压成字符串的存量。 */
    private List<String> metaList(String key) {
        List<String> out = new ArrayList<>();
        JSONArray arr = meta.optJSONArray(key);
        if (arr == null) {
            String raw = meta.optString(key, "");
            if (raw.startsWith("[")) {
                try {
                    arr = new JSONArray(raw);
                } catch (Throwable ignored) {
                }
            }
        }
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String v = arr.optString(i, "");
                if (!v.isEmpty() && !out.contains(v)) out.add(v);
            }
        }
        return out;
    }

    private String cover() {
        return !work.pic.isEmpty() ? work.pic
                : meta.optString("cover", "");
    }

    private String displayTitle() {
        String title = work.title;
        if (title.equals(work.code())
                && !meta.optString("title", "").isEmpty()) {
            title = meta.optString("title", "");
        }
        return title;
    }

    private void render() {
        if (!alive || work == null) return;
        LinearLayout page = Ui.column(ctx);
        // 海报墙/播放区固定在滚动区之上（鸿蒙视界内嵌播放器
        // 固定头区同款），下滑看详情播放不滑走、不中断。
        int widthDp = Math.round(ctx.getResources()
                .getDisplayMetrics().widthPixels
                / ctx.getResources().getDisplayMetrics().density);
        int heroHeight = Math.max(180, widthDp * 9 / 16);
        posterBox = new FrameLayout(ctx);
        posterBox.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, heroHeight)));
        if (inlinePlayerView != null) {
            attachInlinePlayer();
        } else {
            posterBox.addView(hero(heroHeight));
        }
        page.addView(posterBox);

        LinearLayout col = Ui.column(ctx);
        overview(col);
        castSection(col);
        categorySection(col);
        infoCard(col);
        stillsSection(col);
        linesSection(col);
        magnetSection(col);
        descriptionSection(col);
        relatedSection(col);
        TextView foot = Ui.caption(ctx, "");
        foot.setPadding(0, Ui.dp(ctx, 24), 0, Ui.dp(ctx, 24));
        col.addView(foot);
        page.addView(Ui.scroll(ctx, col),
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        0, 1f));
        setContent(page);
    }

    /** 海报墙：背景封面+渐变+左下小海报/标题+中央播放键，整墙可点。 */
    private View hero(int heightDp) {
        FrameLayout frame = new FrameLayout(ctx);
        frame.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        frame.setBackgroundColor(Ui.SURFACE2);
        String cover = cover();
        if (!cover.isEmpty()) {
            ImageView bg = new ImageView(ctx);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            host.image(cover, bg);
            frame.addView(bg);
            View gradient = new View(ctx);
            GradientDrawable shade = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x1A000000, 0x73000000});
            gradient.setBackground(shade);
            gradient.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            frame.addView(gradient);
        }
        LinearLayout bottom = Ui.row(ctx);
        bottom.setGravity(Gravity.BOTTOM);
        bottom.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20),
                Ui.dp(ctx, 16));
        if (!cover.isEmpty()) {
            ImageView poster = new ImageView(ctx);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            poster.setBackground(Ui.round(Ui.SURFACE2, 12, ctx));
            poster.setLayoutParams(new LinearLayout.LayoutParams(
                    Ui.dp(ctx, 104), Ui.dp(ctx, 148)));
            host.image(cover, poster);
            bottom.addView(poster);
            View gap = new View(ctx);
            gap.setLayoutParams(new LinearLayout.LayoutParams(
                    Ui.dp(ctx, 16), 1));
            bottom.addView(gap);
        }
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(Gravity.BOTTOM);
        TextView title = Ui.text(ctx, displayTitle(), 13,
                Color.WHITE, true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(title);
        String sub = work.code() + (lines.isEmpty()
                ? (filling ? " · 正在找线路…" : " · 暂无线路")
                : " · " + lines.size() + " 条线路");
        TextView subView = Ui.text(ctx, sub, 12, 0xB3FFFFFF, false);
        subView.setPadding(0, Ui.dp(ctx, 6), 0, 0);
        texts.addView(subView);
        bottom.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        FrameLayout.LayoutParams bottomParams =
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        bottomParams.gravity = Gravity.BOTTOM;
        bottom.setLayoutParams(bottomParams);
        frame.addView(bottom);
        TextView play = Ui.text(ctx, "▶", 40, Color.WHITE, true);
        play.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0x4D000000);
        circle.setStroke(Ui.dp(ctx, 2), 0xB3FFFFFF);
        play.setBackground(circle);
        FrameLayout.LayoutParams playParams =
                new FrameLayout.LayoutParams(Ui.dp(ctx, 72),
                        Ui.dp(ctx, 72));
        playParams.gravity = Gravity.CENTER;
        play.setLayoutParams(playParams);
        play.setContentDescription("播放");
        frame.addView(play);
        Runnable action = () -> {
            if (lines.isEmpty()) {
                host.message(filling
                        ? "正在补链，稍等再点播放"
                        : "暂无可播线路，正在去在线源补链…");
                if (!filling) fillLines(true);
            } else {
                play(currentLine >= 0 ? currentLine : 0);
            }
        };
        frame.setOnClickListener(v -> action.run());
        play.setOnClickListener(v -> action.run());
        return frame;
    }

    /** 概览行：小海报+标题+来源/番号/分类+日期时长+操作行。 */
    private void overview(LinearLayout col) {
        LinearLayout row = Ui.row(ctx);
        row.setGravity(Gravity.TOP);
        row.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 12),
                Ui.dp(ctx, 20), Ui.dp(ctx, 8));
        String cover = cover();
        if (!cover.isEmpty()) {
            ImageView poster = new ImageView(ctx);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            poster.setBackground(Ui.round(Ui.SURFACE2, 8, ctx));
            poster.setLayoutParams(new LinearLayout.LayoutParams(
                    Ui.dp(ctx, 92), Ui.dp(ctx, 138)));
            host.image(cover, poster);
            row.addView(poster);
            View gap = new View(ctx);
            gap.setLayoutParams(new LinearLayout.LayoutParams(
                    Ui.dp(ctx, 16), 1));
            row.addView(gap);
        }
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.text(ctx, displayTitle(), 20,
                Ui.TEXT, true);
        texts.addView(title);
        StringBuilder info = new StringBuilder();
        info.append(work.source.isEmpty() ? "演员库" : work.source);
        if (!lines.isEmpty()) {
            info.append(" · ").append(lines.size()).append(" 条线路");
        }
        TextView infoView = Ui.text(ctx, info.toString(), 13,
                Ui.MUTED, false);
        infoView.setPadding(0, Ui.dp(ctx, 10), 0, 0);
        infoView.setLineSpacing(0, 1.5f);
        texts.addView(infoView);
        if (!work.category.isEmpty()) {
            TextView category = Ui.text(ctx, work.category, 13,
                    Ui.MUTED, false);
            category.setPadding(0, Ui.dp(ctx, 6), 0, 0);
            texts.addView(category);
        }
        String date = !work.date.isEmpty() ? work.date
                : meta.optString("date", "");
        StringBuilder extra = new StringBuilder();
        if (!date.isEmpty()) extra.append(date).append(" 上线");
        if (!meta.optString("duration", "").isEmpty()) {
            if (extra.length() > 0) extra.append(" · ");
            extra.append("长度 ").append(
                    meta.optString("duration", ""));
        }
        if (extra.length() > 0) {
            TextView extraView = Ui.text(ctx, extra.toString(),
                    12, Ui.MUTED, false);
            extraView.setPadding(0, Ui.dp(ctx, 10), 0, 0);
            texts.addView(extraView);
        }
        if (resumePositionMs > 0) {
            TextView resume = Ui.text(ctx,
                    "上次看到 " + fmtPosition(resumePositionMs)
                            + "（页内播放器暂不支持断点续播）",
                    12, Ui.MUTED, false);
            resume.setPadding(0, Ui.dp(ctx, 6), 0, 0);
            texts.addView(resume);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(row);
        LinearLayout actions = Ui.row(ctx);
        actions.setPadding(Ui.dp(ctx, 16), 0, Ui.dp(ctx, 16), 0);
        favButton = Ui.button(ctx,
                favedWork ? "★ 已收藏" : "☆ 收藏作品", false,
                this::toggleFavWork);
        actions.addView(favButton);
        actions.addView(Ui.button(ctx, "补链（在线源）", false,
                () -> fillLines(true)));
        actions.addView(Ui.button(ctx, "补全资料/磁力", false,
                this::fillMeta));
        col.addView(actions);
    }

    /** 演员区：标题「演员」+导演右侧小字+照片卡横排。 */
    private void castSection(LinearLayout col) {
        List<String[]> cast = new ArrayList<>();
        for (Db.Actress a : actresses) {
            cast.add(new String[]{a.name, a.avatar});
        }
        if (cast.isEmpty()) {
            for (String name : meta.optString("actresses", "")
                    .split("、")) {
                String n = name.trim();
                if (!n.isEmpty()) cast.add(new String[]{n, ""});
            }
        }
        if (cast.isEmpty()) return;
        String director = meta.optString("director", "");
        col.addView(Ui.sectionHeader(ctx, "演员",
                director.isEmpty() ? "" : "导演：" + director, null));
        LinearLayout row = Ui.row(ctx);
        row.setGravity(Gravity.TOP);
        row.setPadding(Ui.dp(ctx, 15), 0, Ui.dp(ctx, 15), 0);
        for (String[] actor : cast) {
            final String name = actor[0];
            row.addView(Ui.castCard(ctx, name, actor[1], host,
                    () -> Pages.openActress(host, name)));
        }
        HorizontalScrollView hs = new HorizontalScrollView(ctx);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(row);
        col.addView(hs);
    }

    /** 相关分类：胶囊换行（最多 12 个），点进标签列表。 */
    private void categorySection(LinearLayout col) {
        List<String> all = tags.isEmpty() ? work.tags() : tags;
        if (all.isEmpty() && !meta.optString("tags", "").isEmpty()) {
            all = new ArrayList<>();
            for (String tag : meta.optString("tags", "")
                    .split("、")) {
                String t = tag.trim();
                if (!t.isEmpty() && !all.contains(t)) all.add(t);
            }
        }
        if (all.isEmpty()) return;
        col.addView(Ui.section(ctx, "相关分类"));
        Ui.FlowLayout flow = new Ui.FlowLayout(ctx);
        flow.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), 0);
        int shown = Math.min(all.size(), 12);
        for (int i = 0; i < shown; i++) {
            final String tag = all.get(i);
            flow.addView(Ui.chip(ctx, tag,
                    () -> Pages.open(host, "tag:" + tag)));
        }
        col.addView(flow);
    }

    /** 信息卡：番号（点复制）/发行日期/长度/制作商/系列/评分。 */
    private void infoCard(LinearLayout col) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"番号", work.code()});
        String date = !work.date.isEmpty() ? work.date
                : meta.optString("date", "");
        if (!date.isEmpty()) rows.add(new String[]{"发行日期", date});
        if (!meta.optString("duration", "").isEmpty()) {
            rows.add(new String[]{"长度",
                    meta.optString("duration", "")});
        }
        if (!meta.optString("maker", "").isEmpty()) {
            rows.add(new String[]{"制作商",
                    meta.optString("maker", "")});
        }
        if (!meta.optString("series", "").isEmpty()) {
            rows.add(new String[]{"系列",
                    meta.optString("series", "")});
        }
        if (!meta.optString("score", "").isEmpty()) {
            rows.add(new String[]{"评分",
                    meta.optString("score", "")});
        }
        FrameLayout wrap = new FrameLayout(ctx);
        LinearLayout.LayoutParams wrapParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        wrapParams.setMargins(Ui.dp(ctx, 20), Ui.dp(ctx, 12),
                Ui.dp(ctx, 20), Ui.dp(ctx, 8));
        wrap.setLayoutParams(wrapParams);
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.round(Ui.SURFACE, 14, ctx));
        card.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 8),
                Ui.dp(ctx, 16), Ui.dp(ctx, 8));
        for (String[] row : rows) {
            boolean isCode = "番号".equals(row[0]);
            card.addView(Ui.infoRow(ctx, row[0], row[1],
                    isCode ? () -> copyText(work.code(),
                            "番号已复制") : null));
        }
        wrap.addView(card);
        String score = meta.optString("score", "");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^\\s*(\\d+(?:\\.\\d+)?)").matcher(score);
        if (m.find()) {
            TextView ribbon = Ui.text(ctx, "★ " + m.group(1),
                    13, Color.WHITE, true);
            ribbon.setBackground(Ui.round(0xFFF59E0B, 8, ctx));
            ribbon.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 5),
                    Ui.dp(ctx, 10), Ui.dp(ctx, 5));
            FrameLayout.LayoutParams rp =
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.gravity = Gravity.TOP | Gravity.END;
            ribbon.setLayoutParams(rp);
            wrap.addView(ribbon);
        }
        col.addView(wrap);
    }

    /** 剧照：本片真实剧照横滑，拿不到整区隐藏不拿封面凑数。 */
    private List<String> stills() {
        List<String> out = new ArrayList<>();
        for (String s : work.stills()) {
            if (!s.isEmpty() && !s.equals(cover())
                    && !out.contains(s)) {
                out.add(s);
            }
        }
        if (out.isEmpty()) {
            for (String s : metaList("stills")) {
                if (!s.equals(cover()) && !out.contains(s)) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    private void stillsSection(LinearLayout col) {
        List<String> stills = stills();
        if (stills.isEmpty()) return;
        col.addView(Ui.sectionHeader(ctx, "剧照",
                stills.size() > 3 ? "全部 " + stills.size() + " >" : "",
                () -> Pages.open(host,
                        "stills:" + work.vodId + "|" + dbPath)));
        LinearLayout row = Ui.row(ctx);
        row.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), 0);
        for (String still : stills) {
            ImageView image = new ImageView(ctx);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackground(Ui.round(Ui.SURFACE2, 8, ctx));
            LinearLayout.LayoutParams p =
                    new LinearLayout.LayoutParams(Ui.dp(ctx, 166),
                            Ui.dp(ctx, 104));
            p.setMargins(0, 0, Ui.dp(ctx, 10), 0);
            image.setLayoutParams(p);
            host.image(still, image);
            row.addView(image);
        }
        HorizontalScrollView hs = new HorizontalScrollView(ctx);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(row);
        col.addView(hs);
    }

    /** 播放线路来源行：只显来源名隐藏链接，当前线路高亮。 */
    private void linesSection(LinearLayout col) {
        col.addView(Ui.sectionHeader(ctx, "播放线路",
                lines.isEmpty() ? ""
                        : "失败自动换线", null));
        if (lines.isEmpty()) {
            col.addView(Ui.caption(ctx, filling
                    ? "正在找最快的线路…"
                    : "暂无可播线路，点上方「补链（在线源）」去在线源找。"));
            return;
        }
        for (int i = 0; i < lines.size(); i++) {
            final int index = i;
            Db.Line line = lines.get(i);
            boolean dead = Overlay.isDead(work.code(), line.url);
            boolean current = index == currentLine
                    && inlinePlayerView != null;
            String sub = current ? "正在播放"
                    : dead ? "上次播放失败 · 点按重试" : "点按播放";
            View rowView = Ui.listRow(ctx,
                    (index + 1) + ". " + line.label, sub,
                    () -> play(index));
            if (current) {
                rowView.setBackground(Ui.round(0xFF3A2432, 10, ctx));
            }
            col.addView(rowView);
        }
    }

    private void magnetSection(LinearLayout col) {
        if (magnets.isEmpty()) return;
        col.addView(Ui.sectionHeader(ctx,
                "磁力链接（" + magnets.size() + " 条）", "", null));
        col.addView(Ui.caption(ctx,
                "Koreplay 暂无磁力边下边播引擎，点按复制磁力原文。"));
        for (Db.Line magnet : magnets) {
            col.addView(Ui.listRow(ctx, magnet.label, "点按复制",
                    () -> copyText(magnet.url, "磁力链接已复制")));
        }
    }

    /** 简介：补全真值才出，3 行展开/收起，HTML 标签剥净。 */
    private void descriptionSection(LinearLayout col) {
        String raw = meta.optString("description", "");
        if (raw.isEmpty()) return;
        String text = raw.replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</p>", "\n")
                .replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .trim();
        if (text.isEmpty()) return;
        col.addView(Ui.section(ctx, "简介"));
        TextView body = Ui.text(ctx, text, 14, Ui.MUTED, false);
        body.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), 0);
        body.setLineSpacing(0, 1.6f);
        if (!descExpanded) {
            body.setMaxLines(3);
            body.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
        }
        col.addView(body);
        TextView toggle = Ui.text(ctx,
                descExpanded ? "收起简介" : "展开简介",
                13, Ui.ACCENT, false);
        toggle.setGravity(Gravity.END);
        toggle.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 6),
                Ui.dp(ctx, 20), 0);
        toggle.setOnClickListener(v -> {
            descExpanded = !descExpanded;
            render();
        });
        col.addView(toggle);
    }

    private void relatedSection(LinearLayout col) {
        if (related.isEmpty()) return;
        col.addView(Ui.section(ctx, "相关推荐"));
        Ui.WorkAdapter adapter = new Ui.WorkAdapter(host,
                w -> Pages.openWork(host, w));
        adapter.setItems(related);
        GridView grid = Ui.workGrid(ctx, adapter);
        int rows = (related.size() + 2) / 3;
        grid.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(ctx, rows * 190)));
        col.addView(grid);
    }

    private void copyText(String text, String message) {
        try {
            ClipboardManager clipboard = (ClipboardManager) ctx
                    .getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(
                        ClipData.newPlainText("actress", text));
            }
            host.message(message);
        } catch (Throwable t) {
            host.message("复制失败，请长按手动复制");
        }
    }

    private static String fmtPosition(long ms) {
        long seconds = ms / 1000;
        return String.format("%d:%02d", seconds / 60, seconds % 60);
    }

    /**
     * 当前页面播放：海报区换成宿主页内播放器直接播，不跳
     * 播放器页、不关插件页。失败自动换下一条在宿主播放器内
     * 完成并经事件明示；全部失败事件回来明示、记死线并
     * 自动补链一轮（补到新线路自动起播）。
     */
    /** 库内线路按来源推断 Referer（防盗链 CDN 必需）。 */
    private String refererFor(Db.Line line) {
        String url = line.url == null ? "" : line.url.toLowerCase();
        String label = line.label == null ? "" : line.label;
        if (url.contains("surrit.com")
                || label.equalsIgnoreCase("MissAV")) {
            return "https://missav.ws/";
        }
        if (url.contains("hersav.me")
                || label.toLowerCase().contains("whos")) {
            return "https://whos.tv/";
        }
        return "";
    }

    private void play(int startIndex) {
        if (lines.isEmpty()) {
            host.message("暂无可播线路，先补链");
            return;
        }
        InlinePlayer player = ensureInlinePlayer();
        if (player == null) {
            host.message(inlineUnsupported
                    ? "当前 Koreplay 版本不支持页内播放，"
                            + "请升级 Koreplay 到 2027.01.02 后再播"
                    : "页内播放启动失败，请重试；"
                            + "仍不行请升级 Koreplay 到 2027.01.02 后再播");
            return;
        }
        try {
            JSONArray arr = new JSONArray();
            for (Db.Line line : lines) {
                JSONObject headers = new JSONObject();
                for (java.util.Map.Entry<String, String> e
                        : line.headers.entrySet()) {
                    headers.put(e.getKey(), e.getValue());
                }
                if (!headers.has("User-Agent")) {
                    headers.put("User-Agent", Crawler.UA);
                }
                // 库内线路不带请求头：MissAV 的 surrit CDN 认
                // Referer 防盗链，无头必 403（whos 无此门槛）。
                // 按来源/域名补齐，与补链现查的头口径一致。
                if (!headers.has("Referer")) {
                    String referer = refererFor(line);
                    if (!referer.isEmpty()) {
                        headers.put("Referer", referer);
                    }
                }
                JSONObject item = new JSONObject();
                item.put("label", line.label);
                item.put("url", line.url);
                item.put("headers", headers);
                arr.put(item);
            }
            attachInlinePlayer();
            expectedLine = startIndex;
            currentLine = startIndex;
            player.setLines(arr.toString(), startIndex,
                    displayTitle());
            reportCount("play");
            recordHistory();
            // 不整页 render：播放器已挂进当前海报区，线路高亮
            // 等 line 事件回来再刷新，避免起播瞬间重挂画面。
        } catch (Throwable t) {
            host.message("页内播放启动失败，请重试；"
                    + "仍不行请升级 Koreplay 到 2027.01.02 后再播");
        }
    }

    /**
     * 反射实例化宿主页内播放器一次并强转契约接口，之后全部
     * 编译期调用。旧宿主没有该类、或类在但不实现契约（方法曾被
     * R8 裁掉的那一版）都归为不支持，纯中文明示升级，不露
     * 英文异常原文；其它失败同样中文明示。
     */
    private InlinePlayer ensureInlinePlayer() {
        if (inlinePlayer != null) return inlinePlayer;
        if (inlineUnsupported) return null;
        try {
            Class<?> type = Class.forName(
                    "com.github.tvbox.osc.mobile.plugins.vpm"
                            + ".VpmInlinePlayerView");
            Object instance = type
                    .getConstructor(android.content.Context.class)
                    .newInstance(ctx);
            InlinePlayer player = (InlinePlayer) instance;
            player.setEventListener(event -> {
                try {
                    JSONObject obj = new JSONObject(event);
                    String kind = obj.optString("type");
                    int index = obj.optInt("index", -1);
                    if ("line".equals(kind)) {
                        if (expectedLine >= 0 && index != expectedLine
                                && index >= 0 && index < lines.size()) {
                            host.message("上一条线路播放失败，"
                                    + "已自动换到第 " + (index + 1)
                                    + " 条线路：" + lines.get(index).label);
                        }
                        expectedLine = index;
                        if (index != currentLine) {
                            currentLine = index;
                            if (alive) render();
                        }
                    } else if ("error".equals(kind)) {
                        if (index >= 0 && index < lines.size()) {
                            Overlay.markDead(work.code(),
                                    lines.get(index).url);
                        }
                        host.message(obj.optString("message",
                                "播放失败，请换一条线路或补链"));
                        currentLine = -1;
                        expectedLine = -1;
                        if (alive) render();
                        if (!autoFillTried && !filling) {
                            autoFillTried = true;
                            host.message("正在去在线源补链…");
                            fillLines(true);
                        }
                    }
                } catch (Throwable ignored) {
                }
            });
            inlinePlayerView = (View) instance;
            inlinePlayer = player;
            return player;
        } catch (ClassNotFoundException | NoClassDefFoundError
                | ClassCastException | NoSuchMethodError e) {
            inlineUnsupported = true;
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 把页内播放器挂进当前海报区（render 重建时从旧容器摘下复用）。 */
    private void attachInlinePlayer() {
        if (inlinePlayerView == null || posterBox == null) return;
        ViewGroup parent = (ViewGroup) inlinePlayerView.getParent();
        if (parent == posterBox) return;
        if (parent != null) parent.removeView(inlinePlayerView);
        posterBox.removeAllViews();
        posterBox.addView(inlinePlayerView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    @Override
    public boolean onBack() {
        // 全屏先退全屏留在详情；非全屏返回停播后逐级回退
        if (inlinePlayer != null) {
            try {
                if (inlinePlayer.exitFullscreenIfNeeded()) return true;
                inlinePlayer.stopPlayback();
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    @Override
    public void onHidden() {
        if (inlinePlayer != null) {
            try {
                inlinePlayer.stopPlayback();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void destroy() {
        if (inlinePlayer != null) {
            try {
                inlinePlayer.releasePlayer();
            } catch (Throwable ignored) {
            }
        }
        inlinePlayer = null;
        inlinePlayerView = null;
        super.destroy();
    }

    private void loadResumePosition() {
        Host.call(host, "history.get",
                Host.args("id", "actress:" + work.code()), data -> {
                    JSONObject row = Host.obj(data);
                    resumePositionMs = row.optLong("positionMs",
                            row.optLong("position", 0));
                    if (resumePositionMs > 0 && alive) render();
                }, msg -> {
                });
    }

    private void loadFavState() {
        Host.call(host, "fav.work.contains",
                Host.args("code", work.code()), data -> {
                    favedWork = Host.obj(data).optBoolean("faved");
                    if (favButton != null) {
                        favButton.setText(favedWork
                                ? "★ 已收藏" : "☆ 收藏作品");
                    }
                }, msg -> {
                });
    }

    private void toggleFavWork() {
        JSONObject args = Host.args("code", work.code(),
                "vodId", work.vodId, "dbPath", dbPath,
                "title", displayTitle(), "cover", cover());
        Host.call(host, "fav.work.toggle", args, data -> {
            favedWork = Host.obj(data).optBoolean("faved");
            if (favButton != null) {
                favButton.setText(favedWork
                        ? "★ 已收藏" : "☆ 收藏作品");
            }
            host.message(favedWork ? "已收藏作品" : "已取消收藏");
        }, msg -> host.message("收藏失败：" + msg));
    }

    private void fillLines(boolean lazyToo) {
        if (filling) return;
        filling = true;
        render();
        Pages.bg(() -> Crawler.fillLines(work.code(), lazyToo),
                result -> {
                    filling = false;
                    if (!alive) return;
                    meta = Overlay.metaOf(work.code());
                    List<Db.Line> dbLines = db == null
                            ? new ArrayList<>()
                            : db.linesOf(work.vodId);
                    int before = lines.size();
                    mergeLines(dbLines);
                    render();
                    host.message(String.join("\n", result.notes));
                    // 补到新线路且还没起播：自动起播（鸿蒙视界
                    // 无线路搜到自动接入开播同款）
                    if (!lines.isEmpty()
                            && (inlinePlayerView == null
                                    || lines.size() > before)
                            && currentLine < 0) {
                        autoPlayed = true;
                        play(0);
                    }
                }, msg -> {
                    filling = false;
                    if (alive) {
                        render();
                        host.message("补链失败：" + msg);
                    }
                });
    }

    private void fillMeta() {
        host.message("正在补全资料…");
        Pages.bg(() -> Crawler.fillMeta(work.code()), result -> {
            if (!alive) return;
            meta = Overlay.metaOf(work.code());
            List<Db.Line> dbLines = db == null ? new ArrayList<>()
                    : db.linesOf(work.vodId);
            mergeLines(dbLines);
            render();
            host.message(String.join("\n", result.notes));
        }, msg -> {
            if (alive) host.message("补全失败：" + msg);
        });
    }

    private void reportCount(String kind) {
        try {
            JSONArray arr = new JSONArray();
            for (Db.Actress a : actresses) {
                JSONObject row = new JSONObject();
                row.put("name", a.name);
                row.put("avatarUrl", a.avatar);
                arr.put(row);
            }
            JSONObject workRow = new JSONObject();
            workRow.put("code", work.code());
            workRow.put("title", displayTitle());
            workRow.put("cover", cover());
            JSONObject args = new JSONObject();
            args.put("kind", kind);
            args.put("actresses", arr);
            args.put("work", workRow);
            Host.call(host, "count.report", args, data -> {
            }, msg -> {
            });
        } catch (Throwable ignored) {
        }
    }

    private void recordHistory() {
        try {
            JSONObject entry = new JSONObject();
            entry.put("id", "actress:" + work.code());
            entry.put("title", displayTitle());
            entry.put("cover", cover());
            entry.put("kind", "actress");
            entry.put("code", work.code());
            Host.call(host, "history.record",
                    Host.args("entry", entry), data -> {
                    }, msg -> {
                    });
        } catch (Throwable ignored) {
        }
    }

    /** 全部剧照页：两列网格列全本片剧照（鸿蒙视界同款落点）。 */
    static final class StillsPage extends Pages.BasePage {
        private final String vodId;
        private final String dbPath;

        StillsPage(String vodId, String dbPath) {
            this.vodId = vodId;
            this.dbPath = dbPath == null ? "" : dbPath;
        }

        @Override
        void build() {
            gated(() -> {
                loading("正在加载剧照…");
                Pages.bg(() -> {
                    Db.Library lib = Db.library(false);
                    Db.Work found = lib.findWork(vodId, dbPath);
                    List<String> out = new ArrayList<>();
                    String code = found == null
                            ? Db.canonicalCode(vodId) : found.code();
                    String cover = found == null ? "" : found.pic;
                    if (found != null) {
                        for (String s : found.stills()) {
                            if (!s.isEmpty() && !s.equals(cover)
                                    && !out.contains(s)) {
                                out.add(s);
                            }
                        }
                    }
                    if (out.isEmpty()) {
                        JSONObject meta = Overlay.metaOf(code);
                        JSONArray arr = meta.optJSONArray("stills");
                        if (arr == null) {
                            String raw = meta.optString("stills", "");
                            if (raw.startsWith("[")) {
                                try {
                                    arr = new JSONArray(raw);
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                String s = arr.optString(i, "");
                                if (!s.isEmpty() && !s.equals(cover)
                                        && !out.contains(s)) {
                                    out.add(s);
                                }
                            }
                        }
                    }
                    return out;
                }, stills -> {
                    if (!alive) return;
                    LinearLayout col = Ui.column(ctx);
                    col.addView(Ui.title(ctx,
                            "剧照（" + stills.size() + "）"));
                    if (stills.isEmpty()) {
                        col.addView(Ui.caption(ctx,
                                "暂无剧照，补全资料后可能补到。"));
                        setContent(col);
                        return;
                    }
                    GridView grid = new GridView(ctx);
                    grid.setNumColumns(2);
                    grid.setHorizontalSpacing(Ui.dp(ctx, 10));
                    grid.setVerticalSpacing(Ui.dp(ctx, 10));
                    grid.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 4),
                            Ui.dp(ctx, 12), Ui.dp(ctx, 16));
                    grid.setBackgroundColor(Ui.BG);
                    grid.setAdapter(new BaseAdapter() {
                        @Override
                        public int getCount() {
                            return stills.size();
                        }

                        @Override
                        public Object getItem(int i) {
                            return stills.get(i);
                        }

                        @Override
                        public long getItemId(int i) {
                            return i;
                        }

                        @Override
                        public View getView(int i, View convert,
                                ViewGroup parent) {
                            ImageView image = convert instanceof ImageView
                                    ? (ImageView) convert
                                    : new ImageView(ctx);
                            image.setScaleType(
                                    ImageView.ScaleType.CENTER_CROP);
                            image.setBackground(
                                    Ui.round(Ui.SURFACE2, 8, ctx));
                            int width = parent.getWidth() > 0
                                    ? parent.getWidth() / 2
                                    : Ui.dp(ctx, 180);
                            image.setLayoutParams(
                                    new GridView.LayoutParams(
                                            ViewGroup.LayoutParams
                                                    .MATCH_PARENT,
                                            width * 10 / 16));
                            image.setImageDrawable(null);
                            host.image(stills.get(i), image);
                            return image;
                        }
                    });
                    col.addView(grid, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            0, 1f));
                    setContent(col);
                }, msg -> {
                    if (alive) host.message("加载失败：" + msg);
                });
            });
        }
    }
}
