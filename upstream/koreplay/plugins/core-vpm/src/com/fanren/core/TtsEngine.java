package com.fanren.core;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 小说听读 TTS：系统引擎中文声、男女声选择、角色性别定死。
 * 选男声优先找真男声（声音名/特征含 male），找不到用音高压低
 * 兜底并在界面明示；对白按说话人分配性别并落盘，同角色全书
 * 不换声。场景音效与离线真人声包本批未移植（见报告缺口）。
 */
final class TtsEngine {

    interface Listener {
        void onReady(boolean maleVoiceFound,
                boolean femaleVoiceFound, String voiceInfo);

        void onSentence(int index, int total);

        void onChapterDone();

        void onError(String message);
    }

    static final class Sentence {
        final String text;
        final String gender; // male / female / narration

        Sentence(String text, String gender) {
            this.text = text;
            this.gender = gender;
        }
    }

    private static TtsEngine instance;

    static synchronized TtsEngine get(Context context) {
        if (instance == null) {
            instance = new TtsEngine(
                    context.getApplicationContext());
        }
        return instance;
    }

    private final Context context;
    private TextToSpeech tts;
    private boolean ready;
    private Listener listener;
    private Voice maleVoice;
    private Voice femaleVoice;
    private String narrationGender = "female";
    private float rate = 1.0f;
    private List<Sentence> queue = new ArrayList<>();
    private int cursor;
    private boolean speaking;
    private boolean paused;

    private TtsEngine(Context context) {
        this.context = context;
    }

    void setListener(Listener listener) {
        this.listener = listener;
        if (ready) reportReady();
    }

    void init() {
        if (tts != null) {
            if (ready) reportReady();
            return;
        }
        tts = new TextToSpeech(context, status -> {
            if (status != TextToSpeech.SUCCESS) {
                if (listener != null) {
                    listener.onError("系统朗读引擎启动失败，"
                            + "请在系统设置里启用文字转语音");
                }
                return;
            }
            int lang = tts.setLanguage(Locale.CHINA);
            if (lang == TextToSpeech.LANG_MISSING_DATA
                    || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.CHINESE);
            }
            pickVoices();
            tts.setOnUtteranceProgressListener(
                    new UtteranceProgressListener() {
                        @Override
                        public void onStart(String id) {
                        }

                        @Override
                        public void onDone(String id) {
                            onUtteranceDone(id);
                        }

                        @Override
                        public void onError(String id) {
                            onUtteranceDone(id);
                        }
                    });
            ready = true;
            reportReady();
        });
    }

    private void reportReady() {
        if (listener == null) return;
        String info = "男声：" + (maleVoice == null
                ? "未找到真男声，用音高兜底"
                : maleVoice.getName())
                + "；女声：" + (femaleVoice == null
                        ? "未找到真女声，用音高兜底"
                        : femaleVoice.getName());
        listener.onReady(maleVoice != null,
                femaleVoice != null, info);
    }

    private void pickVoices() {
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null) return;
            for (Voice voice : voices) {
                Locale locale = voice.getLocale();
                if (locale == null
                        || !"zh".equals(locale.getLanguage())) {
                    continue;
                }
                String name = voice.getName().toLowerCase();
                boolean female = name.contains("female")
                        || name.contains("woman")
                        || name.contains("girl")
                        || name.contains("xiaoxiao")
                        || name.contains("xiaoyi")
                        || name.contains("huihui")
                        || name.contains("yaoyao")
                        || name.contains("tingting");
                boolean male = !female
                        && (name.contains("male")
                                || name.contains("man")
                                || name.contains("boy")
                                || name.contains("yunxi")
                                || name.contains("yunyang")
                                || name.contains("kangkang")
                                || name.contains("danny"));
                if (female && femaleVoice == null) {
                    femaleVoice = voice;
                }
                if (male && maleVoice == null) {
                    maleVoice = voice;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    void setNarrationGender(String gender) {
        narrationGender = "male".equals(gender)
                ? "male" : "female";
    }

    void setRate(float value) {
        rate = value;
        if (tts != null && ready) tts.setSpeechRate(rate);
    }

    boolean isSpeaking() {
        return speaking && !paused;
    }

    boolean isPaused() {
        return paused;
    }

    int cursor() {
        return cursor;
    }

    int total() {
        return queue.size();
    }

    /** 分句并给对白定性别：说话人名字落盘后全书不变。 */
    static List<Sentence> split(String content,
            String narrationGender) {
        List<Sentence> out = new ArrayList<>();
        if (content == null) return out;
        Pattern speaker = Pattern.compile(
                "([\\u4e00-\\u9fa5]{1,4})"
                        + "(说道|说|道|喊道|笑道|问道|答道|叫道"
                        + "|低声道|沉声道|冷笑道|怒道|叹道)[:：]?");
        for (String paragraph : content.split("\n+")) {
            String text = paragraph.trim();
            if (text.isEmpty()) continue;
            // 按句号类标点切句，保留引号对白整句
            List<String> parts = new ArrayList<>();
            Matcher matcher = Pattern.compile(
                    "[^。！？!?…]+[。！？!?…]*[”\"]?")
                    .matcher(text);
            while (matcher.find()) {
                String part = matcher.group().trim();
                if (!part.isEmpty()) parts.add(part);
            }
            if (parts.isEmpty()) parts.add(text);
            String lastSpeakerGender = "";
            for (String part : parts) {
                String gender = narrationGender;
                Matcher sm = speaker.matcher(part);
                if (sm.find()) {
                    String name = sm.group(1);
                    lastSpeakerGender = genderOf(name);
                }
                if (part.contains("“") || part.contains("\"")) {
                    gender = lastSpeakerGender.isEmpty()
                            ? narrationGender : lastSpeakerGender;
                }
                out.add(new Sentence(part, gender));
            }
        }
        return out;
    }

    private static String genderOf(String name) {
        String saved = Store.roleGender(name);
        if (!saved.isEmpty()) return saved;
        String gender = guessGender(name);
        Store.putRoleGender(name, gender);
        return gender;
    }

    private static String guessGender(String name) {
        String femaleHints = "她娘母姐妹姑姨嫂媳妇女儿凤玉兰梅"
                + "雪月花香云霞娟婷娜莉萍芳秀英华玲敏静慧雅"
                + "琴珍珠环燕莺蝶";
        String maleHints = "他父兄弟叔伯爷郎君公子王侯将相龙虎"
                + "豹强刚勇猛武文斌磊鑫鹏飞翔宇浩然天昊";
        for (char c : name.toCharArray()) {
            if (femaleHints.indexOf(c) >= 0) return "female";
        }
        for (char c : name.toCharArray()) {
            if (maleHints.indexOf(c) >= 0) return "male";
        }
        return "female";
    }

    void speakChapter(String content, int fromSentence) {
        init();
        queue = split(content, narrationGender);
        cursor = Math.max(0,
                Math.min(fromSentence, queue.size()));
        paused = false;
        speaking = true;
        speakNext();
    }

    private void speakNext() {
        if (tts == null || !ready) {
            // 引擎还没就绪：等 onReady 后由页面再调
            return;
        }
        if (cursor >= queue.size()) {
            speaking = false;
            if (listener != null) listener.onChapterDone();
            return;
        }
        Sentence sentence = queue.get(cursor);
        applyVoice(sentence.gender);
        Bundle params = new Bundle();
        params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID,
                "s" + cursor);
        if (listener != null) {
            listener.onSentence(cursor, queue.size());
        }
        tts.speak(sentence.text, TextToSpeech.QUEUE_FLUSH,
                params, "s" + cursor);
    }

    private void applyVoice(String gender) {
        if (tts == null) return;
        try {
            if ("male".equals(gender)) {
                if (maleVoice != null) {
                    tts.setVoice(maleVoice);
                    tts.setPitch(1.0f);
                } else {
                    if (femaleVoice != null) {
                        tts.setVoice(femaleVoice);
                    }
                    tts.setPitch(0.72f);
                }
            } else {
                if (femaleVoice != null) {
                    tts.setVoice(femaleVoice);
                    tts.setPitch(1.0f);
                } else {
                    if (maleVoice != null) {
                        tts.setVoice(maleVoice);
                    }
                    tts.setPitch(1.25f);
                }
            }
            tts.setSpeechRate(rate);
        } catch (Throwable ignored) {
        }
    }

    private void onUtteranceDone(String id) {
        if (!speaking || paused) return;
        cursor++;
        speakNext();
    }

    void pause() {
        paused = true;
        if (tts != null) tts.stop();
    }

    void resume() {
        if (!speaking) return;
        paused = false;
        speakNext();
    }

    void stop() {
        speaking = false;
        paused = false;
        cursor = 0;
        if (tts != null) tts.stop();
    }

    void jumpTo(int sentenceIndex) {
        cursor = Math.max(0,
                Math.min(sentenceIndex, queue.size()));
        paused = false;
        speaking = true;
        if (tts != null) tts.stop();
        speakNext();
    }
}
