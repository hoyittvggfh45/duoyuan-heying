package com.fanren.actress;

import android.view.View;
import android.widget.LinearLayout;

import com.fongmi.vodplus.module.PageHost;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/**
 * 本地数据库管理：状态（生效路径/版本/来源/大小）、
 * 在线导入（通用链同一条，force=true 用户明确点）、
 * 手动导入（SAF 选文件→拷贝→db.importLocal 同一导入槽）、
 * 挂载库（多份只读并入总流，登记/取消不删原文件）、
 * 收藏/历史（宿主接口，卸载不丢）、卸载保留数据文案。
 */
final class ManagePage extends Pages.BasePage {

    @Override
    void build() {
        // 管理页不走成人门：关了成人内容也要能进来打开。
        {
            loading("正在读取数据库状态…");
            Host.call(host, "db.status", null, data -> {
                if (!alive) return;
                render(Host.obj(data));
            }, msg -> {
                if (alive) {
                    setContent(Ui.empty(ctx,
                            "数据库状态读取失败：" + msg, "重试",
                            this::build));
                }
            });
        }
    }

    private void render(JSONObject status) {
        LinearLayout col = Ui.column(ctx);
        col.addView(Ui.title(ctx, "本地数据库"));
        boolean has = status.optBoolean("hasUsableLibrary");
        JSONObject activation = status.optJSONObject("activation");
        StringBuilder info = new StringBuilder();
        info.append(has ? "已激活可用" : "还没有可用数据库");
        if (activation != null) {
            String version = activation.optString("libraryVersion", "");
            if (!version.isEmpty()) {
                info.append("\n版本 ").append(version);
            }
            String origin = activation.optString("origin", "");
            info.append("\n来源 ").append(
                    "online".equals(origin) ? "在线导入（通用链）"
                            : "import".equals(origin) ? "手动导入"
                                    : origin.isEmpty() ? "未知" : origin);
            if (activation.optBoolean("onlineManaged")) {
                info.append(" · 在线托管（只升不降）");
            } else if ("import".equals(origin)) {
                info.append(" · 自导入（自动更新不覆盖）");
            }
        }
        long size = status.optLong("sizeBytes", 0);
        if (size > 0) {
            info.append("\n大小 ").append(Ui.fmtBytes(size));
        }
        String path = status.optString("effectivePath", "");
        if (!path.isEmpty()) info.append("\n路径 ").append(path);
        col.addView(Ui.caption(ctx, info.toString()));

        col.addView(Ui.section(ctx, "导入数据库"));
        col.addView(Ui.caption(ctx,
                "在线导入与鸿蒙视界通用同一条链（约148MB），"
                        + "不另开链接、不复制数据库包；"
                        + "手动导入与在线导入共用同一导入槽。"));
        col.addView(Ui.button(ctx, "在线导入 / 更新数据库", true,
                () -> importOnline(host, this)));
        col.addView(Ui.button(ctx, "手动导入数据库文件", false,
                this::importLocal));
        col.addView(Ui.button(ctx, "检查自动更新（不覆盖自导入）",
                false, () -> {
                    Host.call(host, "db.importOnline",
                            Host.args("force", false), data -> {
                                JSONObject d = Host.obj(data);
                                host.message(d.optString("message",
                                        "已检查"));
                                if (d.optBoolean("changed")) {
                                    Db.dropLibraryCache();
                                    Db.invalidateAll();
                                    build();
                                }
                            });
                }));

        col.addView(Ui.section(ctx, "挂载库（只读并入总流）"));
        JSONArray mounted = status.optJSONArray("mounted");
        if (mounted == null || mounted.length() == 0) {
            col.addView(Ui.caption(ctx,
                    "暂无挂载库。挂载多份数据库后，作品并入演员库总流，"
                            + "只登记不复制、不改原文件。"));
        } else {
            for (int i = 0; i < mounted.length(); i++) {
                JSONObject row = mounted.optJSONObject(i);
                if (row == null) continue;
                String mpath = row.optString("path", "");
                String name = row.optString("name", mpath);
                long msize = row.optLong("sizeBytes", 0);
                col.addView(Ui.listRow(ctx, name,
                        mpath + (msize > 0
                                ? " · " + Ui.fmtBytes(msize) : ""),
                        () -> confirmUnmount(mpath, name)));
            }
        }
        col.addView(Ui.button(ctx, "挂载本地数据库", false,
                this::mountLocal));

        col.addView(Ui.section(ctx, "我的"));
        col.addView(Ui.listRow(ctx, "女优收藏", "卸载插件不丢失",
                () -> Pages.open(host, "favs")));
        col.addView(Ui.listRow(ctx, "观看历史", "卸载插件不丢失",
                () -> Pages.open(host, "history")));
        Pages.bg(() -> Overlay.extraLineCount(), count -> {
            if (!alive) return;
            // 覆盖层统计行（补链保存数）
            TextViewHolder.add(col, ctx,
                    "补链覆盖层已保存 " + count + " 条线路"
                            + "（插件私有目录，卸载默认保留）");
        }, msg -> {
        });

        col.addView(Ui.section(ctx, "成人内容"));
        boolean adultOn = Host.adultOnSync();
        col.addView(Ui.listRow(ctx,
                adultOn ? "成人内容：已显示" : "成人内容：已关闭",
                "Koreplay 无宿主成人门，此开关只管演员库页面显隐",
                () -> {
                    Host.setAdultOn(!adultOn);
                    host.message(!adultOn
                            ? "成人内容已显示" : "成人内容已关闭");
                    build();
                }));

        col.addView(Ui.section(ctx, "卸载说明"));
        col.addView(Ui.caption(ctx,
                "卸载演员库插件默认只卸插件、保留数据："
                        + "约148MB数据库、挂载登记、收藏与历史都保留，"
                        + "重装认回零下载。卸载时另可选删插件缓存，"
                        + "或删全部数据（数据库/挂载/收藏/历史一并删除，"
                        + "自导入库删了找不回，会二次确认）。"
                        + "卸载后演员库页签随插件一起消失。"));
        setContent(Ui.scroll(ctx, col));
    }

    private static final class TextViewHolder {
        static void add(LinearLayout col, android.content.Context ctx,
                String text) {
            col.addView(Ui.caption(ctx, text));
        }
    }

    private void confirmUnmount(String path, String name) {
        host.dialog("取消挂载", Ui.caption(ctx,
                "取消挂载「" + name + "」？只取消登记，不删原文件。"),
                "取消挂载", () -> {
                    Host.call(host, "db.unmount",
                            Host.args("path", path), data -> {
                                Db.dropLibraryCache();
                                host.message("已取消挂载");
                                build();
                            });
                });
    }

    /** 在线导入（通用链）：force=true 用户明确点。 */
    static void importOnline(PageHost host, Pages.BasePage page) {
        host.message("正在从通用链导入数据库（约148MB）…");
        Host.call(host, "db.importOnline",
                Host.args("force", true), data -> {
                    JSONObject d = Host.obj(data);
                    String message = d.optString("message", "");
                    host.message(message.isEmpty()
                            ? "在线导入已开始，导完演员库自动可用"
                            : message);
                    Db.dropLibraryCache();
                    Db.invalidateAll();
                    if (page != null && page.alive) page.build();
                });
    }

    /** 手动导入：SAF 选文件 → 拷贝到插件目录 → db.importLocal。 */
    private void importLocal() {
        Host.call(host, "storage.pickFile", null, data -> {
            if (!alive) return;
            if (data == null || data == JSONObject.NULL) {
                host.message("已取消选择");
                return;
            }
            JSONObject picked = Host.obj(data);
            String uri = picked.optString("uri", "");
            String name = picked.optString("name", "手动导入库");
            if (uri.isEmpty()) {
                host.message("没拿到文件，请重新选择");
                return;
            }
            host.message("正在拷贝并导入「" + name + "」…");
            File dir = Host.dataDir();
            String dest = new File(dir, "import_pick.db")
                    .getAbsolutePath();
            Host.call(host, "storage.copy",
                    Host.args("uri", uri, "destPath", dest),
                    copied -> {
                        JSONObject args = Host.args("path", dest);
                        try {
                            args.put("sourceName", name);
                        } catch (Throwable ignored) {
                        }
                        Host.call(host, "db.importLocal", args,
                                result -> {
                                    JSONObject d = Host.obj(result);
                                    String error = d.optString(
                                            "error", "");
                                    host.message(error.isEmpty()
                                            ? d.optString("message",
                                                    "导入已开始，导完自动可用")
                                            : "导入失败：" + error);
                                    Db.dropLibraryCache();
                                    Db.invalidateAll();
                                    if (alive) build();
                                });
                    });
        });
    }

    /** 挂载：SAF 选文件 → 拷贝到插件目录 → db.mount 登记。 */
    private void mountLocal() {
        Host.call(host, "storage.pickFile", null, data -> {
            if (!alive) return;
            if (data == null || data == JSONObject.NULL) {
                host.message("已取消选择");
                return;
            }
            JSONObject picked = Host.obj(data);
            String uri = picked.optString("uri", "");
            String name = picked.optString("name", "挂载库");
            if (uri.isEmpty()) {
                host.message("没拿到文件，请重新选择");
                return;
            }
            File dir = Host.dataDir();
            File mountDir = new File(dir, "mounted");
            mountDir.mkdirs();
            String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
            if (!safe.endsWith(".db")) safe += ".db";
            String dest = new File(mountDir, safe).getAbsolutePath();
            host.message("正在挂载「" + name + "」…");
            Host.call(host, "storage.copy",
                    Host.args("uri", uri, "destPath", dest),
                    copied -> {
                        Host.call(host, "db.mount",
                                Host.args("path", dest), result -> {
                                    Db.dropLibraryCache();
                                    host.message("已挂载，作品并入总流");
                                    if (alive) build();
                                });
                    });
        });
    }

    // ---------- 收藏 / 历史页 ----------

    static final class FavsPage extends Pages.BasePage {
        @Override
        void build() {
            gated(() -> {
                loading("正在加载收藏…");
                Host.call(host, "fav.list", null, data -> {
                    if (!alive) return;
                    JSONArray arr = Host.arr(data);
                    LinearLayout col = Ui.column(ctx);
                    col.addView(Ui.title(ctx, "收藏"));
                    col.addView(Ui.section(ctx, "女优收藏"));
                    if (arr.length() == 0) {
                        col.addView(Ui.caption(ctx,
                                "暂无女优收藏。在女优详情点收藏，"
                                        + "收藏保存在插件数据目录，卸载插件不丢失。"));
                    }
                    java.util.List<Db.Actress> list =
                            new java.util.ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject row = arr.optJSONObject(i);
                        if (row == null) continue;
                        Db.Actress a = new Db.Actress();
                        a.name = row.optString("name", "");
                        a.avatar = row.optString("avatarUrl", "");
                        a.worksCount = row.optLong("worksCount", 0);
                        list.add(a);
                    }
                    Ui.ActressAdapter adapter =
                            new Ui.ActressAdapter(host,
                                    a -> Pages.openActress(host, a.name));
                    adapter.setItems(list);
                    if (!list.isEmpty()) {
                        android.widget.GridView grid =
                                Ui.actressGrid(ctx, adapter);
                        int rows = (list.size() + 3) / 4;
                        grid.setLayoutParams(
                                new LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams
                                                .MATCH_PARENT,
                                        Ui.dp(ctx, rows * 130)));
                        col.addView(grid);
                    }
                    col.addView(Ui.section(ctx, "作品收藏"));
                    LinearLayout works = Ui.column(ctx);
                    col.addView(works);
                    setContent(Ui.scroll(ctx, col));
                    Host.call(host, "fav.work.list", null,
                            workData -> {
                                if (!alive) return;
                                JSONArray workArr =
                                        Host.arr(workData);
                                if (workArr.length() == 0) {
                                    works.addView(Ui.caption(ctx,
                                            "暂无作品收藏。在作品详情点"
                                                    + "「收藏作品」。"));
                                }
                                for (int i = 0;
                                        i < workArr.length(); i++) {
                                    JSONObject row =
                                            workArr.optJSONObject(i);
                                    if (row == null) continue;
                                    String code = row.optString(
                                            "code", "");
                                    String vodId = row.optString(
                                            "vodId",
                                            code.toLowerCase());
                                    String dbPath = row.optString(
                                            "dbPath", "");
                                    works.addView(Ui.listRow(ctx,
                                            row.optString("title",
                                                    code),
                                            code,
                                            () -> Pages.open(host,
                                                    "work:" + vodId
                                                            + "|"
                                                            + dbPath)));
                                }
                            }, msg -> {
                            });
                }, msg -> {
                    if (alive) {
                        setContent(Ui.empty(ctx,
                                "收藏读取失败：" + msg, "重试",
                                this::build));
                    }
                });
            });
        }
    }

    static final class HistoryPage extends Pages.BasePage {
        @Override
        void build() {
            gated(() -> {
                loading("正在加载历史…");
                Host.call(host, "history.list",
                        Host.args("limit", 100), data -> {
                            if (!alive) return;
                            JSONArray arr = Host.arr(data);
                            LinearLayout col = Ui.column(ctx);
                            col.addView(Ui.title(ctx, "观看历史"));
                            if (arr.length() == 0) {
                                col.addView(Ui.caption(ctx,
                                        "暂无历史。看过的作品记在这里，"
                                                + "卸载插件不丢失。"));
                            }
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject row = arr.optJSONObject(i);
                                if (row == null) continue;
                                String id = row.optString("id", "");
                                String title = row.optString(
                                        "title", id);
                                String code = row.optString("code",
                                        id.replace("actress:", ""));
                                col.addView(Ui.listRow(ctx, title,
                                        code, () -> Pages.open(host,
                                                "work:" + code
                                                        .toLowerCase()
                                                        + "|")));
                            }
                            setContent(Ui.scroll(ctx, col));
                        }, msg -> {
                            if (alive) {
                                setContent(Ui.empty(ctx,
                                        "历史读取失败：" + msg, "重试",
                                        this::build));
                            }
                        });
            });
        }
    }
}
