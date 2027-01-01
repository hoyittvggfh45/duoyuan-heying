package com.fanren.core;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.fongmi.vodplus.module.ModulePage;
import com.fongmi.vodplus.module.PageHost;
import com.fongmi.vodplus.module.player.InlinePlayer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 四件共用页面：首页（分类/搜索/网格/翻页）、详情、书架历史。
 * kind 决定数据源与打开方式：drama/novel/comic/audio。
 */
final class Pages {

    private Pages() {
    }

    static final ExecutorService IO =
            Executors.newFixedThreadPool(4);
    static final Handler MAIN =
            new Handler(Looper.getMainLooper());

    static void open(PageHost host, String route) {
        host.openPage(route, route);
    }

    static <T> void bg(java.util.concurrent.Callable<T> work,
            java.util.function.Consumer<T> ok,
            java.util.function.Consumer<String> err) {
        IO.execute(() -> {
            try {
                T result = work.call();
                MAIN.post(() -> ok.accept(result));
            } catch (Throwable t) {
                String msg = t.getMessage() == null
                        ? String.valueOf(t) : t.getMessage();
                MAIN.post(() -> err.accept(msg));
            }
        });
    }

    static String kindName(String kind) {
        switch (kind) {
            case "drama":
                return "🔞短剧";
            case "novel":
                return "小说";
            case "comic":
                return "漫画";
            default:
                return "听书";
        }
    }

    static String[][] catsOf(String kind) {
        switch (kind) {
            case "drama":
                return Sources.Drama.CATS;
            case "novel":
                return Sources.Novel.CATS;
            case "comic":
                return Sources.Comic.CATS;
            default:
                return Sources.Audio.CATS;
        }
    }

    static List<Ui.Card> loadList(String kind, String cat,
            int page) throws Exception {
        switch (kind) {
            case "drama":
                return Sources.Drama.list(cat, page);
            case "novel":
                return Sources.Novel.list(cat, page);
            case "comic":
                return Sources.Comic.list(cat, page);
            default:
                return Sources.Audio.list(cat, page);
        }
    }

    static List<Ui.Card> loadSearch(String kind, String key,
            int page) throws Exception {
        switch (kind) {
            case "drama":
                return Sources.Drama.search(key, page);
            case "novel":
                return Sources.Novel.search(key);
            case "comic":
                return Sources.Comic.search(key, page);
            default:
                return Sources.Audio.search(key);
        }
    }

    static Sources.Detail loadDetail(String kind, String id)
            throws Exception {
        switch (kind) {
            case "drama":
                return Sources.Drama.detail(id);
            case "novel":
                return Sources.Novel.detail(id);
            case "comic":
                return Sources.Comic.detail(id);
            default:
                return Sources.Audio.detail(id);
        }
    }

    /** 封面加载：短剧封面可能 AES 加密，解密失败回落宿主加载。 */
    static void loadCover(PageHost host, String kind,
            String cover, ImageView image) {
        if (cover == null || cover.isEmpty()) return;
        if (!"drama".equals(kind)) {
            host.image(cover, image);
            return;
        }
        IO.execute(() -> {
            Bitmap bitmap = null;
            try {
                byte[] raw = Net.fetchBytes(cover,
                        Net.headers("Referer",
                                Sources.Drama.host + "/"), null);
                bitmap = BitmapFactory.decodeByteArray(raw, 0,
                        raw.length);
                if (bitmap == null) {
                    byte[] plain = decryptCover(raw);
                    if (plain != null) {
                        bitmap = BitmapFactory.decodeByteArray(
                                plain, 0, plain.length);
                    }
                }
            } catch (Throwable ignored) {
            }
            Bitmap result = bitmap;
            MAIN.post(() -> {
                if (result != null) {
                    image.setImageBitmap(result);
                } else {
                    host.image(cover, image);
                }
            });
        });
    }

    private static byte[] decryptCover(byte[] raw) {
        try {
            javax.crypto.Cipher cipher =
                    javax.crypto.Cipher.getInstance(
                            "AES/CBC/PKCS5Padding");
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE,
                    new javax.crypto.spec.SecretKeySpec(
                            "f5d965df75336270".getBytes("UTF-8"),
                            "AES"),
                    new javax.crypto.spec.IvParameterSpec(
                            "97b60394abc2fbe1".getBytes("UTF-8")));
            return cipher.doFinal(raw);
        } catch (Throwable t) {
            return null;
        }
    }

    abstract static class BasePage implements ModulePage {
        PageHost host;
        Context ctx;
        LinearLayout root;
        volatile boolean alive = true;

        @Override
        public final View createView(PageHost host,
                Bundle bundle) {
            this.host = host;
            this.ctx = host.context();
            root = Ui.column(ctx);
            build();
            return root;
        }

        abstract void build();

        @Override
        public void destroy() {
            alive = false;
        }

        void setContent(View view) {
            if (!alive) return;
            root.removeAllViews();
            root.addView(view, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT));
        }
    }

    // ---------- 首页 ----------

    static final class HomePage extends BasePage {
        private final String kind;
        private int catIndex;
        private int page = 1;
        private String query = "";
        private final List<Ui.Card> cards = new ArrayList<>();
        private LinearLayout body;

        HomePage(String kind) {
            this.kind = kind;
        }

        @Override
        void build() {
            LinearLayout col = Ui.column(ctx);
            col.addView(Ui.title(ctx, kindName(kind)));
            LinearLayout searchRow = Ui.row(ctx);
            EditText search = Ui.searchBox(ctx,
                    "搜索" + kindName(kind).replace("🔞", ""));
            searchRow.addView(search);
            searchRow.addView(Ui.button(ctx, "搜索", true, () -> {
                query = search.getText().toString().trim();
                page = 1;
                cards.clear();
                load();
            }));
            searchRow.addView(Ui.button(ctx, "书架", false,
                    () -> open(host, "shelf:" + kind)));
            col.addView(searchRow);
            String[][] cats = catsOf(kind);
            List<String> labels = new ArrayList<>();
            for (String[] cat : cats) labels.add(cat[1]);
            col.addView(Ui.chipBar(ctx, labels, catIndex,
                    index -> {
                        catIndex = index;
                        query = "";
                        page = 1;
                        cards.clear();
                        build();
                    }));
            body = Ui.column(ctx);
            LinearLayout.LayoutParams bodyParams =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            0, 1f);
            body.setLayoutParams(bodyParams);
            col.addView(body);
            setContent(col);
            load();
        }

        private void load() {
            body.removeAllViews();
            if (cards.isEmpty()) {
                body.addView(Ui.loading(ctx, "正在加载…"));
            }
            String cat = catsOf(kind)[catIndex][0];
            int atPage = page;
            String atQuery = query;
            bg(() -> atQuery.isEmpty()
                            ? loadList(kind, cat, atPage)
                            : loadSearch(kind, atQuery, atPage),
                    result -> {
                        if (!alive) return;
                        if (atPage == 1) cards.clear();
                        cards.addAll(result);
                        render(result.isEmpty());
                    },
                    msg -> {
                        if (!alive) return;
                        body.removeAllViews();
                        body.addView(Ui.empty(ctx,
                                "加载失败：" + msg
                                        + "\n网络或站点暂时不可用，"
                                        + "稍后重试",
                                "重试", this::load));
                    });
        }

        private void render(boolean lastEmpty) {
            body.removeAllViews();
            if (cards.isEmpty()) {
                body.addView(Ui.empty(ctx,
                        query.isEmpty() ? "这个分类暂时没有内容"
                                : "没有搜到「" + query + "」",
                        null, null));
                return;
            }
            GridView grid = Ui.cardGrid(ctx, host, cards,
                    card -> open(host,
                            "detail:" + kind + ":" + card.id),
                    (card, image) -> loadCover(host, kind,
                            card.cover, image));
            grid.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0, 1f));
            body.addView(grid);
            if (!lastEmpty) {
                body.addView(Ui.button(ctx, "加载下一页", false,
                        () -> {
                            page++;
                            load();
                        }));
            }
        }
    }

    // ---------- 书架 / 历史 ----------

    static final class ShelfPage extends BasePage {
        private final String kind;

        ShelfPage(String kind) {
            this.kind = kind;
        }

        @Override
        void build() {
            LinearLayout col = Ui.column(ctx);
            col.addView(Ui.title(ctx,
                    kindName(kind) + "书架"));
            ScrollView scroll = Ui.scroll(ctx, col);
            setContent(scroll);
            addSection(col, "我的书架", Store.shelf());
            addSection(col, "最近看过", Store.history());
        }

        private void addSection(LinearLayout col, String label,
                JSONArray entries) {
            col.addView(Ui.section(ctx, label));
            List<Ui.Card> cards = new ArrayList<>();
            for (int i = 0; i < entries.length(); i++) {
                JSONObject o = entries.optJSONObject(i);
                if (o == null
                        || !kind.equals(o.optString("kind"))) {
                    continue;
                }
                Ui.Card card = new Ui.Card();
                card.id = o.optString("id");
                card.title = o.optString("title");
                card.cover = o.optString("cover");
                JSONObject progress =
                        Store.progress(kind, card.id);
                card.remark = progress == null
                        ? o.optString("remark")
                        : "看到 "
                                + progress.optString(
                                        "chapterTitle");
                cards.add(card);
            }
            if (cards.isEmpty()) {
                col.addView(Ui.caption(ctx, "还没有内容"));
                return;
            }
            GridView grid = Ui.cardGrid(ctx, host, cards,
                    card -> open(host,
                            "detail:" + kind + ":" + card.id),
                    (card, image) -> loadCover(host, kind,
                            card.cover, image));
            int rows = (cards.size() + 2) / 3;
            grid.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Ui.dp(ctx, rows * 190)));
            col.addView(grid);
        }
    }

    // ---------- 详情 ----------

    static final class DetailPage extends BasePage {
        private final String kind;
        private final String id;
        private Sources.Detail detail;
        private FrameLayout posterBox;
        private InlinePlayer inlinePlayer;
        private View inlinePlayerView;
        private boolean inlineUnsupported;
        private int currentEpisode = -1;
        private TextView statusLine;

        DetailPage(String kind, String id) {
            this.kind = kind;
            this.id = id;
        }

        @Override
        void build() {
            setContent(Ui.loading(ctx, "正在加载详情…"));
            bg(() -> loadDetail(kind, id), result -> {
                if (!alive) return;
                detail = result;
                Store.recordHistory(kind, id, detail.title,
                        detail.cover, detail.remark);
                render();
            }, msg -> {
                if (!alive) return;
                setContent(Ui.empty(ctx, "详情加载失败：" + msg,
                        "重试", this::build));
            });
        }

        private void render() {
            LinearLayout col = Ui.column(ctx);
            posterBox = Ui.posterBox(ctx,
                    "drama".equals(kind) ? 230 : 300);
            Ui.fillPoster(ctx, host, posterBox, detail.cover,
                    "drama".equals(kind),
                    "drama".equals(kind)
                            ? () -> playEpisode(
                                    resumeEpisode())
                            : null,
                    (cover, image) -> loadCover(host, kind,
                            cover, image));
            col.addView(posterBox);
            col.addView(Ui.title(ctx, detail.title));
            if (!detail.remark.isEmpty()) {
                col.addView(Ui.caption(ctx, detail.remark));
            }
            if (!detail.synopsis.isEmpty()) {
                TextView synopsis = Ui.text(ctx,
                        detail.synopsis, 14, Ui.MUTED, false);
                synopsis.setPadding(Ui.dp(ctx, 16), 0,
                        Ui.dp(ctx, 16), Ui.dp(ctx, 8));
                synopsis.setMaxLines(4);
                col.addView(synopsis);
            }
            statusLine = Ui.caption(ctx, "");
            col.addView(statusLine);
            LinearLayout actions = Ui.row(ctx);
            actions.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), 0);
            boolean inShelf = Store.inShelf(kind, id);
            actions.addView(Ui.button(ctx,
                    inShelf ? "已在书架" : "加入书架", inShelf,
                    () -> {
                        Store.toggleShelf(kind, id, detail.title,
                                detail.cover, detail.remark);
                        render();
                    }));
            int resume = resumeEpisode();
            String resumeLabel = resume > 0
                    && resume < detail.chapters.size()
                            ? "继续：" + detail.chapters
                                    .get(resume)[0]
                            : null;
            switch (kind) {
                case "drama":
                    actions.addView(Ui.button(ctx,
                            resumeLabel == null ? "播放"
                                    : resumeLabel,
                            true, () -> playEpisode(resume)));
                    actions.addView(Ui.button(ctx, "刷剧", false,
                            () -> open(host, "binge:" + id
                                    + ":" + resume)));
                    break;
                case "novel":
                    actions.addView(Ui.button(ctx,
                            resumeLabel == null ? "开始阅读"
                                    : resumeLabel,
                            true, () -> openReader(resume)));
                    actions.addView(Ui.button(ctx, "听小说",
                            false, () -> open(host,
                                    "tts:" + id + ":" + resume)));
                    break;
                case "comic":
                    actions.addView(Ui.button(ctx,
                            resumeLabel == null ? "开始看"
                                    : resumeLabel,
                            true, () -> openReader(resume)));
                    break;
                default:
                    actions.addView(Ui.button(ctx,
                            resumeLabel == null ? "开始听"
                                    : resumeLabel,
                            true, () -> open(host,
                                    "audio:" + id + ":"
                                            + resume)));
                    break;
            }
            col.addView(actions);
            col.addView(Ui.section(ctx,
                    "drama".equals(kind) ? "选集"
                            : "audio".equals(kind) ? "章节"
                                    : "目录"));
            LinearLayout chapterBox = Ui.column(ctx);
            chapterBox.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), Ui.dp(ctx, 20));
            int shown = Math.min(detail.chapters.size(), 300);
            LinearLayout row = null;
            for (int i = 0; i < shown; i++) {
                if (i % 4 == 0) {
                    row = Ui.row(ctx);
                    chapterBox.addView(row);
                }
                final int index = i;
                String label = detail.chapters.get(i)[0];
                if (label.length() > 8) {
                    label = label.substring(0, 8);
                }
                row.addView(Ui.chip(ctx, label, i == resume,
                        () -> onChapter(index)));
            }
            if (detail.chapters.size() > shown) {
                chapterBox.addView(Ui.caption(ctx,
                        "共 " + detail.chapters.size()
                                + " 章，目录只显示前 " + shown
                                + " 章，阅读页可逐章翻"));
            }
            col.addView(chapterBox);
            setContent(Ui.scroll(ctx, col));
            if (inlinePlayerView != null) {
                attachInlinePlayer();
            }
        }

        private int resumeEpisode() {
            JSONObject progress = Store.progress(kind, id);
            if (progress == null) return 0;
            int chapter = progress.optInt("chapter", 0);
            return Math.max(0, Math.min(chapter,
                    Math.max(0, detail.chapters.size() - 1)));
        }

        private void onChapter(int index) {
            switch (kind) {
                case "drama":
                    playEpisode(index);
                    break;
                case "novel":
                case "comic":
                    openReader(index);
                    break;
                default:
                    open(host, "audio:" + id + ":" + index);
                    break;
            }
        }

        private void openReader(int index) {
            open(host, "read:" + kind + ":" + id + ":"
                    + index);
        }

        // ----- 短剧页内播放（宿主 InlinePlayer 契约） -----

        private void playEpisode(int index) {
            if (index < 0
                    || index >= detail.chapters.size()) {
                return;
            }
            currentEpisode = index;
            String ep = detail.chapters.get(index)[1];
            statusLine.setText("正在取流："
                    + detail.chapters.get(index)[0] + "…");
            bg(() -> Sources.Drama.playUrls(id, ep), urls -> {
                if (!alive) return;
                List<String[]> lines = new ArrayList<>();
                if (!urls[0].isEmpty()) {
                    lines.add(new String[]{"主线路", urls[0]});
                }
                if (!urls[1].isEmpty()
                        && !urls[1].equals(urls[0])) {
                    lines.add(new String[]{"备用线路", urls[1]});
                }
                if (lines.isEmpty()) {
                    statusLine.setText("这一集没有播放地址，"
                            + "换一集试试");
                    host.message("这一集没有播放地址，换一集试试");
                    return;
                }
                startInline(lines, index);
            }, msg -> {
                if (!alive) return;
                statusLine.setText("取流失败：" + msg);
                host.message("取流失败：" + msg);
            });
        }

        private void startInline(List<String[]> lines,
                int index) {
            InlinePlayer player = ensureInlinePlayer();
            if (player == null) {
                host.message(inlineUnsupported
                        ? "当前 Koreplay 版本不支持页内播放，"
                                + "请升级 Koreplay 到 2027.01.04"
                                + " 后再播"
                        : "页内播放启动失败，请重试");
                return;
            }
            try {
                JSONArray arr = new JSONArray();
                for (String[] line : lines) {
                    JSONObject headers = new JSONObject();
                    headers.put("User-Agent", Net.UA);
                    headers.put("Referer",
                            Sources.Drama.host + "/");
                    JSONObject item = new JSONObject();
                    item.put("label", line[0]);
                    item.put("url", line[1]);
                    item.put("headers", headers);
                    arr.put(item);
                }
                attachInlinePlayer();
                player.setLines(arr.toString(), 0,
                        detail.title + " "
                                + detail.chapters.get(index)[0]);
                Store.saveProgress(kind, id, index, 0, 0,
                        detail.chapters.get(index)[0]);
                statusLine.setText("正在播放："
                        + detail.chapters.get(index)[0]
                        + "（播不了自动换备用线路）");
            } catch (Throwable t) {
                host.message("页内播放启动失败，请重试");
            }
        }

        private InlinePlayer ensureInlinePlayer() {
            if (inlinePlayer != null) return inlinePlayer;
            if (inlineUnsupported) return null;
            try {
                Class<?> type = Class.forName(
                        "com.github.tvbox.osc.mobile.plugins.vpm"
                                + ".VpmInlinePlayerView");
                Object instance = type.getConstructor(
                        Context.class).newInstance(ctx);
                InlinePlayer player = (InlinePlayer) instance;
                player.setEventListener(event -> {
                    try {
                        JSONObject obj = new JSONObject(event);
                        String typeName = obj.optString("type");
                        if ("error".equals(typeName)) {
                            host.message(obj.optString("message",
                                    "播放失败，换一集试试"));
                            if (statusLine != null) {
                                statusLine.setText(
                                        "播放失败，换一集试试");
                            }
                        } else if ("ended".equals(typeName)) {
                            int next = currentEpisode + 1;
                            if (next < detail.chapters.size()) {
                                host.message("自动播放下一集");
                                playEpisode(next);
                            }
                        } else if ("line".equals(typeName)
                                && obj.optInt("index", 0) > 0) {
                            host.message("主线路播放失败，"
                                    + "已自动换到备用线路");
                        }
                    } catch (Throwable ignored) {
                    }
                });
                inlinePlayerView = (View) instance;
                inlinePlayer = player;
                return player;
            } catch (ClassNotFoundException
                    | NoClassDefFoundError | ClassCastException
                    | NoSuchMethodError e) {
                inlineUnsupported = true;
                return null;
            } catch (Throwable t) {
                return null;
            }
        }

        private void attachInlinePlayer() {
            if (inlinePlayerView == null || posterBox == null) {
                return;
            }
            android.view.ViewGroup parent =
                    (android.view.ViewGroup)
                            inlinePlayerView.getParent();
            if (parent == posterBox) return;
            if (parent != null) {
                parent.removeView(inlinePlayerView);
            }
            posterBox.removeAllViews();
            posterBox.addView(inlinePlayerView,
                    new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams
                                    .MATCH_PARENT));
        }

        @Override
        public boolean onBack() {
            if (inlinePlayer != null) {
                try {
                    if (inlinePlayer.exitFullscreenIfNeeded()) {
                        return true;
                    }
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
    }
}
