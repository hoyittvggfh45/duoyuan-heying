package com.fanren.core;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** 插件自有 HTTP 层：HttpURLConnection、gzip 嗅探、饼干累积。 */
final class Net {

    private Net() {
    }

    static final String UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0 Mobile"
                    + " Safari/537.36";

    private static final Map<String, String> COOKIES =
            new LinkedHashMap<>();

    static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    static byte[] fetchBytes(String url,
            Map<String, String> headers, byte[] postBody)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Accept-Encoding", "gzip");
        synchronized (COOKIES) {
            if (!COOKIES.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<String, String> e
                        : COOKIES.entrySet()) {
                    if (sb.length() > 0) sb.append("; ");
                    sb.append(e.getKey()).append('=')
                            .append(e.getValue());
                }
                conn.setRequestProperty("Cookie", sb.toString());
            }
        }
        if (headers != null) {
            for (Map.Entry<String, String> e
                    : headers.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        if (postBody != null) {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Length",
                    String.valueOf(postBody.length));
            try (OutputStream os = conn.getOutputStream()) {
                os.write(postBody);
            }
        }
        int code = conn.getResponseCode();
        storeCookies(conn);
        InputStream in = code >= 400 ? conn.getErrorStream()
                : conn.getInputStream();
        if (in == null) {
            throw new Exception("请求失败 HTTP " + code);
        }
        byte[] raw;
        try (InputStream input = in;
                ByteArrayOutputStream bos =
                        new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = input.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            raw = bos.toByteArray();
        } finally {
            conn.disconnect();
        }
        if (raw.length >= 2 && (raw[0] & 0xFF) == 0x1F
                && (raw[1] & 0xFF) == 0x8B) {
            try (GZIPInputStream gz = new GZIPInputStream(
                    new java.io.ByteArrayInputStream(raw));
                    ByteArrayOutputStream bos =
                            new ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = gz.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                raw = bos.toByteArray();
            }
        }
        if (code >= 400) {
            throw new Exception("请求失败 HTTP " + code + "："
                    + new String(raw, StandardCharsets.UTF_8)
                            .substring(0, Math.min(120, raw.length)));
        }
        return raw;
    }

    private static void storeCookies(HttpURLConnection conn) {
        Map<String, List<String>> fields = conn.getHeaderFields();
        if (fields == null) return;
        for (Map.Entry<String, List<String>> e
                : fields.entrySet()) {
            if (e.getKey() == null
                    || !"Set-Cookie".equalsIgnoreCase(e.getKey())) {
                continue;
            }
            for (String value : e.getValue()) {
                String first = value.split(";")[0];
                int eq = first.indexOf('=');
                if (eq > 0) {
                    synchronized (COOKIES) {
                        COOKIES.put(first.substring(0, eq).trim(),
                                first.substring(eq + 1).trim());
                    }
                }
            }
        }
    }

    static String fetchText(String url,
            Map<String, String> headers) throws Exception {
        return new String(fetchBytes(url, headers, null),
                StandardCharsets.UTF_8);
    }

    static JSONObject fetchJson(String url,
            Map<String, String> headers) throws Exception {
        return new JSONObject(fetchText(url, headers));
    }

    static JSONObject postJson(String url,
            Map<String, String> headers, JSONObject body)
            throws Exception {
        Map<String, String> h = new LinkedHashMap<>();
        if (headers != null) h.putAll(headers);
        h.put("Content-Type", "application/json");
        byte[] raw = fetchBytes(url, h,
                body.toString().getBytes(StandardCharsets.UTF_8));
        return new JSONObject(
                new String(raw, StandardCharsets.UTF_8));
    }

    static Map<String, String> headers(String... kv) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(kv[i], kv[i + 1]);
        }
        return map;
    }
}
