package com.fanren.core;

/** 🔞短剧 VPM 入口（com.fanren.core.drama）。 */
public final class DramaModule extends Entries.Base {

    @Override
    String kind() {
        return "drama";
    }

    @Override
    String tabTitle() {
        return "🔞短剧";
    }

    @Override
    String tabIconPath() {
        return "M4 5h16v11H4zM10 8l5 2.5-5 2.5zM2 19h20v2H2z";
    }
}
