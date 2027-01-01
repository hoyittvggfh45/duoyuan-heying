package com.fanren.actress;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.fongmi.vodplus.module.ModuleEnvironment;
import com.fongmi.vodplus.module.PageHost;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * Koreplay 侧演员库本地宿主层。
 *
 * Koreplay 的 VPM SDK（module-sdk.jar，API 12）没有鸿蒙视界批1的
 * actress/ActressHost 桥，所以数据库导入、收藏、历史、计数全部
 * 在插件内自理，落插件数据目录（宿主卸载保留 data/<moduleId>，
 * 重装认回）。在线数据库与鸿蒙视界通用同一条链：fanren 市场
 * index.json 的 com.fanren.plugin.data.actress_db 条目
 * （FXPK 包内 actress_library_slim.db.gz），只升不降、
 * 自导入不被自动覆盖；148MB 库不打进插件包。
 */
final class Host {

    private Host() {
    }

    static volatile ModuleEnvironment env;

    private static final ExecutorService IO =
            Executors.newFixedThreadPool(3);
    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();

    static final String INDEX_URL =
            "https://raw.githubusercontent.com/hoyittvggfh45/"
                    + "fanren-apk-plugins/main/index.json";
    private static final String[] INDEX_CANDIDATES = {
            INDEX_URL,
            "https://gh-proxy.com/" + INDEX_URL,
            "https://gh-proxy.playdreamer.cn/" + INDEX_URL,
            "https://gh-proxy.org/" + INDEX_URL,
            "https://cdn.jsdelivr.net/gh/hoyittvggfh45/"
                    + "fanren-apk-plugins@main/index.json",
    };
    private static final String[] PROXIES = {
            "", "https://gh-proxy.com/",
            "https://gh-proxy.playdreamer.cn/",
            "https://gh-proxy.org/",
    };
    static final String DB_PACKAGE_ID =
            "com.fanren.plugin.data.actress_db";
    static final String DB_PAYLOAD = "actress_library_slim.db.gz";

    static boolean supported() {
        return env != null;
    }

    static File dataDir() {
        try {
            File dir = env == null ? null : env.dataDirectory();
            if (dir != null && !dir.exists()) dir.mkdirs();
            return dir;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 演员库数据根：<插件数据目录>/actress，卸载保留。 */
    static File storeDir() {
        File base = dataDir();
        if (base == null) return null;
        File dir = new File(base, "actress");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static File libraryFile() {
        File dir = storeDir();
        return dir == null ? null : new File(dir, "library.db");
    }

    // ---------- 通用 JSON 文件账 ----------

    private static JSONObject readJson(File file) {
        try {
            if (file == null || !file.isFile()) return new JSONObject();
            byte[] bytes = new byte[(int) file.length()];
            try (InputStream in = new FileInputStream(file)) {
                int off = 0;
                int n;
                while (off < bytes.length
                        && (n = in.read(bytes, off,
                                bytes.length - off)) > 0) {
                    off += n;
                }
            }
            return new JSONObject(
                    new String(bytes, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private static void writeJson(File file, JSONObject json) {
        try {
            File tmp = new File(file.getParentFile(),
                    file.getName() + ".tmp");
            try (OutputStream out = new BufferedOutputStream(
                    new FileOutputStream(tmp))) {
                out.write(json.toString()
                        .getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(file)) {
                try (InputStream in = new FileInputStream(tmp);
                        OutputStream out = new FileOutputStream(file)) {
                    copy(in, out);
                }
                tmp.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static long copy(InputStream in, OutputStream out)
            throws Exception {
        byte[] buffer = new byte[65536];
        long total = 0;
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
            total += n;
        }
        return total;
    }

    private static File ledger(String name) {
        File dir = storeDir();
        return dir == null ? null : new File(dir, name);
    }

    // ---------- 成人门（Koreplay 无宿主成人门，插件本地开关） ----------

    static boolean adultOnSync() {
        JSONObject gate = readJson(ledger("adult_gate.json"));
        return gate.optBoolean("adultOn", true);
    }

    static void setAdultOn(boolean on) {
        synchronized (LOCK) {
            JSONObject gate = new JSONObject();
            try {
                gate.put("adultOn", on);
            } catch (Throwable ignored) {
            }
            writeJson(ledger("adult_gate.json"), gate);
        }
    }

    static void adultOn(Consumer<Boolean> callback) {
        callback.accept(adultOnSync());
    }

    // ---------- 调用分发（签名与旧桥一致，页面零改） ----------

    static void call(PageHost host, String method, JSONObject args,
            Consumer<Object> ok, Consumer<String> err) {
        if ("storage.pickFile".equals(method)) {
            pickFile(host, ok, err);
            return;
        }
        IO.execute(() -> {
            try {
                Object data = dispatch(method,
                        args == null ? new JSONObject() : args);
                MAIN.post(() -> {
                    if (ok != null) ok.accept(data);
                });
            } catch (Throwable t) {
                String msg = t.getMessage() == null
                        ? String.valueOf(t) : t.getMessage();
                MAIN.post(() -> {
                    if (err != null) err.accept(msg);
                });
            }
        });
    }

    static void call(PageHost host, String method, JSONObject args,
            Consumer<Object> ok) {
        call(host, method, args, ok, msg -> {
            if (host != null) host.message(msg);
        });
    }

    /** 同步调用（工作线程）：本地直跑，不等主线程。 */
    static Object callSync(String method, JSONObject args,
            long timeoutMs) throws Exception {
        return dispatch(method, args == null ? new JSONObject() : args);
    }

    static JSONObject obj(Object data) {
        return data instanceof JSONObject ? (JSONObject) data
                : new JSONObject();
    }

    static JSONArray arr(Object data) {
        return data instanceof JSONArray ? (JSONArray) data
                : new JSONArray();
    }

    static JSONObject args(Object... kv) {
        JSONObject out = new JSONObject();
        try {
            for (int i = 0; i + 1 < kv.length; i += 2) {
                out.put(String.valueOf(kv[i]), kv[i + 1]);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static Object dispatch(String method, JSONObject args)
            throws Exception {
        switch (method) {
            case "gate.adultOn":
                return adultOnSync();
            case "db.status":
                return dbStatus();
            case "db.importOnline":
                return importOnline(args.optBoolean("force", false));
            case "db.importLocal":
                return importLocal(args.optString("path", ""),
                        args.optString("sourceName", ""));
            case "db.mount":
                return mount(args.optString("path", ""));
            case "db.unmount":
                return unmount(args.optString("path", ""));
            case "storage.copy":
                return storageCopy(args.optString("uri", ""),
                        args.optString("destPath", ""));
            case "fav.list":
                return favList();
            case "fav.toggle":
                return favToggle(args.optString("name", ""));
            case "fav.contains":
                return favContains(args.optString("name", ""));
            case "fav.work.list":
                return workFavRows();
            case "fav.work.toggle":
                return workFavToggle(args);
            case "fav.work.contains":
                return workFavContains(args.optString("code", ""));
            case "history.list":
                return historyList(args.optInt("limit", 100));
            case "history.get":
                return historyGet(args.optString("id", ""));
            case "history.record":
                return historyRecord(args.optJSONObject("entry"));
            case "count.report":
                return countReport(args);
            case "count.rank":
                return countRank(args.optInt("limit", 100));
            case "magnet.start":
                throw new Exception(
                        "Koreplay 暂无磁力边下边播引擎");
            case "pan115.submit":
                throw new Exception(
                        "Koreplay 未接 115 离线，磁力链接已保留在详情页");
            default:
                throw new Exception("未知调用：" + method);
        }
    }

    // ---------- 文件选择 / 拷贝（SAF） ----------

    private static void pickFile(PageHost host,
            Consumer<Object> ok, Consumer<String> err) {
        if (host == null) {
            if (err != null) err.accept("当前页面无法打开文件选择");
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            host.launch(intent, result -> {
                try {
                    if (result == null
                            || result.resultCode != Activity.RESULT_OK
                            || result.data == null
                            || result.data.getData() == null) {
                        if (ok != null) ok.accept(null);
                        return;
                    }
                    Uri uri = result.data.getData();
                    try {
                        host.context().getContentResolver()
                                .takePersistableUriPermission(uri,
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Throwable ignored) {
                    }
                    JSONObject picked = new JSONObject();
                    picked.put("uri", uri.toString());
                    picked.put("name", displayName(host, uri));
                    if (ok != null) ok.accept(picked);
                } catch (Throwable t) {
                    if (err != null) {
                        err.accept("没拿到文件，请重新选择");
                    }
                }
            });
        } catch (Throwable t) {
            if (err != null) err.accept("文件选择打不开：" + t.getMessage());
        }
    }

    private static String displayName(PageHost host, Uri uri) {
        try (Cursor cursor = host.context().getContentResolver()
                .query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(
                        android.provider.OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) return name;
                }
            }
        } catch (Throwable ignored) {
        }
        String segment = uri.getLastPathSegment();
        return segment == null || segment.isEmpty()
                ? "本地数据库" : segment;
    }

    private static Object storageCopy(String uriText, String destPath)
            throws Exception {
        if (uriText.isEmpty() || destPath.isEmpty() || env == null) {
            throw new Exception("拷贝参数不全");
        }
        File dest = new File(destPath);
        File parent = dest.getParentFile();
        if (parent != null) parent.mkdirs();
        try (InputStream in = new BufferedInputStream(env.context()
                .getContentResolver().openInputStream(Uri.parse(uriText)));
                OutputStream out = new BufferedOutputStream(
                        new FileOutputStream(dest))) {
            if (in == null) throw new Exception("文件读不到");
            copy(in, out);
        }
        JSONObject result = new JSONObject();
        result.put("path", dest.getAbsolutePath());
        result.put("sizeBytes", dest.length());
        return result;
    }

    // ---------- 数据库状态 / 挂载 ----------

    private static boolean isSqlite(File file) {
        if (file == null || !file.isFile() || file.length() < 100) {
            return false;
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] head = new byte[16];
            int n = in.read(head);
            return n == 16 && new String(head, StandardCharsets.US_ASCII)
                    .startsWith("SQLite format 3");
        } catch (Throwable t) {
            return false;
        }
    }

    private static String libraryVersionOf(File file) {
        SQLiteDatabase db = null;
        try {
            db = SQLiteDatabase.openDatabase(file.getAbsolutePath(),
                    null, SQLiteDatabase.OPEN_READONLY);
            try (Cursor cursor = db.rawQuery(
                    "SELECT value FROM schema_meta "
                            + "WHERE key='library_version'", null)) {
                if (cursor.moveToFirst()) {
                    String value = cursor.getString(0);
                    return value == null ? "" : value;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (db != null) db.close();
        }
        return "";
    }

    private static JSONObject activation() {
        return readJson(ledger("activation.json"));
    }

    private static void saveActivation(String version, String origin,
            String sourceName) {
        JSONObject record = new JSONObject();
        try {
            record.put("libraryVersion", version);
            record.put("origin", origin);
            record.put("onlineManaged", "online".equals(origin));
            record.put("sourceName", sourceName);
            record.put("activatedAt", System.currentTimeMillis());
        } catch (Throwable ignored) {
        }
        writeJson(ledger("activation.json"), record);
    }

    private static JSONArray mountedRows() {
        JSONObject book = readJson(ledger("mounted.json"));
        JSONArray rows = book.optJSONArray("mounted");
        return rows == null ? new JSONArray() : rows;
    }

    private static JSONObject dbStatus() throws Exception {
        File library = libraryFile();
        boolean usable = isSqlite(library);
        JSONObject status = new JSONObject();
        status.put("hasUsableLibrary", usable);
        status.put("effectivePath",
                usable ? library.getAbsolutePath() : "");
        status.put("sizeBytes", usable ? library.length() : 0);
        JSONObject record = activation();
        if (usable && record.optString("libraryVersion", "").isEmpty()) {
            String version = libraryVersionOf(library);
            if (!version.isEmpty()) {
                record.put("libraryVersion", version);
            }
        }
        status.put("activation", record);
        JSONArray mounted = new JSONArray();
        JSONArray rows = mountedRows();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            File file = new File(row.optString("path", ""));
            if (!isSqlite(file)) continue;
            JSONObject item = new JSONObject();
            item.put("path", file.getAbsolutePath());
            item.put("name", row.optString("name", file.getName()));
            item.put("sizeBytes", file.length());
            mounted.put(item);
        }
        status.put("mounted", mounted);
        return status;
    }

    private static Object mount(String path) throws Exception {
        File file = new File(path);
        if (!isSqlite(file)) {
            throw new Exception("挂载文件不是可用的数据库");
        }
        synchronized (LOCK) {
            JSONArray rows = mountedRows();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row != null && file.getAbsolutePath()
                        .equals(row.optString("path", ""))) {
                    return new JSONObject().put("changed", false);
                }
            }
            JSONObject row = new JSONObject();
            row.put("path", file.getAbsolutePath());
            row.put("name", file.getName());
            rows.put(row);
            writeJson(ledger("mounted.json"),
                    new JSONObject().put("mounted", rows));
        }
        Db.dropLibraryCache();
        return new JSONObject().put("changed", true);
    }

    private static Object unmount(String path) throws Exception {
        synchronized (LOCK) {
            JSONArray rows = mountedRows();
            JSONArray kept = new JSONArray();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row != null && !path.equals(row.optString("path", ""))) {
                    kept.put(row);
                }
            }
            writeJson(ledger("mounted.json"),
                    new JSONObject().put("mounted", kept));
        }
        Db.dropLibraryCache();
        return new JSONObject().put("changed", true);
    }

    // ---------- 导入（在线通用链 / 手动同一槽） ----------

    private static String httpText(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(url).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", Crawler.UA);
        try (InputStream in = new BufferedInputStream(
                conn.getInputStream())) {
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream();
            copy(in, out);
            if (conn.getResponseCode() != 200) {
                throw new Exception("HTTP " + conn.getResponseCode());
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    private static JSONObject onlineEntry() throws Exception {
        Exception last = null;
        for (String candidate : INDEX_CANDIDATES) {
            try {
                JSONObject index = new JSONObject(httpText(candidate));
                JSONArray plugins = index.optJSONArray("plugins");
                if (plugins == null) continue;
                for (int i = 0; i < plugins.length(); i++) {
                    JSONObject entry = plugins.optJSONObject(i);
                    if (entry != null && DB_PACKAGE_ID.equals(
                            entry.optString("pluginId", ""))) {
                        return entry;
                    }
                }
                throw new Exception("通用链索引里没有数据库条目");
            } catch (Exception e) {
                last = e;
            }
        }
        throw last == null ? new Exception("通用链索引读不到") : last;
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new BufferedInputStream(
                new FileInputStream(file))) {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) > 0) digest.update(buffer, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) {
            hex.append(String.format("%02x", b & 255));
        }
        return hex.toString();
    }

    private static void download(String url, File dest,
            long expectedSize) throws Exception {
        Exception last = null;
        for (String proxy : PROXIES) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(proxy + url)
                        .openConnection();
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(120000);
                conn.setRequestProperty("User-Agent", Crawler.UA);
                if (conn.getResponseCode() != 200) {
                    throw new Exception(
                            "HTTP " + conn.getResponseCode());
                }
                try (InputStream in = new BufferedInputStream(
                        conn.getInputStream());
                        OutputStream out = new BufferedOutputStream(
                                new FileOutputStream(dest))) {
                    copy(in, out);
                }
                if (expectedSize > 0 && dest.length() != expectedSize) {
                    throw new Exception("数据库包没下完整");
                }
                return;
            } catch (Exception e) {
                last = e;
                dest.delete();
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw last == null ? new Exception("下载失败") : last;
    }

    /** FXPK 包抽 data 载荷（actress_library_slim.db.gz）。 */
    private static void extractFxpkPayload(File pack, File payload)
            throws Exception {
        try (RandomAccessFile raf = new RandomAccessFile(pack, "r")) {
            byte[] magic = new byte[4];
            raf.readFully(magic);
            if (!"FXPK".equals(
                    new String(magic, StandardCharsets.US_ASCII))) {
                throw new Exception("数据库包格式不对");
            }
            raf.seek(6);
            int headerLength = raf.read() | (raf.read() << 8)
                    | (raf.read() << 16) | (raf.read() << 24);
            if (headerLength <= 0 || headerLength > 16 * 1024 * 1024) {
                throw new Exception("数据库包头无效");
            }
            byte[] header = new byte[headerLength];
            raf.readFully(header);
            JSONObject json = new JSONObject(
                    new String(header, StandardCharsets.UTF_8));
            JSONArray payloads = json.optJSONArray("payloads");
            long offset = -1;
            long length = 0;
            String expected = "";
            if (payloads != null) {
                for (int i = 0; i < payloads.length(); i++) {
                    JSONObject item = payloads.optJSONObject(i);
                    if (item != null && DB_PAYLOAD.equals(
                            item.optString("name", ""))) {
                        offset = item.optLong("offset", -1);
                        length = item.optLong("length", 0);
                        expected = item.optString("sha256", "");
                    }
                }
            }
            if (offset < 0 || length <= 0) {
                throw new Exception("数据库包里没有库文件");
            }
            raf.seek(offset);
            try (OutputStream out = new BufferedOutputStream(
                    new FileOutputStream(payload))) {
                byte[] buffer = new byte[65536];
                long left = length;
                while (left > 0) {
                    int n = raf.read(buffer, 0,
                            (int) Math.min(buffer.length, left));
                    if (n <= 0) throw new Exception("数据库包截断");
                    out.write(buffer, 0, n);
                    left -= n;
                }
            }
            if (!expected.isEmpty() && !expected.equals(sha256(payload))) {
                throw new Exception("数据库载荷校验没通过");
            }
        }
    }

    private static void gunzip(File gz, File dest) throws Exception {
        try (InputStream in = new BufferedInputStream(
                new GZIPInputStream(new FileInputStream(gz)));
                OutputStream out = new BufferedOutputStream(
                        new FileOutputStream(dest))) {
            copy(in, out);
        }
    }

    /** 验库后原子换入导入槽，失败不伤现库。 */
    private static String activate(File candidate, String origin,
            String sourceName) throws Exception {
        if (!isSqlite(candidate)) {
            throw new Exception("导入文件不是可用的数据库");
        }
        String version = libraryVersionOf(candidate);
        File library = libraryFile();
        File backup = new File(library.getParentFile(), "library.bak");
        Db.invalidateAll();
        Db.dropLibraryCache();
        if (library.exists()) {
            backup.delete();
            if (!library.renameTo(backup)) {
                throw new Exception("现库备份失败，未导入");
            }
        }
        if (!candidate.renameTo(library)) {
            try (InputStream in = new FileInputStream(candidate);
                    OutputStream out = new FileOutputStream(library)) {
                copy(in, out);
            }
            candidate.delete();
        }
        if (!isSqlite(library)) {
            library.delete();
            if (backup.exists()) backup.renameTo(library);
            throw new Exception("导入后库不可用，已恢复现库");
        }
        backup.delete();
        saveActivation(version, origin, sourceName);
        Db.invalidateAll();
        Db.dropLibraryCache();
        return version;
    }

    private static synchronized Object importOnline(boolean force)
            throws Exception {
        JSONObject entry = onlineEntry();
        String onlineVersion = entry.optString("version", "");
        JSONObject record = activation();
        String currentVersion =
                record.optString("libraryVersion", "");
        boolean hasLibrary = isSqlite(libraryFile());
        if (hasLibrary && currentVersion.isEmpty()) {
            currentVersion = libraryVersionOf(libraryFile());
        }
        if (!force && hasLibrary
                && !"online".equals(record.optString("origin", ""))
                && !currentVersion.contains("slim3")) {
            return new JSONObject()
                    .put("changed", false)
                    .put("message", "自导入库保留，自动更新不覆盖");
        }
        if (!force && hasLibrary && !onlineVersion.isEmpty()
                && onlineVersion.compareTo(currentVersion) <= 0) {
            return new JSONObject()
                    .put("changed", false)
                    .put("message", "已是在线最新版 " + currentVersion);
        }
        String url = entry.optString("url", "");
        if (!url.startsWith("http")) {
            url = new URL(new URL(INDEX_URL), url).toString();
        }
        File dir = storeDir();
        File pack = new File(dir, "actress_db.exe.part");
        File payload = new File(dir, DB_PAYLOAD + ".part");
        File candidate = new File(dir, "library.db.candidate");
        try {
            download(url, pack, entry.optLong("size", 0));
            String expected = entry.optString("sha256", "");
            if (!expected.isEmpty() && !expected.equals(sha256(pack))) {
                throw new Exception(
                        "下载内容校验没通过，现有数据库没变");
            }
            extractFxpkPayload(pack, payload);
            gunzip(payload, candidate);
            String version = activate(candidate, "online",
                    entry.optString("name", "在线数据库"));
            return new JSONObject()
                    .put("changed", true)
                    .put("version", version)
                    .put("message", "在线数据库已导入 "
                            + (version.isEmpty() ? onlineVersion
                                    : version));
        } finally {
            pack.delete();
            payload.delete();
            candidate.delete();
        }
    }

    private static synchronized Object importLocal(String path,
            String sourceName) throws Exception {
        File source = new File(path);
        if (!source.isFile()) throw new Exception("导入文件不存在");
        File dir = storeDir();
        File payload = new File(dir, "import_payload.part");
        File candidate = new File(dir, "library.db.candidate");
        try {
            byte[] head = new byte[4];
            try (InputStream in = new FileInputStream(source)) {
                int n = in.read(head);
                if (n < 4) throw new Exception("导入文件太小");
            }
            String magic = new String(head, StandardCharsets.US_ASCII);
            if ("FXPK".equals(magic)) {
                extractFxpkPayload(source, payload);
                gunzip(payload, candidate);
            } else if ((head[0] & 255) == 0x1f
                    && (head[1] & 255) == 0x8b) {
                gunzip(source, candidate);
            } else {
                try (InputStream in = new BufferedInputStream(
                        new FileInputStream(source));
                        OutputStream out = new BufferedOutputStream(
                                new FileOutputStream(candidate))) {
                    copy(in, out);
                }
            }
            String version = activate(candidate, "import",
                    sourceName.isEmpty() ? source.getName() : sourceName);
            return new JSONObject()
                    .put("changed", true)
                    .put("version", version)
                    .put("message", "数据库已导入"
                            + (version.isEmpty() ? "" : " " + version));
        } finally {
            payload.delete();
            candidate.delete();
        }
    }

    // ---------- 收藏 / 历史 / 本地计数（卸载保留） ----------

    private static JSONArray favRows() {
        JSONArray rows = readJson(ledger("favs.json"))
                .optJSONArray("favs");
        return rows == null ? new JSONArray() : rows;
    }

    private static Object favList() throws Exception {
        JSONArray rows = favRows();
        // 头像/作品数现查库补齐，查不到留空不编造。
        try {
            Db.Library lib = Db.library(false);
            if (lib.main != null) {
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row == null) continue;
                    Db.Actress actress = lib.main.actressByName(
                            row.optString("name", ""));
                    if (actress != null) {
                        row.put("avatarUrl", actress.avatar);
                        row.put("worksCount", actress.worksCount);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return rows;
    }

    private static Object favContains(String name) throws Exception {
        JSONArray rows = favRows();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && name.equals(row.optString("name", ""))) {
                return new JSONObject().put("faved", true);
            }
        }
        return new JSONObject().put("faved", false);
    }

    private static Object favToggle(String name) throws Exception {
        synchronized (LOCK) {
            JSONArray rows = favRows();
            JSONArray kept = new JSONArray();
            boolean existed = false;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                if (name.equals(row.optString("name", ""))) {
                    existed = true;
                } else {
                    kept.put(row);
                }
            }
            if (!existed) {
                JSONObject row = new JSONObject();
                row.put("name", name);
                row.put("avatarUrl", "");
                row.put("worksCount", 0);
                row.put("at", System.currentTimeMillis());
                kept.put(row);
            }
            writeJson(ledger("favs.json"),
                    new JSONObject().put("favs", kept));
            return new JSONObject().put("faved", !existed);
        }
    }

    // 作品收藏（详情页收藏钮，鸿蒙视界详情同款入口）：与女优
    // 收藏分账 work_favs.json，卸载保留、互不污染。
    private static JSONArray workFavRows() {
        JSONArray rows = readJson(ledger("work_favs.json"))
                .optJSONArray("favs");
        return rows == null ? new JSONArray() : rows;
    }

    private static Object workFavContains(String code)
            throws Exception {
        JSONArray rows = workFavRows();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && code.equalsIgnoreCase(
                    row.optString("code", ""))) {
                return new JSONObject().put("faved", true);
            }
        }
        return new JSONObject().put("faved", false);
    }

    private static Object workFavToggle(JSONObject args)
            throws Exception {
        String code = args.optString("code", "");
        synchronized (LOCK) {
            JSONArray rows = workFavRows();
            JSONArray kept = new JSONArray();
            boolean existed = false;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                if (code.equalsIgnoreCase(
                        row.optString("code", ""))) {
                    existed = true;
                } else {
                    kept.put(row);
                }
            }
            if (!existed) {
                JSONObject row = new JSONObject();
                row.put("code", code);
                row.put("vodId", args.optString("vodId", ""));
                row.put("dbPath", args.optString("dbPath", ""));
                row.put("title", args.optString("title", code));
                row.put("cover", args.optString("cover", ""));
                row.put("at", System.currentTimeMillis());
                // 新收藏排最前
                JSONArray next = new JSONArray();
                next.put(row);
                for (int i = 0; i < kept.length(); i++) {
                    next.put(kept.opt(i));
                }
                kept = next;
            }
            writeJson(ledger("work_favs.json"),
                    new JSONObject().put("favs", kept));
            return new JSONObject().put("faved", !existed);
        }
    }

    private static JSONArray historyRows() {
        JSONArray rows = readJson(ledger("history.json"))
                .optJSONArray("history");
        return rows == null ? new JSONArray() : rows;
    }

    private static Object historyList(int limit) {
        JSONArray rows = historyRows();
        JSONArray out = new JSONArray();
        for (int i = 0; i < rows.length() && i < limit; i++) {
            out.put(rows.opt(i));
        }
        return out;
    }

    private static Object historyGet(String id) throws Exception {
        JSONArray rows = historyRows();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && id.equals(row.optString("id", ""))) {
                return row;
            }
        }
        return new JSONObject().put("id", id).put("positionMs", 0);
    }

    private static Object historyRecord(JSONObject entry)
            throws Exception {
        if (entry == null) return new JSONObject().put("changed", false);
        synchronized (LOCK) {
            JSONArray rows = historyRows();
            JSONArray kept = new JSONArray();
            JSONObject row = new JSONObject(entry.toString());
            row.put("at", System.currentTimeMillis());
            if (!row.has("positionMs")) row.put("positionMs", 0);
            kept.put(row);
            for (int i = 0; i < rows.length() && kept.length() < 500;
                    i++) {
                JSONObject old = rows.optJSONObject(i);
                if (old != null && !row.optString("id", "")
                        .equals(old.optString("id", ""))) {
                    kept.put(old);
                }
            }
            writeJson(ledger("history.json"),
                    new JSONObject().put("history", kept));
        }
        return new JSONObject().put("changed", true);
    }

    private static Object countReport(JSONObject args) {
        synchronized (LOCK) {
            JSONObject book = readJson(ledger("counts.json"));
            JSONObject actresses = book.optJSONObject("actresses");
            if (actresses == null) actresses = new JSONObject();
            String kind = args.optString("kind", "browse");
            JSONArray list = args.optJSONArray("actresses");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject item = list.optJSONObject(i);
                    if (item == null) continue;
                    String name = item.optString("name", "");
                    if (name.isEmpty()) continue;
                    JSONObject row = actresses.optJSONObject(name);
                    if (row == null) row = new JSONObject();
                    try {
                        row.put("name", name);
                        row.put("avatarUrl",
                                item.optString("avatarUrl", ""));
                        String field = "play".equals(kind)
                                ? "plays" : "browses";
                        row.put(field, row.optLong(field, 0) + 1);
                        actresses.put(name, row);
                    } catch (Throwable ignored) {
                    }
                }
            }
            try {
                book.put("actresses", actresses);
            } catch (Throwable ignored) {
            }
            writeJson(ledger("counts.json"), book);
        }
        return new JSONObject();
    }

    private static Object countRank(int limit) throws Exception {
        JSONObject actresses = readJson(ledger("counts.json"))
                .optJSONObject("actresses");
        List<JSONObject> rows = new ArrayList<>();
        if (actresses != null) {
            java.util.Iterator<String> keys = actresses.keys();
            while (keys.hasNext()) {
                JSONObject row = actresses.optJSONObject(keys.next());
                if (row != null) rows.add(row);
            }
        }
        Collections.sort(rows, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                long scoreA = a.optLong("plays") * 2
                        + a.optLong("browses");
                long scoreB = b.optLong("plays") * 2
                        + b.optLong("browses");
                return Long.compare(scoreB, scoreA);
            }
        });
        JSONArray out = new JSONArray();
        for (int i = 0; i < rows.size() && i < limit; i++) {
            out.put(rows.get(i));
        }
        return new JSONObject().put("actresses", out);
    }
}
