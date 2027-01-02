package com.simplemc.launcher.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;


public final class Http {

    private Http() {}

    public static final ObjectMapper MAPPER = new ObjectMapper();

    private static volatile HttpClient client;

    public static HttpClient client() {
        if (client == null) {
            synchronized (Http.class) {
                if (client == null) {
                    client = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(20))
                            .followRedirects(HttpClient.Redirect.ALWAYS)
                            .build();
                }
            }
        }
        return client;
    }

    
    public static HttpResponse<byte[]> get(String url, Duration timeout) throws Exception {
        return get(url, timeout, null);
    }

    public static HttpResponse<byte[]> get(String url, Duration timeout,
                                           Map<String, String> extraHeaders) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("User-Agent", Constants.USER_AGENT)
                .header("Accept", "*/*")
                .GET();
        if (extraHeaders != null) {
            extraHeaders.forEach(b::header);
        }
        return client().send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    
    public static String getText(String url, Duration timeout) throws Exception {
        HttpResponse<byte[]> resp = get(url, timeout, null);
        if (resp.statusCode() != 200) {
            throw new RuntimeException("HTTP " + resp.statusCode());
        }
        return new String(resp.body(), java.nio.charset.StandardCharsets.UTF_8);
    }

    
    public static JsonNode fetchJson(String url) throws Exception {
        return fetchJson(url, Duration.ofSeconds(25), null);
    }

    public static JsonNode fetchJson(String url, Duration timeout,
                                     Map<String, String> headers) throws Exception {
        HttpResponse<byte[]> resp = get(url, timeout, headers);
        if (resp.statusCode() != 200) {
            throw new RuntimeException("HTTP " + resp.statusCode() + " for " + url);
        }
        return MAPPER.readTree(resp.body());
    }

    
    public static JsonNode fetchJsonFromMirrors(String path) throws Exception {
        Exception last = null;
        for (String m : Constants.GH_MIRRORS) {
            try {
                JsonNode node = fetchJson(m + path, Duration.ofSeconds(12), null);
                return node;
            } catch (Exception e) {
                last = e;
                Log.warn("镜像失败 " + m + ": " + e.getMessage());
            }
        }
        
        try {
            return fetchJson(path, Duration.ofSeconds(12), null);
        } catch (Exception e) {
            last = e;
        }
        throw last != null ? last : new RuntimeException("所有镜像均失败");
    }

    
    public static boolean isSafeUrl(String url) {
        if (url == null || url.isBlank()) return false;
        String low = url.toLowerCase();
        for (String bad : Constants.MIRROR_BLACKLIST) {
            if (low.contains(bad)) return false;
        }
        return low.contains("github.com")
                || low.contains("gh-proxy.com")
                || low.contains("ghproxy.net")
                || low.contains("ghfast.top");
    }

    public static Map<String, String> jsonHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json");
        h.put("Accept", "application/json");
        return h;
    }

    
    public static JsonNode postJson(String url, Object body,
                                    Map<String, String> headers, Duration timeout)
            throws Exception {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json");
        h.put("Accept", "application/json");
        if (headers != null) h.putAll(headers);
        String json = body instanceof String s ? s : MAPPER.writeValueAsString(body);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("User-Agent", Constants.USER_AGENT)
                .headers(toArray(h))
                .POST(HttpRequest.BodyPublishers.ofString(json,
                        java.nio.charset.StandardCharsets.UTF_8))
                .build();
        HttpResponse<byte[]> resp = client().send(req,
                HttpResponse.BodyHandlers.ofByteArray());
        return parseResp(resp, url);
    }

    
    public static JsonNode postForm(String url, Map<String, String> form,
                                    Map<String, String> headers, Duration timeout)
            throws Exception {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/x-www-form-urlencoded");
        h.put("Accept", "application/json");
        if (headers != null) h.putAll(headers);
        StringBuilder sb = new StringBuilder();
        if (form != null) {
            for (Map.Entry<String, String> e : form.entrySet()) {
                if (sb.length() > 0) sb.append('&');
                sb.append(java.net.URLEncoder.encode(e.getKey(),
                                java.nio.charset.StandardCharsets.UTF_8))
                        .append('=')
                        .append(java.net.URLEncoder.encode(
                                e.getValue() == null ? "" : e.getValue(),
                                java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("User-Agent", Constants.USER_AGENT)
                .headers(toArray(h))
                .POST(HttpRequest.BodyPublishers.ofString(sb.toString()))
                .build();
        HttpResponse<byte[]> resp = client().send(req,
                HttpResponse.BodyHandlers.ofByteArray());
        return parseResp(resp, url);
    }

    
    private static String[] toArray(Map<String, String> h) {
        String[] out = new String[h.size() * 2];
        int i = 0;
        for (Map.Entry<String, String> e : h.entrySet()) {
            out[i++] = e.getKey();
            out[i++] = e.getValue();
        }
        return out;
    }

    private static JsonNode parseResp(HttpResponse<byte[]> resp, String url)
            throws Exception {
        String body = new String(resp.body(), java.nio.charset.StandardCharsets.UTF_8);
        if (body.trim().startsWith("<")) {
            throw new RuntimeException("接口返回了网页（可能被 WAF 拦截），HTTP "
                    + resp.statusCode());
        }
        if (body.isBlank()) {
            throw new RuntimeException("接口返回空内容，HTTP " + resp.statusCode());
        }
        return MAPPER.readTree(body);
    }
}
