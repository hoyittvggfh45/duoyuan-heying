package com.fanren.actress;

import com.fongmi.vodplus.module.ModuleEntry;
import com.fongmi.vodplus.module.ModuleEnvironment;
import com.fongmi.vodplus.module.ModulePage;
import com.fongmi.vodplus.module.ModuleTab;
import com.fongmi.vodplus.module.PageProvider;

import java.util.ArrayList;
import java.util.List;

/**
 * 🔞演员库 Koreplay VPM 原生 dex 插件入口（com.fanren.actress）。
 * 清单 bottomTab=true：装上底栏设置正前方出演员库页签，
 * 卸载连页签一起没、数据保留（宿主 VpmRuntime 机制）。
 * 页签内全部下钻在当前页面内压栈切换（宿主内嵌页栈），
 * 底栏常驻、返回逐级回退；扩展页三列网格里同样可打开。
 */
public final class ActressModule implements ModuleEntry {

    @Override
    public void attach(ModuleEnvironment environment) {
        Host.env = environment;
    }

    @Override
    public List<ModuleTab> tabs() {
        List<ModuleTab> tabs = new ArrayList<>();
        // 24x24 人像轮廓 path（宿主渲染，认不出只用标题）
        tabs.add(new ModuleTab("actress", "🔞演员库", "home",
                "M12 2a5 5 0 1 1 0 10 5 5 0 0 1 0-10zm0 12c4.4 0 8 2.2 8 5v3H4v-3c0-2.8 3.6-5 8-5z"));
        return tabs;
    }

    @Override
    public PageProvider pages() {
        return new PageProvider() {
            @Override
            public ModulePage create(String route, String instanceId) {
                return createPage(route);
            }

            @Override
            public String settingsRoute() {
                return "manage";
            }

            @Override
            public String homeRoute(String instanceId) {
                return "home";
            }
        };
    }

    static ModulePage createPage(String route) {
        String r = route == null ? "home" : route;
        if (r.equals("home") || r.isEmpty()) {
            return new Pages.HomePage();
        }
        if (r.equals("actresses")) return new Pages.ActressListPage();
        if (r.startsWith("actress:")) {
            return new Pages.ActressDetailPage(r.substring(8));
        }
        if (r.startsWith("work:")) {
            String rest = r.substring(5);
            int bar = rest.lastIndexOf('|');
            String vodId = bar >= 0 ? rest.substring(0, bar) : rest;
            String dbPath = bar >= 0 ? rest.substring(bar + 1) : "";
            return new WorkDetailPage(vodId, dbPath);
        }
        if (r.startsWith("stills:")) {
            String rest = r.substring(7);
            int bar = rest.lastIndexOf('|');
            String vodId = bar >= 0 ? rest.substring(0, bar) : rest;
            String dbPath = bar >= 0 ? rest.substring(bar + 1) : "";
            return new WorkDetailPage.StillsPage(vodId, dbPath);
        }
        if (r.equals("search")) return new Pages.SearchPage();
        if (r.equals("rank")) return new Pages.RankPage();
        if (r.equals("annual")) return new AnnualPage();
        if (r.equals("tags")) return new Pages.TagsPage();
        if (r.startsWith("tag:")) {
            return new Pages.WorkListPage("tag", r.substring(4));
        }
        if (r.startsWith("category:")) {
            return new Pages.WorkListPage("category",
                    r.substring(9));
        }
        if (r.startsWith("prefix:")) {
            return new Pages.WorkListPage("prefix", r.substring(7));
        }
        if (r.equals("manage") || r.equals("settings")) {
            return new ManagePage();
        }
        if (r.equals("favs")) return new ManagePage.FavsPage();
        if (r.equals("history")) return new ManagePage.HistoryPage();
        return new Pages.HomePage();
    }

    /** 记死链排后（Koreplay 无播失败回调口，保留内部口）。 */
    public void onPlayFailed(String bookId, int lineIndex,
            String url) {
        try {
            String code = bookId == null ? ""
                    : bookId.replace("actress:", "");
            if (!code.isEmpty() && url != null && !url.isEmpty()) {
                Overlay.markDead(code, url);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void close() {
        Db.invalidateAll();
        Db.dropLibraryCache();
    }
}
