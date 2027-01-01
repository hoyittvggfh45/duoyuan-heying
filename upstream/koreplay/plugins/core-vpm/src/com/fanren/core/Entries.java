package com.fanren.core;

import com.fongmi.vodplus.module.ModuleEntry;
import com.fongmi.vodplus.module.ModuleEnvironment;
import com.fongmi.vodplus.module.ModulePage;
import com.fongmi.vodplus.module.ModuleTab;
import com.fongmi.vodplus.module.PageProvider;

import java.util.ArrayList;
import java.util.List;

/**
 * 核心四件 VPM 入口（分包四件、共享源码树）：
 * 短剧/小说/漫画/听书各一包，装上底栏出页签，
 * 卸载连页签一起没、数据保留（宿主 VpmRuntime 机制）。
 * 路由：home / shelf:kind / detail:kind:id /
 * read:kind:id:chapter / audio:id:chapter /
 * tts:id:chapter / binge:id:chapter。
 */
final class Entries {

    private Entries() {
    }

    abstract static class Base implements ModuleEntry {
        abstract String kind();

        abstract String tabTitle();

        abstract String tabIconPath();

        @Override
        public void attach(ModuleEnvironment environment) {
            Store.env = environment;
        }

        @Override
        public List<ModuleTab> tabs() {
            List<ModuleTab> tabs = new ArrayList<>();
            tabs.add(new ModuleTab(kind(), tabTitle(), "home",
                    tabIconPath()));
            return tabs;
        }

        @Override
        public PageProvider pages() {
            return new PageProvider() {
                @Override
                public ModulePage create(String route,
                        String instanceId) {
                    return createPage(kind(), route);
                }

                @Override
                public String settingsRoute() {
                    return "shelf:" + kind();
                }

                @Override
                public String homeRoute(String instanceId) {
                    return "home";
                }
            };
        }

        @Override
        public void close() {
        }
    }

    static ModulePage createPage(String kind, String route) {
        String r = route == null ? "home" : route;
        if (r.equals("home") || r.isEmpty()) {
            return new Pages.HomePage(kind);
        }
        if (r.startsWith("shelf:")) {
            return new Pages.ShelfPage(r.substring(6));
        }
        if (r.startsWith("detail:")) {
            String rest = r.substring(7);
            int colon = rest.indexOf(':');
            if (colon > 0) {
                return new Pages.DetailPage(
                        rest.substring(0, colon),
                        rest.substring(colon + 1));
            }
        }
        if (r.startsWith("read:")) {
            // read:kind:id:chapter（id 可能含冒号，章号在最后）
            String rest = r.substring(5);
            int first = rest.indexOf(':');
            int last = rest.lastIndexOf(':');
            if (first > 0 && last > first) {
                return new ReaderPlayer.ReaderPage(
                        rest.substring(0, first),
                        rest.substring(first + 1, last),
                        parseInt(rest.substring(last + 1)));
            }
        }
        if (r.startsWith("audio:")) {
            String rest = r.substring(6);
            int last = rest.lastIndexOf(':');
            if (last > 0) {
                return new ReaderPlayer.AudioPage(
                        rest.substring(0, last),
                        parseInt(rest.substring(last + 1)));
            }
        }
        if (r.startsWith("tts:")) {
            String rest = r.substring(4);
            int last = rest.lastIndexOf(':');
            if (last > 0) {
                return new ReaderPlayer.TtsPage(
                        rest.substring(0, last),
                        parseInt(rest.substring(last + 1)));
            }
        }
        if (r.startsWith("binge:")) {
            String rest = r.substring(6);
            int last = rest.lastIndexOf(':');
            if (last > 0) {
                return new ReaderPlayer.BingePage(
                        rest.substring(0, last),
                        parseInt(rest.substring(last + 1)));
            }
        }
        return new Pages.HomePage(kind);
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (Throwable t) {
            return 0;
        }
    }

}
