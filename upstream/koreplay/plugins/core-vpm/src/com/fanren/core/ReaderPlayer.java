package com.fanren.core;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.fongmi.vodplus.module.player.InlinePlayer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 阅读与播放页：小说阅读器、漫画阅读器、听书播放器、
 * 小说听读（TTS）、短剧刷剧。进度全部落 Store，卸载保留。
 */
final class ReaderPlayer {

    private ReaderPlayer() {
    }

    // ---------- 小说 / 漫画阅读器 ----------

    static final class ReaderPage extends Pages.BasePage {
        private final String kind;
        private final String id;
        private int chapter;
        private Sources.Detail detail;
        private ScrollView scroll;
        private TextView bodyText;
        private float fontSize;

        ReaderPage(String kind, String id, int chapter) {
            this.kind = kind;
            this.id = id;
            this.chapter = chapter;
        }

        @Override
        void build() {
            fontSize = Store.settingInt("readerFont", 18);
            setContent(Ui.loading(ctx, "正在打开…"));
            Pages.bg(() -> Pages.loadDetail(kind, id),
                    result -> {
                        if (!alive) return;
                        detail = result;
                        loadChapter(chapter);
                    },
                    msg -> {
                        if (alive) {
                            setContent(Ui.empty(ctx,
                                    "打开失败：" + msg, "重试",
                                    this::build));
                        }
                    });
        }

        private void loadChapter(int index) {
            if (detail == null || detail.chapters.isEmpty()) {
                setContent(Ui.empty(ctx, "没有章节", null, null));
                return;
            }
            chapter = Math.max(0, Math.min(index,
                    detail.chapters.size() - 1));
            String chapterId = detail.chapters.get(chapter)[1];
            String chapterName = detail.chapters.get(chapter)[0];
            setContent(Ui.loading(ctx,
                    "正在加载 " + chapterName + "…"));
            if ("novel".equals(kind)) {
                Pages.bg(() -> Sources.Novel
                                .chapterText(chapterId),
                        result -> {
                            if (!alive) return;
                            renderNovel(result[0].isEmpty()
                                            ? chapterName
                                            : result[0],
                                    result[1]);
                        },
                        msg -> {
                            if (alive) {
                                setContent(Ui.empty(ctx,
                                        "正文加载失败：" + msg,
                                        "重试",
                                        () -> loadChapter(
                                                chapter)));
                            }
                        });
            } else {
                Pages.bg(() -> Sources.Comic
                                .chapterImages(id, chapterId),
                        result -> {
                            if (!alive) return;
                            renderComic(chapterName, result);
                        },
                        msg -> {
                            if (alive) {
                                setContent(Ui.empty(ctx,
                                        "图片加载失败：" + msg,
                                        "重试",
                                        () -> loadChapter(
                                                chapter)));
                            }
                        });
            }
        }

        private LinearLayout header(String chapterName) {
            LinearLayout col = Ui.column(ctx);
            col.addView(Ui.title(ctx, detail.title));
            col.addView(Ui.caption(ctx, chapterName + "（"
                    + (chapter + 1) + "/"
                    + detail.chapters.size() + "）"));
            LinearLayout tools = Ui.row(ctx);
            tools.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), 0);
            tools.addView(Ui.button(ctx, "上一章", false,
                    () -> loadChapter(chapter - 1)));
            tools.addView(Ui.button(ctx, "下一章", true,
                    () -> loadChapter(chapter + 1)));
            if ("novel".equals(kind)) {
                tools.addView(Ui.button(ctx, "字-", false,
                        () -> setFont(fontSize - 2)));
                tools.addView(Ui.button(ctx, "字+", false,
                        () -> setFont(fontSize + 2)));
                tools.addView(Ui.button(ctx, "听小说", false,
                        () -> Pages.open(host,
                                "tts:" + id + ":" + chapter)));
            }
            col.addView(tools);
            return col;
        }

        private void setFont(float size) {
            fontSize = Math.max(14, Math.min(28, size));
            Store.putSetting("readerFont", (int) fontSize);
            if (bodyText != null) bodyText.setTextSize(fontSize);
        }

        private void renderNovel(String chapterName,
                String content) {
            LinearLayout col = header(chapterName);
            bodyText = Ui.text(ctx, content, fontSize,
                    Ui.TEXT, false);
            bodyText.setLineSpacing(0, 1.5f);
            bodyText.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 12),
                    Ui.dp(ctx, 20), Ui.dp(ctx, 32));
            col.addView(bodyText);
            LinearLayout bottom = Ui.row(ctx);
            bottom.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), Ui.dp(ctx, 24));
            bottom.addView(Ui.button(ctx, "上一章", false,
                    () -> loadChapter(chapter - 1)));
            bottom.addView(Ui.button(ctx, "下一章", true,
                    () -> loadChapter(chapter + 1)));
            col.addView(bottom);
            scroll = Ui.scroll(ctx, col);
            setContent(scroll);
            JSONObject progress = Store.progress(kind, id);
            if (progress != null
                    && progress.optInt("chapter", -1) == chapter
                    && progress.optInt("scrollY", 0) > 0) {
                int y = progress.optInt("scrollY", 0);
                scroll.post(() -> scroll.scrollTo(0, y));
            }
            saveProgress(chapterName);
        }

        private void renderComic(String chapterName,
                List<String> urls) {
            LinearLayout col = header(chapterName);
            col.addView(Ui.caption(ctx,
                    "共 " + urls.size() + " 页，下滑看图"));
            for (String url : urls) {
                ImageView image = new ImageView(ctx);
                image.setScaleType(
                        ImageView.ScaleType.FIT_CENTER);
                image.setAdjustViewBounds(true);
                image.setLayoutParams(
                        new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams
                                        .MATCH_PARENT,
                                LinearLayout.LayoutParams
                                        .WRAP_CONTENT));
                image.setBackgroundColor(Ui.SURFACE);
                image.setMinimumHeight(Ui.dp(ctx, 240));
                col.addView(image);
                loadComicImage(url, image);
            }
            LinearLayout bottom = Ui.row(ctx);
            bottom.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 12),
                    Ui.dp(ctx, 12), Ui.dp(ctx, 24));
            bottom.addView(Ui.button(ctx, "上一话", false,
                    () -> loadChapter(chapter - 1)));
            bottom.addView(Ui.button(ctx, "下一话", true,
                    () -> loadChapter(chapter + 1)));
            col.addView(bottom);
            scroll = Ui.scroll(ctx, col);
            setContent(scroll);
            saveProgress(chapterName);
        }

        private void loadComicImage(String url,
                ImageView image) {
            Pages.IO.execute(() -> {
                Bitmap bitmap = null;
                for (int attempt = 0; attempt < 2
                        && bitmap == null; attempt++) {
                    try {
                        byte[] raw = Net.fetchBytes(url,
                                Net.headers("Referer",
                                        Sources.Comic.WWW + "/",
                                        "User-Agent",
                                        "Mozilla/5.0 (Windows NT"
                                                + " 10.0; Win64;"
                                                + " x64)"),
                                null);
                        bitmap = BitmapFactory.decodeByteArray(
                                raw, 0, raw.length);
                    } catch (Throwable ignored) {
                    }
                }
                Bitmap result = bitmap;
                Pages.MAIN.post(() -> {
                    if (!alive) return;
                    if (result != null) {
                        image.setImageBitmap(result);
                    } else {
                        host.image(url, image);
                    }
                });
            });
        }

        private void saveProgress(String chapterName) {
            Store.saveProgress(kind, id, chapter, 0,
                    scroll == null ? 0 : scroll.getScrollY(),
                    chapterName);
        }

        @Override
        public void onHidden() {
            if (detail != null
                    && chapter < detail.chapters.size()) {
                saveProgress(detail.chapters.get(chapter)[0]);
            }
        }

        @Override
        public void destroy() {
            onHidden();
            super.destroy();
        }
    }

    // ---------- 听书播放器 ----------

    static final class AudioPage extends Pages.BasePage {
        private final String id;
        private int chapter;
        private Sources.Detail detail;
        private TextView status;
        private TextView timeLine;
        private SeekBar seekBar;
        private boolean seeking;
        private long lastSaveMs;

        AudioPage(String id, int chapter) {
            this.id = id;
            this.chapter = chapter;
        }

        @Override
        void build() {
            setContent(Ui.loading(ctx, "正在打开听书…"));
            Pages.bg(() -> Sources.Audio.detail(id),
                    result -> {
                        if (!alive) return;
                        detail = result;
                        render();
                        playChapter(chapter, true);
                    },
                    msg -> {
                        if (alive) {
                            setContent(Ui.empty(ctx,
                                    "打开失败：" + msg, "重试",
                                    this::build));
                        }
                    });
        }

        private void render() {
            LinearLayout col = Ui.column(ctx);
            FrameLayout poster = Ui.posterBox(ctx, 260);
            Ui.fillPoster(ctx, host, poster, detail.cover,
                    false, null, null);
            col.addView(poster);
            col.addView(Ui.title(ctx, detail.title));
            status = Ui.caption(ctx, "准备播放…");
            col.addView(status);
            timeLine = Ui.caption(ctx, "00:00 / 00:00");
            col.addView(timeLine);
            seekBar = new SeekBar(ctx);
            seekBar.setMax(1000);
            seekBar.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8),
                    Ui.dp(ctx, 20), Ui.dp(ctx, 8));
            seekBar.setOnSeekBarChangeListener(
                    new SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(
                                SeekBar bar, int progress,
                                boolean fromUser) {
                        }

                        @Override
                        public void onStartTrackingTouch(
                                SeekBar bar) {
                            seeking = true;
                        }

                        @Override
                        public void onStopTrackingTouch(
                                SeekBar bar) {
                            seeking = false;
                            AudioEngine engine =
                                    AudioEngine.get(ctx);
                            long dur = engine.duration();
                            if (dur > 0) {
                                engine.seekTo(dur
                                        * bar.getProgress()
                                        / 1000);
                            }
                        }
                    });
            col.addView(seekBar);
            LinearLayout controls = Ui.row(ctx);
            controls.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), 0);
            controls.addView(Ui.button(ctx, "上一集", false,
                    () -> playChapter(chapter - 1, false)));
            controls.addView(Ui.button(ctx, "播放/暂停", true,
                    () -> AudioEngine.get(ctx).toggle()));
            controls.addView(Ui.button(ctx, "下一集", false,
                    () -> playChapter(chapter + 1, false)));
            col.addView(controls);
            LinearLayout speeds = Ui.row(ctx);
            speeds.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), 0);
            speeds.addView(Ui.caption(ctx, "倍速"));
            for (float speed : new float[]{0.75f, 1.0f, 1.25f,
                    1.5f, 2.0f}) {
                speeds.addView(Ui.chip(ctx, speed + "x",
                        speed == Store.settingInt(
                                "audioSpeedPct", 100) / 100f,
                        () -> {
                            Store.putSetting("audioSpeedPct",
                                    (int) (speed * 100));
                            AudioEngine.get(ctx)
                                    .setSpeed(speed);
                            render();
                        }));
            }
            col.addView(speeds);
            LinearLayout skips = Ui.row(ctx);
            skips.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), 0);
            skips.addView(Ui.caption(ctx, "跳片头"));
            for (int sec : new int[]{0, 15, 30, 60, 90}) {
                skips.addView(Ui.chip(ctx, sec + "秒",
                        sec == Store.settingInt("skipStart", 0),
                        () -> {
                            Store.putSetting("skipStart", sec);
                            applySkip();
                            render();
                        }));
            }
            col.addView(skips);
            LinearLayout skipEnds = Ui.row(ctx);
            skipEnds.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), 0);
            skipEnds.addView(Ui.caption(ctx, "跳片尾"));
            for (int sec : new int[]{0, 15, 30, 60, 90}) {
                skipEnds.addView(Ui.chip(ctx, sec + "秒",
                        sec == Store.settingInt("skipEnd", 0),
                        () -> {
                            Store.putSetting("skipEnd", sec);
                            applySkip();
                            render();
                        }));
            }
            col.addView(skipEnds);
            col.addView(Ui.section(ctx, "章节"));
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
                row.addView(Ui.chip(ctx, label, i == chapter,
                        () -> playChapter(index, false)));
            }
            col.addView(chapterBox);
            setContent(Ui.scroll(ctx, col));
        }

        private void applySkip() {
            AudioEngine.get(ctx).setSkip(
                    Store.settingInt("skipStart", 0),
                    Store.settingInt("skipEnd", 0));
        }

        private void playChapter(int index, boolean resume) {
            if (detail == null || detail.chapters.isEmpty()) {
                return;
            }
            chapter = Math.max(0, Math.min(index,
                    detail.chapters.size() - 1));
            String chapterName = detail.chapters.get(chapter)[0];
            String chapterIdx = detail.chapters.get(chapter)[1];
            long resumeMs = 0;
            if (resume) {
                JSONObject progress =
                        Store.progress("audio", id);
                if (progress != null
                        && progress.optInt("chapter", -1)
                                == chapter) {
                    resumeMs = progress.optLong("positionMs", 0);
                }
            }
            long atResume = resumeMs;
            if (status != null) {
                status.setText("正在取流：" + chapterName + "…");
            }
            Pages.bg(() -> Sources.Audio.playUrl(id, chapterIdx),
                    url -> {
                        if (!alive) return;
                        AudioEngine engine = AudioEngine.get(ctx);
                        applySkip();
                        engine.setSpeed(Store.settingInt(
                                "audioSpeedPct", 100) / 100f);
                        engine.setListener(
                                new AudioEngine.Listener() {
                                    @Override
                                    public void onState(
                                            String state,
                                            String message) {
                                        if (!alive
                                                || status == null) {
                                            return;
                                        }
                                        status.setText(
                                                stateText(state)
                                                        + "："
                                                        + message);
                                    }

                                    @Override
                                    public void onProgress(
                                            long pos, long dur) {
                                        if (!alive) return;
                                        if (timeLine != null) {
                                            timeLine.setText(
                                                    fmt(pos)
                                                            + " / "
                                                            + fmt(dur));
                                        }
                                        if (seekBar != null
                                                && !seeking
                                                && dur > 0) {
                                            seekBar.setProgress(
                                                    (int) (pos
                                                            * 1000
                                                            / dur));
                                        }
                                        long now = System
                                                .currentTimeMillis();
                                        if (now - lastSaveMs
                                                > 5000) {
                                            lastSaveMs = now;
                                            Store.saveProgress(
                                                    "audio", id,
                                                    chapter, pos, 0,
                                                    chapterName);
                                        }
                                    }

                                    @Override
                                    public void onEnded() {
                                        if (!alive) return;
                                        if (chapter + 1
                                                < detail.chapters
                                                        .size()) {
                                            host.message(
                                                    "自动播放下一集");
                                            playChapter(
                                                    chapter + 1,
                                                    false);
                                        } else if (status
                                                != null) {
                                            status.setText(
                                                    "已播完最后一集");
                                        }
                                    }

                                    @Override
                                    public void onError(
                                            String message) {
                                        if (!alive) return;
                                        host.message(message);
                                        if (status != null) {
                                            status.setText(
                                                    message);
                                        }
                                    }
                                });
                        engine.play(url,
                                Net.headers("Referer",
                                        "https://www.ximalaya.com/"),
                                detail.title, chapterName,
                                atResume);
                        Store.saveProgress("audio", id, chapter,
                                atResume, 0, chapterName);
                        render();
                    },
                    msg -> {
                        if (!alive) return;
                        host.message("取流失败：" + msg);
                        if (status != null) {
                            status.setText("取流失败：" + msg);
                        }
                    });
        }

        private String stateText(String state) {
            switch (state) {
                case "playing":
                    return "正在播放";
                case "paused":
                    return "已暂停";
                case "loading":
                    return "正在加载";
                case "ended":
                    return "播完";
                default:
                    return state;
            }
        }

        private String fmt(long ms) {
            long sec = Math.max(0, ms / 1000);
            return String.format("%02d:%02d", sec / 60,
                    sec % 60);
        }
    }

    // ---------- 小说听读（TTS） ----------

    static final class TtsPage extends Pages.BasePage {
        private final String id;
        private int chapter;
        private Sources.Detail detail;
        private TextView status;
        private TextView sentenceLine;
        private String content = "";
        private int sentenceCursor;

        TtsPage(String id, int chapter) {
            this.id = id;
            this.chapter = chapter;
        }

        @Override
        void build() {
            setContent(Ui.loading(ctx, "正在打开听小说…"));
            Pages.bg(() -> Sources.Novel.detail(id),
                    result -> {
                        if (!alive) return;
                        detail = result;
                        render();
                        loadAndSpeak(chapter);
                    },
                    msg -> {
                        if (alive) {
                            setContent(Ui.empty(ctx,
                                    "打开失败：" + msg, "重试",
                                    this::build));
                        }
                    });
        }

        private void render() {
            LinearLayout col = Ui.column(ctx);
            FrameLayout poster = Ui.posterBox(ctx, 240);
            Ui.fillPoster(ctx, host, poster, detail.cover,
                    false, null, null);
            col.addView(poster);
            col.addView(Ui.title(ctx, detail.title));
            status = Ui.caption(ctx, "朗读引擎准备中…");
            col.addView(status);
            sentenceLine = Ui.text(ctx, "", 16, Ui.TEXT, false);
            sentenceLine.setPadding(Ui.dp(ctx, 20),
                    Ui.dp(ctx, 8), Ui.dp(ctx, 20), Ui.dp(ctx, 8));
            sentenceLine.setLineSpacing(0, 1.4f);
            col.addView(sentenceLine);
            LinearLayout controls = Ui.row(ctx);
            controls.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), 0);
            controls.addView(Ui.button(ctx, "上一章", false,
                    () -> loadAndSpeak(chapter - 1)));
            controls.addView(Ui.button(ctx, "播放/暂停", true,
                    this::toggle));
            controls.addView(Ui.button(ctx, "下一章", false,
                    () -> loadAndSpeak(chapter + 1)));
            col.addView(controls);
            LinearLayout voices = Ui.row(ctx);
            voices.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), 0);
            voices.addView(Ui.caption(ctx, "旁白声"));
            String gender = Store.setting("ttsGender", "female");
            voices.addView(Ui.chip(ctx, "女声",
                    "female".equals(gender), () -> {
                        Store.putSetting("ttsGender", "female");
                        TtsEngine.get(ctx)
                                .setNarrationGender("female");
                        render();
                        loadAndSpeak(chapter);
                    }));
            voices.addView(Ui.chip(ctx, "男声",
                    "male".equals(gender), () -> {
                        Store.putSetting("ttsGender", "male");
                        TtsEngine.get(ctx)
                                .setNarrationGender("male");
                        render();
                        loadAndSpeak(chapter);
                    }));
            col.addView(voices);
            LinearLayout rates = Ui.row(ctx);
            rates.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), 0);
            rates.addView(Ui.caption(ctx, "语速"));
            for (float rate : new float[]{0.8f, 1.0f, 1.2f,
                    1.5f}) {
                rates.addView(Ui.chip(ctx, rate + "x",
                        rate == Store.settingInt("ttsRatePct",
                                100) / 100f,
                        () -> {
                            Store.putSetting("ttsRatePct",
                                    (int) (rate * 100));
                            TtsEngine.get(ctx).setRate(rate);
                            render();
                        }));
            }
            col.addView(rates);
            col.addView(Ui.caption(ctx,
                    "对白按说话人分配男女声，同一角色全书不换声；"
                            + "离开页面继续朗读，锁屏控件走系统"
                            + "朗读通道（真机未验）。"));
            setContent(Ui.scroll(ctx, col));
        }

        private void toggle() {
            TtsEngine engine = TtsEngine.get(ctx);
            if (engine.isSpeaking()) {
                engine.pause();
                if (status != null) status.setText("已暂停");
            } else if (engine.isPaused()) {
                engine.resume();
            } else {
                loadAndSpeak(chapter);
            }
        }

        private void loadAndSpeak(int index) {
            if (detail == null || detail.chapters.isEmpty()) {
                return;
            }
            chapter = Math.max(0, Math.min(index,
                    detail.chapters.size() - 1));
            String chapterName = detail.chapters.get(chapter)[0];
            String chapterId = detail.chapters.get(chapter)[1];
            if (status != null) {
                status.setText("正在加载正文：" + chapterName
                        + "…");
            }
            Pages.bg(() -> Sources.Novel.chapterText(chapterId),
                    result -> {
                        if (!alive) return;
                        content = result[1];
                        TtsEngine engine = TtsEngine.get(ctx);
                        engine.setNarrationGender(Store.setting(
                                "ttsGender", "female"));
                        engine.setRate(Store.settingInt(
                                "ttsRatePct", 100) / 100f);
                        engine.setListener(
                                new TtsEngine.Listener() {
                                    @Override
                                    public void onReady(
                                            boolean maleFound,
                                            boolean femaleFound,
                                            String voiceInfo) {
                                        if (!alive
                                                || status == null) {
                                            return;
                                        }
                                        status.setText("正在朗读："
                                                + chapterName
                                                + "\n" + voiceInfo);
                                        if (!content.isEmpty()
                                                && !engine
                                                        .isSpeaking()
                                                && !engine
                                                        .isPaused()) {
                                            engine.speakChapter(
                                                    content,
                                                    sentenceCursor);
                                        }
                                    }

                                    @Override
                                    public void onSentence(
                                            int idx, int total) {
                                        sentenceCursor = idx;
                                        if (!alive
                                                || sentenceLine
                                                        == null) {
                                            return;
                                        }
                                        List<TtsEngine.Sentence>
                                                sentences =
                                                TtsEngine.split(
                                                        content,
                                                        Store.setting(
                                                                "ttsGender",
                                                                "female"));
                                        if (idx < sentences
                                                .size()) {
                                            sentenceLine.setText(
                                                    sentences
                                                            .get(idx).text
                                                            + "\n（"
                                                            + (idx + 1)
                                                            + "/"
                                                            + total
                                                            + "）");
                                        }
                                        Store.saveProgress(
                                                "novel", id,
                                                chapter, idx, 0,
                                                chapterName);
                                    }

                                    @Override
                                    public void onChapterDone() {
                                        if (!alive) return;
                                        sentenceCursor = 0;
                                        if (chapter + 1
                                                < detail.chapters
                                                        .size()) {
                                            host.message(
                                                    "自动朗读下一章");
                                            loadAndSpeak(
                                                    chapter + 1);
                                        } else if (status
                                                != null) {
                                            status.setText(
                                                    "已读完最后一章");
                                        }
                                    }

                                    @Override
                                    public void onError(
                                            String message) {
                                        if (alive) {
                                            host.message(message);
                                            if (status != null) {
                                                status.setText(
                                                        message);
                                            }
                                        }
                                    }
                                });
                        engine.init();
                        engine.speakChapter(content,
                                sentenceCursor);
                        Store.saveProgress("novel", id, chapter,
                                sentenceCursor, 0, chapterName);
                    },
                    msg -> {
                        if (!alive) return;
                        host.message("正文加载失败：" + msg);
                        if (status != null) {
                            status.setText("正文加载失败：" + msg);
                        }
                    });
        }

        @Override
        public void destroy() {
            // 离开页面继续朗读（后台连播），不主动停
            super.destroy();
        }
    }

    // ---------- 短剧刷剧 ----------

    static final class BingePage extends Pages.BasePage {
        private final String id;
        private int chapter;
        private Sources.Detail detail;
        private FrameLayout posterBox;
        private TextView status;
        private InlinePlayer inlinePlayer;
        private View inlinePlayerView;
        private boolean inlineUnsupported;

        BingePage(String id, int chapter) {
            this.id = id;
            this.chapter = chapter;
        }

        @Override
        void build() {
            setContent(Ui.loading(ctx, "正在打开刷剧…"));
            Pages.bg(() -> Sources.Drama.detail(id),
                    result -> {
                        if (!alive) return;
                        detail = result;
                        render();
                        play(chapter);
                    },
                    msg -> {
                        if (alive) {
                            setContent(Ui.empty(ctx,
                                    "打开失败：" + msg, "重试",
                                    this::build));
                        }
                    });
        }

        private void render() {
            LinearLayout col = Ui.column(ctx);
            posterBox = Ui.posterBox(ctx, 520);
            col.addView(posterBox);
            col.addView(Ui.title(ctx, detail.title));
            status = Ui.caption(ctx, "");
            col.addView(status);
            LinearLayout controls = Ui.row(ctx);
            controls.setPadding(Ui.dp(ctx, 12), 0,
                    Ui.dp(ctx, 12), Ui.dp(ctx, 20));
            controls.addView(Ui.button(ctx, "上一集", false,
                    () -> play(chapter - 1)));
            controls.addView(Ui.button(ctx, "下一集", true,
                    () -> play(chapter + 1)));
            col.addView(controls);
            setContent(col);
            if (inlinePlayerView != null) attach();
        }

        private void play(int index) {
            if (detail == null || detail.chapters.isEmpty()) {
                return;
            }
            chapter = Math.max(0, Math.min(index,
                    detail.chapters.size() - 1));
            String ep = detail.chapters.get(chapter)[1];
            String name = detail.chapters.get(chapter)[0];
            if (status != null) {
                status.setText("正在取流：" + name + "（"
                        + (chapter + 1) + "/"
                        + detail.chapters.size() + "）…");
            }
            Pages.bg(() -> Sources.Drama.playUrls(id, ep),
                    urls -> {
                        if (!alive) return;
                        List<String[]> lines = new ArrayList<>();
                        if (!urls[0].isEmpty()) {
                            lines.add(new String[]{"主线路",
                                    urls[0]});
                        }
                        if (!urls[1].isEmpty()
                                && !urls[1].equals(urls[0])) {
                            lines.add(new String[]{"备用线路",
                                    urls[1]});
                        }
                        if (lines.isEmpty()) {
                            host.message("这一集没有播放地址，"
                                    + "自动下一集");
                            play(chapter + 1);
                            return;
                        }
                        start(lines, name);
                    },
                    msg -> {
                        if (!alive) return;
                        host.message("取流失败：" + msg);
                    });
        }

        private void start(List<String[]> lines, String name) {
            InlinePlayer player = ensurePlayer();
            if (player == null) {
                host.message(inlineUnsupported
                        ? "当前 Koreplay 版本不支持页内播放，"
                                + "请升级 Koreplay 到 2027.01.04"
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
                attach();
                player.setLines(arr.toString(), 0,
                        detail.title + " " + name);
                Store.saveProgress("drama", id, chapter, 0, 0,
                        name);
                if (status != null) {
                    status.setText("正在播放：" + name
                            + "，播完自动下一集，"
                            + "播不了自动换备用线路");
                }
            } catch (Throwable t) {
                host.message("页内播放启动失败，请重试");
            }
        }

        private InlinePlayer ensurePlayer() {
            if (inlinePlayer != null) return inlinePlayer;
            if (inlineUnsupported) return null;
            try {
                Class<?> type = Class.forName(
                        "com.github.tvbox.osc.mobile.plugins.vpm"
                                + ".VpmInlinePlayerView");
                Object instance = type.getConstructor(
                        android.content.Context.class)
                        .newInstance(ctx);
                InlinePlayer player = (InlinePlayer) instance;
                player.setEventListener(event -> {
                    try {
                        JSONObject obj = new JSONObject(event);
                        String typeName = obj.optString("type");
                        if ("ended".equals(typeName)) {
                            play(chapter + 1);
                        } else if ("error".equals(typeName)) {
                            host.message(obj.optString("message",
                                    "播放失败，自动下一集"));
                            play(chapter + 1);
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

        private void attach() {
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
