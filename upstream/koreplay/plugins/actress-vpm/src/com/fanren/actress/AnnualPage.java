package com.fanren.actress;

import android.view.View;
import android.widget.GridView;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * 2026 榜（JavDB 年度盘点，栏目照原页：总览、五冠王、
 * 神作综合、想看、热播、经典翻红、涨粉女优、新人、
 * 劳模、零踩雷、厂牌、番号前缀、每月冠军）。
 * 番号对库内作品（封面/标题/线路取库内，库里没的进
 * 详情走自动补链，不编造封面）；女优名点进女优详情；
 * 厂牌/前缀点进厂牌作品流。
 */
final class AnnualPage extends Pages.BasePage {

    @Override
    void build() {
        gated(() -> {
            loading("正在加载2026榜单…");
            Pages.bg(() -> Db.library(false), lib -> {
                if (!alive) return;
                render(lib);
            }, msg -> {
                if (alive) host.message("加载失败：" + msg);
            });
        });
    }

    private void render(Db.Library lib) {
        LinearLayout col = Ui.column(ctx);
        col.addView(Ui.title(ctx, "2026年 · JavDB年度盘点"));
        col.addView(Ui.caption(ctx, "数据截至 2026-12-23 · 新片 "
                + Annual2026.NEW_FILMS + " · 活跃演员 "
                + Annual2026.ACTRESSES + " · 厂牌 "
                + Annual2026.MAKERS));
        col.addView(Ui.section(ctx, "五冠王"));
        for (String[] champ : Annual2026.CHAMPIONS) {
            String label = champ[0];
            String value = champ[1];
            String sub = champ.length > 2 ? champ[2] : "";
            col.addView(Ui.listRow(ctx, label + "：" + value, sub,
                    () -> {
                        if (value.matches("(?i)[A-Z]+-\\d+.*")) {
                            Pages.open(host, "work:"
                                    + value.toLowerCase() + "|");
                        } else if (prefixOfMaker(value) != null) {
                            Pages.open(host,
                                    "prefix:" + prefixOfMaker(value));
                        } else {
                            Pages.openActress(host, value);
                        }
                    }));
        }
        // 作品栏目：番号对库内作品出封面卡
        for (int s = 0; s < Annual2026.WORK_SECTIONS.length; s++) {
            col.addView(Ui.section(ctx, Annual2026.WORK_TITLES[s]));
            LinearLayout holder = Ui.column(ctx);
            col.addView(holder);
            final String[] codes = Annual2026.WORK_SECTIONS[s];
            Pages.bg(() -> {
                List<Db.Work> works = new ArrayList<>();
                for (String code : codes) {
                    Db.Work w = lib.findWork(code.toLowerCase(), "");
                    if (w == null) {
                        w = new Db.Work();
                        w.vodId = code.toLowerCase();
                        w.title = code;
                    }
                    works.add(w);
                }
                return works;
            }, works -> {
                if (!alive) return;
                Ui.WorkAdapter adapter = new Ui.WorkAdapter(host,
                        w -> Pages.openWork(host, w));
                adapter.setItems(works);
                GridView grid = Ui.workGrid(ctx, adapter);
                int rows = (works.size() + 2) / 3;
                grid.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        Ui.dp(ctx, rows * 190)));
                holder.addView(grid);
            }, msg -> {
            });
        }
        // 女优栏目
        for (int s = 0; s < Annual2026.ACTRESS_SECTIONS.length; s++) {
            col.addView(Ui.section(ctx, Annual2026.ACTRESS_TITLES[s]));
            LinearLayout holder = Ui.column(ctx);
            col.addView(holder);
            final String[] names = Annual2026.ACTRESS_SECTIONS[s];
            Pages.bg(() -> {
                List<Db.Actress> list = new ArrayList<>();
                for (String name : names) {
                    Db.Actress a = lib.main == null ? null
                            : lib.main.actressByName(name);
                    if (a == null) {
                        a = new Db.Actress();
                        a.name = name;
                    }
                    list.add(a);
                }
                return list;
            }, list -> {
                if (!alive) return;
                Ui.ActressAdapter adapter = new Ui.ActressAdapter(host,
                        a -> Pages.openActress(host, a.name));
                adapter.setItems(list);
                GridView grid = Ui.actressGrid(ctx, adapter);
                int rows = (list.size() + 3) / 4;
                grid.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        Ui.dp(ctx, rows * 128)));
                holder.addView(grid);
            }, msg -> {
            });
        }
        col.addView(Ui.section(ctx, "厂牌 TOP10"));
        for (int i = 0; i < Annual2026.MAKER_NAMES.length; i++) {
            String maker = Annual2026.MAKER_NAMES[i];
            String prefix = prefixOfMaker(maker);
            col.addView(Ui.listRow(ctx, (i + 1) + ". " + maker,
                    prefix == null ? "" : "番号前缀 " + prefix,
                    () -> {
                        if (prefix != null) {
                            Pages.open(host, "prefix:" + prefix);
                        }
                    }));
        }
        col.addView(Ui.section(ctx, "番号前缀 TOP10"));
        for (int i = 0; i < Annual2026.PREFIXES.length; i++) {
            String prefix = Annual2026.PREFIXES[i];
            col.addView(Ui.listRow(ctx, (i + 1) + ". " + prefix, "",
                    () -> Pages.open(host, "prefix:" + prefix)));
        }
        col.addView(Ui.section(ctx, "每月冠军"));
        LinearLayout holder = Ui.column(ctx);
        col.addView(holder);
        Pages.bg(() -> {
            List<Db.Work> works = new ArrayList<>();
            for (String code : Annual2026.MONTHLY) {
                Db.Work w = lib.findWork(code.toLowerCase(), "");
                if (w == null) {
                    w = new Db.Work();
                    w.vodId = code.toLowerCase();
                    w.title = code;
                }
                works.add(w);
            }
            return works;
        }, works -> {
            if (!alive) return;
            Ui.WorkAdapter adapter = new Ui.WorkAdapter(host,
                    w -> Pages.openWork(host, w));
            adapter.setItems(works);
            GridView grid = Ui.workGrid(ctx, adapter);
            int rows = (works.size() + 2) / 3;
            grid.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Ui.dp(ctx, rows * 190)));
            holder.addView(grid);
        }, msg -> {
        });
        View scroll = Ui.scroll(ctx, col);
        setContent(scroll);
    }

    private String prefixOfMaker(String maker) {
        for (String[] pair : Annual2026.MAKER_PREFIX) {
            if (pair[0].equals(maker)) return pair[1];
        }
        return null;
    }
}
