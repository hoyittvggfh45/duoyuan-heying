package com.fanren.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 四件数据源（供体鸿蒙视界在册源的行为移植，自有实现）：
 * 短剧=蓝果短剧 API、小说=aabook、漫画=拷贝漫画、听书=喜马拉雅。
 * 番茄/红果原生签名链（设备注册+Gorgon/Medusa）本批未移植，
 * 见报告缺口；此处不另开账号、不塞大资源。
 */
final class Sources {

    private Sources() {
    }

    static final class Detail {
        String id = "";
        String title = "";
        String cover = "";
        String synopsis = "";
        String remark = "";
        final List<String[]> chapters = new ArrayList<>();
        // 每集 [集名, 集id]
    }

    // ================= 短剧：蓝果 =================

    static final class Drama {
        static final String[][] CATS = {
                {"all", "全部"}, {"original", "蓝果原创"},
                {"live-action", "真人短剧"}, {"ai-drama", "AI短剧"},
                {"urban", "都市"}, {"xiaoyuan", "校园"},
                {"qihuan", "奇幻"}, {"zhichang", "职场"},
                {"gufeng", "古风"}, {"xianxia", "仙侠"},
                {"rural", "乡村"}, {"youth", "青春"},
                {"mystery", "悬疑"}, {"dananzhu", "大男主"},
                {"shunan", "熟男"},
        };
        private static final String[] HOSTS = {
                "https://languodrama.com",
                "https://thu.qdjplizvs.cc",
                "https://pku.qdjplizvs.cc",
                "https://pzqu.qdjplizvs.cc",
        };
        static volatile String host = HOSTS[0];

        static JSONObject api(String path) throws Exception {
            Exception last = null;
            List<String> order = new ArrayList<>();
            order.add(host);
            for (String h : HOSTS) {
                if (!h.equals(host)) order.add(h);
            }
            for (String h : order) {
                try {
                    JSONObject data = Net.fetchJson(h + path,
                            Net.headers("Accept",
                                    "application/json",
                                    "Referer", h + "/"));
                    JSONObject inner = data.optJSONObject("data");
                    if (inner != null) {
                        host = h;
                        return inner;
                    }
                    last = new Exception("站点返回空数据");
                } catch (Exception e) {
                    last = e;
                }
            }
            throw last == null ? new Exception("站点无法访问")
                    : last;
        }

        static List<Ui.Card> list(String cat, int page)
                throws Exception {
            String path = "all".equals(cat)
                    ? "/api/videos?page=" + page + "&size=24"
                    : "/api/videos/tag/" + Net.enc(cat)
                            + "?page=" + page
                            + "&size=24&sort=latest";
            return cards(api(path).optJSONArray("items"));
        }

        static List<Ui.Card> search(String key, int page)
                throws Exception {
            return cards(api("/api/search?q=" + Net.enc(key)
                    + "&page=" + page + "&size=24&type=video")
                    .optJSONArray("items"));
        }

        private static List<Ui.Card> cards(JSONArray items) {
            List<Ui.Card> out = new ArrayList<>();
            if (items == null) return out;
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null || it.optString("id").isEmpty()) {
                    continue;
                }
                Ui.Card card = new Ui.Card();
                card.id = it.optString("id");
                card.title = it.optString("title",
                        it.optString("name", card.id));
                card.cover = pic(it);
                int eps = it.optInt("episode_count",
                        it.optInt("total_episodes", 0));
                card.remark = eps > 0 ? "共" + eps + "集" : "";
                out.add(card);
            }
            return out;
        }

        static String pic(JSONObject it) {
            String pic = it.optString("cover_full",
                    it.optString("cover",
                            it.optString("wide_cover", "")));
            int hash = pic.indexOf('#');
            return hash >= 0 ? pic.substring(0, hash) : pic;
        }

        static Detail detail(String id) throws Exception {
            JSONObject d = api("/api/videos/" + Net.enc(id));
            Detail detail = new Detail();
            detail.id = d.optString("id", id);
            detail.title = d.optString("title", id);
            detail.cover = pic(d);
            detail.synopsis = d.optString("description", "");
            JSONArray eps = d.optJSONArray("episodes");
            if (eps != null) {
                for (int i = 0; i < eps.length(); i++) {
                    JSONObject ep = eps.optJSONObject(i);
                    int num = ep == null ? i + 1
                            : ep.optInt("ep_num", i + 1);
                    detail.chapters.add(new String[]{
                            "第" + num + "集",
                            String.valueOf(num)});
                }
            }
            if (detail.chapters.isEmpty()) {
                detail.chapters.add(new String[]{"第1集", "1"});
            }
            detail.remark = "共" + detail.chapters.size() + "集";
            return detail;
        }

        /** 取流：返回 [video_url, hevc_url]，空串表示无。 */
        static String[] playUrls(String id, String ep)
                throws Exception {
            JSONObject d = api("/api/videos/" + Net.enc(id)
                    + "/play?ep=" + Net.enc(ep)
                    + "&page_texts=0");
            return new String[]{d.optString("video_url", ""),
                    d.optString("video_url_hevc", "")};
        }
    }

    // ================= 小说：aabook =================

    static final class Novel {
        static final String[][] CATS = {
                {"xuanhuan", "玄幻"}, {"xianxia", "仙侠"},
                {"dushi", "都市"}, {"yanqing", "言情"},
                {"wuxia", "武侠"}, {"lishi", "历史"},
                {"chuanyue", "穿越"}, {"xiaoyuan", "校园"},
                {"jingsong", "惊悚"}, {"wangyou", "网游"},
                {"yineng", "异能"}, {"guanchang", "官场"},
                {"gudian", "古典"}, {"xiangtu", "乡土"},
                {"nvzun", "女尊"}, {"tongren", "同人"},
                {"danmei", "耽美"}, {"danpian", "单篇"},
        };
        private static final String BASE = "https://aabook.net";
        private static final String MOBILE = BASE + "/m/";
        private static final Pattern BOOK =
                Pattern.compile("href=\"book-(\\d+)\\.html\"");
        private static final Pattern NAME = Pattern.compile(
                "<a class=\"name\" href=\"book-\\d+\\.html\">"
                        + "([^<]+)</a>");
        private static final Pattern CHAPTER_NAME =
                Pattern.compile("class=\"chapter\">([^<]+)</a>");
        private static final Pattern LINK = Pattern.compile(
                "href=\"(read-(\\d+)\\.html)\"[^>]*>([^<]+)</a>");
        private static final Pattern TOKEN = Pattern.compile(
                "_getcontent\\.php\\?id=\"\\+chapid\\+\"&v="
                        + "([A-Za-z0-9_\\-]+)");
        private static final Pattern PARA =
                Pattern.compile("(?s)<p>(.*?)</p>");
        private static final Pattern TITLE =
                Pattern.compile("<title>([^<]*)</title>");
        private static final Pattern H2 =
                Pattern.compile("<h2>([^<]+)</h2>");
        private static final Pattern AUTHOR =
                Pattern.compile("作者：([^<\\s]+)");

        static String clean(String raw) {
            return raw.replaceAll("<[^>]+>", "")
                    .replace("&nbsp;", " ")
                    .replace("&amp;", "&")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replace("&quot;", "\"")
                    .trim();
        }

        static List<Ui.Card> list(String cat, int page)
                throws Exception {
            String html = Net.fetchText(MOBILE
                    + "category.html?pageNum=" + page
                    + "&pageSize=30&catId=" + Net.enc(cat)
                    + "&size=-1&isFinish=-1&updT=-1&orderBy=-1",
                    null);
            List<Ui.Card> out = new ArrayList<>();
            for (String block : html.split("<li class=\"column-2")) {
                Matcher bid = BOOK.matcher(block);
                Matcher name = NAME.matcher(block);
                if (!bid.find() || !name.find()) continue;
                Ui.Card card = new Ui.Card();
                card.id = bid.group(1);
                card.title = name.group(1).trim();
                card.cover = BASE + "/img-" + card.id + ".jpg";
                Matcher chapter = CHAPTER_NAME.matcher(block);
                card.remark = chapter.find()
                        ? chapter.group(1).trim() : "";
                out.add(card);
            }
            return out;
        }

        static List<Ui.Card> search(String key) throws Exception {
            String html = Net.fetchText(MOBILE
                    + "search.html?page=1&searchword="
                    + Net.enc(key) + "&ob=0", null);
            List<Ui.Card> out = new ArrayList<>();
            Pattern mid = Pattern.compile(
                    "href=\"book-(\\d+)\\.html\" class=\"name\"");
            Pattern sname = Pattern.compile(
                    "class=\"name\"[^>]*>([^<]+)</a>");
            for (String block : html.split("<li>")) {
                Matcher bid = mid.matcher(block);
                Matcher name = sname.matcher(block);
                if (!bid.find() || !name.find()) continue;
                Ui.Card card = new Ui.Card();
                card.id = bid.group(1);
                card.title = clean(name.group(1));
                card.cover = BASE + "/img-" + card.id + ".jpg";
                out.add(card);
            }
            return out;
        }

        static Detail detail(String id) throws Exception {
            String book = Net.fetchText(
                    MOBILE + "book-" + id + ".html", null);
            if (book.isEmpty()) {
                throw new Exception("小说详情未返回");
            }
            Detail detail = new Detail();
            detail.id = id;
            Matcher title = H2.matcher(book);
            detail.title = title.find() ? title.group(1).trim()
                    : id;
            Matcher author = AUTHOR.matcher(book);
            detail.remark = author.find()
                    ? "作者：" + author.group(1) : "";
            detail.cover = BASE + "/img-" + id + ".jpg";
            java.util.Set<String> seen =
                    new java.util.HashSet<>();
            for (int p = 1; p <= 40; p++) {
                String page = Net.fetchText(MOBILE
                        + "chapter.php?p=" + p + "&id=" + id
                        + "&ob=asc", null);
                int fresh = 0;
                Matcher links = LINK.matcher(page);
                while (links.find()) {
                    String rid = links.group(2);
                    if (!seen.add(rid)) continue;
                    fresh++;
                    detail.chapters.add(new String[]{
                            links.group(3).trim(), rid});
                }
                if (fresh == 0) break;
            }
            return detail;
        }

        /** 章节正文：返回 [章名, 正文]。 */
        static String[] chapterText(String rid) throws Exception {
            String readUrl = MOBILE + "read-" + rid + ".html";
            for (int attempt = 0; attempt < 2; attempt++) {
                String page = Net.fetchText(readUrl, null);
                Matcher token = TOKEN.matcher(page);
                if (!token.find()) break;
                String gc = Net.fetchText(BASE
                        + "/_getcontent.php?id=" + rid
                        + "&v=" + token.group(1),
                        Net.headers("Referer", readUrl,
                                "X-Requested-With",
                                "XMLHttpRequest"));
                // 实测正文已不带 aabook_readfile 标记
                // （2027-01-01 真链 105 段），以段落为准
                List<String> lines = new ArrayList<>();
                Matcher paras = PARA.matcher(gc);
                while (paras.find()) {
                    String line = clean(paras.group(1));
                    if (!line.isEmpty()) lines.add(line);
                }
                String name = "";
                Matcher title = TITLE.matcher(page);
                if (title.find()) {
                    name = title.group(1).trim();
                    int cut = name.indexOf("在线全文阅读");
                    if (cut > 0) {
                        name = name.substring(0, cut).trim();
                    }
                }
                if (!lines.isEmpty()) {
                    return new String[]{name,
                            String.join("\n\n", lines)};
                }
            }
            throw new Exception("该章没有正文，换一章试试");
        }
    }

    // ================= 漫画：拷贝漫画 =================

    static final class Comic {
        static final String[][] CATS = {
                {"newest", "最新更新"}, {"hot", "热门漫画"},
                {"all", "全部漫画"}, {"top_japan", "日漫"},
                {"top_korea", "韩漫"}, {"top_west", "美漫"},
                {"top_finish", "已完结"},
                {"theme_aiqing", "爱情"},
                {"theme_maoxian", "冒险"},
                {"theme_qihuan", "奇幻"},
                {"theme_xiaoyuan", "校园"},
                {"theme_kehuan", "科幻"},
                {"theme_gedou", "格斗"},
                {"theme_xuanyi", "悬疑"},
                {"theme_zhichang", "职场"},
        };
        private static final String[] HOSTS = {
                "https://api.copy4000.com",
                "https://api.copy5000.com",
                "https://api.copy3000.com",
        };
        static final String WWW = "https://www.copy3000.com";
        private static volatile String host = HOSTS[0];
        private static final int PAGE_SIZE = 21;

        private static Map<String, String> apiHeaders() {
            return Net.headers(
                    "User-Agent", "CopyManga_Neo com.copymanga.app",
                    "Accept", "application/json",
                    "Accept-Language", "zh-CN,zh;q=0.9",
                    "version", "2026.10.16",
                    "platform", "1", "region", "1", "webp", "1",
                    "Origin", WWW,
                    "X-Requested-With",
                    "com.rchdliang.copymanga_neo");
        }

        static JSONObject api(String path) throws Exception {
            Exception last = null;
            List<String> order = new ArrayList<>();
            order.add(host);
            for (String h : HOSTS) {
                if (!h.equals(host)) order.add(h);
            }
            for (String h : order) {
                try {
                    JSONObject data = Net.fetchJson(h + path,
                            apiHeaders());
                    if (data.optInt("code") == 200
                            && data.optJSONObject("results")
                                    != null) {
                        host = h;
                        return data.optJSONObject("results");
                    }
                    last = new Exception("漫画站返回 "
                            + data.optString("message",
                                    String.valueOf(
                                            data.optInt("code"))));
                } catch (Exception e) {
                    last = e;
                }
            }
            throw last == null ? new Exception("漫画站无法访问")
                    : last;
        }

        private static List<Ui.Card> cards(JSONArray rows) {
            List<Ui.Card> out = new ArrayList<>();
            java.util.Set<String> seen =
                    new java.util.HashSet<>();
            if (rows == null) return out;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                JSONObject comic = row.optJSONObject("comic");
                if (comic == null) comic = row;
                String slug = comic.optString("path_word", "");
                String name = comic.optString("name", "");
                if (slug.isEmpty() || name.isEmpty()
                        || !seen.add(slug)) {
                    continue;
                }
                Ui.Card card = new Ui.Card();
                card.id = slug;
                card.title = name;
                card.cover = comic.optString("cover", "");
                card.remark = comic.optString(
                        "datetime_updated", "");
                out.add(card);
            }
            return out;
        }

        static List<Ui.Card> list(String cat, int page)
                throws Exception {
            int offset = (page - 1) * PAGE_SIZE;
            JSONObject results;
            if ("newest".equals(cat)) {
                results = api("/api/v3/update/newest?limit="
                        + PAGE_SIZE + "&offset=" + offset);
            } else {
                StringBuilder qs = new StringBuilder(
                        "/api/v3/comics?limit=" + PAGE_SIZE
                                + "&offset=" + offset
                                + "&ordering="
                                + ("hot".equals(cat)
                                        ? "-popular"
                                        : "-datetime_updated"));
                if (cat.startsWith("theme_")) {
                    qs.append("&theme=")
                            .append(Net.enc(cat.substring(6)));
                } else if (cat.startsWith("top_")) {
                    qs.append("&top=")
                            .append(Net.enc(cat.substring(4)));
                }
                results = api(qs.toString());
            }
            return cards(results.optJSONArray("list"));
        }

        static List<Ui.Card> search(String key, int page)
                throws Exception {
            JSONObject results = api("/api/v3/search/comic?limit="
                    + PAGE_SIZE + "&offset="
                    + (page - 1) * PAGE_SIZE
                    + "&q_type=&q=" + Net.enc(key));
            return cards(results.optJSONArray("list"));
        }

        static Detail detail(String slug) throws Exception {
            JSONObject results = api("/api/v3/comic2/"
                    + Net.enc(slug) + "?platform=1");
            JSONObject comic = results.optJSONObject("comic");
            Detail detail = new Detail();
            detail.id = slug;
            detail.title = comic == null ? slug
                    : comic.optString("name", slug);
            detail.cover = comic == null ? ""
                    : comic.optString("cover", "");
            detail.synopsis = comic == null ? ""
                    : comic.optString("brief", "");
            JSONObject groups = results.optJSONObject("groups");
            if (groups != null) {
                java.util.Iterator<String> keys = groups.keys();
                while (keys.hasNext()) {
                    String gkey = keys.next();
                    JSONObject group = groups.optJSONObject(gkey);
                    if (group == null) continue;
                    String gpath = group.optString("path_word",
                            gkey);
                    int offset = 0;
                    while (offset < 2000) {
                        JSONObject page = api("/api/v3/comic/"
                                + Net.enc(slug) + "/group/"
                                + Net.enc(gpath)
                                + "/chapters?limit=100&offset="
                                + offset);
                        JSONArray rows =
                                page.optJSONArray("list");
                        if (rows == null || rows.length() == 0) {
                            break;
                        }
                        for (int i = 0; i < rows.length(); i++) {
                            JSONObject ch =
                                    rows.optJSONObject(i);
                            if (ch == null) continue;
                            String uuid =
                                    ch.optString("uuid", "");
                            String name =
                                    ch.optString("name", "");
                            if (!uuid.isEmpty()
                                    && !name.isEmpty()) {
                                detail.chapters.add(
                                        new String[]{name, uuid});
                            }
                        }
                        offset += rows.length();
                        if (offset >= page.optInt("total", 0)) {
                            break;
                        }
                    }
                    if (!detail.chapters.isEmpty()) break;
                }
            }
            detail.remark = "共" + detail.chapters.size() + "话";
            return detail;
        }

        /** 一话图片地址（已按 words 顺序还原）。 */
        static List<String> chapterImages(String slug,
                String uuid) throws Exception {
            JSONObject results = api("/api/v3/comic/"
                    + Net.enc(slug) + "/chapter2/"
                    + Net.enc(uuid) + "?platform=1");
            JSONObject chapter = results.optJSONObject("chapter");
            JSONArray contents = chapter == null ? null
                    : chapter.optJSONArray("contents");
            List<String> urls = new ArrayList<>();
            if (contents != null) {
                for (int i = 0; i < contents.length(); i++) {
                    JSONObject item = contents.optJSONObject(i);
                    String url = item == null
                            ? contents.optString(i, "")
                            : item.optString("url", "");
                    if (!url.isEmpty()) urls.add(url);
                }
            }
            JSONArray words = chapter == null ? null
                    : chapter.optJSONArray("words");
            if (words != null && words.length() == urls.size()) {
                try {
                    List<String> ordered = new ArrayList<>();
                    for (int i = 0; i < words.length(); i++) {
                        ordered.add(urls.get(words.optInt(i)));
                    }
                    urls = ordered;
                } catch (Throwable ignored) {
                }
            }
            if (urls.isEmpty()) {
                throw new Exception("该话没有图片，换一话试试");
            }
            return urls;
        }
    }

    // ================= 听书：喜马拉雅 =================
    // 听友接口本机实测 404（2027-01-01），改用供体在册的
    // 喜马拉雅（主流有声、非成人）：分类专辑/搜索/曲目/
    // playUrl64 等音源字段，VIP 集无音源时明示换集。

    static final class Audio {
        static final String[][] CATS = {
                {"3", "有声书"}, {"12", "相声评书"},
                {"15", "广播剧"}, {"9", "历史"},
                {"4", "娱乐"}, {"6", "儿童"},
                {"8", "商业财经"}, {"13", "个人成长"},
                {"5", "外语"}, {"2", "音乐"},
        };
        private static final String HOST =
                "https://www.ximalaya.com";
        private static final String MOBILE =
                "https://mobile.ximalaya.com";
        private static final String DESKTOP_UA =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"
                        + " AppleWebKit/537.36 (KHTML, like Gecko)"
                        + " Chrome/120.0.0.0 Safari/537.36";
        private static final String MOBILE_UA =
                "Mozilla/5.0 (Linux; Android 12)"
                        + " AppleWebKit/537.36 (KHTML, like Gecko)"
                        + " Chrome/120.0.0.0 Mobile Safari/537.36";
        private static final int PER_PAGE = 200;
        /** 专辑曲目音源缓存：albumId -> 每集 url（可空串）。 */
        private static final java.util.Map<String,
                List<String>> URL_CACHE =
                new java.util.HashMap<>();

        private static Map<String, String> webHeaders() {
            return Net.headers("User-Agent", DESKTOP_UA,
                    "Referer", HOST + "/");
        }

        private static Map<String, String> mobileHeaders() {
            return Net.headers("User-Agent", MOBILE_UA,
                    "Referer", HOST + "/");
        }

        private static String fixImg(String path) {
            if (path == null || path.isEmpty()) return "";
            if (path.startsWith("http://")) {
                return "https://" + path.substring(7);
            }
            if (path.startsWith("//")) return "https:" + path;
            if (path.startsWith("http")) return path;
            return "https://imagev2.xmcdn.com/"
                    + path.replaceFirst("^/+", "");
        }

        static List<Ui.Card> list(String cat, int page)
                throws Exception {
            JSONObject resp = Net.fetchJson(HOST
                    + "/revision/category/v2/albums?categoryId="
                    + Net.enc(cat) + "&pageNum=" + page
                    + "&pageSize=30&sort=0", webHeaders());
            JSONObject data = resp.optJSONObject("data");
            JSONArray albums = data == null ? null
                    : data.optJSONArray("albums");
            List<Ui.Card> out = new ArrayList<>();
            if (albums == null) return out;
            for (int i = 0; i < albums.length(); i++) {
                JSONObject a = albums.optJSONObject(i);
                if (a == null) continue;
                Ui.Card card = new Ui.Card();
                card.id = a.optString("albumId", "");
                card.title = a.optString("albumTitle", card.id);
                card.cover = fixImg(a.optString("coverPath",
                        a.optString("albumCoverPath", "")));
                int count = a.optInt("trackCount", 0);
                card.remark = count > 0 ? count + "集" : "";
                if (!card.id.isEmpty()) out.add(card);
            }
            return out;
        }

        static List<Ui.Card> search(String key)
                throws Exception {
            JSONObject resp = Net.fetchJson(HOST
                    + "/revision/search/seo?core=album&kw="
                    + Net.enc(key)
                    + "&page=1&spellchecker=true&rows=30"
                    + "&condition=relation&device=iPhone",
                    webHeaders());
            JSONObject data = resp.optJSONObject("data");
            JSONObject result = data == null ? null
                    : data.optJSONObject("result");
            JSONArray albums = result == null ? null
                    : result.optJSONArray("docs");
            if (albums == null && data != null) {
                albums = data.optJSONArray("albums");
            }
            List<Ui.Card> out = new ArrayList<>();
            if (albums == null) return out;
            for (int i = 0; i < albums.length(); i++) {
                JSONObject a = albums.optJSONObject(i);
                if (a == null) continue;
                Ui.Card card = new Ui.Card();
                card.id = a.optString("id",
                        a.optString("albumId", ""));
                card.title = a.optString("title",
                        a.optString("albumTitle", card.id));
                card.cover = fixImg(a.optString("cover_path",
                        a.optString("coverPath", "")));
                card.remark = a.optString("nickname", "");
                if (!card.id.isEmpty()) out.add(card);
            }
            return out;
        }

        private static String pickUrl(JSONObject track) {
            for (String key : new String[]{"playUrl64",
                    "playUrl32", "playPathAacv224",
                    "playPathAacv164", "playPathHq"}) {
                String value = track.optString(key, "");
                if (value.startsWith("http")) return value;
            }
            return "";
        }

        /** 取一页曲目，device 依次 android/ios，有音源即定。 */
        private static JSONArray pageTracks(String albumId,
                int page) throws Exception {
            JSONArray best = null;
            for (String device : new String[]{"android",
                    "ios"}) {
                JSONObject resp = Net.fetchJson(MOBILE
                        + "/mobile/others/ca/album/track/"
                        + Net.enc(albumId) + "/true/" + page
                        + "/" + PER_PAGE + "?device=" + device,
                        mobileHeaders());
                JSONObject tracks =
                        resp.optJSONObject("tracks");
                JSONArray list = tracks == null ? null
                        : tracks.optJSONArray("list");
                if (list == null) continue;
                if (best == null) best = list;
                for (int i = 0; i < list.length(); i++) {
                    JSONObject t = list.optJSONObject(i);
                    if (t != null && !pickUrl(t).isEmpty()) {
                        return list;
                    }
                }
            }
            return best;
        }

        static Detail detail(String id) throws Exception {
            Detail detail = new Detail();
            detail.id = id;
            List<String> urls = new ArrayList<>();
            int page = 1;
            while (page <= 10) {
                JSONObject resp = Net.fetchJson(MOBILE
                        + "/mobile/others/ca/album/track/"
                        + Net.enc(id) + "/true/" + page + "/"
                        + PER_PAGE + "?device=android",
                        mobileHeaders());
                JSONObject album = resp.optJSONObject("album");
                if (album != null && detail.title.isEmpty()) {
                    detail.title = album.optString("title", id);
                    detail.cover = fixImg(album.optString(
                            "coverOrigin",
                            album.optString("coverPath", "")));
                    detail.synopsis = album.optString("intro",
                            album.optString("shortIntro", ""));
                }
                JSONObject tracks =
                        resp.optJSONObject("tracks");
                JSONArray list = tracks == null ? null
                        : tracks.optJSONArray("list");
                if (list == null || list.length() == 0) break;
                // 本页无音源时试 ios 设备
                boolean anyUrl = false;
                for (int i = 0; i < list.length(); i++) {
                    JSONObject t = list.optJSONObject(i);
                    if (t != null && !pickUrl(t).isEmpty()) {
                        anyUrl = true;
                        break;
                    }
                }
                if (!anyUrl) {
                    JSONArray ios = pageTracks(id, page);
                    if (ios != null) list = ios;
                }
                for (int i = 0; i < list.length(); i++) {
                    JSONObject t = list.optJSONObject(i);
                    if (t == null) continue;
                    int index = detail.chapters.size();
                    String name = t.optString("title",
                            "第" + (index + 1) + "集");
                    detail.chapters.add(new String[]{name,
                            String.valueOf(index)});
                    urls.add(pickUrl(t));
                }
                int maxPage = tracks == null ? page
                        : tracks.optInt("maxPageId", page);
                if (page >= maxPage) break;
                page++;
            }
            if (detail.title.isEmpty()) detail.title = id;
            detail.remark = "共" + detail.chapters.size()
                    + "集";
            synchronized (URL_CACHE) {
                URL_CACHE.put(id, urls);
            }
            if (detail.chapters.isEmpty()) {
                throw new Exception("该专辑没有章节");
            }
            return detail;
        }

        static String playUrl(String albumId, String chapterIdx)
                throws Exception {
            int index = Integer.parseInt(chapterIdx);
            List<String> urls;
            synchronized (URL_CACHE) {
                urls = URL_CACHE.get(albumId);
            }
            if (urls == null || index >= urls.size()
                    || urls.get(index).isEmpty()) {
                // 现取所在页（签名地址会过期，不长期缓存）
                int page = index / PER_PAGE + 1;
                JSONArray list = pageTracks(albumId, page);
                int offset = index % PER_PAGE;
                if (list != null && offset < list.length()) {
                    JSONObject t = list.optJSONObject(offset);
                    String url = t == null ? "" : pickUrl(t);
                    if (!url.isEmpty()) return url;
                    // web 播放接口兜底
                    String trackId = t == null ? ""
                            : t.optString("trackId", "");
                    if (!trackId.isEmpty()) {
                        JSONObject resp = Net.fetchJson(HOST
                                + "/revision/play/tracks"
                                + "?trackIds="
                                + Net.enc(trackId),
                                webHeaders());
                        JSONObject data =
                                resp.optJSONObject("data");
                        JSONArray arr = data == null ? null
                                : data.optJSONArray(
                                        "tracksForAudioPlay");
                        if (arr != null && arr.length() > 0) {
                            String src = arr.optJSONObject(0)
                                    .optString("src", "");
                            if (!src.isEmpty()) return src;
                        }
                    }
                }
                throw new Exception(
                        "这一集没有免费音源（可能 VIP），换一集试试");
            }
            return urls.get(index);
        }
    }
}
