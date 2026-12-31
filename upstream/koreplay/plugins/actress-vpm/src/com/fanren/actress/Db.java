package com.fanren.actress;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 演员库 DB 直读（只读开库，路径经 ActressHost db.status
 * 交接，共用 documents/actress/女优库.db 零迁移）。
 *
 * 两种结构都认：
 * - slim（现行 yk 线）：videos(vod_id,title,pic_url,category,
 *   tags,stills) / actresses(cate_id,name,avatar,sex,
 *   debut_year,measurements,height,birth) /
 *   video_actress / video_play_urls(vod_id,play_url,play_from)
 *   / video_tag / tags / actress_class / schema_meta，
 *   WITHOUT ROWID，最新序 vod_id DESC。
 * - full（完整库/自导入）：videos 带 m3u8_url/vod_play_url/
 *   vod_pubdate/type_name，video_category 等，最新序
 *   vod_pubdate DESC。
 *
 * 口径照 Dart 版 actress_library_db：作品列表/搜索/相关
 * 只回有播放链接的行；女优作品数只数有链接可见作品；
 * 搜索番号精确>前缀>包含。全部查询走索引分页
 * （LIMIT/OFFSET），封面异步由 PageHost.image 负责。
 */
final class Db {

    static final class Work {
        String vodId = "";
        String title = "";
        String pic = "";
        String category = "";
        String date = "";
        String actress = "";
        String tagsText = "";
        String stillsText = "";
        String source = ""; // 挂载库名，空=主库
        String dbPath = "";

        String code() {
            return vodId == null ? "" : vodId.toUpperCase();
        }

        List<String> tags() {
            return splitPipe(tagsText);
        }

        List<String> stills() {
            return splitPipe(stillsText);
        }
    }

    static final class Actress {
        String cateId = "";
        String name = "";
        String avatar = "";
        String sex = "";
        String debutYear = "";
        String measurements = "";
        String height = "";
        String birth = "";
        long worksCount;
        String className = "";
    }

    static final class Line {
        String label = "";
        String url = "";
        String from = "";
        final Map<String, String> headers = new LinkedHashMap<>();

        boolean isMagnet() {
            return url != null && url.startsWith("magnet:");
        }
    }

    static List<String> splitPipe(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String part : raw.split("\\|")) {
            String v = part.trim();
            if (!v.isEmpty() && !out.contains(v)) out.add(v);
        }
        return out;
    }

    static String escLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_");
    }

    /** 番号规范形：大写、渠道序号前缀剥离、单连字符。 */
    static String canonicalCode(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toUpperCase().replace('_', '-')
                .replace(' ', '-');
        s = s.replaceAll("-+", "-");
        java.util.regex.Matcher fc2 = java.util.regex.Pattern
                .compile("^FC2(?:-PPV)?-?(\\d{5,7})$").matcher(s);
        if (fc2.matches()) return "FC2-" + fc2.group(1);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(?:0\\d{2})?([A-Z]{2,8})-?(\\d{2,7})$")
                .matcher(s);
        if (m.matches()) return m.group(1) + "-" + m.group(2);
        return s;
    }

    static String codeKey(String raw) {
        return canonicalCode(raw).replace("-", "");
    }

    // ---------- 开库 ----------

    private static final Map<String, Db> CACHE = new HashMap<>();

    final String path;
    final String sourceName;
    private SQLiteDatabase db;
    private Set<String> tables;
    private Set<String> videoCols;
    private boolean slim;
    private boolean slimDetected;
    private long stamp;

    private Db(String path, String sourceName) {
        this.path = path;
        this.sourceName = sourceName == null ? "" : sourceName;
    }

    static synchronized Db open(String path, String sourceName) {
        if (path == null || path.isEmpty()) return null;
        File f = new File(path);
        if (!f.isFile() || f.length() == 0) return null;
        long stamp = f.length() * 31 + f.lastModified();
        Db cached = CACHE.get(path);
        if (cached != null && cached.stamp == stamp
                && cached.db != null && cached.db.isOpen()) {
            return cached;
        }
        if (cached != null) cached.closeQuietly();
        Db fresh = new Db(path, sourceName);
        fresh.stamp = stamp;
        try {
            fresh.db = SQLiteDatabase.openDatabase(path, null,
                    SQLiteDatabase.OPEN_READONLY
                            | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            fresh.db.execSQL("PRAGMA query_only=ON");
            try {
                fresh.db.execSQL("PRAGMA temp_store=MEMORY");
                fresh.db.execSQL("PRAGMA cache_size=-65536");
            } catch (Throwable ignored) {
            }
            fresh.tables();
            fresh.detectSlim();
            CACHE.put(path, fresh);
            return fresh;
        } catch (Throwable t) {
            fresh.closeQuietly();
            return null;
        }
    }

    static synchronized void invalidateAll() {
        for (Db d : CACHE.values()) d.closeQuietly();
        CACHE.clear();
    }

    private void closeQuietly() {
        try {
            if (db != null) db.close();
        } catch (Throwable ignored) {
        }
        db = null;
    }

    synchronized Set<String> tables() {
        if (tables != null) return tables;
        tables = new HashSet<>();
        try (Cursor c = db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type IN ('table','view')",
                null)) {
            while (c.moveToNext()) tables.add(c.getString(0));
        } catch (Throwable ignored) {
        }
        return tables;
    }

    synchronized Set<String> columns(String table) {
        Set<String> out = new HashSet<>();
        try (Cursor c = db.rawQuery(
                "PRAGMA table_info(" + table + ")", null)) {
            while (c.moveToNext()) out.add(c.getString(1));
        } catch (Throwable ignored) {
        }
        return out;
    }

    synchronized boolean isSlim() {
        detectSlim();
        return slim;
    }

    private void detectSlim() {
        if (slimDetected) return;
        slimDetected = true;
        try {
            if (tables().contains("schema_meta")) {
                String format = meta("format");
                if (format != null && !format.isEmpty()) {
                    slim = format.contains("slim");
                    return;
                }
            }
            if (tables().contains("video_category")) {
                slim = false;
                return;
            }
            Set<String> cols = videoCols();
            slim = cols.contains("category") && cols.contains("tags");
        } catch (Throwable t) {
            slim = false;
        }
    }

    private Set<String> videoCols() {
        if (videoCols == null) videoCols = columns("videos");
        return videoCols;
    }

    String meta(String key) {
        if (!tables().contains("schema_meta")) return "";
        try (Cursor c = db.rawQuery(
                "SELECT value FROM schema_meta WHERE key=?",
                new String[]{key})) {
            return c.moveToFirst() ? nz(c.getString(0)) : "";
        } catch (Throwable t) {
            return "";
        }
    }

    static String nz(String s) {
        return s == null ? "" : s;
    }

    // ---------- SQL 片段 ----------

    private String hasLinkSql() {
        List<String> parts = new ArrayList<>();
        if (tables().contains("video_play_urls")) {
            parts.add("EXISTS (SELECT 1 FROM video_play_urls pu "
                    + "WHERE pu.vod_id=v.vod_id AND TRIM(COALESCE(pu.play_url,''))<>'')");
        }
        if (!isSlim()) {
            Set<String> cols = videoCols();
            if (cols.contains("m3u8_url")) {
                parts.add("TRIM(COALESCE(v.m3u8_url,''))<>''");
            }
            if (cols.contains("vod_play_url")) {
                parts.add("TRIM(COALESCE(v.vod_play_url,''))<>''");
            }
        }
        if (parts.isEmpty()) return "1=0";
        return "(" + String.join(" OR ", parts) + ")";
    }

    private String latestOrder() {
        return isSlim() ? "v.vod_id DESC"
                : "v.vod_pubdate DESC, v.vod_id DESC";
    }

    private String itemColumns() {
        if (isSlim()) {
            return "v.vod_id, v.title, v.pic_url, v.category, "
                    + "v.tags, v.stills";
        }
        Set<String> cols = videoCols();
        return "v.vod_id, v.title, v.pic_url, "
                + (cols.contains("type_name") ? "v.type_name" : "''")
                + ", '', '', "
                + (cols.contains("vod_pubdate") ? "v.vod_pubdate" : "''");
    }

    private Work readWork(Cursor c) {
        Work w = new Work();
        w.vodId = nz(c.getString(0));
        w.title = nz(c.getString(1));
        w.pic = nz(c.getString(2));
        w.category = nz(c.getString(3));
        w.tagsText = nz(c.getString(4));
        w.stillsText = nz(c.getString(5));
        if (c.getColumnCount() > 6) w.date = nz(c.getString(6));
        if (c.getColumnCount() > 7) w.actress = nz(c.getString(7));
        w.source = sourceName;
        w.dbPath = path;
        if (w.title.isEmpty()) w.title = w.code();
        return w;
    }

    private String actressExpr() {
        if (tables().contains("video_actress")
                && tables().contains("actresses")) {
            return ", (SELECT a.name FROM video_actress va "
                    + "JOIN actresses a ON a.cate_id=va.cate_id "
                    + "WHERE va.vod_id=v.vod_id LIMIT 1)";
        }
        return ", ''";
    }

    synchronized List<Work> works(String where, String[] args,
            String orderBy, int limit, int offset,
            boolean onlyWithLink) {
        List<Work> out = new ArrayList<>();
        if (!tables().contains("videos")) return out;
        String w = "(" + where + ")"
                + (onlyWithLink ? " AND " + hasLinkSql() : "");
        String sql = "SELECT " + itemColumns() + actressExpr()
                + " FROM videos v WHERE " + w
                + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?";
        String[] all = new String[(args == null ? 0 : args.length) + 2];
        if (args != null) System.arraycopy(args, 0, all, 0, args.length);
        all[all.length - 2] = String.valueOf(limit);
        all[all.length - 1] = String.valueOf(offset);
        try (Cursor c = db.rawQuery(sql, all)) {
            while (c.moveToNext()) out.add(readWork(c));
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 首页作品流 / 最近更新本地段（最新序分页）。 */
    List<Work> latest(int limit, int offset) {
        return works("1=1", null, latestOrder(), limit, offset, true);
    }

    /** 随机推荐（首页推荐段轮换）：主键随机取样近似。 */
    synchronized List<Work> randomWorks(int limit, long seed) {
        // WITHOUT ROWID 无 rowid：用 vod_id 哈希序近似随机，
        // seed 变序（一天轮换两次由调用方给 seed）。
        return works("1=1", null,
                "((unicode(substr(v.vod_id,1,1))*131+"
                        + "unicode(substr(v.vod_id,2,1))*17+"
                        + Math.abs(seed % 9973) + ") % 10007), v.vod_id",
                limit, 0, true);
    }

    List<Work> byCategory(String category, int limit, int offset) {
        if (isSlim()) {
            return works("v.category=?", new String[]{category},
                    latestOrder(), limit, offset, true);
        }
        if (tables().contains("video_category")) {
            return works("EXISTS (SELECT 1 FROM video_category vc "
                            + "WHERE vc.vod_id=v.vod_id AND vc.main_category=?)",
                    new String[]{category}, latestOrder(), limit,
                    offset, true);
        }
        return works("v.type_name=?", new String[]{category},
                latestOrder(), limit, offset, true);
    }

    List<Work> byTag(String tag, int limit, int offset) {
        if (tables().contains("video_tag")) {
            return works("EXISTS (SELECT 1 FROM video_tag vt "
                            + "WHERE vt.vod_id=v.vod_id AND vt.tag_name=?)",
                    new String[]{tag}, latestOrder(), limit, offset,
                    true);
        }
        String e = escLike(tag);
        return works("(v.tags=? OR v.tags LIKE ? ESCAPE '\\' "
                        + "OR v.tags LIKE ? ESCAPE '\\' "
                        + "OR v.tags LIKE ? ESCAPE '\\')",
                new String[]{tag, e + "|%", "%|" + e, "%|" + e + "|%"},
                latestOrder(), limit, offset, true);
    }

    List<Work> byActressName(String name, int limit, int offset) {
        return works("EXISTS (SELECT 1 FROM video_actress va "
                        + "JOIN actresses a ON a.cate_id=va.cate_id "
                        + "WHERE va.vod_id=v.vod_id AND a.name=?)",
                new String[]{name}, latestOrder(), limit, offset, true);
    }

    /** 有码/无码拆分（女优详情）：category 含无码/骑兵破解归无码。 */
    List<Work> byActressNameKind(String name, boolean uncensored,
            int limit, int offset) {
        if (!isSlim()) return byActressName(name, limit, offset);
        String kind = uncensored
                ? "(v.category LIKE '%无码%' OR v.category LIKE '%骑兵%')"
                : "(v.category NOT LIKE '%无码%' AND v.category NOT LIKE '%骑兵%')";
        return works("EXISTS (SELECT 1 FROM video_actress va "
                        + "JOIN actresses a ON a.cate_id=va.cate_id "
                        + "WHERE va.vod_id=v.vod_id AND a.name=?) AND "
                        + kind,
                new String[]{name}, latestOrder(), limit, offset, true);
    }

    List<Work> byPrefix(String prefix, int limit, int offset) {
        return works("v.vod_id LIKE ? ESCAPE '\\'",
                new String[]{escLike(prefix.toLowerCase()) + "%"},
                latestOrder(), limit, offset, true);
    }

    /**
     * 搜索作品分阶段（照 Dart 全局搜索口径）：番号精确/前缀
     * 走主键索引先行，填不满才做包含全表扫兜底；
     * 排序番号精确>前缀>包含。
     */
    List<Work> searchWorks(String raw, int limit, int offset) {
        String q = raw == null ? "" : raw.trim();
        if (q.isEmpty()) return new ArrayList<>();
        if (offset == 0) {
            String code = q.toLowerCase();
            String canon = canonicalCode(q).toLowerCase();
            List<Work> staged = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (String candidate : new String[]{code, canon}) {
                if (candidate.isEmpty()) continue;
                Work exact = workById(candidate);
                if (exact != null && seen.add(exact.vodId)
                        && !linesOf(exact.vodId).isEmpty()) {
                    staged.add(exact);
                }
            }
            for (Work w : byPrefix(code, limit, 0)) {
                if (seen.add(w.vodId)) staged.add(w);
            }
            if (!canon.equals(code)) {
                for (Work w : byPrefix(canon, limit, 0)) {
                    if (seen.add(w.vodId)) staged.add(w);
                }
            }
            if (staged.size() >= limit) {
                return new ArrayList<>(staged.subList(0, limit));
            }
            if (!staged.isEmpty() && q.length() < 2) return staged;
            List<Work> contains = searchWorksContains(raw, limit, 0);
            for (Work w : contains) {
                if (seen.add(w.vodId)) staged.add(w);
                if (staged.size() >= limit) break;
            }
            return staged;
        }
        return searchWorksContains(raw, limit, offset);
    }

    private List<Work> searchWorksContains(String raw, int limit,
            int offset) {
        String q = raw == null ? "" : raw.trim();
        if (q.isEmpty()) return new ArrayList<>();
        String code = q.toLowerCase();
        String canon = canonicalCode(q).toLowerCase();
        boolean hasCanon = !canon.isEmpty() && !canon.equals(code);
        String contains = "%" + escLike(code) + "%";
        List<String> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(
                "(v.vod_id LIKE ? ESCAPE '\\'");
        args.add(contains);
        if (hasCanon) {
            where.append(" OR v.vod_id LIKE ? ESCAPE '\\'");
            args.add("%" + escLike(canon) + "%");
        }
        where.append(" OR v.title LIKE ? ESCAPE '\\')");
        args.add("%" + escLike(q) + "%");
        String order = "CASE WHEN v.vod_id=? THEN 0 ";
        args.add(code);
        if (hasCanon) {
            order += "WHEN v.vod_id=? THEN 0 ";
            args.add(canon);
        }
        order += "WHEN v.vod_id LIKE ? ESCAPE '\\' THEN 1 ELSE 2 END, "
                + latestOrder();
        args.add(escLike(code) + "%");
        return works(where.toString(),
                args.toArray(new String[0]), order, limit, offset, true);
    }

    synchronized Work workById(String vodId) {
        List<Work> rows = works("v.vod_id=?",
                new String[]{vodId.toLowerCase()}, "v.vod_id", 1, 0,
                false);
        if (!rows.isEmpty()) return rows.get(0);
        // 规范形再试（001hmnf-071 -> hmnf-071）
        String canon = canonicalCode(vodId).toLowerCase();
        if (!canon.equals(vodId.toLowerCase())) {
            rows = works("v.vod_id=?", new String[]{canon},
                    "v.vod_id", 1, 0, false);
            if (!rows.isEmpty()) return rows.get(0);
        }
        return null;
    }

    /** 作品全部线路（库内）：play_from 作线路名，磁力单列。 */
    synchronized List<Line> linesOf(String vodId) {
        List<Line> out = new ArrayList<>();
        String id = vodId.toLowerCase();
        if (tables().contains("video_play_urls")) {
            String order = isSlim() ? "play_from, play_url" : "rowid";
            try (Cursor c = db.rawQuery(
                    "SELECT play_url, play_from FROM video_play_urls "
                            + "WHERE vod_id=? ORDER BY " + order,
                    new String[]{id})) {
                Map<String, Integer> seen = new HashMap<>();
                while (c.moveToNext()) {
                    String url = nz(c.getString(0)).trim();
                    if (url.isEmpty()) continue;
                    Line line = new Line();
                    line.url = url;
                    line.from = nz(c.getString(1)).trim();
                    String base = line.from.isEmpty() ? "线路"
                            : line.from;
                    int n = seen.getOrDefault(base, 0) + 1;
                    seen.put(base, n);
                    line.label = n > 1 ? base + " " + n : base;
                    out.add(line);
                }
            } catch (Throwable ignored) {
            }
        }
        if (!isSlim()) {
            Set<String> cols = videoCols();
            List<String> sel = new ArrayList<>();
            if (cols.contains("m3u8_url")) sel.add("m3u8_url");
            if (cols.contains("vod_play_url")) sel.add("vod_play_url");
            if (cols.contains("vod_play_from")) sel.add("vod_play_from");
            if (!sel.isEmpty()) {
                try (Cursor c = db.rawQuery("SELECT "
                        + String.join(",", sel)
                        + " FROM videos WHERE vod_id=?",
                        new String[]{id})) {
                    if (c.moveToFirst()) {
                        for (int i = 0; i < sel.size(); i++) {
                            if (sel.get(i).equals("vod_play_from")) {
                                continue;
                            }
                            String raw = nz(c.getString(i));
                            for (String part : raw.split("[#$]")) {
                                String url = part.trim();
                                int dollar = url.lastIndexOf('$');
                                if (dollar >= 0) {
                                    url = url.substring(dollar + 1)
                                            .trim();
                                }
                                if (url.startsWith("http")
                                        || url.startsWith("magnet:")) {
                                    boolean dup = false;
                                    for (Line l : out) {
                                        if (l.url.equals(url)) {
                                            dup = true;
                                            break;
                                        }
                                    }
                                    if (!dup) {
                                        Line line = new Line();
                                        line.url = url;
                                        line.from = "库内";
                                        line.label = "库内线路";
                                        out.add(line);
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return out;
    }

    synchronized List<Actress> actressesOf(String vodId) {
        List<Actress> out = new ArrayList<>();
        if (!tables().contains("video_actress")) return out;
        try (Cursor c = db.rawQuery(
                "SELECT a.cate_id,a.name,a.avatar FROM video_actress va "
                        + "JOIN actresses a ON a.cate_id=va.cate_id "
                        + "WHERE va.vod_id=? ORDER BY a.name",
                new String[]{vodId.toLowerCase()})) {
            while (c.moveToNext()) {
                Actress a = new Actress();
                a.cateId = nz(c.getString(0));
                a.name = nz(c.getString(1));
                a.avatar = nz(c.getString(2));
                out.add(a);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    synchronized List<String> tagsOf(String vodId) {
        List<String> out = new ArrayList<>();
        if (tables().contains("video_tag")) {
            try (Cursor c = db.rawQuery(
                    "SELECT tag_name FROM video_tag WHERE vod_id=? "
                            + "ORDER BY tag_name LIMIT 40",
                    new String[]{vodId.toLowerCase()})) {
                while (c.moveToNext()) out.add(nz(c.getString(0)));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** 相关作品：同女优优先，其次同标签/同分类。 */
    List<Work> related(Work work, int limit) {
        List<Work> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        seen.add(work.vodId);
        for (Actress a : actressesOf(work.vodId)) {
            for (Work w : byActressName(a.name, limit, 0)) {
                if (seen.add(w.vodId)) out.add(w);
                if (out.size() >= limit) return out;
            }
        }
        List<String> tags = tagsOf(work.vodId);
        if (tags.isEmpty()) tags = work.tags();
        for (String tag : tags) {
            for (Work w : byTag(tag, limit, 0)) {
                if (seen.add(w.vodId)) out.add(w);
                if (out.size() >= limit) return out;
            }
            if (!out.isEmpty()) break;
        }
        if (out.isEmpty() && !work.category.isEmpty()) {
            for (Work w : byCategory(work.category, limit + 1, 0)) {
                if (seen.add(w.vodId)) out.add(w);
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    // ---------- 女优名单 ----------

    // 女优名册缓存：同名归一只显一张卡，作品数只数有链接
    // 可见作品。一次 GROUP BY 算全部计数挂开库上（库只读
    // 不变），翻页只切片，避免每页跑相关子查询（Dart 版同口径）。
    private List<Actress> rosterCache;
    private Map<String, Actress> rosterByName;

    synchronized List<Actress> roster() {
        if (rosterCache != null) return rosterCache;
        List<Actress> out = new ArrayList<>();
        rosterByName = new HashMap<>();
        if (!tables().contains("actresses")) {
            rosterCache = out;
            return out;
        }
        Set<String> cols = columns("actresses");
        String sql = "SELECT a.cate_id,a.name,MAX(a.avatar)"
                + (cols.contains("sex") ? ",MAX(a.sex)" : ",''")
                + (cols.contains("debut_year")
                        ? ",MAX(a.debut_year)" : ",''")
                + (cols.contains("measurements")
                        ? ",MAX(a.measurements)" : ",''")
                + (cols.contains("height") ? ",MAX(a.height)" : ",''")
                + (cols.contains("birth") ? ",MAX(a.birth)" : ",''")
                + (tables().contains("actress_class")
                        ? ",(SELECT class_name FROM actress_class ac "
                                + "WHERE ac.cate_id=a.cate_id LIMIT 1)"
                        : ",''")
                + " FROM actresses a "
                + "WHERE TRIM(COALESCE(a.name,''))<>'' GROUP BY a.name";
        try (Cursor c = db.rawQuery(sql, null)) {
            while (c.moveToNext()) {
                Actress a = new Actress();
                a.cateId = nz(c.getString(0));
                a.name = nz(c.getString(1));
                a.avatar = nz(c.getString(2));
                a.sex = nz(c.getString(3));
                a.debutYear = nz(c.getString(4));
                a.measurements = nz(c.getString(5));
                a.height = nz(c.getString(6));
                a.birth = nz(c.getString(7));
                a.className = nz(c.getString(8));
                out.add(a);
                rosterByName.put(a.name, a);
            }
        } catch (Throwable ignored) {
        }
        // 全部计数一次算：有链接可见作品按名去重计数。
        // JOIN 去重播放表比逐行 EXISTS 快数倍（yk154 实测
        // 13s->2.7s）；结果按库文件戳缓存进覆盖层，
        // 同一库第二次打开直接读缓存。
        if (tables().contains("video_actress")
                && tables().contains("video_play_urls")) {
            String cacheKey = "roster_counts_" + path.hashCode()
                    + "_" + stamp;
            boolean fromCache = false;
            try {
                String cached = Overlay.kvGet(cacheKey, "");
                if (!cached.isEmpty()) {
                    JSONObject counts = new JSONObject(cached);
                    java.util.Iterator<String> keys = counts.keys();
                    while (keys.hasNext()) {
                        String name = keys.next();
                        Actress a = rosterByName.get(name);
                        if (a != null) {
                            a.worksCount = counts.optLong(name, 0);
                        }
                    }
                    fromCache = true;
                }
            } catch (Throwable ignored) {
            }
            if (!fromCache) {
                String countSql = "SELECT a.name, "
                        + "COUNT(DISTINCT va.vod_id) FROM actresses a "
                        + "JOIN video_actress va "
                        + "ON va.cate_id=a.cate_id "
                        + "JOIN (SELECT DISTINCT vod_id "
                        + "FROM video_play_urls) pu "
                        + "ON pu.vod_id=va.vod_id GROUP BY a.name";
                JSONObject counts = new JSONObject();
                try (Cursor c = db.rawQuery(countSql, null)) {
                    while (c.moveToNext()) {
                        String name = nz(c.getString(0));
                        long count = c.getLong(1);
                        Actress a = rosterByName.get(name);
                        if (a != null) a.worksCount = count;
                        counts.put(name, count);
                    }
                    Overlay.kvPut(cacheKey, counts.toString());
                } catch (Throwable ignored) {
                }
            }
        }
        // 分类归属补齐（同名多 cate_id 时 class 取任一非空）。
        if (tables().contains("actress_class")) {
            try (Cursor c = db.rawQuery(
                    "SELECT a.name, ac.class_name FROM actress_class ac "
                            + "JOIN actresses a ON a.cate_id=ac.cate_id",
                    null)) {
                while (c.moveToNext()) {
                    Actress a = rosterByName.get(nz(c.getString(0)));
                    if (a != null && a.className.isEmpty()) {
                        a.className = nz(c.getString(1));
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        rosterCache = out;
        return out;
    }

    private boolean inClass(Actress a, String className) {
        return className == null || className.isEmpty()
                || className.equals(a.className);
    }

    /**
     * 女优名单分页：className 空=全部；order count=作品数
     * 降序 / name=名字序。走名册缓存切片。
     */
    List<Actress> actressList(String className, String order,
            int limit, int offset) {
        List<Actress> all = new ArrayList<>();
        for (Actress a : roster()) {
            if (inClass(a, className)) all.add(a);
        }
        if ("name".equals(order)) {
            all.sort((x, y) -> x.name.compareTo(y.name));
        } else {
            all.sort((x, y) -> {
                int c = Long.compare(y.worksCount, x.worksCount);
                return c != 0 ? c : x.name.compareTo(y.name);
            });
        }
        if (offset >= all.size()) return new ArrayList<>();
        return new ArrayList<>(all.subList(offset,
                Math.min(all.size(), offset + limit)));
    }

    List<Actress> searchActresses(String raw, int limit) {
        String q = raw == null ? "" : raw.trim();
        List<Actress> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        String ql = q.toLowerCase();
        for (Actress a : roster()) {
            if (a.name.toLowerCase().contains(ql)) out.add(a);
        }
        out.sort((x, y) -> {
            int rx = x.name.equals(q) ? 0
                    : x.name.toLowerCase().startsWith(ql) ? 1 : 2;
            int ry = y.name.equals(q) ? 0
                    : y.name.toLowerCase().startsWith(ql) ? 1 : 2;
            if (rx != ry) return Integer.compare(rx, ry);
            int c = Long.compare(y.worksCount, x.worksCount);
            return c != 0 ? c : x.name.compareTo(y.name);
        });
        return out.size() > limit
                ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    Actress actressByName(String name) {
        roster();
        return rosterByName == null ? null : rosterByName.get(name);
    }

    /** 动态分类页签：actress_class 分类 + 人数（男优恒置顶由调用方排）。 */
    synchronized List<String[]> actressClasses() {
        List<String[]> out = new ArrayList<>();
        if (!tables().contains("actress_class")) return out;
        try (Cursor c = db.rawQuery(
                "SELECT class_name, COUNT(DISTINCT cate_id) "
                        + "FROM actress_class GROUP BY class_name "
                        + "ORDER BY 2 DESC, class_name ASC", null)) {
            while (c.moveToNext()) {
                out.add(new String[]{nz(c.getString(0)),
                        String.valueOf(c.getLong(1))});
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    // ---------- 分类 / 标签 / 统计 ----------

    synchronized List<String[]> categories() {
        List<String[]> out = new ArrayList<>();
        String sql;
        if (isSlim()) {
            sql = "SELECT category, COUNT(*) FROM videos "
                    + "WHERE TRIM(COALESCE(category,''))<>'' "
                    + "GROUP BY category ORDER BY 2 DESC";
        } else if (tables().contains("video_category")) {
            sql = "SELECT main_category, COUNT(*) FROM video_category "
                    + "WHERE TRIM(COALESCE(main_category,''))<>'' "
                    + "GROUP BY main_category ORDER BY 2 DESC";
        } else {
            sql = "SELECT type_name, COUNT(*) FROM videos "
                    + "WHERE TRIM(COALESCE(type_name,''))<>'' "
                    + "GROUP BY type_name ORDER BY 2 DESC";
        }
        try (Cursor c = db.rawQuery(sql, null)) {
            while (c.moveToNext()) {
                out.add(new String[]{nz(c.getString(0)),
                        String.valueOf(c.getLong(1))});
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    synchronized List<String[]> topTags(int limit) {
        List<String[]> out = new ArrayList<>();
        if (!tables().contains("video_tag")) return out;
        try (Cursor c = db.rawQuery(
                "SELECT tag_name, COUNT(*) AS cnt FROM video_tag "
                        + "GROUP BY tag_name ORDER BY cnt DESC LIMIT ?",
                new String[]{String.valueOf(limit)})) {
            while (c.moveToNext()) {
                out.add(new String[]{nz(c.getString(0)),
                        String.valueOf(c.getLong(1))});
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    synchronized List<String[]> searchTags(String raw, int limit) {
        List<String[]> out = new ArrayList<>();
        if (!tables().contains("video_tag")) return out;
        try (Cursor c = db.rawQuery(
                "SELECT tag_name, COUNT(*) AS cnt FROM video_tag "
                        + "WHERE tag_name LIKE ? ESCAPE '\\' "
                        + "GROUP BY tag_name ORDER BY cnt DESC LIMIT ?",
                new String[]{"%" + escLike(raw.trim()) + "%",
                        String.valueOf(limit)})) {
            while (c.moveToNext()) {
                out.add(new String[]{nz(c.getString(0)),
                        String.valueOf(c.getLong(1))});
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    synchronized long count(String table) {
        if (!tables().contains(table)) return 0;
        try (Cursor c = db.rawQuery(
                "SELECT COUNT(*) FROM " + table, null)) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    synchronized long playableWorks() {
        if (!tables().contains("video_play_urls")) return 0;
        try (Cursor c = db.rawQuery(
                "SELECT COUNT(DISTINCT vod_id) FROM video_play_urls",
                null)) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 榜单本地兜底：作品数最多的女优 / 链接最多的作品。 */
    List<Actress> topActresses(int limit) {
        return actressList("", "count", limit, 0);
    }

    synchronized List<Work> topWorksByLines(int limit) {
        return works("1=1", null,
                "(SELECT COUNT(*) FROM video_play_urls pu "
                        + "WHERE pu.vod_id=v.vod_id) DESC, v.vod_id DESC",
                limit, 0, true);
    }

    // ---------- 挂载库 / 总流 ----------

    /** 主库 + 挂载库句柄集（挂载只读并入总流）。 */
    static final class Library {
        Db main;
        final List<Db> mounted = new ArrayList<>();
        JSONObject status;

        List<Db> all() {
            List<Db> out = new ArrayList<>();
            if (main != null) out.add(main);
            out.addAll(mounted);
            return out;
        }

        boolean hasMain() {
            return main != null;
        }

        /** 总流分页：主库与挂载库交错合并（最近更新混排口径）。 */
        List<Work> mergedLatest(int limit, int offset) {
            List<Db> dbs = all();
            if (dbs.size() <= 1) {
                return dbs.isEmpty() ? new ArrayList<>()
                        : dbs.get(0).latest(limit, offset);
            }
            // 每库取同页后轮转交错，非静态来源自动认、按来源轮转。
            List<List<Work>> pages = new ArrayList<>();
            for (Db d : dbs) pages.add(d.latest(limit, offset));
            List<Work> out = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            boolean more = true;
            for (int i = 0; more && out.size() < limit; i++) {
                more = false;
                for (List<Work> page : pages) {
                    if (i < page.size()) {
                        more = true;
                        Work w = page.get(i);
                        String key = w.dbPath + "|" + w.vodId;
                        if (seen.add(key)) out.add(w);
                        if (out.size() >= limit) break;
                    }
                }
            }
            return out;
        }

        Work findWork(String vodId, String dbPath) {
            if (dbPath != null && !dbPath.isEmpty()) {
                for (Db d : all()) {
                    if (d.path.equals(dbPath)) {
                        Work w = d.workById(vodId);
                        if (w != null) return w;
                    }
                }
            }
            for (Db d : all()) {
                Work w = d.workById(vodId);
                if (w != null) return w;
            }
            return null;
        }

        Db dbOf(Work w) {
            for (Db d : all()) {
                if (d.path.equals(w.dbPath)) return d;
            }
            return main;
        }
    }

    /** 经宿主桥拿 db.status 并开库（工作线程调用）。 */
    static Library loadLibrary() throws Exception {
        Object data = Host.callSync("db.status", null, 15000);
        JSONObject status = Host.obj(data);
        Library lib = new Library();
        lib.status = status;
        String effective = status.optString("effectivePath", "");
        if (!effective.isEmpty()) {
            lib.main = Db.open(effective, "");
        }
        JSONArray mounted = status.optJSONArray("mounted");
        if (mounted != null) {
            for (int i = 0; i < mounted.length(); i++) {
                JSONObject row = mounted.optJSONObject(i);
                if (row == null) continue;
                String path = row.optString("path", "");
                String name = row.optString("name", "");
                Db d = Db.open(path, name.isEmpty() ? "挂载库" : name);
                if (d != null) lib.mounted.add(d);
            }
        }
        return lib;
    }

    private static volatile Library cachedLibrary;
    private static volatile long cachedAtMs;

    static Library library(boolean force) throws Exception {
        long now = System.currentTimeMillis();
        if (!force && cachedLibrary != null
                && now - cachedAtMs < 30000) {
            return cachedLibrary;
        }
        Library lib = loadLibrary();
        cachedLibrary = lib;
        cachedAtMs = now;
        return lib;
    }

    static void dropLibraryCache() {
        cachedLibrary = null;
        cachedAtMs = 0;
    }
}
