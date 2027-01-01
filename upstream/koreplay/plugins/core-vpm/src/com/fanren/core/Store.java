package com.fanren.core;

import com.fongmi.vodplus.module.ModuleEnvironment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 本地落盘：书架/收藏、历史、阅读与播放进度、设置、角色性别表。
 * 落插件数据目录（宿主 noBackupFilesDir/vpm/data/<id>），
 * 卸载保留、重装认回（与演员库同一口径）。
 */
final class Store {

    private Store() {
    }

    static volatile ModuleEnvironment env;

    private static JSONObject cache;
    private static File file;

    private static synchronized JSONObject root() {
        if (cache != null) return cache;
        cache = new JSONObject();
        try {
            File dir = env == null ? null : env.dataDirectory();
            if (dir != null) {
                if (!dir.exists()) dir.mkdirs();
                file = new File(dir, "core-store.json");
                if (file.isFile()) {
                    cache = new JSONObject(new String(
                            Files.readAllBytes(file.toPath()),
                            StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable ignored) {
            cache = new JSONObject();
        }
        return cache;
    }

    private static synchronized void save() {
        try {
            if (file == null) root();
            if (file != null) {
                File tmp = new File(file.getParentFile(),
                        "core-store.json.tmp");
                Files.write(tmp.toPath(), cache.toString()
                        .getBytes(StandardCharsets.UTF_8));
                if (!tmp.renameTo(file)) {
                    Files.write(file.toPath(), cache.toString()
                            .getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------- 设置 ----------

    static String setting(String key, String fallback) {
        return root().optJSONObject("settings") == null ? fallback
                : root().optJSONObject("settings")
                        .optString(key, fallback);
    }

    static int settingInt(String key, int fallback) {
        JSONObject s = root().optJSONObject("settings");
        return s == null ? fallback : s.optInt(key, fallback);
    }

    static void putSetting(String key, Object value) {
        try {
            JSONObject s = root().optJSONObject("settings");
            if (s == null) {
                s = new JSONObject();
                root().put("settings", s);
            }
            s.put(key, value);
            save();
        } catch (Throwable ignored) {
        }
    }

    // ---------- 书架 / 历史 ----------

    /** 条目：{id,title,cover,remark,kind,ts}，kind=drama/novel/comic/audio。 */
    static JSONArray shelf() {
        JSONArray a = root().optJSONArray("shelf");
        return a == null ? new JSONArray() : a;
    }

    static boolean inShelf(String kind, String id) {
        JSONArray a = shelf();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && kind.equals(o.optString("kind"))
                    && id.equals(o.optString("id"))) {
                return true;
            }
        }
        return false;
    }

    static void toggleShelf(String kind, String id, String title,
            String cover, String remark) {
        try {
            JSONArray a = shelf();
            JSONArray next = new JSONArray();
            boolean removed = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                if (kind.equals(o.optString("kind"))
                        && id.equals(o.optString("id"))) {
                    removed = true;
                    continue;
                }
                next.put(o);
            }
            if (!removed) {
                JSONObject o = new JSONObject();
                o.put("kind", kind);
                o.put("id", id);
                o.put("title", title);
                o.put("cover", cover);
                o.put("remark", remark);
                o.put("ts", System.currentTimeMillis());
                JSONArray withNew = new JSONArray();
                withNew.put(o);
                for (int i = 0; i < next.length(); i++) {
                    withNew.put(next.opt(i));
                }
                next = withNew;
            }
            root().put("shelf", next);
            save();
        } catch (Throwable ignored) {
        }
    }

    static JSONArray history() {
        JSONArray a = root().optJSONArray("history");
        return a == null ? new JSONArray() : a;
    }

    static void recordHistory(String kind, String id, String title,
            String cover, String remark) {
        try {
            JSONArray a = history();
            JSONArray next = new JSONArray();
            JSONObject o = new JSONObject();
            o.put("kind", kind);
            o.put("id", id);
            o.put("title", title);
            o.put("cover", cover);
            o.put("remark", remark);
            o.put("ts", System.currentTimeMillis());
            next.put(o);
            for (int i = 0; i < a.length() && next.length() < 100;
                    i++) {
                JSONObject old = a.optJSONObject(i);
                if (old == null) continue;
                if (kind.equals(old.optString("kind"))
                        && id.equals(old.optString("id"))) {
                    continue;
                }
                next.put(old);
            }
            root().put("history", next);
            save();
        } catch (Throwable ignored) {
        }
    }

    // ---------- 进度 ----------

    /** 进度：{chapter, positionMs, scrollY, chapterTitle, ts}。 */
    static JSONObject progress(String kind, String id) {
        JSONObject all = root().optJSONObject("progress");
        if (all == null) return null;
        return all.optJSONObject(kind + ":" + id);
    }

    static void saveProgress(String kind, String id, int chapter,
            long positionMs, int scrollY, String chapterTitle) {
        try {
            JSONObject all = root().optJSONObject("progress");
            if (all == null) {
                all = new JSONObject();
                root().put("progress", all);
            }
            JSONObject o = new JSONObject();
            o.put("chapter", chapter);
            o.put("positionMs", positionMs);
            o.put("scrollY", scrollY);
            o.put("chapterTitle", chapterTitle == null ? ""
                    : chapterTitle);
            o.put("ts", System.currentTimeMillis());
            all.put(kind + ":" + id, o);
            save();
        } catch (Throwable ignored) {
        }
    }

    // ---------- TTS 角色性别（同角色定死，不一句男一句女） ----------

    static String roleGender(String name) {
        JSONObject all = root().optJSONObject("roleGender");
        return all == null ? "" : all.optString(name, "");
    }

    static void putRoleGender(String name, String gender) {
        try {
            JSONObject all = root().optJSONObject("roleGender");
            if (all == null) {
                all = new JSONObject();
                root().put("roleGender", all);
            }
            if (!all.has(name)) {
                all.put(name, gender);
                save();
            }
        } catch (Throwable ignored) {
        }
    }
}
