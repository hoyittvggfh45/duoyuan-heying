package com.fanren.core;

/** 听书 VPM 入口（com.fanren.core.audio）。 */
public final class AudioModule extends Entries.Base {

    @Override
    String kind() {
        return "audio";
    }

    @Override
    String tabTitle() {
        return "听书";
    }

    @Override
    String tabIconPath() {
        return "M4 10v4h3l5 4V6l-5 4H4zm13.5 2a3.5 3.5 0 0 0-2-3.15v6.3a3.5 3.5 0 0 0 2-3.15z";
    }
}
