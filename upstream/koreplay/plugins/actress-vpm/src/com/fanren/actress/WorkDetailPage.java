package com.fanren.actress;

import android.view.View;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 作品详情（二期）：封面/标题/番号/女优/标签/补全字段、
 * 多线路（库内 + 覆盖层补链 + 磁力）、剧照、相关作品。
 * 播放走 Koreplay PageHost.openMedia(ModuleMedia)：多线路
 * 一线一集（label 标来源、options 带 headers），宿主详情页
 * 换线播放；openMedia 不可用回落 play(url,title) 单线。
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
        // 播第一条可用线路失败自动换线；下方粉按钮与线路列表保留。
        col.addView(Ui.posterPlay(ctx, cover, host, 220, () -> {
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
                        shortUrl(line.url),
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
                        shortUrl(magnet.url),
                        () -> playMagnet(magnet, actresses)));
            }
            col.addView(Ui.caption(ctx,
                    "Koreplay 暂无磁力边下边播引擎，磁力保留原文可复制。"));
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

    private String shortUrl(String url) {
        if (url == null) return "";
        return url.length() > 72 ? url.substring(0, 72) + "…" : url;
    }

    /** Koreplay 多线路播放：openMedia 一线一集，失败回落单线。 */
    private void play(int startIndex, List<Db.Actress> actresses) {
        if (lines.isEmpty()) {
            host.message("暂无可播线路，先补链");
            return;
        }
        try {
            com.fongmi.vodplus.module.media.ModuleMedia.Builder media =
                    com.fongmi.vodplus.module.media.ModuleMedia.builder()
                            .id("actress:" + work.code())
                            .title(work.title)
                            .poster(!work.pic.isEmpty() ? work.pic
                                    : meta.optString("cover", ""))
                            .description(meta.optString("intro", ""));
            for (int i = 0; i < lines.size(); i++) {
                Db.Line line = lines.get(i);
                JSONObject headers = new JSONObject();
                for (java.util.Map.Entry<String, String> e
                        : line.headers.entrySet()) {
                    headers.put(e.getKey(), e.getValue());
                }
                if (headers.length() == 0) {
                    headers.put("User-Agent", Crawler.UA);
                }
                JSONObject options = new JSONObject();
                options.put("headers", headers);
                // 集名统一「播放」：线路名标来源，换线匹配靠单集对应，
                // 集名带来源名会让宿主按集名匹配永远对不上。
                com.fongmi.vodplus.module.media.ModuleEpisode episode =
                        com.fongmi.vodplus.module.media.ModuleEpisode
                                .direct("line-" + i, "播放", line.url)
                                .options(options);
                media.addLine(com.fongmi.vodplus.module.media.ModuleLine
                        .builder(line.label).addEpisode(episode).build());
                if (i == startIndex) {
                    media.start(line.label, "line-" + i);
                }
            }
            host.message("正在打开播放器…");
            host.openMedia(media.build());
            reportCount("play", actresses);
            recordHistory();
        } catch (Throwable t) {
            // 不静默：明示原因后回落单线直播，回落再失败也明示。
            host.message("多线路播放失败（"
                    + t.getClass().getSimpleName()
                    + "），改播单条线路");
            try {
                host.play(lines.get(startIndex).url, work.title);
            } catch (Throwable t2) {
                host.message("播放失败："
                        + t2.getClass().getSimpleName()
                        + "，请换一条线路或补链");
                return;
            }
            reportCount("play", actresses);
            recordHistory();
        }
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
