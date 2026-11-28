package com.starbot.pushconfig.datasource;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.starlwr.bot.core.live.LiveDataService;
import com.starlwr.bot.core.plugin.StarBotComponent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Resolves real-time live status of configured Bilibili UPs for the Push Config overview.
 * Prefers StarBot's own LiveDataService (populated by live room connections, zero network),
 * then falls back to the installed starbot-bilibili BilibiliApiService, then the public Bilibili API.
 */
@StarBotComponent
public class LiveStatusService {
    private static final Logger log = LoggerFactory.getLogger(LiveStatusService.class);
    private static final String PLATFORM = "bilibili";
    private static final Pattern UID_PATTERN = Pattern.compile("^[1-9]\\d{0,19}$");
    private static final int MAX_UIDS = 500;
    private static final long API_CACHE_MILLIS = 60_000L;
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    private final ObjectProvider<LiveDataService> liveDataServiceProvider;
    private final ApplicationContext applicationContext;
    private final HttpClient httpClient;
    private final Map<String, CachedStatus> apiCache = new ConcurrentHashMap<>();
    private volatile boolean networkFallbackEnabled = true;

    private record CachedStatus(boolean live, Long startTime, String title, long fetchedAt) {
        boolean fresh() {
            return System.currentTimeMillis() - this.fetchedAt < API_CACHE_MILLIS;
        }
    }

    @Autowired
    public LiveStatusService(ObjectProvider<LiveDataService> liveDataServiceProvider, ApplicationContext applicationContext) {
        this.liveDataServiceProvider = liveDataServiceProvider;
        this.applicationContext = applicationContext;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    public void setNetworkFallbackEnabled(boolean enabled) {
        this.networkFallbackEnabled = enabled;
    }

    public JSONObject query(Collection<?> rawUids) {
        Set<String> uids = new LinkedHashSet<>();
        if (rawUids != null) {
            for (Object raw : rawUids) {
                if (raw == null) {
                    continue;
                }
                String uid = raw.toString().strip();
                if (UID_PATTERN.matcher(uid).matches()) {
                    uids.add(uid);
                }
                if (uids.size() >= MAX_UIDS) {
                    break;
                }
            }
        }

        JSONObject statuses = new JSONObject();
        Set<String> unknown = new LinkedHashSet<>();
        LiveDataService liveData = this.liveDataServiceProvider != null ? this.liveDataServiceProvider.getIfAvailable() : null;
        int trackedByStarBot = 0;
        for (String uid : uids) {
            Optional<Boolean> status = Optional.empty();
            if (liveData != null) {
                try {
                    status = liveData.getLiveStatus(PLATFORM, uid);
                } catch (RuntimeException e) {
                    log.debug("读取 StarBot 直播状态失败 {}: {}", uid, e.getMessage());
                }
            }
            if (status != null && status.isPresent()) {
                trackedByStarBot++;
                JSONObject item = new JSONObject();
                item.put("live", Boolean.TRUE.equals(status.get()));
                item.put("source", "starbot");
                if (Boolean.TRUE.equals(status.get())) {
                    try {
                        liveData.getLiveStartTime(PLATFORM, uid).ifPresent(t -> item.put("startTime", t));
                    } catch (RuntimeException ignored) {
                    }
                }
                statuses.put(uid, item);
            } else {
                unknown.add(uid);
            }
        }

        if (!unknown.isEmpty() && this.networkFallbackEnabled) {
            Set<String> toFetch = new LinkedHashSet<>();
            for (String uid : unknown) {
                CachedStatus cached = this.apiCache.get(uid);
                if (cached == null || !cached.fresh()) {
                    toFetch.add(uid);
                }
            }
            if (!toFetch.isEmpty()) {
                boolean ok = fetchViaInstalledBilibiliApi(toFetch);
                if (!ok) {
                    fetchViaPublicApi(toFetch);
                }
            }
        }

        for (String uid : unknown) {
            CachedStatus cached = this.apiCache.get(uid);
            JSONObject item = new JSONObject();
            if (cached != null) {
                item.put("live", cached.live());
                item.put("source", "bilibili-api");
                if (cached.startTime() != null && cached.startTime() > 0) {
                    item.put("startTime", cached.startTime());
                }
                if (cached.title() != null) {
                    item.put("title", cached.title());
                }
            } else {
                item.put("live", false);
                item.put("source", "unknown");
            }
            statuses.put(uid, item);
        }

        JSONArray liveUids = new JSONArray();
        for (String uid : uids) {
            JSONObject item = statuses.getJSONObject(uid);
            if (item != null && item.getBooleanValue("live")) {
                liveUids.add(uid);
            }
        }

        JSONObject result = new JSONObject();
        result.put("statuses", statuses);
        result.put("liveUids", liveUids);
        result.put("liveCount", liveUids.size());
        result.put("queried", uids.size());
        result.put("trackedByStarBot", trackedByStarBot);
        result.put("checkedAt", Instant.now().toString());
        return result;
    }

    private boolean fetchViaInstalledBilibiliApi(Set<String> uids) {
        if (this.applicationContext == null) {
            return false;
        }
        try {
            ClassLoader cl = this.applicationContext.getClassLoader() != null
                    ? this.applicationContext.getClassLoader() : getClass().getClassLoader();
            Class<?> apiClass = Class.forName("com.starlwr.bot.bilibili.api.BilibiliApiService", false, cl);
            Map<String, ?> beans = this.applicationContext.getBeansOfType(apiClass);
            if (beans.isEmpty()) {
                return false;
            }
            Object api = beans.values().iterator().next();
            Method method = apiClass.getMethod("getLiveInfoByUids", Set.class);
            Object raw = CompletableFuture.supplyAsync(() -> {
                try {
                    return method.invoke(api, new LinkedHashSet<>(uids));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).get(8, TimeUnit.SECONDS);
            if (!(raw instanceof Map<?, ?> rooms)) {
                return false;
            }
            long now = System.currentTimeMillis();
            for (String uid : uids) {
                Object room = rooms.get(uid);
                if (room == null) {
                    this.apiCache.put(uid, new CachedStatus(false, null, null, now));
                    continue;
                }
                Object status = invoke(room, "getLiveStatus");
                Object start = invoke(room, "getLiveStartTime");
                Object title = invoke(room, "getTitle");
                boolean live = status instanceof Number n && n.intValue() == 1;
                Long startTime = start instanceof Number n ? n.longValue() : null;
                this.apiCache.put(uid, new CachedStatus(live, startTime, title == null ? null : title.toString(), now));
            }
            return true;
        } catch (Throwable e) {
            log.debug("通过 starbot-bilibili 查询直播状态失败: {}", e.getMessage());
            return false;
        }
    }

    private void fetchViaPublicApi(Set<String> uids) {
        try {
            JSONObject body = new JSONObject();
            JSONArray arr = new JSONArray();
            for (String uid : uids) {
                arr.add(Long.parseLong(uid));
            }
            body.put("uids", arr);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.live.bilibili.com/room/v1/Room/get_status_info_by_uids"))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://live.bilibili.com/")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toJSONString()))
                    .build();
            HttpResponse<String> response = this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return;
            }
            JSONObject json = JSON.parseObject(response.body());
            if (json == null || json.getIntValue("code", -1) != 0) {
                return;
            }
            Object data = json.get("data");
            long now = System.currentTimeMillis();
            JSONObject map = data instanceof JSONObject obj ? obj : new JSONObject();
            for (String uid : uids) {
                JSONObject info = map.getJSONObject(uid);
                if (info == null) {
                    this.apiCache.put(uid, new CachedStatus(false, null, null, now));
                    continue;
                }
                boolean live = info.getIntValue("live_status") == 1;
                long liveTime = info.getLongValue("live_time");
                this.apiCache.put(uid, new CachedStatus(live, liveTime > 0 ? liveTime : null, info.getString("title"), now));
            }
        } catch (Exception e) {
            log.debug("通过 B 站公开接口查询直播状态失败: {}", e.getMessage());
        }
    }

    private static Object invoke(Object target, String methodName) {
        try {
            return target.getClass().getMethod(methodName).invoke(target);
        } catch (Exception e) {
            return null;
        }
    }
}
