package com.fanren.core;

/** 漫画 VPM 入口（com.fanren.core.comic）。 */
public final class ComicModule extends Entries.Base {

    @Override
    String kind() {
        return "comic";
    }

    @Override
    String tabTitle() {
        return "漫画";
    }

    @Override
    String tabIconPath() {
        return "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z";
    }
}
