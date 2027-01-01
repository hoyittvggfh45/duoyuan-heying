package com.fanren.actress;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 补全/补链爬虫（Java 等效重写，协议照 Dart 版现行口径）：
 *
 * 补链（按番号搜在线源取流，命中写 Overlay 覆盖层）：
 * - 123AV：/cn/search?q= → /v/{slug} → player embed /e/{id}
 *   → {origin}/stream?id= 取 media.stream
 * - PH：/video/search?search=（小写）→ view_video 页
 *   flashvars mediaDefinitions 取最高清 m3u8
 * - Jable：/search/{CODE}/ slug 相等才认 → 详情 hlsUrl
 * - 18AV：/zh/chinese_search/all/{q}/1.html → 详情 pid
 *   → /js/player/play.php 取流
 * - MissAV：missav123.nl 按番号直达/搜索 → 页内 m3u8
 * - 潮流 MJV：mjv015/011/008/006/005 域名轮换，模板同
 *   18AV（_content 详情 + play.php）
 * AV01 已被用户令移除补链，不接。AVDB/JavMenu/MemoJav
 * 是 py 蜘蛛复用源，宿主桥无 py 调用口，插件内不假装接
 * （报告缺口明示）。
 *
 * 字段补全/磁力补位：JavBus / JavLibrary / 1wk / JavDB
 * 网页 / DMM 搜索页，解析标题/日期/时长/导演/厂商/系列/
 * 女优/标签/剧照/磁力，只补空字段写 Overlay。
 * 磁力 P2P 与 115 留壳，经 ActressHost magnet/pan115 桥。
 *
 * 网络：优先 HostServices.request（宿主代发），失败回落
 * 插件自带 HttpURLConnection（https 源）。
 */
final class Crawler {

    private Crawler() {
    }

    static final String UA = "Mozilla/5.0 (Linux; Android 13; "
            + "HarmonyOS) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/120.0 Mobile Safari/537.36";

    static final class Found {
        String source = "";
        String label = "";
        String url = "";
        String pageUrl = "";
        String title = "";
        String cover = "";
        final Map<String, String> headers = new LinkedHashMap<>();
        final List<String> stills = new ArrayList<>();
        final JSONObject meta = new JSONObject();
    }

    static final class Result {
        final List<Found> lines = new ArrayList<>();
        final List<String> magnets = new ArrayList<>();
        final JSONObject meta = new JSONObject();
        final List<String> notes = new ArrayList<>();
    }

    interface LineSource {
        Found run() throws Exception;
    }

    interface MetaSource {
        void run(Result r) throws Exception;
    }

    // ---------- HTTP ----------

    static String fetch(String url, String referer) throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", UA);
        if (referer != null && !referer.isEmpty()) {
            headers.put("Referer", referer);
        }
        // 宿主代发优先
        try {
            if (Host.env != null && Host.env.host() != null) {
                String body = Host.env.host()
                        .request("GET", url, headers, null);
                if (body != null && !body.isEmpty()) return body;
            }
        } catch (Throwable ignored) {
        }
        HttpURLConnection conn = (HttpURLConnection)
                new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(25000);
        conn.setInstanceFollowRedirects(true);
        for (Map.Entry<String, String> e : headers.entrySet()) {
            conn.setRequestProperty(e.getKey(), e.getValue());
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream()
                : conn.getInputStream();
        if (in == null) throw new Exception("HTTP " + code);
        try (InputStream stream = in) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            int n;
            while ((n = stream.read(chunk)) >= 0) {
                buf.write(chunk, 0, n);
                if (buf.size() > 8 * 1024 * 1024) break;
            }
            String text = buf.toString("UTF-8");
            if (code >= 400 && text.isEmpty()) {
                throw new Exception("HTTP " + code);
            }
            return text;
        } finally {
            conn.disconnect();
        }
    }

    static boolean challenged(String html) {
        if (html == null || html.isEmpty()) return false;
        String lower = html.toLowerCase();
        return lower.contains("just a moment")
                || lower.contains("challenges.cloudflare.com")
                || lower.contains("cf-challenge")
                || lower.contains("attention required")
                || lower.contains("checking your browser");
    }

    static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Throwable t) {
            return s;
        }
    }

    static String unescape(String s) {
        if (s == null) return "";
        return s.replace("\\/", "/").replace("&amp;", "&")
                .replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&lt;", "<").replace("&gt;", ">");
    }

    static String stripTags(String s) {
        if (s == null) return "";
        return unescape(s.replaceAll("<[^>]+>", " "))
                .replaceAll("\\s+", " ").trim();
    }

    static String first(String regex, String text) {
        Matcher m = Pattern.compile(regex,
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL)
                .matcher(text == null ? "" : text);
        return m.find() ? m.group(1) : "";
    }

    static List<String> all(String regex, String text) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile(regex,
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL)
                .matcher(text == null ? "" : text);
        while (m.find()) {
            String v = m.group(1);
            if (v != null && !out.contains(v)) out.add(v);
        }
        return out;
    }

    static boolean codeMatches(String candidate, String code) {
        String a = Db.codeKey(candidate);
        String b = Db.codeKey(code);
        return !a.isEmpty() && a.equals(b);
    }

    // ---------- 补链总入口 ----------

    /**
     * 按番号全源补链：逐源查、命中即写覆盖层。
     * 返回各源状态说明（找到/未找到/失败原因），不编线路。
     */
    static Result fillLines(String code, boolean lazyToo) {
        Result result = new Result();
        String canon = Db.canonicalCode(code);
        Map<String, LineSource> sources = new LinkedHashMap<>();
        sources.put("123AV", () -> from123Av(canon));
        sources.put("PH", () -> fromPh(canon));
        sources.put("18AV", () -> from18Av(canon));
        sources.put("MissAV", () -> fromMissAv(canon));
        if (lazyToo) {
            sources.put("Jable", () -> fromJable(canon));
            sources.put("潮流MJV", () -> fromMjv(canon));
        }
        for (Map.Entry<String, LineSource> e : sources.entrySet()) {
            try {
                Found found = e.getValue().run();
                if (found == null || found.url.isEmpty()) {
                    result.notes.add(e.getKey() + "：未找到");
                    continue;
                }
                found.source = e.getKey();
                found.label = e.getKey() + " 补链";
                result.lines.add(found);
                JSONObject headers = new JSONObject();
                for (Map.Entry<String, String> h
                        : found.headers.entrySet()) {
                    headers.put(h.getKey(), h.getValue());
                }
                Overlay.putLine(canon, found.label, found.url,
                        headers);
                if (!found.title.isEmpty() || !found.cover.isEmpty()
                        || found.meta.length() > 0) {
                    JSONObject meta = new JSONObject(found.meta
                            .toString());
                    if (!found.title.isEmpty()) {
                        meta.put("title", found.title);
                    }
                    if (!found.cover.isEmpty()) {
                        meta.put("cover", found.cover);
                    }
                    if (!found.stills.isEmpty()) {
                        meta.put("stills",
                                new JSONArray(found.stills));
                    }
                    Overlay.putMeta(canon, meta);
                }
                result.notes.add(e.getKey() + "：已找到并保存");
            } catch (Throwable t) {
                result.notes.add(e.getKey() + "：查询失败（"
                        + shortMsg(t) + "）");
            }
        }
        return result;
    }

    static String shortMsg(Throwable t) {
        String msg = t.getMessage();
        if (msg == null || msg.isEmpty()) {
            msg = t.getClass().getSimpleName();
        }
        return msg.length() > 60 ? msg.substring(0, 60) : msg;
    }

    // ---------- 123AV ----------

    static Found from123Av(String code) throws Exception {
        String site = "https://123av.com";
        String search = fetch(site + "/cn/search?q=" + enc(code),
                site + "/");
        if (challenged(search)) throw new Exception("撞人机校验");
        String detail = "";
        for (String href : all("href=\"([^\"]*/v/[a-z0-9-]+[^\"]*)\"",
                search)) {
            String slug = first("/v/([a-z0-9-]+)", href);
            if (codeMatches(slug, code)) {
                detail = href.startsWith("http") ? href : site + href;
                break;
            }
        }
        if (detail.isEmpty()) return null;
        String html = fetch(detail, site + "/");
        String embed = first(
                "(https?:\\\\?/\\\\?/[a-z0-9.-]+\\\\?/e\\\\?/[A-Za-z0-9_-]+(?:\\?[^\"'\\s<>]*)?)",
                html).replace("\\", "");
        Found found = new Found();
        found.pageUrl = detail;
        found.title = stripTags(first("<h1[^>]*>(.*?)</h1>", html));
        found.cover = unescape(first("poster=([^\"&\\\\]+)", html));
        try {
            found.cover = java.net.URLDecoder.decode(found.cover,
                    "UTF-8");
        } catch (Throwable ignored) {
        }
        if (embed.isEmpty()) throw new Exception("详情页没取到播放器");
        Matcher m = Pattern.compile("^(https?://[^/]+)/e/([A-Za-z0-9_-]+)")
                .matcher(embed);
        if (!m.find()) {
            if (embed.contains(".m3u8") || embed.contains(".mp4")) {
                found.url = embed;
                found.headers.put("Referer", site + "/");
                found.headers.put("User-Agent", UA);
                return found;
            }
            throw new Exception("播放器地址不认");
        }
        String origin = m.group(1);
        String id = m.group(2);
        String qs = "";
        int qi = embed.indexOf('?');
        if (qi >= 0) qs = embed.substring(qi + 1);
        String api = origin + "/stream?"
                + (qs.isEmpty() ? "" : qs + "&") + "id=" + enc(id);
        String text = fetch(api, embed);
        String stream = "";
        try {
            JSONObject json = new JSONObject(text);
            JSONObject media = json.optJSONObject("media");
            if (media != null) stream = media.optString("stream", "");
            if (stream.isEmpty()) stream = json.optString("stream", "");
            if (stream.isEmpty()) stream = json.optString("file", "");
        } catch (Throwable ignored) {
        }
        if (stream.isEmpty()) {
            stream = unescape(first(
                    "\"(?:stream|file|url|src|hls)\"\\s*:\\s*\"(https?:[^\"]+)\"",
                    text));
        }
        if (stream.isEmpty()) {
            stream = first("(https?://[^\"'\\s]+\\.m3u8[^\"'\\s]*)",
                    text);
        }
        if (stream.isEmpty()) throw new Exception("取流接口没给地址");
        found.url = stream;
        found.headers.put("Referer", embed);
        found.headers.put("User-Agent", UA);
        return found;
    }

    // ---------- PH ----------

    static Found fromPh(String code) throws Exception {
        String site = "https://cn.pornhub.com";
        String search = fetch(site + "/video/search?search="
                + enc(code.toLowerCase()), site + "/");
        String titleTag = first("<title[^>]*>(.*?)</title>", search);
        if (titleTag.contains("没发现页面")
                || titleTag.contains("Page Not Found")) {
            return null;
        }
        if (challenged(search)) throw new Exception("撞人机校验");
        String detail = "";
        for (String href : all(
                "href=\"([^\"]*view_video\\.php\\?viewkey=[^\"]*)\"",
                search)) {
            // PH 无番号体系：只认链接周边标题含番号的卡
            int idx = search.indexOf(href);
            String around = search.substring(
                    Math.max(0, idx - 400),
                    Math.min(search.length(), idx + 800));
            String foundCode = extractCode(stripTags(around));
            if (foundCode != null && codeMatches(foundCode, code)) {
                detail = href.startsWith("http") ? href
                        : site + (href.startsWith("/") ? href
                                : "/" + href);
                break;
            }
        }
        if (detail.isEmpty()) return null;
        String html = fetch(detail, site + "/");
        String stream = extractPhStream(html);
        if (stream.isEmpty()) throw new Exception("详情页没取到播放地址");
        Found found = new Found();
        found.pageUrl = detail;
        found.url = stream;
        found.title = stripTags(first("<title[^>]*>(.*?)</title>", html));
        found.headers.put("Referer", site + "/");
        found.headers.put("User-Agent", UA);
        return found;
    }

    static String extractPhStream(String html) {
        String fv = first("var\\s+flashvars_\\d+\\s*=\\s*(\\{.*?\\});",
                html);
        String best = "";
        int bestQ = -1;
        if (!fv.isEmpty()) {
            try {
                JSONObject json = new JSONObject(fv);
                JSONArray defs = json.optJSONArray("mediaDefinitions");
                if (defs != null) {
                    for (int i = 0; i < defs.length(); i++) {
                        JSONObject row = defs.optJSONObject(i);
                        if (row == null) continue;
                        String url = unescape(
                                row.optString("videoUrl", ""));
                        if (url.isEmpty()) continue;
                        int q = row.optInt("quality", 0);
                        if (url.contains(".m3u8") && q >= bestQ) {
                            best = url;
                            bestQ = q;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (!best.isEmpty()) return best;
        return unescape(first(
                "\"videoUrl\"\\s*:\\s*\"(https?:[^\"]+\\.m3u8[^\"]*)\"",
                html));
    }

    static String extractCode(String text) {
        if (text == null) return null;
        Matcher fc2 = Pattern.compile("FC2(?:[- ]?PPV)?[- ]?\\d{5,7}",
                Pattern.CASE_INSENSITIVE).matcher(text);
        if (fc2.find()) return Db.canonicalCode(fc2.group());
        Matcher m = Pattern.compile("[A-Za-z]{2,8}[- ]\\d{2,7}(?![\\d])")
                .matcher(text);
        if (m.find()) return Db.canonicalCode(m.group());
        return null;
    }

    // ---------- Jable ----------

    static Found fromJable(String code) throws Exception {
        String site = "https://jable.tv";
        String search = fetch(site + "/search/"
                + code.toUpperCase() + "/", site + "/");
        if (challenged(search)) throw new Exception("撞人机校验");
        String detail = "";
        for (String href : all("href=\"([^\"]*/videos/[a-z0-9-]+/?)\"",
                search)) {
            String slug = first("/videos/([a-z0-9-]+)", href);
            if (slug.equalsIgnoreCase(code)) {
                detail = site + "/videos/" + slug.toLowerCase() + "/";
                break;
            }
        }
        if (detail.isEmpty()) return null;
        String html = fetch(detail, site + "/");
        String hls = unescape(first(
                "hlsUrl\\s*=\\s*['\"](https://[^'\"\\s<>]+\\.m3u8(?:\\?[^'\"\\s<>]*)?)['\"]",
                html));
        if (hls.isEmpty()) throw new Exception("详情页没取到 hlsUrl");
        Found found = new Found();
        found.pageUrl = detail;
        found.url = hls;
        found.title = stripTags(first("<title[^>]*>(.*?)</title>", html));
        found.cover = unescape(first(
                "property=\"og:image\"[^>]*content=\"([^\"]+)\"", html));
        found.headers.put("Referer", detail);
        found.headers.put("User-Agent", UA);
        return found;
    }

    // ---------- 18AV / MJV 模板 ----------

    static Found fromMjvTemplate(String site, String code)
            throws Exception {
        String search = fetch(site + "/zh/chinese_search/all/"
                + enc(code) + "/1.html", site + "/");
        if (challenged(search)) throw new Exception("撞人机校验");
        String detail = "";
        for (String href : all("href=\"([^\"]*_content/[^\"]+\\.html)\"",
                search)) {
            String slug = href.substring(href.lastIndexOf('/') + 1)
                    .replace(".html", "");
            if (codeMatches(slug, code)) {
                detail = href.startsWith("http") ? href
                        : site + (href.startsWith("/") ? href
                                : "/" + href);
                break;
            }
        }
        if (detail.isEmpty()) return null;
        String html = fetch(detail, site + "/");
        List<String> pids = all(
                "(?:pid|id)[\"'\\s:=]+([0-9]{4,})", html);
        if (pids.isEmpty()) {
            pids = all("play\\.php\\?[^\"']*id=([0-9]+)", html);
        }
        if (pids.isEmpty()) throw new Exception("详情页没取到 pid");
        Found found = new Found();
        found.pageUrl = detail;
        found.title = stripTags(first("<title[^>]*>(.*?)</title>", html));
        found.cover = unescape(first(
                "property=\"og:image\"[^>]*content=\"([^\"]+)\"", html));
        for (int res : new int[]{720, 1080, 480}) {
            String text = fetch(site
                    + "/js/player/play.php?numresolution=" + res
                    + "&lo=on&id=" + pids.get(0), detail);
            String stream = parsePlayPhp(text);
            if (!stream.isEmpty()) {
                found.url = stream;
                found.headers.put("Referer", detail);
                found.headers.put("User-Agent", UA);
                return found;
            }
        }
        throw new Exception("play.php 没给播放地址");
    }

    static String parsePlayPhp(String text) {
        if (text == null || text.isEmpty()) return "";
        String un = unescape(text);
        String m3u8 = first("(https?://[^\"'\\s<>]+\\.m3u8[^\"'\\s<>]*)",
                un);
        if (!m3u8.isEmpty()) return m3u8;
        return first("(https?://[^\"'\\s<>]+\\.mp4[^\"'\\s<>]*)", un);
    }

    static Found from18Av(String code) throws Exception {
        return fromMjvTemplate("https://www.18av.nl", code);
    }

    static final String[] MJV_DOMAINS = {
            "https://mjv015.com", "https://mjv011.com",
            "https://mjv008.com", "https://mjv006.com",
            "https://mjv005.com"};

    static Found fromMjv(String code) throws Exception {
        Exception last = null;
        for (String domain : MJV_DOMAINS) {
            try {
                Found found = fromMjvTemplate(domain, code);
                if (found != null) return found;
            } catch (Exception e) {
                last = e;
            }
        }
        if (last != null) throw last;
        return null;
    }

    // ---------- MissAV ----------

    static Found fromMissAv(String code) throws Exception {
        String site = "https://www.missav123.nl";
        String[] candidates = {
                site + "/" + code.toLowerCase(),
                site + "/cn/" + code.toLowerCase(),
                site + "/search/" + enc(code)};
        for (String url : candidates) {
            String html;
            try {
                html = fetch(url, site + "/");
            } catch (Throwable t) {
                continue;
            }
            if (challenged(html)) throw new Exception("撞人机校验");
            // 搜索页：找番号相等的详情链
            if (url.contains("/search/")) {
                String detail = "";
                for (String href : all(
                        "href=\"([^\"]*/[a-z]{2,8}-\\d{2,7}[^\"]*)\"",
                        html)) {
                    String slug = href.substring(
                            href.lastIndexOf('/') + 1);
                    if (codeMatches(slug, code)) {
                        detail = href.startsWith("http") ? href
                                : site + href;
                        break;
                    }
                }
                if (detail.isEmpty()) return null;
                html = fetch(detail, site + "/");
                url = detail;
            }
            String m3u8 = unescape(first(
                    "(https?://[^\"'\\s<>]+\\.m3u8[^\"'\\s<>]*)", html));
            if (m3u8.isEmpty()) continue;
            Found found = new Found();
            found.pageUrl = url;
            found.url = m3u8;
            found.title = stripTags(
                    first("<title[^>]*>(.*?)</title>", html));
            found.cover = unescape(first(
                    "property=\"og:image\"[^>]*content=\"([^\"]+)\"",
                    html));
            found.headers.put("Referer", url);
            found.headers.put("User-Agent", UA);
            return found;
        }
        return null;
    }

    // ---------- 字段补全 / 磁力补位 ----------

    /**
     * 字段补全：JavBus→JavLibrary→1wk→JavDB网页→DMM，
     * 只补空字段，磁力一并收集。结果写 Overlay 并返回。
     */
    static Result fillMeta(String code) {
        Result result = new Result();
        String canon = Db.canonicalCode(code);
        JSONObject existing = Overlay.metaOf(canon);
        Map<String, MetaSource> sources = new LinkedHashMap<>();
        sources.put("JavBus", r -> fromJavBus(canon, r));
        sources.put("JavLibrary", r -> fromJavLibrary(canon, r));
        sources.put("1wk", r -> fromOnewk(canon, r));
        sources.put("JavDB", r -> fromJavDbWeb(canon, r));
        sources.put("DMM", r -> fromDmm(canon, r));
        for (Map.Entry<String, MetaSource> e : sources.entrySet()) {
            try {
                int before = result.meta.length()
                        + result.magnets.size();
                e.getValue().run(result);
                int after = result.meta.length()
                        + result.magnets.size();
                result.notes.add(e.getKey() + (after > before
                        ? "：已补到资料" : "：没补到新资料"));
            } catch (Throwable t) {
                result.notes.add(e.getKey() + "：查询失败（"
                        + shortMsg(t) + "）");
            }
        }
        // 只补空：已有字段不覆盖
        JSONObject merged = new JSONObject();
        try {
            java.util.Iterator<String> keys = result.meta.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (existing.optString(k, "").isEmpty()) {
                    merged.put(k, result.meta.opt(k));
                }
            }
            if (!result.magnets.isEmpty()) {
                JSONArray arr = existing.optJSONArray("magnets");
                List<String> allMagnets = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        allMagnets.add(arr.optString(i));
                    }
                }
                for (String magnet : result.magnets) {
                    if (!allMagnets.contains(magnet)) {
                        allMagnets.add(magnet);
                    }
                }
                merged.put("magnets", new JSONArray(allMagnets));
            }
        } catch (Throwable ignored) {
        }
        if (merged.length() > 0) Overlay.putMeta(canon, merged);
        return result;
    }

    static void putIfEmpty(JSONObject meta, String key, String value) {
        try {
            if (value != null && !value.trim().isEmpty()
                    && meta.optString(key, "").isEmpty()) {
                meta.put(key, value.trim());
            }
        } catch (Throwable ignored) {
        }
    }

    static void collectMagnets(String html, Result result) {
        for (String magnet : all(
                "(magnet:\\?xt=urn:btih:[A-Za-z0-9]+[^\"'\\s<>]*)",
                unescape(html))) {
            if (!result.magnets.contains(magnet)) {
                result.magnets.add(magnet);
            }
        }
    }

    static void fromJavBus(String code, Result result)
            throws Exception {
        String site = "https://www.javbus.com";
        String html = fetch(site + "/" + code, site + "/");
        if (challenged(html)) throw new Exception("撞人机校验");
        putIfEmpty(result.meta, "title",
                stripTags(first("<h3>(.*?)</h3>", html)));
        putIfEmpty(result.meta, "cover", unescape(first(
                "class=\"bigImage\"[^>]*href=\"([^\"]+)\"", html)));
        putIfEmpty(result.meta, "description", stripTags(unescape(
                first("property=\"og:description\"[^>]*"
                        + "content=\"([^\"]+)\"", html))));
        putIfEmpty(result.meta, "date", first(
                "發行日期:</span>\\s*([0-9-]+)", html));
        putIfEmpty(result.meta, "duration", first(
                "長度:</span>\\s*([^<]+)", html));
        putIfEmpty(result.meta, "director", stripTags(first(
                "導演:</span>\\s*<a[^>]*>(.*?)</a>", html)));
        putIfEmpty(result.meta, "maker", stripTags(first(
                "製作商:</span>\\s*<a[^>]*>(.*?)</a>", html)));
        putIfEmpty(result.meta, "series", stripTags(first(
                "系列:</span>\\s*<a[^>]*>(.*?)</a>", html)));
        List<String> actresses = new ArrayList<>();
        for (String name : all(
                "href=\"[^\"]*/star/[^\"]*\"[^>]*>([^<]+)</a>", html)) {
            String n = stripTags(name);
            if (!n.isEmpty() && !actresses.contains(n)) {
                actresses.add(n);
            }
        }
        if (!actresses.isEmpty()) {
            putIfEmpty(result.meta, "actresses",
                    String.join("、", actresses));
        }
        List<String> tags = new ArrayList<>();
        for (String tag : all(
                "href=\"[^\"]*/genre/[^\"]*\"[^>]*>([^<]+)</a>", html)) {
            String t = stripTags(tag);
            if (!t.isEmpty() && !tags.contains(t)) tags.add(t);
        }
        if (!tags.isEmpty()) {
            putIfEmpty(result.meta, "tags", String.join("、", tags));
        }
        List<String> stills = all(
                "id=\"sample-waterfall\"[\\s\\S]*?href=\"([^\"]+\\.jpg)\"",
                html);
        if (stills.isEmpty()) {
            stills = all("class=\"sample-box\"[^>]*href=\"([^\"]+)\"",
                    html);
        }
        if (!stills.isEmpty()
                && result.meta.optJSONArray("stills") == null) {
            try {
                result.meta.put("stills", new JSONArray(stills));
            } catch (Throwable ignored) {
            }
        }
        collectMagnets(html, result);
        // JavBus 磁力表多为 AJAX 加载，页内有则收、无则不编
    }

    static void fromJavLibrary(String code, Result result)
            throws Exception {
        String[] bases = {"https://www.javlibrary.com",
                "https://www.g7k.com"};
        Exception last = null;
        for (String base : bases) {
            try {
                String html = fetch(base
                        + "/cn/vl_searchbyid.php?keyword=" + enc(code),
                        base + "/");
                if (challenged(html)) {
                    throw new Exception("撞人机校验");
                }
                // 搜索结果多条时认番号相等的详情链
                String detail = "";
                for (String href : all(
                        "href=\"([^\"]*\\?v=[^\"]+)\"", html)) {
                    int idx = html.indexOf(href);
                    String around = html.substring(
                            Math.max(0, idx - 200),
                            Math.min(html.length(), idx + 400));
                    if (around.toUpperCase().contains(code)) {
                        detail = href.startsWith("http") ? href
                                : base + "/cn/" + href.replace("./", "");
                        break;
                    }
                }
                if (!detail.isEmpty()) {
                    html = fetch(detail, base + "/");
                }
                putIfEmpty(result.meta, "title", stripTags(first(
                        "<title[^>]*>(.*?)</title>", html))
                        .replaceAll("\\s*-\\s*JavLibrary.*$", ""));
                putIfEmpty(result.meta, "date", first(
                        "發行日期[^0-9]*([0-9]{4}-[0-9]{2}-[0-9]{2})",
                        html));
                putIfEmpty(result.meta, "duration", first(
                        "長度[^0-9]*([0-9]+\\s*分鐘?)", html));
                putIfEmpty(result.meta, "maker", stripTags(first(
                        "製作商[^<]*<a[^>]*>(.*?)</a>", html)));
                putIfEmpty(result.meta, "cover", unescape(first(
                        "id=\"video_jacket_img\"[^>]*src=\"([^\"]+)\"",
                        html)));
                collectMagnets(html, result);
                return;
            } catch (Exception e) {
                last = e;
            }
        }
        if (last != null) throw last;
    }

    static void fromOnewk(String code, Result result)
            throws Exception {
        String base = "https://1wk.top";
        String home = decodeAtobBlocks(fetch(base + "/search.php",
                base + "/"));
        String tokenCode = first("name=\"code\"\\s+value=\"(\\d+)\"",
                home);
        String tokenHash = first(
                "name=\"hash\"\\s+value=\"([0-9a-fA-F]+)\"", home);
        String url = base + "/search.php?keyword=" + enc(code);
        if (!tokenCode.isEmpty() && !tokenHash.isEmpty()) {
            url += "&code=" + tokenCode + "&hash=" + tokenHash;
        }
        String search = decodeAtobBlocks(fetch(url, base + "/"));
        String detail = "";
        for (String href : all("href=\"([^\"]+)\"", search)) {
            int idx = search.indexOf(href);
            String around = search.substring(
                    Math.max(0, idx - 300),
                    Math.min(search.length(), idx + 600));
            String found = extractCode(stripTags(around));
            if (found != null && codeMatches(found, code)
                    && (href.contains("view") || href.contains("post")
                            || href.endsWith(".html"))) {
                detail = href.startsWith("http") ? href
                        : base + (href.startsWith("/") ? href
                                : "/" + href);
                break;
            }
        }
        if (detail.isEmpty()) return;
        String html = decodeAtobBlocks(fetch(detail, base + "/"));
        collectMagnets(html, result);
        // 磁力链 id 藏 base64
        for (String b64 : all("id=\"([A-Za-z0-9+/=]{40,})\"", html)) {
            try {
                String decoded = new String(android.util.Base64
                        .decode(b64, android.util.Base64.DEFAULT),
                        StandardCharsets.UTF_8);
                if (decoded.startsWith("magnet:")
                        && !result.magnets.contains(decoded)) {
                    result.magnets.add(decoded);
                }
            } catch (Throwable ignored) {
            }
        }
        putIfEmpty(result.meta, "title",
                stripTags(first("<title[^>]*>(.*?)</title>", html)));
    }

    static String decodeAtobBlocks(String html) {
        if (html == null) return "";
        StringBuilder out = new StringBuilder(html);
        for (String b64 : all("atob\\(\"([A-Za-z0-9+/=]+)\"\\)", html)) {
            try {
                out.append('\n').append(new String(
                        android.util.Base64.decode(b64,
                                android.util.Base64.DEFAULT),
                        StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
            }
        }
        return out.toString();
    }

    static void fromJavDbWeb(String code, Result result)
            throws Exception {
        String[] bases = {"https://javdb.com", "https://javdb580.com",
                "https://javdb.pw"};
        Exception last = null;
        for (String base : bases) {
            try {
                String html = fetch(base + "/search?q=" + enc(code)
                        + "&f=all", base + "/");
                if (challenged(html)) {
                    throw new Exception("撞人机校验/需登录");
                }
                String detail = "";
                for (String href : all(
                        "href=\"(/v/[A-Za-z0-9]+)\"", html)) {
                    int idx = html.indexOf(href);
                    String around = html.substring(
                            Math.max(0, idx - 200),
                            Math.min(html.length(), idx + 800));
                    String found = extractCode(stripTags(around));
                    if (found != null && codeMatches(found, code)) {
                        detail = base + href;
                        break;
                    }
                }
                if (detail.isEmpty()) return;
                html = fetch(detail, base + "/");
                putIfEmpty(result.meta, "title", stripTags(first(
                        "<h2[^>]*>(.*?)</h2>", html)));
                putIfEmpty(result.meta, "cover", unescape(first(
                        "property=\"og:image\"[^>]*content=\"([^\"]+)\"",
                        html)));
                putIfEmpty(result.meta, "date", first(
                        "日期[^0-9]*([0-9]{4}-[0-9]{2}-[0-9]{2})",
                        html));
                putIfEmpty(result.meta, "duration", first(
                        "時長[^0-9]*([0-9]+\\s*分鐘?)", html));
                putIfEmpty(result.meta, "maker", stripTags(first(
                        "片商[^<]*<a[^>]*>(.*?)</a>", html)));
                putIfEmpty(result.meta, "series", stripTags(first(
                        "系列[^<]*<a[^>]*>(.*?)</a>", html)));
                putIfEmpty(result.meta, "director", stripTags(first(
                        "導演[^<]*<a[^>]*>(.*?)</a>", html)));
                putIfEmpty(result.meta, "score", stripTags(first(
                        "(?:評分|评分)[^0-9]*([0-9]+(?:\\.[0-9]+)?"
                                + "(?:\\s*分)?[^<]{0,24})",
                        html)));
                putIfEmpty(result.meta, "description",
                        stripTags(unescape(first(
                                "property=\"og:description\"[^>]*"
                                        + "content=\"([^\"]+)\"",
                                html))));
                collectMagnets(html, result);
                return;
            } catch (Exception e) {
                last = e;
            }
        }
        if (last != null) throw last;
    }

    static void fromDmm(String code, Result result) throws Exception {
        // DMM 搜索页（番号去连字符小写），只补封面/标题/日期
        String keyword = code.replace("-", "").toLowerCase();
        String html = fetch("https://www.dmm.co.jp/search/=/searchstr="
                + enc(keyword) + "/", "https://www.dmm.co.jp/");
        if (challenged(html)) throw new Exception("撞人机校验");
        String cover = unescape(first(
                "(https://pics\\.dmm\\.co\\.jp/[^\"'\\s<>]+\\.jpg)",
                html));
        putIfEmpty(result.meta, "cover", cover);
    }

    /** 女优资料补全：JavBus star 搜索 + JavDB actors 搜索。 */
    static String fillActressProfile(String name) {
        List<String> notes = new ArrayList<>();
        try {
            String html = fetch("https://www.javbus.com/searchstar/"
                    + enc(name), "https://www.javbus.com/");
            String star = first("href=\"([^\"]*/star/[^\"]+)\"", html);
            if (!star.isEmpty()) {
                String page = fetch(star.startsWith("http") ? star
                        : "https://www.javbus.com" + star,
                        "https://www.javbus.com/");
                JSONObject meta = new JSONObject();
                putIfEmpty(meta, "birth", first(
                        "生日[^0-9]*([0-9]{4}-[0-9]{2}-[0-9]{2})", page));
                putIfEmpty(meta, "height", first(
                        "身高[^0-9]*([0-9]+\\s*cm)", page));
                putIfEmpty(meta, "measurements", first(
                        "三圍[^A-Z0-9]*([A-Z0-9\\-\\s]+)", page));
                putIfEmpty(meta, "avatar", unescape(first(
                        "class=\"avatar-box\"[\\s\\S]*?src=\"([^\"]+)\"",
                        page)));
                if (meta.length() > 0) {
                    Overlay.putMeta("actress:" + name, meta);
                    notes.add("JavBus 已补资料");
                } else {
                    notes.add("JavBus 没补到新资料");
                }
            } else {
                notes.add("JavBus 未找到该女优");
            }
        } catch (Throwable t) {
            notes.add("JavBus 查询失败（" + shortMsg(t) + "）");
        }
        return String.join("；", notes);
    }
}
