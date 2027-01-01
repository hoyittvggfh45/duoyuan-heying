package com.fanren.actress;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 补全覆盖层：补链爬虫找到的线路、补全字段、死链记录
 * 落插件私有 dataDirectory（卸载默认保留区、重装认回），
 * 不写共用库本体（HOST_API 口径：写回补全覆盖层落
 * dataDirectory；详情自动补链既有口径同样走这里，
 * 下次打开直接出线路）。
 */
final class Overlay {

    private Overlay() {
    }

    private static SQLiteDatabase db;

    private static synchronized SQLiteDatabase db() {
        if (db != null && db.isOpen()) return db;
        File dir = Host.dataDir();
        if (dir == null) return null;
        try {
            db = SQLiteDatabase.openOrCreateDatabase(
                    new File(dir, "actress_overlay.db"), null);
            db.execSQL("CREATE TABLE IF NOT EXISTS extra_lines ("
                    + "code TEXT NOT NULL, label TEXT NOT NULL, "
                    + "url TEXT NOT NULL, headers TEXT, "
                    + "found_at INTEGER, PRIMARY KEY(code,url))");
            db.execSQL("CREATE TABLE IF NOT EXISTS work_meta ("
                    + "code TEXT PRIMARY KEY, meta TEXT, "
                    + "updated_at INTEGER)");
            db.execSQL("CREATE TABLE IF NOT EXISTS dead_lines ("
                    + "code TEXT NOT NULL, url TEXT NOT NULL, "
                    + "failed_at INTEGER, PRIMARY KEY(code,url))");
            db.execSQL("CREATE TABLE IF NOT EXISTS kv ("
                    + "key TEXT PRIMARY KEY, value TEXT)");
            return db;
        } catch (Throwable t) {
            return null;
        }
    }

    static synchronized void putLine(String code, String label,
            String url, JSONObject headers) {
        SQLiteDatabase d = db();
        if (d == null || url == null || url.isEmpty()) return;
        try {
            ContentValues v = new ContentValues();
            v.put("code", Db.canonicalCode(code));
            v.put("label", label == null ? "补链" : label);
            v.put("url", url);
            v.put("headers", headers == null ? "" : headers.toString());
            v.put("found_at", System.currentTimeMillis());
            d.insertWithOnConflict("extra_lines", null, v,
                    SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Throwable ignored) {
        }
    }

    static synchronized List<Db.Line> linesOf(String code) {
        List<Db.Line> out = new ArrayList<>();
        SQLiteDatabase d = db();
        if (d == null) return out;
        try (Cursor c = d.rawQuery(
                "SELECT label,url,headers FROM extra_lines "
                        + "WHERE code=? ORDER BY found_at DESC",
                new String[]{Db.canonicalCode(code)})) {
            while (c.moveToNext()) {
                Db.Line line = new Db.Line();
                line.label = Db.nz(c.getString(0));
                line.from = line.label;
                line.url = Db.nz(c.getString(1));
                String raw = Db.nz(c.getString(2));
                if (!raw.isEmpty()) {
                    try {
                        JSONObject h = new JSONObject(raw);
                        java.util.Iterator<String> keys = h.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            line.headers.put(k, h.optString(k, ""));
                        }
                    } catch (Throwable ignored) {
                    }
                }
                out.add(line);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    static synchronized void putMeta(String code, JSONObject meta) {
        SQLiteDatabase d = db();
        if (d == null || meta == null) return;
        try {
            JSONObject merged = metaOf(code);
            java.util.Iterator<String> keys = meta.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object v = meta.opt(k);
                if (v instanceof org.json.JSONArray) {
                    // 剧照/磁力数组并集保留数组形态（旧版 optString
                    // 把数组压成字符串，详情 optJSONArray 读不到）
                    org.json.JSONArray incoming =
                            (org.json.JSONArray) v;
                    org.json.JSONArray kept =
                            merged.optJSONArray(k);
                    if (kept == null) kept = new org.json.JSONArray();
                    java.util.Set<String> seen =
                            new java.util.HashSet<>();
                    for (int i = 0; i < kept.length(); i++) {
                        seen.add(kept.optString(i, ""));
                    }
                    for (int i = 0; i < incoming.length(); i++) {
                        String item = incoming.optString(i, "");
                        if (!item.isEmpty() && seen.add(item)) {
                            kept.put(item);
                        }
                    }
                    if (kept.length() > 0) merged.put(k, kept);
                } else {
                    String text = meta.optString(k, "");
                    if (!text.isEmpty()
                            && merged.optString(k, "").isEmpty()) {
                        merged.put(k, text);
                    }
                }
            }
            ContentValues v = new ContentValues();
            v.put("code", Db.canonicalCode(code));
            v.put("meta", merged.toString());
            v.put("updated_at", System.currentTimeMillis());
            d.insertWithOnConflict("work_meta", null, v,
                    SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Throwable ignored) {
        }
    }

    static synchronized JSONObject metaOf(String code) {
        SQLiteDatabase d = db();
        if (d == null) return new JSONObject();
        try (Cursor c = d.rawQuery(
                "SELECT meta FROM work_meta WHERE code=?",
                new String[]{Db.canonicalCode(code)})) {
            if (c.moveToFirst()) {
                String raw = Db.nz(c.getString(0));
                if (!raw.isEmpty()) return new JSONObject(raw);
            }
        } catch (Throwable ignored) {
        }
        return new JSONObject();
    }

    static synchronized void markDead(String code, String url) {
        SQLiteDatabase d = db();
        if (d == null || url == null || url.isEmpty()) return;
        try {
            ContentValues v = new ContentValues();
            v.put("code", Db.canonicalCode(code));
            v.put("url", url);
            v.put("failed_at", System.currentTimeMillis());
            d.insertWithOnConflict("dead_lines", null, v,
                    SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Throwable ignored) {
        }
    }

    static synchronized boolean isDead(String code, String url) {
        SQLiteDatabase d = db();
        if (d == null) return false;
        try (Cursor c = d.rawQuery(
                "SELECT 1 FROM dead_lines WHERE code=? AND url=?",
                new String[]{Db.canonicalCode(code), url})) {
            return c.moveToFirst();
        } catch (Throwable t) {
            return false;
        }
    }

    static synchronized String kvGet(String key, String fallback) {
        SQLiteDatabase d = db();
        if (d == null) return fallback;
        try (Cursor c = d.rawQuery(
                "SELECT value FROM kv WHERE key=?",
                new String[]{key})) {
            return c.moveToFirst() ? Db.nz(c.getString(0)) : fallback;
        } catch (Throwable t) {
            return fallback;
        }
    }

    static synchronized void kvPut(String key, String value) {
        SQLiteDatabase d = db();
        if (d == null) return;
        try {
            ContentValues v = new ContentValues();
            v.put("key", key);
            v.put("value", value == null ? "" : value);
            d.insertWithOnConflict("kv", null, v,
                    SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Throwable ignored) {
        }
    }

    static synchronized long extraLineCount() {
        SQLiteDatabase d = db();
        if (d == null) return 0;
        try (Cursor c = d.rawQuery(
                "SELECT COUNT(*) FROM extra_lines", null)) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        } catch (Throwable t) {
            return 0;
        }
    }
}
