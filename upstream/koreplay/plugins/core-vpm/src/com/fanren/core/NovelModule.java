package com.fanren.core;

/** 小说 VPM 入口（com.fanren.core.novel）。 */
public final class NovelModule extends Entries.Base {

    @Override
    String kind() {
        return "novel";
    }

    @Override
    String tabTitle() {
        return "小说";
    }

    @Override
    String tabIconPath() {
        return "M5 3h13a1 1 0 0 1 1 1v17l-3-2-3 2-3-2-3 2V4a1 1 0 0 1 1-1z";
    }
}
