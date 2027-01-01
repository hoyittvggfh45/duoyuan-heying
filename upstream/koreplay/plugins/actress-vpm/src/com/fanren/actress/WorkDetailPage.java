package com.fanren.actress;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.fongmi.vodplus.module.player.InlinePlayer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 作品详情（二期）：封面/标题/番号/女优/标签/补全字段、
 * 多线路（库内 + 覆盖层补链 + 磁力）、剧照、相关作品。
 * 播放走当前页面内嵌播放器（用户令）：海报区即播放区，点海报键
 * 在详情页内直接播，不跳播放器页、不关插件页。宿主
 * VpmInlinePlayerView（media3 Exo 内核）只反射实例化一次，之后
 * 强转 InlinePlayer 契约接口编译期调用（逐方法反射曾被宿主 R8
 * 裁掉方法致真机黑屏，已根除），线路带 headers、失败自动换
 * 下一条并明示、点单条线路页内切线；旧宿主契约不全时纯中文
 * 明示升级，不再走 openMedia 跳页旧链（真机实测只弹「正在
 * 打开播放器…」退回列表播不了）。
 * 磁力在 Koreplay 无边下边播引擎，详情保留磁力行并明示。
 * 进详情计 browse、起播计 play（count.report）。
 * 无库内线路时自动补链（详情自动补链写回覆盖层）。
 */
final class WorkDetailPage extends Pages.BasePage {

    private final String vodId;
    private final String dbPath;
    private Db.Work work;
    private Db db;
    private List<Db.Line> lines = new ArrayList<>();
    private List<Db.Line> magnets = new ArrayList<>();
    private JSONObject meta = new JSONObject();
    private boolean filling;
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
                List<Db.Actress> actresses = found == null
                        || owner == null ? new ArrayList<>()
                        : owner.actressesOf(found.vodId);
                List<String> tags = found == null || owner == null
                        ? new ArrayList<>() : owner.tagsOf(found.vodId);
                List<Db.Work> related = found == null || owner == null
                        ? new ArrayList<>() : owner.related(found, 18);
                return new Object[]{lib, found, owner, dbLines,
                        actresses, tags, related};
            }, result -> {
                if (!alive) return;
                work = (Db.Work) result[1];
                db = (Db) result[2];
                @SuppressWarnings("unchecked")
                List<Db.Line> dbLines = (List<Db.Line>) result[3];
                @SuppressWarnings("unchecked")
                List<Db.Actress> actresses =
                        (List<Db.Actress>) result[4];
                @SuppressWarnings("unchecked")
                List<String> tags = (List<String>) result[5];
                @SuppressWarnings("unchecked")
                List<Db.Work> related = (List<Db.Work>) result[6];
                if (work == null) {
                    // 库里没这部：建空壳详情走自动补链（2026榜口径）
                    work = new Db.Work();
                    work.vodId = vodId;
                    work.title = Db.canonicalCode(vodId);
                }
                meta = Overlay.metaOf(work.code());
                mergeLines(dbLines);
                render(actresses, tags, related);
                reportCount("browse", actresses);
                loadResumePosition();
                recordHistory();
                // 无可播线路自动补链；有线路也后台补全字段
                boolean hasPlayable = !lines.isEmpty();
                if (!hasPlayable) {
                    fillLines(true, actresses, tags, related);
                } else if (meta.length() == 0) {
                    Pages.bg(() -> Crawler.fillMeta(work.code()),
                            r -> {
                                if (!alive) return;
                                meta = Overlay.metaOf(work.code());
                                render(actresses, tags, related);
                            }, msg -> {
                            });
                }
            }, msg -> {
                if (alive) host.message("加载失败：" + msg);
            });
        });
    }

    private void mergeLines(List<Db.Line> dbLines) {
        lines = new ArrayList<>();
        magnets = new ArrayList<>();
        List<Db.Line> all = new ArrayList<>(dbLines);
        all.addAll(Overlay.linesOf(work.code()));
        JSONArray metaMagnets = meta.optJSONArray("magnets");
        if (metaMagnets != null) {
            for (int i = 0; i < metaMagnets.length(); i++) {
                Db.Line line = new Db.Line();
                line.url = metaMagnets.optString(i, "");
                line.label = "磁力补位";
                line.from = "magnet";
                if (!line.url.isEmpty()) all.add(line);
            }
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
        // 死链排后（onPlayFailed 记的）
        lines.sort((a, b) -> Boolean.compare(
                Overlay.isDead(work.code(), a.url),
                Overlay.isDead(work.code(), b.url)));
    }

    private void render(List<Db.Actress> actresses, List<String> tags,
            List<Db.Work> related) {
        if (!alive) return;
        LinearLayout col = Ui.column(ctx);
        String cover = !work.pic.isEmpty() ? work.pic
                : meta.optString("cover", "");
        // 海报墙主播放键（用户令播放按钮要在海报墙）：点海报/大圆键
        // 在当前页面海报区内直接播，失败自动换线；下方粉按钮与
        // 线路列表保留，点单条线路页内切线。已起播时海报区换成
        // 页内播放器，render 重建复用同一播放器不中断。
        posterBox = new FrameLayout(ctx);
        posterBox.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 220)));
        if (inlinePlayerView != null) {
            attachInlinePlayer();
        } else {
            posterBox.addView(Ui.posterPlay(ctx, cover, host, 220, () -> {
                if (lines.isEmpty()) {
                    host.message(filling
                            ? "正在补链，稍等再点播放"
                            : "暂无可播线路，正在去在线源补链…");
                    if (!filling) {
                        fillLines(true, actresses, tags, related);
                    }
                } else {
                    play(0, actresses);
                }
            }));
        }
        col.addView(posterBox);
        String title = work.title;
        if (title.equals(work.code())
                && !meta.optString("title", "").isEmpty()) {
            title = meta.optString("title", "");
        }
        TextView titleView = Ui.title(ctx, title);
        col.addView(titleView);
        StringBuilder info = new StringBuilder(work.code());
        if (!work.category.isEmpty()) {
            info.append(" · ").append(work.category);
        }
        String date = !work.date.isEmpty() ? work.date
                : meta.optString("date", "");
        if (!date.isEmpty()) info.append(" · ").append(date);
        if (!meta.optString("duration", "").isEmpty()) {
            info.append(" · ").append(meta.optString("duration", ""));
        }
        if (!work.source.isEmpty()) {
            info.append(" · ").append(work.source);
        }
        col.addView(Ui.caption(ctx, info.toString()));
        // 补全字段行（取不到隐藏，不编造）
        String[][] fields = {
                {"女优", joinActresses(actresses)},
                {"导演", meta.optString("director", "")},
                {"厂商", meta.optString("maker", "")},
                {"系列", meta.optString("series", "")},
                {"标签", tags.isEmpty() ? meta.optString("tags", "")
                        : String.join("、", tags)}};
        for (String[] field : fields) {
            if (!field[1].isEmpty()) {
                col.addView(Ui.caption(ctx,
                        field[0] + "：" + field[1]));
            }
        }
        // 女优入口
        if (!actresses.isEmpty()) {
            LinearLayout row = Ui.row(ctx);
            row.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), 0);
            android.widget.HorizontalScrollView hs =
                    new android.widget.HorizontalScrollView(ctx);
            for (Db.Actress a : actresses) {
                row.addView(Ui.button(ctx, a.name, false,
                        () -> Pages.openActress(host, a.name)));
            }
            hs.addView(row);
            col.addView(hs);
        }
        // 播放区
        col.addView(Ui.section(ctx, "播放线路"));
        if (lines.isEmpty()) {
            col.addView(Ui.caption(ctx, filling
                    ? "正在去在线源补链…"
                    : "库里暂无可播线路，点补链去在线源找。"));
        } else {
            col.addView(Ui.button(ctx, "▶ 播放（" + lines.size()
                    + " 条线路，失败自动换线）", true,
                    () -> play(0, actresses)));
            for (int i = 0; i < lines.size(); i++) {
                final int index = i;
                Db.Line line = lines.get(i);
                boolean dead = Overlay.isDead(work.code(), line.url);
                col.addView(Ui.listRow(ctx,
                        (index + 1) + ". " + line.label
                                + (dead ? "（上次播放失败）" : ""),
                        "点按播放",
                        () -> play(index, actresses)));
            }
        }
        LinearLayout actions = Ui.row(ctx);
        actions.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), 0);
        actions.addView(Ui.button(ctx, "补链（在线源）", false,
                () -> fillLines(true, actresses, tags, related)));
        actions.addView(Ui.button(ctx, "补全资料/磁力", false,
                () -> fillMeta(actresses, tags, related)));
        col.addView(actions);
        // 磁力区
        if (!magnets.isEmpty()) {
            col.addView(Ui.section(ctx,
                    "磁力（" + magnets.size() + " 条）"));
            for (Db.Line magnet : magnets) {
                col.addView(Ui.listRow(ctx, magnet.label,
                        "点按复制",
                        () -> playMagnet(magnet, actresses)));
            }
            col.addView(Ui.caption(ctx,
                    "Koreplay 暂无磁力边下边播引擎，点磁力条目复制原文。"));
        }
        // 剧照（本片真实剧照，拿不到整区隐藏）
        List<String> stills = work.stills();
        JSONArray metaStills = meta.optJSONArray("stills");
        if (stills.isEmpty() && metaStills != null) {
            stills = new ArrayList<>();
            for (int i = 0; i < metaStills.length(); i++) {
                stills.add(metaStills.optString(i, ""));
            }
        }
        if (!stills.isEmpty()) {
            col.addView(Ui.section(ctx, "剧照"));
            LinearLayout row = Ui.row(ctx);
            row.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), 0);
            android.widget.HorizontalScrollView hs =
                    new android.widget.HorizontalScrollView(ctx);
            for (String still : stills) {
                if (still.isEmpty()) continue;
                ImageView image = new ImageView(ctx);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setBackground(Ui.round(Ui.SURFACE2, 8, ctx));
                LinearLayout.LayoutParams p =
                        new LinearLayout.LayoutParams(Ui.dp(ctx, 160),
                                Ui.dp(ctx, 100));
                p.setMargins(Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4), 0);
                image.setLayoutParams(p);
                host.image(still, image);
                row.addView(image);
            }
            hs.addView(row);
            col.addView(hs);
        }
        // 标签入口
        List<String> allTags = tags.isEmpty() ? work.tags() : tags;
        if (!allTags.isEmpty()) {
            col.addView(Ui.section(ctx, "标签"));
            LinearLayout row = Ui.row(ctx);
            row.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), 0);
            android.widget.HorizontalScrollView hs =
                    new android.widget.HorizontalScrollView(ctx);
            for (String tag : allTags) {
                row.addView(Ui.button(ctx, tag, false,
                        () -> Pages.open(host, "tag:" + tag)));
            }
            hs.addView(row);
            col.addView(hs);
        }
        // 相关作品
        if (!related.isEmpty()) {
            col.addView(Ui.section(ctx, "相关作品"));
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
        setContent(Ui.scroll(ctx, col));
    }

    private String joinActresses(List<Db.Actress> actresses) {
        List<String> names = new ArrayList<>();
        for (Db.Actress a : actresses) names.add(a.name);
        if (!names.isEmpty()) return String.join("、", names);
        return meta.optString("actresses", "");
    }


    /**
     * 当前页面播放（用户令）：海报区换成宿主页内播放器直接播，
     * 不跳播放器页、不关插件页。失败自动换下一条在宿主播放器内
     * 完成并经事件明示；全部失败事件回来明示并记死链。
     */
    /** 库内线路按来源推断 Referer（防盗链 CDN 必需）。 */
    private String refererFor(Db.Line line) {
        String url = line.url == null ? "" : line.url.toLowerCase();
        String label = line.label == null ? "" : line.label;
        if (url.contains("surrit.com")
                || label.equalsIgnoreCase("MissAV")) {
            String code = work.code();
            return code.isEmpty()
                    ? "https://www.missav123.nl/"
                    : "https://www.missav123.nl/"
                            + code.toLowerCase();
        }
        if (url.contains("hersav.me")
                || label.toLowerCase().contains("whos")) {
            return "https://whos.tv/";
        }
        return "";
    }

    private void play(int startIndex, List<Db.Actress> actresses) {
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
            player.setLines(arr.toString(), startIndex, work.title);
            reportCount("play", actresses);
            recordHistory();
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
                        currentLine = index;
                    } else if ("error".equals(kind)) {
                        if (index >= 0 && index < lines.size()) {
                            Overlay.markDead(work.code(),
                                    lines.get(index).url);
                        }
                        host.message(obj.optString("message",
                                "播放失败，请换一条线路或补链"));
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
        // 全屏先退全屏留在详情；非全屏返回停播后退页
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

    private long startPositionMs() {
        return resumePositionMs;
    }

    private void loadResumePosition() {
        Host.call(host, "history.get",
                Host.args("id", "actress:" + work.code()), data -> {
                    JSONObject row = Host.obj(data);
                    resumePositionMs = row.optLong("positionMs",
                            row.optLong("position", 0));
                }, msg -> {
                });
    }

    private void playMagnet(Db.Line magnet,
            List<Db.Actress> actresses) {
        // Koreplay 无磁力边下边播/115 引擎：不假装能播，
        // 明示并保留磁力原文供长按复制（行副标题已显原文）。
        host.message("Koreplay 暂无磁力边下边播引擎，"
                + "磁力链接保留在本页，可复制到下载工具");
        reportCount("browse", actresses);
    }

    private void fillLines(boolean lazyToo,
            List<Db.Actress> actresses, List<String> tags,
            List<Db.Work> related) {
        if (filling) return;
        filling = true;
        render(actresses, tags, related);
        Pages.bg(() -> Crawler.fillLines(work.code(), lazyToo),
                result -> {
                    filling = false;
                    if (!alive) return;
                    meta = Overlay.metaOf(work.code());
                    List<Db.Line> dbLines = db == null
                            ? new ArrayList<>()
                            : db.linesOf(work.vodId);
                    mergeLines(dbLines);
                    render(actresses, tags, related);
                    host.message(String.join("\n", result.notes));
                }, msg -> {
                    filling = false;
                    if (alive) {
                        render(actresses, tags, related);
                        host.message("补链失败：" + msg);
                    }
                });
    }

    private void fillMeta(List<Db.Actress> actresses,
            List<String> tags, List<Db.Work> related) {
        host.message("正在补全资料…");
        Pages.bg(() -> Crawler.fillMeta(work.code()), result -> {
            if (!alive) return;
            meta = Overlay.metaOf(work.code());
            List<Db.Line> dbLines = db == null ? new ArrayList<>()
                    : db.linesOf(work.vodId);
            mergeLines(dbLines);
            render(actresses, tags, related);
            host.message(String.join("\n", result.notes));
        }, msg -> {
            if (alive) host.message("补全失败：" + msg);
        });
    }

    private void reportCount(String kind,
            List<Db.Actress> actresses) {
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
            workRow.put("title", work.title);
            workRow.put("cover", work.pic);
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
            entry.put("title", work.title);
            entry.put("cover", work.pic);
            entry.put("kind", "actress");
            entry.put("code", work.code());
            Host.call(host, "history.record",
                    Host.args("entry", entry), data -> {
                    }, msg -> {
                    });
        } catch (Throwable ignored) {
        }
    }
}
