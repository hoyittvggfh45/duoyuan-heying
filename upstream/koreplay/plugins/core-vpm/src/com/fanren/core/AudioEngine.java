package com.fanren.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.PowerManager;

import java.util.HashMap;
import java.util.Map;

/**
 * 听书播放引擎（听书与小说听读共用口径的音频侧）：
 * MediaPlayer 直链播放、跳片头/片尾、倍速、记忆进度由页面落盘、
 * MediaSession 锁屏控件 + 常驻通知（尽力而为：VPM 无前台服务
 * 声明，进程被系统回收时播放会停，真机未验）。
 */
final class AudioEngine {

    interface Listener {
        void onState(String state, String message);

        void onProgress(long positionMs, long durationMs);

        void onEnded();

        void onError(String message);
    }

    private static AudioEngine instance;

    static synchronized AudioEngine get(Context context) {
        if (instance == null) {
            instance = new AudioEngine(
                    context.getApplicationContext());
        }
        return instance;
    }

    private final Context context;
    private MediaPlayer player;
    private MediaSession session;
    private PowerManager.WakeLock wakeLock;
    private Listener listener;
    private String title = "";
    private String chapterTitle = "";
    private boolean prepared;
    private boolean wantPlay;
    private long pendingSeekMs;
    private int skipStartSec;
    private int skipEndSec;
    private float speed = 1.0f;
    private final android.os.Handler handler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick();
            handler.postDelayed(this, 1000);
        }
    };

    private AudioEngine(Context context) {
        this.context = context;
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    void setSkip(int startSec, int endSec) {
        skipStartSec = Math.max(0, startSec);
        skipEndSec = Math.max(0, endSec);
    }

    void setSpeed(float value) {
        speed = value;
        if (player != null && prepared
                && Build.VERSION.SDK_INT >= 23) {
            try {
                player.setPlaybackParams(player
                        .getPlaybackParams().setSpeed(speed));
            } catch (Throwable ignored) {
            }
        }
    }

    boolean isPlaying() {
        try {
            return player != null && prepared && player.isPlaying();
        } catch (Throwable t) {
            return false;
        }
    }

    long position() {
        try {
            return player == null || !prepared ? 0
                    : player.getCurrentPosition();
        } catch (Throwable t) {
            return 0;
        }
    }

    long duration() {
        try {
            return player == null || !prepared ? 0
                    : player.getDuration();
        } catch (Throwable t) {
            return 0;
        }
    }

    void play(String url, Map<String, String> headers,
            String bookTitle, String chapter, long resumeMs) {
        title = bookTitle == null ? "" : bookTitle;
        chapterTitle = chapter == null ? "" : chapter;
        wantPlay = true;
        prepared = false;
        pendingSeekMs = Math.max(resumeMs,
                skipStartSec * 1000L);
        releasePlayer();
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(
                            AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            player.setWakeMode(context,
                    PowerManager.PARTIAL_WAKE_LOCK);
            Map<String, String> h = new HashMap<>();
            h.put("User-Agent", Net.UA);
            if (headers != null) h.putAll(headers);
            player.setDataSource(context,
                    android.net.Uri.parse(url), h);
            player.setOnPreparedListener(mp -> {
                prepared = true;
                if (pendingSeekMs > 0) {
                    mp.seekTo((int) Math.min(pendingSeekMs,
                            Math.max(0, mp.getDuration() - 1000)));
                }
                setSpeed(speed);
                if (wantPlay) mp.start();
                updateSession();
                notifyState("playing", chapterTitle);
            });
            player.setOnCompletionListener(mp -> {
                notifyState("ended", chapterTitle);
                if (listener != null) listener.onEnded();
            });
            player.setOnErrorListener((mp, what, extra) -> {
                notifyState("error", "音频播放失败");
                if (listener != null) {
                    listener.onError("音频播放失败，换一集或重试");
                }
                return true;
            });
            player.prepareAsync();
            ensureSession();
            acquireWakeLock();
            handler.removeCallbacks(ticker);
            handler.post(ticker);
            notifyState("loading", chapterTitle);
        } catch (Throwable t) {
            if (listener != null) {
                listener.onError("音频启动失败：" + t.getMessage());
            }
        }
    }

    void toggle() {
        if (player == null || !prepared) return;
        try {
            if (player.isPlaying()) {
                player.pause();
                wantPlay = false;
                notifyState("paused", chapterTitle);
            } else {
                player.start();
                wantPlay = true;
                notifyState("playing", chapterTitle);
            }
            updateSession();
        } catch (Throwable ignored) {
        }
    }

    void seekTo(long ms) {
        if (player == null || !prepared) {
            pendingSeekMs = ms;
            return;
        }
        try {
            player.seekTo((int) Math.max(0,
                    Math.min(ms, player.getDuration())));
        } catch (Throwable ignored) {
        }
    }

    void stop() {
        wantPlay = false;
        handler.removeCallbacks(ticker);
        releasePlayer();
        releaseWakeLock();
        cancelNotification();
        if (session != null) {
            try {
                session.setActive(false);
            } catch (Throwable ignored) {
            }
        }
    }

    private void tick() {
        if (player == null || !prepared) return;
        try {
            long pos = player.getCurrentPosition();
            long dur = player.getDuration();
            if (listener != null) listener.onProgress(pos, dur);
            // 跳片尾：剩余小于设定秒数直接下一集
            if (skipEndSec > 0 && dur > 0 && player.isPlaying()
                    && dur - pos <= skipEndSec * 1000L
                    && dur - pos > 0) {
                player.pause();
                notifyState("ended", chapterTitle);
                if (listener != null) listener.onEnded();
            }
        } catch (Throwable ignored) {
        }
    }

    private void notifyState(String state, String message) {
        updateSession();
        showNotification();
        if (listener != null) listener.onState(state, message);
    }

    private void ensureSession() {
        if (session != null) return;
        try {
            session = new MediaSession(context,
                    "fanren-core-audio");
            session.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    if (!isPlaying()) toggle();
                }

                @Override
                public void onPause() {
                    if (isPlaying()) toggle();
                }

                @Override
                public void onSeekTo(long pos) {
                    seekTo(pos);
                }

                @Override
                public void onStop() {
                    stop();
                }
            });
            session.setActive(true);
        } catch (Throwable ignored) {
        }
    }

    private void updateSession() {
        if (session == null) return;
        try {
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE,
                            chapterTitle)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST,
                            title)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION,
                            duration())
                    .build());
            int state = isPlaying()
                    ? PlaybackState.STATE_PLAYING
                    : PlaybackState.STATE_PAUSED;
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY
                            | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_SEEK_TO
                            | PlaybackState.ACTION_STOP)
                    .setState(state, position(), speed)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    private void showNotification() {
        try {
            NotificationManager manager = (NotificationManager)
                    context.getSystemService(
                            Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            String channelId = "fanren-core-audio";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel channel =
                        new NotificationChannel(channelId,
                                "听书播放",
                                NotificationManager
                                        .IMPORTANCE_LOW);
                manager.createNotificationChannel(channel);
            }
            Notification.Builder builder =
                    Build.VERSION.SDK_INT >= 26
                            ? new Notification.Builder(context,
                                    channelId)
                            : new Notification.Builder(context);
            builder.setContentTitle(
                            chapterTitle.isEmpty() ? title
                                    : chapterTitle)
                    .setContentText(title)
                    .setSmallIcon(android.R.drawable
                            .ic_media_play)
                    .setOngoing(isPlaying());
            if (session != null) {
                builder.setStyle(new Notification.MediaStyle()
                        .setMediaSession(
                                session.getSessionToken()));
            }
            manager.notify(7101, builder.build());
        } catch (Throwable ignored) {
        }
    }

    private void cancelNotification() {
        try {
            NotificationManager manager = (NotificationManager)
                    context.getSystemService(
                            Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.cancel(7101);
        } catch (Throwable ignored) {
        }
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) context
                        .getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK,
                            "fanren-core:audio");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(6 * 60 * 60 * 1000L);
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try {
                player.release();
            } catch (Throwable ignored) {
            }
            player = null;
        }
        prepared = false;
    }
}
