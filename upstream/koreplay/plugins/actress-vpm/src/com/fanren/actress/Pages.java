package com.fanren.actress;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.fongmi.vodplus.module.ModulePage;
import com.fongmi.vodplus.module.PageHost;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 插件页面集（一期核心页 + 二期详情/补全衔接）：
 * home 首页作品流 / actresses 女优名单 / actress:名 女优
 * 详情 / work:id 作品详情 / search 搜索 / rank 榜单 /
 * annual 2026榜 / tags 标签分类 / tag: / category: /
 * prefix: 厂牌 / manage 数据库管理（导入/挂载/收藏/历史）。
 * 路由参数编码进 route，instanceId=route。底栏页签内下钻走
 * 宿主内嵌页栈（当前页面内压栈切换、底栏常驻、返回逐级
 * 回退），openPage 不再推独立全屏页；扩展页/设置独立打开时
 * 仍是独立页栈，返回条与系统返回同口径逐级退。
 */
final class Pages {

    private Pages() {
    }

    static final ExecutorService IO = Executors.newFixedThreadPool(4);
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static final int PAGE_SIZE = 60;

    static void open(PageHost host, String route) {
        host.openPage(route, route);
    }

    static void openWork(PageHost host, Db.Work work) {
        open(host, "work:" + work.vodId + "|" + work.dbPath);
    }

    static void openActress(PageHost host, String name) {
        open(host, "actress:" + name);
    }

    /** 后台跑活、主线程回结果；页销毁后由调用方自查 alive。 */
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

    abstract static class BasePage implements ModulePage {
        PageHost host;
        Context ctx;
        LinearLayout root;
        private LinearLayout contentHolder;
        volatile boolean alive = true;

        @Override
        public final View createView(PageHost host, Bundle bundle) {
            this.host = host;
            this.ctx = host.context();
            root = Ui.column(ctx);
            // 下钻页常驻页内返回条（首页是页签根页不加）：点按
            // 在当前页签内回退上一层，加载态下也在，不跳页。
            if (!(this instanceof HomePage)) {
                root.addView(Ui.backBar(ctx, () -> host.back()));
            }
            contentHolder = Ui.column(ctx);
            root.addView(contentHolder, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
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
            contentHolder.removeAllViews();
            contentHolder.addView(view, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT));
        }

        void loading(String message) {
            setContent(Ui.loading(ctx, message));
        }

        /** 成人门自查后建页：门关只显占位（gate.adultOn）。 */
        void gated(Runnable build) {
            loading("正在打开演员库…");
            Host.adultOn(on -> {
                if (!alive) return;
                if (!on) {
                    setContent(Ui.empty(ctx,
                            "成人内容已关闭\n到演员库「管理」里打开成人内容开关",
                            null, null));
                    return;
                }
                build.run();
            });
        }

        void noLibrary(String message) {
            LinearLayout col = Ui.column(ctx);
            col.addView(Ui.title(ctx, "🔞演员库"));
            col.addView(Ui.caption(ctx, message));
            col.addView(Ui.button(ctx, "在线导入数据库（通用链）", true,
                    () -> ManagePage.importOnline(host, this)));
            col.addView(Ui.button(ctx, "手动导入 / 挂载数据库", false,
                    () -> open(host, "manage")));
            setContent(col);
        }
    }

    // ---------- 首页 ----------

    static final class HomePage extends BasePage {
        private static final String[] TABS = {
                "全部", "女优", "2026榜单", "女优榜单", "本地数据库"};
        private int tab;
        private Ui.WorkAdapter adapter;
        private int offset;
        private boolean loadingMore;
        private boolean exhausted;
        private String mode = "latest"; // latest/recent/recommend

        @Override
        void build() {
            gated(this::buildHome);
        }

        private void buildHome() {
            loading("正在加载演员库…");
            bg(() -> Db.library(false), lib -> {
                if (!alive) return;
                if (!lib.hasMain() && lib.mounted.isEmpty()) {
                    noLibrary("还没有数据库。装上插件后先导入数据库："
                            + "在线导入与鸿蒙视界通用同一条链"
                            + "（约148MB，只升不降、自导入不覆盖），"
                            + "也可以手动导入或挂载本地库。");
                    // 进页自动判定在线导入（自导入不覆盖、只升不降）
                    Host.call(host, "db.importOnline",
                            Host.args("force", false), data -> {
                                JSONObject d = Host.obj(data);
                                if (d.optBoolean("changed")) {
                                    Db.dropLibraryCache();
                                    buildHome();
                                }
                            }, msg -> {
                            });
                    return;
                }
                render(lib);
            }, msg -> {
                if (alive) noLibrary("数据库打开失败：" + msg);
            });
        }

        private void render(Db.Library lib) {
            LinearLayout col = Ui.column(ctx);
            LinearLayout head = Ui.row(ctx);
            TextView t = Ui.title(ctx, "🔞演员库");
            head.addView(t, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            head.addView(Ui.button(ctx, "搜索", false,
                    () -> open(host, "search")));
            head.addView(Ui.button(ctx, "管理", false,
                    () -> open(host, "manage")));
            col.addView(head);
            StringBuilder stats = new StringBuilder();
            if (lib.main != null) {
                stats.append("作品 ").append(Ui.fmtCount(
                                lib.main.count("videos")))
                        .append(" · 女优 ").append(Ui.fmtCount(
                                lib.main.count("actresses")))
                        .append(" · 播放链接 ").append(Ui.fmtCount(
                                lib.main.count("video_play_urls")));
                String version = lib.main.meta("library_version");
                if (!version.isEmpty()) {
                    stats.append(" · ").append(shortVersion(version));
                }
            }
            if (!lib.mounted.isEmpty()) {
                stats.append(" · 挂载 ").append(lib.mounted.size())
                        .append(" 份");
            }
            col.addView(Ui.caption(ctx, stats.toString()));
            col.addView(Ui.tabs(ctx, Arrays.asList(TABS), tab, i -> {
                tab = i;
                switch (i) {
                    case 1:
                        open(host, "actresses");
                        tab = 0;
                        break;
                    case 2:
                        open(host, "annual");
                        tab = 0;
                        break;
                    case 3:
                        open(host, "rank");
                        tab = 0;
                        break;
                    case 4:
                        open(host, "manage");
                        tab = 0;
                        break;
                    default:
                        render(lib);
                }
            }));
            List<String> modes = Arrays.asList(
                    "最近更新", "全部作品", "推荐", "标签/分类", "收藏", "历史");
            int modeIndex = "recent".equals(mode) ? 0
                    : "recommend".equals(mode) ? 2 : 1;
            col.addView(Ui.tabs(ctx, modes, modeIndex, i -> {
                switch (i) {
                    case 0:
                        mode = "recent";
                        render(lib);
                        break;
                    case 1:
                        mode = "latest";
                        render(lib);
                        break;
                    case 2:
                        mode = "recommend";
                        render(lib);
                        break;
                    case 3:
                        open(host, "tags");
                        break;
                    case 4:
                        open(host, "favs");
                        break;
                    default:
                        open(host, "history");
                }
            }));
            adapter = new Ui.WorkAdapter(host,
                    w -> openWork(host, w));
            GridView grid = Ui.workGrid(ctx, adapter);
            col.addView(grid, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            setContent(col);
            offset = 0;
            exhausted = false;
            loadPage(lib, true);
            Ui.onGridBottom(grid, () -> loadPage(lib, false));
        }

        private String shortVersion(String version) {
            int idx = version.indexOf("yk");
            return idx >= 0 ? version.substring(idx) : version;
        }

        private void loadPage(Db.Library lib, boolean first) {
            if (loadingMore || exhausted) return;
            loadingMore = true;
            final int at = first ? 0 : offset;
            bg(() -> {
                if ("recommend".equals(mode)) {
                    long seed = System.currentTimeMillis()
                            / (12L * 3600 * 1000);
                    return lib.main == null
                            ? new ArrayList<Db.Work>()
                            : lib.main.randomWorks(PAGE_SIZE, seed);
                }
                // 最近更新/全部：主库+挂载库交错混排
                return lib.mergedLatest(PAGE_SIZE, at);
            }, works -> {
                loadingMore = false;
                if (!alive) return;
                if (first) {
                    adapter.setItems(works);
                    offset = PAGE_SIZE;
                } else {
                    adapter.addItems(works);
                    offset += PAGE_SIZE;
                }
                if (works.size() < PAGE_SIZE
                        || "recommend".equals(mode)) {
                    exhausted = true;
                }
            }, msg -> {
                loadingMore = false;
                if (alive) host.message("加载失败：" + msg);
            });
        }
    }

    // ---------- 女优名单 ----------

    static final class ActressListPage extends BasePage {
        private String className = "";
        private String order = "count";
        private Ui.ActressAdapter adapter;
        private int offset;
        private boolean loadingMore;
        private boolean exhausted;

        @Override
        void build() {
            gated(() -> {
                loading("正在加载女优名单…");
                bg(() -> Db.library(false), lib -> {
                    if (!alive) return;
                    if (lib.main == null) {
                        noLibrary("还没有数据库，先导入再看女优名单。");
                        return;
                    }
                    render(lib);
                }, msg -> {
                    if (alive) noLibrary("数据库打开失败：" + msg);
                });
            });
        }

        private void render(Db.Library lib) {
            LinearLayout col = Ui.column(ctx);
            col.addView(Ui.title(ctx, "女优名单"));
            // 动态分类页签（actress_class），男优恒置顶
            bg(() -> lib.main.actressClasses(), classes -> {
                if (!alive) return;
                List<String> titles = new ArrayList<>();
                titles.add("全部");
                List<String[]> sorted = new ArrayList<>(classes);
                sorted.sort((a, b) -> {
                    boolean am = a[0].contains("男优");
                    boolean bm = b[0].contains("男优");
                    if (am != bm) return am ? -1 : 1;
                    return 0;
                });
                for (String[] row : sorted) {
                    titles.add(row[0] + " " + Ui.fmtCount(
                            parseLong(row[1])));
                }
                int current = 0;
                for (int i = 0; i < sorted.size(); i++) {
                    if (sorted.get(i)[0].equals(className)) {
                        current = i + 1;
                    }
                }
                View tabs = Ui.tabs(ctx, titles, current, i -> {
                    className = i == 0 ? "" : sorted.get(i - 1)[0];
                    render(lib);
                });
                col.addView(tabs, 1);
            }, msg -> {
            });
            col.addView(Ui.tabs(ctx,
                    Arrays.asList("按作品数", "按名字"),
                    "count".equals(order) ? 0 : 1, i -> {
                        order = i == 0 ? "count" : "name";
                        render(lib);
                    }));
            adapter = new Ui.ActressAdapter(host,
                    a -> openActress(host, a.name));
            GridView grid = Ui.actressGrid(ctx, adapter);
            col.addView(grid, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            setContent(col);
            offset = 0;
            exhausted = false;
            loadPage(lib, true);
            Ui.onGridBottom(grid, () -> loadPage(lib, false));
        }

        private void loadPage(Db.Library lib, boolean first) {
            if (loadingMore || exhausted) return;
            loadingMore = true;
            final int at = first ? 0 : offset;
            final String cls = className;
            final String ord = order;
            bg(() -> lib.main.actressList(cls, ord, PAGE_SIZE, at),
                    list -> {
                        loadingMore = false;
                        if (!alive) return;
                        if (first) {
                            adapter.setItems(list);
                            offset = PAGE_SIZE;
                        } else {
                            adapter.addItems(list);
                            offset += PAGE_SIZE;
                        }
                        if (list.size() < PAGE_SIZE) exhausted = true;
                    }, msg -> {
                        loadingMore = false;
                        if (alive) host.message("加载失败：" + msg);
                    });
        }
    }

    static long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---------- 女优详情 ----------

    static final class ActressDetailPage extends BasePage {
        private final String name;
        private String kind = "all"; // all/censored/uncensored
        private Ui.WorkAdapter adapter;
        private int offset;
        private boolean loadingMore;
        private boolean exhausted;
        private boolean faved;

        ActressDetailPage(String name) {
            this.name = name;
        }

        @Override
        void build() {
            gated(() -> {
                loading("正在加载女优详情…");
                bg(() -> {
                    Db.Library lib = Db.library(false);
                    Db.Actress a = lib.main == null ? null
                            : lib.main.actressByName(name);
                    return new Object[]{lib, a};
                }, result -> {
                    if (!alive) return;
                    Db.Library lib = (Db.Library) result[0];
                    Db.Actress a = (Db.Actress) result[1];
                    if (lib.main == null) {
                        noLibrary("还没有数据库，先导入再看详情。");
                        return;
                    }
                    render(lib, a);
                }, msg -> {
                    if (alive) host.message("加载失败：" + msg);
                });
            });
        }

        private void render(Db.Library lib, Db.Actress a) {
            LinearLayout col = Ui.column(ctx);
            LinearLayout head = Ui.row(ctx);
            head.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 14),
                    Ui.dp(ctx, 16), Ui.dp(ctx, 4));
            // 女优详情海报播放徽标：点头像进其当前分类第一部作品
            // 详情（海报大键真播），不乱跳其它女优/站点。
            head.addView(Ui.avatarPlay(ctx,
                    a == null ? "" : a.avatar, host, 72, () -> {
                        host.message("正在打开作品…");
                        bg(() -> "all".equals(kind)
                                ? lib.main.byActressName(name, 1, 0)
                                : lib.main.byActressNameKind(
                                        name, "uncensored".equals(kind),
                                        1, 0),
                                works -> {
                                    if (!alive) return;
                                    if (works.isEmpty()) {
                                        host.message(
                                                "暂无可播作品");
                                    } else {
                                        openWork(host, works.get(0));
                                    }
                                },
                                msg -> {
                                    if (alive) {
                                        host.message(
                                                "打开失败：" + msg);
                                    }
                                });
                    }));
            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(Ui.dp(ctx, 14), 0, 0, 0);
            texts.addView(Ui.text(ctx, name, 20, Ui.TEXT, true));
            StringBuilder info = new StringBuilder();
            if (a != null) {
                info.append(a.worksCount).append(" 部作品");
                if (!a.className.isEmpty()) {
                    info.append(" · ").append(a.className);
                }
                if (!a.birth.isEmpty()) {
                    info.append("\n生日 ").append(a.birth);
                }
                if (!a.height.isEmpty()) {
                    info.append(" · 身高 ").append(a.height);
                }
                if (!a.measurements.isEmpty()) {
                    info.append(" · 三围 ").append(a.measurements);
                }
                if (!a.debutYear.isEmpty()) {
                    info.append(" · 出道 ").append(a.debutYear);
                }
            }
            texts.addView(Ui.text(ctx, info.toString(), 13,
                    Ui.MUTED, false));
            head.addView(texts, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            col.addView(head);
            LinearLayout actions = Ui.row(ctx);
            actions.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), 0);
            final android.widget.Button favBtn = Ui.button(ctx,
                    "☆ 收藏", false, null);
            favBtn.setOnClickListener(v -> {
                JSONObject args = Host.args("name", name);
                try {
                    if (a != null) {
                        args.put("avatarUrl", a.avatar);
                        args.put("localId", a.cateId);
                        args.put("worksCount", a.worksCount);
                    }
                } catch (Throwable ignored) {
                }
                Host.call(host, "fav.toggle", args, data -> {
                    faved = Host.obj(data).optBoolean("faved");
                    favBtn.setText(faved ? "★ 已收藏" : "☆ 收藏");
                });
            });
            actions.addView(favBtn);
            Host.call(host, "fav.contains", Host.args("name", name),
                    data -> {
                        faved = Host.obj(data)
                                .optBoolean("faved");
                        favBtn.setText(faved ? "★ 已收藏" : "☆ 收藏");
                    }, msg -> {
                    });
            actions.addView(Ui.button(ctx, "补全资料", false, () -> {
                host.message("正在补全资料…");
                bg(() -> Crawler.fillActressProfile(name), result -> {
                    if (!alive) return;
                    host.message(result);
                    build();
                }, msg -> {
                    if (alive) host.message("补全失败：" + msg);
                });
            }));
            col.addView(actions);
            col.addView(Ui.tabs(ctx,
                    Arrays.asList("全部", "有码", "无码"),
                    "all".equals(kind) ? 0
                            : "censored".equals(kind) ? 1 : 2,
                    i -> {
                        kind = i == 0 ? "all"
                                : i == 1 ? "censored" : "uncensored";
                        render(lib, a);
                    }));
            adapter = new Ui.WorkAdapter(host, w -> openWork(host, w));
            adapter.showActress = false;
            GridView grid = Ui.workGrid(ctx, adapter);
            col.addView(grid, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            setContent(col);
            offset = 0;
            exhausted = false;
            loadPage(lib, true);
            Ui.onGridBottom(grid, () -> loadPage(lib, false));
        }

        private void loadPage(Db.Library lib, boolean first) {
            if (loadingMore || exhausted) return;
            loadingMore = true;
            final int at = first ? 0 : offset;
            final String k = kind;
            bg(() -> {
                if ("all".equals(k)) {
                    return lib.main.byActressName(name, PAGE_SIZE, at);
                }
                return lib.main.byActressNameKind(name,
                        "uncensored".equals(k), PAGE_SIZE, at);
            }, works -> {
                loadingMore = false;
                if (!alive) return;
                if (first) {
                    adapter.setItems(works);
                    offset = PAGE_SIZE;
                } else {
                    adapter.addItems(works);
                    offset += PAGE_SIZE;
                }
                if (works.size() < PAGE_SIZE) exhausted = true;
            }, msg -> {
                loadingMore = false;
                if (alive) host.message("加载失败：" + msg);
            });
        }
    }

    // ---------- 搜索 ----------

    static final class SearchPage extends BasePage {
        private LinearLayout results;
        private final Handler debounce =
                new Handler(Looper.getMainLooper());
        private Runnable pending;
        private int querySeq;

        @Override
        void build() {
            gated(() -> {
                LinearLayout col = Ui.column(ctx);
                col.addView(Ui.title(ctx, "搜索演员库"));
                EditText box = Ui.searchBox(ctx,
                        "番号 / 标题 / 女优名 / 标签");
                col.addView(box);
                ScrollView scroll = new ScrollView(ctx);
                results = Ui.column(ctx);
                scroll.addView(results);
                col.addView(scroll, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
                setContent(col);
                box.addTextChangedListener(new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence s,
                            int a, int b, int c) {
                    }

                    @Override
                    public void onTextChanged(CharSequence s, int a,
                            int b, int c) {
                    }

                    @Override
                    public void afterTextChanged(Editable s) {
                        if (pending != null) {
                            debounce.removeCallbacks(pending);
                        }
                        String q = s.toString().trim();
                        pending = () -> runSearch(q);
                        debounce.postDelayed(pending, 350);
                    }
                });
                box.setOnEditorActionListener((v, actionId, event) -> {
                    if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                        runSearch(box.getText().toString().trim());
                        return true;
                    }
                    return false;
                });
                box.requestFocus();
            });
        }

        private void runSearch(String q) {
            if (!alive) return;
            if (q.isEmpty()) {
                results.removeAllViews();
                return;
            }
            final int seq = ++querySeq;
            results.removeAllViews();
            results.addView(Ui.caption(ctx, "正在搜索「" + q + "」…"));
            bg(() -> {
                Db.Library lib = Db.library(false);
                List<Db.Actress> actresses = lib.main == null
                        ? new ArrayList<>()
                        : lib.main.searchActresses(q, 12);
                List<Db.Work> works = new ArrayList<>();
                for (Db db : lib.all()) {
                    works.addAll(db.searchWorks(q, 60, 0));
                    if (works.size() >= 60) break;
                }
                List<String[]> tags = lib.main == null
                        ? new ArrayList<>()
                        : lib.main.searchTags(q, 20);
                return new Object[]{actresses, works, tags};
            }, result -> {
                if (!alive || seq != querySeq) return;
                @SuppressWarnings("unchecked")
                List<Db.Actress> actresses =
                        (List<Db.Actress>) result[0];
                @SuppressWarnings("unchecked")
                List<Db.Work> works = (List<Db.Work>) result[1];
                @SuppressWarnings("unchecked")
                List<String[]> tags = (List<String[]>) result[2];
                results.removeAllViews();
                if (!actresses.isEmpty()) {
                    results.addView(Ui.section(ctx, "女优"));
                    Ui.ActressAdapter adapter =
                            new Ui.ActressAdapter(host,
                                    a -> openActress(host, a.name));
                    adapter.setItems(actresses);
                    GridView grid = Ui.actressGrid(ctx, adapter);
                    int rows = (actresses.size() + 3) / 4;
                    grid.setLayoutParams(new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            Ui.dp(ctx, rows * 128)));
                    results.addView(grid);
                }
                if (!tags.isEmpty()) {
                    results.addView(Ui.section(ctx, "标签"));
                    LinearLayout chips = Ui.row(ctx);
                    chips.setPadding(Ui.dp(ctx, 12), 0,
                            Ui.dp(ctx, 12), 0);
                    android.widget.HorizontalScrollView hs =
                            new android.widget.HorizontalScrollView(ctx);
                    for (String[] tag : tags) {
                        chips.addView(Ui.button(ctx,
                                tag[0] + " " + Ui.fmtCount(
                                        parseLong(tag[1])), false,
                                () -> open(host, "tag:" + tag[0])));
                    }
                    hs.addView(chips);
                    results.addView(hs);
                }
                results.addView(Ui.section(ctx,
                        "作品（" + works.size() + "）"));
                if (works.isEmpty() && actresses.isEmpty()) {
                    results.addView(Ui.caption(ctx,
                            "库里没搜到。可以点下面去在线源补链搜索。"));
                    results.addView(Ui.button(ctx,
                            "在线补链搜索 " + Db.canonicalCode(q), true,
                            () -> open(host, "work:"
                                    + Db.canonicalCode(q).toLowerCase()
                                    + "|")));
                } else {
                    Ui.WorkAdapter adapter = new Ui.WorkAdapter(host,
                            w -> openWork(host, w));
                    adapter.setItems(works);
                    GridView grid = Ui.workGrid(ctx, adapter);
                    int rows = (works.size() + 2) / 3;
                    grid.setLayoutParams(new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            Ui.dp(ctx, rows * 190)));
                    results.addView(grid);
                }
            }, msg -> {
                if (!alive || seq != querySeq) return;
                results.removeAllViews();
                results.addView(Ui.caption(ctx, "搜索失败：" + msg));
            });
        }

        @Override
        public void destroy() {
            super.destroy();
            if (pending != null) debounce.removeCallbacks(pending);
        }
    }

    // ---------- 通用作品列表页（标签/分类/厂牌） ----------

    static final class WorkListPage extends BasePage {
        private final String kind; // tag/category/prefix
        private final String value;
        private Ui.WorkAdapter adapter;
        private int offset;
        private boolean loadingMore;
        private boolean exhausted;

        WorkListPage(String kind, String value) {
            this.kind = kind;
            this.value = value;
        }

        @Override
        void build() {
            gated(() -> {
                loading("正在加载…");
                bg(() -> Db.library(false), lib -> {
                    if (!alive) return;
                    if (lib.main == null) {
                        noLibrary("还没有数据库，先导入再看。");
                        return;
                    }
                    LinearLayout col = Ui.column(ctx);
                    String title = "tag".equals(kind) ? "标签 · " + value
                            : "category".equals(kind)
                                    ? "分类 · " + value
                                    : "厂牌 · " + value.toUpperCase();
                    col.addView(Ui.title(ctx, title));
                    adapter = new Ui.WorkAdapter(host,
                            w -> openWork(host, w));
                    GridView grid = Ui.workGrid(ctx, adapter);
                    col.addView(grid, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, 0,
                            1f));
                    setContent(col);
                    offset = 0;
                    exhausted = false;
                    loadPage(lib, true);
                    Ui.onGridBottom(grid, () -> loadPage(lib, false));
                }, msg -> {
                    if (alive) host.message("加载失败：" + msg);
                });
            });
        }

        private void loadPage(Db.Library lib, boolean first) {
            if (loadingMore || exhausted) return;
            loadingMore = true;
            final int at = first ? 0 : offset;
            bg(() -> {
                switch (kind) {
                    case "tag":
                        return lib.main.byTag(value, PAGE_SIZE, at);
                    case "category":
                        return lib.main.byCategory(value, PAGE_SIZE, at);
                    default:
                        return lib.main.byPrefix(value, PAGE_SIZE, at);
                }
            }, works -> {
                loadingMore = false;
                if (!alive) return;
                if (first) {
                    adapter.setItems(works);
                    offset = PAGE_SIZE;
                } else {
                    adapter.addItems(works);
                    offset += PAGE_SIZE;
                }
                if (works.size() < PAGE_SIZE) exhausted = true;
            }, msg -> {
                loadingMore = false;
                if (alive) host.message("加载失败：" + msg);
            });
        }
    }

    // ---------- 标签/分类总览 ----------

    static final class TagsPage extends BasePage {
        @Override
        void build() {
            gated(() -> {
                loading("正在加载标签分类…");
                bg(() -> {
                    Db.Library lib = Db.library(false);
                    if (lib.main == null) return null;
                    return new Object[]{lib.main.categories(),
                            lib.main.topTags(120),
                            lib.main.actressClasses()};
                }, result -> {
                    if (!alive) return;
                    if (result == null) {
                        noLibrary("还没有数据库，先导入再看标签分类。");
                        return;
                    }
                    @SuppressWarnings("unchecked")
                    List<String[]> cats = (List<String[]>) result[0];
                    @SuppressWarnings("unchecked")
                    List<String[]> tags = (List<String[]>) result[1];
                    @SuppressWarnings("unchecked")
                    List<String[]> classes = (List<String[]>) result[2];
                    LinearLayout col = Ui.column(ctx);
                    col.addView(Ui.title(ctx, "标签 / 分类"));
                    col.addView(Ui.section(ctx, "分类"));
                    for (String[] row : cats) {
                        col.addView(Ui.listRow(ctx, row[0],
                                Ui.fmtCount(parseLong(row[1])) + " 部",
                                () -> open(host, "category:" + row[0])));
                    }
                    col.addView(Ui.section(ctx, "女优分类"));
                    for (String[] row : classes) {
                        col.addView(Ui.listRow(ctx, row[0],
                                Ui.fmtCount(parseLong(row[1])) + " 人",
                                () -> open(host, "actresses")));
                    }
                    col.addView(Ui.section(ctx, "热门标签"));
                    for (String[] row : tags) {
                        col.addView(Ui.listRow(ctx, row[0],
                                Ui.fmtCount(parseLong(row[1])) + " 部",
                                () -> open(host, "tag:" + row[0])));
                    }
                    setContent(Ui.scroll(ctx, col));
                }, msg -> {
                    if (alive) host.message("加载失败：" + msg);
                });
            });
        }
    }

    // ---------- 榜单 ----------

    static final class RankPage extends BasePage {
        private int tab; // 0 女优榜 1 作品榜 2 2026

        @Override
        void build() {
            gated(() -> {
                loading("正在加载榜单…");
                // 服务端聚合榜（count.rank，不带用户）；拉不到回退本地
                Host.call(host, "count.rank",
                        Host.args("limit", 100), data -> {
                            if (!alive) return;
                            render(Host.obj(data));
                        }, msg -> {
                            if (alive) render(null);
                        });
            });
        }

        private void render(JSONObject serverRank) {
            bg(() -> {
                Db.Library lib = Db.library(false);
                if (lib.main == null) return null;
                return new Object[]{lib.main.topActresses(100),
                        lib.main.topWorksByLines(60)};
            }, result -> {
                if (!alive) return;
                if (result == null) {
                    noLibrary("还没有数据库，先导入再看榜单。");
                    return;
                }
                @SuppressWarnings("unchecked")
                List<Db.Actress> actresses =
                        (List<Db.Actress>) result[0];
                @SuppressWarnings("unchecked")
                List<Db.Work> works = (List<Db.Work>) result[1];
                LinearLayout col = Ui.column(ctx);
                col.addView(Ui.title(ctx, "榜单"));
                col.addView(Ui.caption(ctx, serverRank == null
                        ? "本地榜（按作品数/线路数）"
                        : "按本机播放浏览量排"));
                col.addView(Ui.tabs(ctx,
                        Arrays.asList("女优榜", "作品榜", "2026榜单"),
                        tab, i -> {
                            if (i == 2) {
                                open(host, "annual");
                            } else {
                                tab = i;
                                render(serverRank);
                            }
                        }));
                if (tab == 0) {
                    JSONArray serverActresses = serverRank == null
                            ? null
                            : serverRank.optJSONArray("actresses");
                    if (serverActresses != null
                            && serverActresses.length() > 0) {
                        for (int i = 0; i < serverActresses.length();
                                i++) {
                            JSONObject row =
                                    serverActresses.optJSONObject(i);
                            if (row == null) continue;
                            String name = row.optString("name", "");
                            col.addView(Ui.listRow(ctx,
                                    (i + 1) + ". " + name,
                                    "播放 " + row.optLong("plays")
                                            + " · 浏览 "
                                            + row.optLong("browses"),
                                    () -> openActress(host, name)));
                        }
                    } else {
                        Ui.ActressAdapter adapter =
                                new Ui.ActressAdapter(host,
                                        a -> openActress(host, a.name));
                        adapter.setItems(actresses);
                        GridView grid = Ui.actressGrid(ctx, adapter);
                        col.addView(grid,
                                new LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams
                                                .MATCH_PARENT, 0, 1f));
                    }
                } else {
                    Ui.WorkAdapter adapter = new Ui.WorkAdapter(host,
                            w -> openWork(host, w));
                    adapter.setItems(works);
                    GridView grid = Ui.workGrid(ctx, adapter);
                    col.addView(grid, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, 0,
                            1f));
                }
                setContent(col);
            }, msg -> {
                if (alive) host.message("加载失败：" + msg);
            });
        }
    }
}
