package com.starbot.pushconfig.datasource;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.starlwr.bot.core.plugin.StarBotComponent;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Looks up Bilibili UP nickname, room ID and avatar (returned as Base64 data URI behind authenticated Config Center API).
 */
@StarBotComponent
public class BilibiliProfileLookupService {
    private static final Logger log = LoggerFactory.getLogger(BilibiliProfileLookupService.class);
    private static final Pattern UID_PATTERN = Pattern.compile("^[1-9]\\d{0,19}$");
    private static final Duration CACHE_TTL = Duration.ofHours(6);
    private static final int MAX_AVATAR_BYTES = 2 * 1024 * 1024;
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    private final ApplicationContext applicationContext;
    private final HttpClient httpClient;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(JSONObject payload, Instant expiresAt) {
        boolean isExpired() {
            return Instant.now().isAfter(this.expiresAt);
        }
    }

    @Autowired
    public BilibiliProfileLookupService(ApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(6))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public JSONObject lookupUp(String uid) {
        if (StringUtils.isBlank(uid) || !UID_PATTERN.matcher(uid.strip()).matches()) {
            throw new IllegalArgumentException("无效的 Bilibili UID: " + uid);
        }
        String normalizedUid = uid.strip();
        CacheEntry existing = this.cache.get(normalizedUid);
        if (existing != null && !existing.isExpired()) {
            return existing.payload();
        }

        JSONObject result = lookupViaInstalledBilibiliBean(normalizedUid);
        if (result == null) {
            result = lookupViaPublicApi(normalizedUid);
        }
        if (result == null) {
            result = new JSONObject();
            result.put("uid", normalizedUid);
            result.put("uname", "");
            result.put("roomId", "");
            result.put("faceDataUrl", "");
            result.put("found", false);
        } else {
            result.put("found", true);
            String faceUrl = result.getString("faceUrl");
            if (StringUtils.isNotBlank(faceUrl)) {
                String dataUrl = fetchImageAsDataUrl(faceUrl);
                result.put("faceDataUrl", dataUrl == null ? "" : dataUrl);
            } else {
                result.put("faceDataUrl", "");
            }
            result.remove("faceUrl");
            this.cache.put(normalizedUid, new CacheEntry(result, Instant.now().plus(CACHE_TTL)));
        }
        return result;
    }

    private JSONObject lookupViaInstalledBilibiliBean(String uid) {
        if (this.applicationContext == null) {
            return null;
        }
        try {
            Class<?> apiClass = Class.forName("com.starlwr.bot.bilibili.api.BilibiliApiService", false, resolveClassLoader());
            Map<String, ?> beans = this.applicationContext.getBeansOfType(apiClass);
            if (beans.isEmpty()) {
                return null;
            }
            Object apiBean = beans.values().iterator().next();
            Method getUp = apiClass.getMethod("getUpInfoByUid", String.class);
            Object up = getUp.invoke(apiBean, uid);
            if (up == null) {
                return null;
            }
            String uname = invokeStringGetter(up, "getUname");
            String roomId = invokeStringGetter(up, "getRoomId");
            String face = invokeStringGetter(up, "getFace");
            JSONObject obj = new JSONObject();
            obj.put("uid", uid);
            obj.put("uname", StringUtils.defaultString(uname));
            obj.put("roomId", StringUtils.defaultString(roomId));
            obj.put("faceUrl", StringUtils.defaultString(face));
            obj.put("source", "starbot-bilibili");
            return obj;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private JSONObject lookupViaPublicApi(String uid) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.live.bilibili.com/live_user/v1/Master/info?uid=" + uid))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://live.bilibili.com/")
                    .GET()
                    .build();
            HttpResponse<String> response = this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200 || StringUtils.isBlank(response.body())) {
                return null;
            }
            JSONObject body = JSON.parseObject(response.body());
            if (body == null || body.getIntValue("code", -1) != 0) {
                return null;
            }
            JSONObject data = body.getJSONObject("data");
            JSONObject info = data == null ? null : data.getJSONObject("info");
            if (info == null) {
                return null;
            }
            String uname = info.getString("uname");
            String face = info.getString("face");
            String roomId = data.getString("room_id");
            if ("0".equals(roomId)) {
                roomId = "";
            }
            JSONObject obj = new JSONObject();
            obj.put("uid", uid);
            obj.put("uname", StringUtils.defaultString(uname));
            obj.put("roomId", StringUtils.defaultString(roomId));
            obj.put("faceUrl", StringUtils.defaultString(face));
            obj.put("source", "bilibili-public-api");
            return obj;
        } catch (Exception e) {
            log.debug("查询 B 站 UP {} 信息失败: {}", uid, e.getMessage());
            return null;
        }
    }

    private String fetchImageAsDataUrl(String imageUrl) {
        try {
            URI uri = URI.create(imageUrl);
            String host = uri.getHost();
            if (host == null || (!host.endsWith("hdslb.com") && !host.endsWith("bilibili.com"))) {
                return "";
            }
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://www.bilibili.com/")
                    .GET()
                    .build();
            HttpResponse<byte[]> response = this.httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200 || response.body() == null || response.body().length == 0 || response.body().length > MAX_AVATAR_BYTES) {
                return "";
            }
            String contentType = response.headers().firstValue("Content-Type").orElse("image/jpeg");
            int semi = contentType.indexOf(';');
            if (semi > 0) {
                contentType = contentType.substring(0, semi).strip();
            }
            if (!contentType.startsWith("image/")) {
                contentType = "image/jpeg";
            }
            return "data:" + contentType + ";base64," + Base64.getEncoder().encodeToString(response.body());
        } catch (Exception e) {
            log.debug("下载 B 站头像失败: {}", e.getMessage());
            return "";
        }
    }

    private ClassLoader resolveClassLoader() {
        ClassLoader cl = this.applicationContext != null ? this.applicationContext.getClassLoader() : null;
        return cl != null ? cl : getClass().getClassLoader();
    }

    private static String invokeStringGetter(Object target, String methodName) {
        try {
            Method m = target.getClass().getMethod(methodName);
            Object val = m.invoke(target);
            return val == null ? null : val.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
