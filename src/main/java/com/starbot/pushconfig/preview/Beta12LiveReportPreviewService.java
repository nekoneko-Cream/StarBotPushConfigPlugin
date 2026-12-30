package com.starbot.pushconfig.preview;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.starbot.pushconfig.migration.Beta12ReportSchema;
import com.starlwr.bot.core.config.StarBotCoreProperties;
import com.starlwr.bot.core.live.LiveDataService;
import com.starlwr.bot.core.painter.FontService;
import com.starlwr.bot.core.painter.StarBotCommonPainterFactory;
import com.starlwr.bot.core.plugin.StarBotComponent;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cglib.proxy.Callback;
import org.springframework.cglib.proxy.Enhancer;
import org.springframework.cglib.proxy.Factory;
import org.springframework.cglib.proxy.MethodInterceptor;
import org.springframework.context.ApplicationContext;
import org.springframework.objenesis.SpringObjenesis;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Renders live report preview PNGs directly through official StarBot 3.0-beta12 BilibiliLiveReportPainter
 * with isolated synthetic LiveDataService / BilibiliApiService / BilibiliProfileCache proxies (zero network or disk side effects).
 */
@StarBotComponent
public class Beta12LiveReportPreviewService {
    private static final Logger log = LoggerFactory.getLogger(Beta12LiveReportPreviewService.class);
    private static final String PAINTER_CLASS = "com.starlwr.bot.bilibili.report.BilibiliLiveReportPainter";
    private static final String FACTORY_CLASS = "com.starlwr.bot.bilibili.report.BilibiliLiveReportPainterFactory";
    private static final String CONFIG_CLASS = "com.starlwr.bot.bilibili.report.BilibiliLiveReportConfig";
    private static final String WORDCLOUD_CLASS = "com.starlwr.bot.bilibili.report.BilibiliWordCloudService";
    private static final String BILI_PROPS_CLASS = "com.starlwr.bot.bilibili.config.StarBotBilibiliProperties";
    private static final String API_SERVICE_CLASS = "com.starlwr.bot.bilibili.api.BilibiliApiService";
    private static final String PROFILE_CACHE_CLASS = "com.starlwr.bot.bilibili.cache.BilibiliProfileCache";
    private static final String UP_CLASS = "com.starlwr.bot.bilibili.api.model.Up";
    private static final String ROOM_CLASS = "com.starlwr.bot.bilibili.api.model.Room";

    private static final SpringObjenesis OBJENESIS = new SpringObjenesis();
    private static final byte[] PNG_MAGIC = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private static final String[] VIEWER_NAMES = {
            "星辰观测员", "夜航船长", "橘子汽水", "白桃乌龙", "极光漫步",
            "云端拾光", "微风拂面", "薄荷糖霜", "海盐奶盖", "琥珀晚风",
            "流萤灯火", "松间明月", "青柠苏打", "落日飞车", "雪落无声",
            "朝露未晞", "山海皆平", "晴空万里", "星河入梦", "月下独酌"
    };

    private static final String[] SAMPLE_DANMUS = {
            "好听！这首真的太稳了", "晚上好晚上好，来打卡啦", "哈哈哈节目效果拉满",
            "再来一首再来一首", "老板大气！感谢老板盲盒", "666666太强了",
            "今天状态超级好", "辛苦啦早点休息", "好耶！上舰恭喜",
            "这段高音绝了泪目", "可爱捏太喜欢这场了", "晚安明天见",
            "直播间氛围真好", "听不够根本听不够", "冲冲冲大家一起刷起来"
    };

    private static final Color[] AVATAR_PALETTE = {
            new Color(121, 86, 237), new Color(251, 114, 153), new Color(22, 119, 255),
            new Color(50, 147, 116), new Color(230, 158, 45), new Color(186, 85, 211),
            new Color(0, 168, 204), new Color(229, 72, 77), new Color(92, 124, 250),
            new Color(240, 140, 0)
    };

    private final StarBotCoreProperties coreProperties;
    private final ObjectProvider<FontService> fontServiceProvider;
    private final ObjectProvider<StarBotCommonPainterFactory> painterFactoryProvider;
    private final ApplicationContext applicationContext;

    private final Map<Class<?>, Class<?>> proxyClassCache = new ConcurrentHashMap<>();
    private final Map<String, BufferedImage> syntheticAvatarCache = new ConcurrentHashMap<>();
    private final Object renderLock = new Object();
    private volatile Object fallbackWordCloudService;

    public record PreviewResult(
            boolean empty,
            String base64Png,
            String message,
            String rendererVersion
    ) {
        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            obj.put("empty", this.empty);
            obj.put("base64Png", this.base64Png);
            obj.put("dataUrl", StringUtils.isNotBlank(this.base64Png) ? "data:image/png;base64," + this.base64Png : "");
            obj.put("message", this.message);
            obj.put("rendererVersion", this.rendererVersion);
            return obj;
        }
    }

    @Autowired
    public Beta12LiveReportPreviewService(
            StarBotCoreProperties coreProperties,
            ObjectProvider<FontService> fontServiceProvider,
            ObjectProvider<StarBotCommonPainterFactory> painterFactoryProvider,
            ApplicationContext applicationContext
    ) {
        this.coreProperties = coreProperties;
        this.fontServiceProvider = fontServiceProvider;
        this.painterFactoryProvider = painterFactoryProvider;
        this.applicationContext = applicationContext;
    }

    public boolean isNativePreviewAvailable() {
        return resolveBilibiliClassLoader() != null;
    }

    public PreviewResult renderPreview(JSONObject modulesJson, String uid, String uname, String roomId) {
        ClassLoader cl = resolveBilibiliClassLoader();
        if (cl == null) {
            throw new IllegalStateException("未检测到 starbot-bilibili 插件，无法使用 3.0-beta13 原生画师渲染直播报告预览");
        }
        FontService fontService = this.fontServiceProvider != null ? this.fontServiceProvider.getIfAvailable() : null;
        StarBotCommonPainterFactory painterFactory = this.painterFactoryProvider != null ? this.painterFactoryProvider.getIfAvailable() : null;
        if (fontService == null || painterFactory == null) {
            throw new IllegalStateException("StarBot 绘图基础服务未就绪");
        }
        return renderPreviewInternal(cl, this.coreProperties, fontService, painterFactory, modulesJson, uid, uname, roomId);
    }

    /**
     * Package-private hook allowing unit tests to run against the real beta12 starbot-bilibili JAR directly.
     */
    PreviewResult renderPreviewInternal(
            ClassLoader bilibiliClassLoader,
            StarBotCoreProperties coreProps,
            FontService fontService,
            StarBotCommonPainterFactory painterFactory,
            JSONObject modulesJson,
            String uid,
            String uname,
            String roomId
    ) {
        synchronized (this.renderLock) {
            try {
                JSONObject effectiveModules = normalizePreviewModules(modulesJson);
                if (isCompletelyDisabled(effectiveModules)) {
                    return new PreviewResult(true, "", "当前所有直播报告模块均已关闭（或排序列表为空且基本信息关闭），下播时不会生成报告图片", "beta13-native");
                }

                String previewUid = StringUtils.isBlank(uid) ? "22637261" : uid.strip();
                String previewUname = StringUtils.isBlank(uname) ? "示例主播" : uname.strip();
                String previewRoomId = StringUtils.isBlank(roomId) ? "22637261" : roomId.strip();

                Class<?> painterClass = Class.forName(PAINTER_CLASS, true, bilibiliClassLoader);
                Class<?> configClass = Class.forName(CONFIG_CLASS, true, bilibiliClassLoader);
                Class<?> biliPropsClass = Class.forName(BILI_PROPS_CLASS, true, bilibiliClassLoader);
                Class<?> apiClass = Class.forName(API_SERVICE_CLASS, true, bilibiliClassLoader);
                Class<?> profileCacheClass = Class.forName(PROFILE_CACHE_CLASS, true, bilibiliClassLoader);
                Class<?> wordCloudClass = Class.forName(WORDCLOUD_CLASS, true, bilibiliClassLoader);
                Class<?> upClass = Class.forName(UP_CLASS, true, bilibiliClassLoader);
                Class<?> roomClass = Class.forName(ROOM_CLASS, true, bilibiliClassLoader);

                Object reportConfig = buildReportConfig(configClass, effectiveModules);
                Object biliProps = buildSafeBilibiliProperties(biliPropsClass);
                Object wordCloudService = resolveWordCloudService(wordCloudClass);

                long endTimeMs = Instant.now().toEpochMilli();
                long startTimeMs = endTimeMs - ((2L * 3600 + 35L * 60 + 18L) * 1000L);

                Object up = upClass.getConstructor(String.class, String.class, String.class, String.class)
                        .newInstance(previewUid, previewUname, previewRoomId, "preview://avatar/up-" + previewUid);

                Object sampleRoom = roomClass.getConstructor(
                        String.class, String.class, String.class, String.class,
                        Integer.class, Long.class, String.class, String.class, String.class, String.class
                ).newInstance(
                        previewUid, previewUname, previewRoomId, "preview://avatar/up-" + previewUid,
                        1, startTimeMs, "StarBot 3.0-beta13 直播报告预览示例", "", "虚拟主播", "虚拟日常"
                );

                Map<String, String> viewerNames = buildViewerNames();
                Map<String, String> viewerFaces = buildViewerFaces(viewerNames.keySet());

                Object apiProxy = createApiServiceProxy(apiClass, sampleRoom);
                Object profileProxy = createProfileCacheProxy(profileCacheClass, viewerNames, viewerFaces);
                LiveDataService liveDataProxy = createSyntheticLiveDataService(previewUid, startTimeMs, endTimeMs, new ArrayList<>(viewerNames.keySet()));

                Constructor<?> ctor = painterClass.getConstructor(
                        StarBotCoreProperties.class,
                        biliPropsClass,
                        FontService.class,
                        apiClass,
                        profileCacheClass,
                        StarBotCommonPainterFactory.class,
                        LiveDataService.class,
                        wordCloudClass,
                        upClass,
                        configClass
                );

                Object painter = ctor.newInstance(
                        coreProps != null ? coreProps : new StarBotCoreProperties(),
                        biliProps,
                        fontService,
                        apiProxy,
                        profileProxy,
                        painterFactory,
                        liveDataProxy,
                        wordCloudService,
                        up,
                        reportConfig
                );

                Method paintMethod = painterClass.getMethod("paint");
                @SuppressWarnings("unchecked")
                Optional<String> result = (Optional<String>) paintMethod.invoke(painter);
                if (result == null || result.isEmpty() || StringUtils.isBlank(result.get())) {
                    throw new IllegalStateException("BilibiliLiveReportPainter 未返回图片数据");
                }
                String base64 = result.get();
                validatePngBase64(base64);

                String version = painterClass.getPackage() != null && painterClass.getPackage().getImplementationVersion() != null
                        ? painterClass.getPackage().getImplementationVersion()
                        : "1.0.0.0-beta";
                return new PreviewResult(false, base64, "渲染成功", version);
            } catch (Exception e) {
                log.error("渲染 beta12 原生直播报告预览失败", e);
                throw new IllegalStateException("直播报告预览渲染失败：" + e.getMessage(), e);
            }
        }
    }

    private JSONObject normalizePreviewModules(JSONObject raw) {
        JSONObject result = Beta12ReportSchema.defaultReportModules();
        if (raw == null) {
            return result;
        }
        // Start from empty defaults if caller explicitly supplied fields, matching BilibiliLiveReportConfig defaults
        result = Beta12ReportSchema.emptyReportModules();
        if (raw.containsKey("sequence") && raw.get("sequence") instanceof JSONArray seqArr) {
            List<String> validSeq = new ArrayList<>();
            for (int i = 0; i < seqArr.size(); i++) {
                String s = seqArr.getString(i);
                if (Beta12ReportSchema.SUPPORTED_SEQUENCE_SET.contains(s) && !validSeq.contains(s)) {
                    validSeq.add(s);
                }
            }
            result.put("sequence", validSeq);
        }
        for (String key : Beta12ReportSchema.ALL_REPORT_MODULE_KEYS) {
            if ("sequence".equals(key) || !raw.containsKey(key) || raw.get(key) == null) {
                continue;
            }
            if (Beta12ReportSchema.RANKING_LIMIT_FIELDS.contains(key)) {
                int val = Math.max(0, Math.min(raw.getIntValue(key), 20));
                result.put(key, val);
            } else {
                result.put(key, raw.getBooleanValue(key));
            }
        }
        return result;
    }

    private static boolean isCompletelyDisabled(JSONObject modules) {
        boolean anyGroup = false;
        for (Beta12ReportSchema.ReportGroupDef g : Beta12ReportSchema.REPORT_GROUPS) {
            if (modules.getBooleanValue(g.key())) {
                anyGroup = true;
                break;
            }
        }
        if (!anyGroup) {
            return true;
        }
        Object seqObj = modules.get("sequence");
        boolean seqEmpty = !(seqObj instanceof List<?> list) || list.isEmpty();
        return seqEmpty && !modules.getBooleanValue("enableBasicInfo");
    }

    private Object buildReportConfig(Class<?> configClass, JSONObject modules) throws Exception {
        Object cfg = configClass.getDeclaredConstructor().newInstance();
        // Mutable ArrayList is required because BilibiliLiveReportPainter constructor calls sequence.removeIf(...)
        List<String> seq = new ArrayList<>();
        Object rawSeq = modules.get("sequence");
        if (rawSeq instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    seq.add(item.toString());
                }
            }
        }
        configClass.getMethod("setSequence", List.class).invoke(cfg, seq);

        for (String key : Beta12ReportSchema.ALL_REPORT_MODULE_KEYS) {
            if ("sequence".equals(key)) {
                continue;
            }
            String setterName = "set" + Character.toUpperCase(key.charAt(0)) + key.substring(1);
            if (Beta12ReportSchema.RANKING_LIMIT_FIELDS.contains(key)) {
                configClass.getMethod(setterName, int.class).invoke(cfg, modules.getIntValue(key));
            } else {
                configClass.getMethod(setterName, boolean.class).invoke(cfg, modules.getBooleanValue(key));
            }
        }
        return cfg;
    }

    private Object buildSafeBilibiliProperties(Class<?> biliPropsClass) throws Exception {
        Object copy = biliPropsClass.getDeclaredConstructor().newInstance();
        int wordCloudLimit = 100;
        if (this.applicationContext != null) {
            try {
                Map<String, ?> beans = this.applicationContext.getBeansOfType(biliPropsClass);
                if (!beans.isEmpty()) {
                    Object liveProps = beans.values().iterator().next();
                    Object liveSection = biliPropsClass.getMethod("getLive").invoke(liveProps);
                    Object limitVal = liveSection.getClass().getMethod("getWordCloudLimit").invoke(liveSection);
                    if (limitVal instanceof Integer i && i > 0) {
                        wordCloudLimit = i;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        Object liveObj = biliPropsClass.getMethod("getLive").invoke(copy);
        liveObj.getClass().getMethod("setWordCloudLimit", int.class).invoke(liveObj, wordCloudLimit);
        liveObj.getClass().getMethod("setAutoSaveLiveReportImage", boolean.class).invoke(liveObj, false);

        Object debugObj = biliPropsClass.getMethod("getDebug").invoke(copy);
        debugObj.getClass().getMethod("setWordCloudDebug", boolean.class).invoke(debugObj, false);
        return copy;
    }

    private Object resolveWordCloudService(Class<?> wordCloudClass) throws Exception {
        if (this.applicationContext != null) {
            Map<String, ?> beans = this.applicationContext.getBeansOfType(wordCloudClass);
            if (!beans.isEmpty()) {
                return beans.values().iterator().next();
            }
        }
        if (this.fallbackWordCloudService != null && wordCloudClass.isInstance(this.fallbackWordCloudService)) {
            return this.fallbackWordCloudService;
        }
        Object instance = wordCloudClass.getDeclaredConstructor().newInstance();
        Method init = wordCloudClass.getDeclaredMethod("init");
        init.setAccessible(true);
        init.invoke(instance);
        this.fallbackWordCloudService = instance;
        return instance;
    }

    private Object createApiServiceProxy(Class<?> apiClass, Object sampleRoom) {
        Class<?> proxyClass = this.proxyClassCache.computeIfAbsent(apiClass, this::createCglibProxyClass);
        Object proxy = OBJENESIS.newInstance(proxyClass);
        MethodInterceptor interceptor = (obj, method, args, proxyMethod) -> {
            String name = method.getName();
            if ("getLiveInfoByRoomId".equals(name)) {
                return sampleRoom;
            }
            if ("getBilibiliImage".equals(name)) {
                String url = args != null && args.length > 0 && args[0] != null ? args[0].toString() : "default";
                return Optional.of(getSyntheticAvatar(url));
            }
            if ("asyncGetBilibiliImages".equals(name)) {
                List<Optional<BufferedImage>> list = new ArrayList<>();
                if (args != null && args.length > 0 && args[0] instanceof List<?> urls) {
                    for (Object u : urls) {
                        list.add(Optional.of(getSyntheticAvatar(u == null ? "default" : u.toString())));
                    }
                }
                return CompletableFuture.completedFuture(list);
            }
            if ("toString".equals(name)) {
                return "PreviewBilibiliApiServiceProxy";
            }
            return defaultReturnValue(method.getReturnType());
        };
        ((Factory) proxy).setCallbacks(new Callback[]{interceptor});
        return proxy;
    }

    private Object createProfileCacheProxy(Class<?> profileCacheClass, Map<String, String> unames, Map<String, String> faces) {
        Class<?> proxyClass = this.proxyClassCache.computeIfAbsent(profileCacheClass, this::createCglibProxyClass);
        Object proxy = OBJENESIS.newInstance(proxyClass);
        MethodInterceptor interceptor = (obj, method, args, proxyMethod) -> {
            String name = method.getName();
            if ("getUnames".equals(name)) {
                Map<String, String> out = new LinkedHashMap<>();
                if (args != null && args.length > 0 && args[0] instanceof Set<?> uids) {
                    for (Object uid : uids) {
                        if (uid != null) {
                            String k = uid.toString();
                            out.put(k, unames.getOrDefault(k, "观众" + k));
                        }
                    }
                }
                return out;
            }
            if ("getFaces".equals(name)) {
                Map<String, String> out = new LinkedHashMap<>();
                if (args != null && args.length > 0 && args[0] instanceof Set<?> uids) {
                    for (Object uid : uids) {
                        if (uid != null) {
                            String k = uid.toString();
                            out.put(k, faces.getOrDefault(k, "preview://avatar/" + k));
                        }
                    }
                }
                return out;
            }
            if ("getUname".equals(name) && args != null && args.length > 0 && args[0] != null) {
                return Optional.ofNullable(unames.get(args[0].toString()));
            }
            if ("getFace".equals(name) && args != null && args.length > 0 && args[0] != null) {
                return Optional.ofNullable(faces.get(args[0].toString()));
            }
            return defaultReturnValue(method.getReturnType());
        };
        ((Factory) proxy).setCallbacks(new Callback[]{interceptor});
        return proxy;
    }

    private Class<?> createCglibProxyClass(Class<?> targetClass) {
        Enhancer enhancer = new Enhancer();
        enhancer.setSuperclass(targetClass);
        enhancer.setClassLoader(targetClass.getClassLoader());
        enhancer.setCallbackType(MethodInterceptor.class);
        enhancer.setUseFactory(true);
        return enhancer.createClass();
    }

    private LiveDataService createSyntheticLiveDataService(String uid, long startMs, long endMs, List<String> viewerUids) {
        long durationMs = Math.max(10_000L, endMs - startMs);

        List<JSONObject> danmus = new ArrayList<>();
        List<JSONObject> emojis = new ArrayList<>();
        for (int i = 0; i < 180; i++) {
            // Skew distribution so top senders exceed 5% for sender distribution chart while still covering all 20 viewers
            int viewerIdx = i < 65 ? (i % 4) : (i % viewerUids.size());
            long ts = startMs + (long) ((durationMs * (i + 1.0)) / 182.0);
            JSONObject dm = new JSONObject();
            dm.put("sender", viewerUids.get(viewerIdx));
            dm.put("timestamp", ts);
            dm.put("contentText", SAMPLE_DANMUS[i % SAMPLE_DANMUS.length]);
            danmus.add(dm);
        }
        for (int i = 0; i < 45; i++) {
            long ts = startMs + (long) ((durationMs * (i + 1.0)) / 47.0);
            JSONObject em = new JSONObject();
            em.put("sender", viewerUids.get(i % viewerUids.size()));
            em.put("timestamp", ts);
            emojis.add(em);
        }

        List<JSONObject> boxes = new ArrayList<>();
        String[] boxNames = {"心动盲盒", "璀璨盲盒", "至尊盲盒"};
        String[] dropGifts = {"小花花", "浪漫城堡", "棉花糖", "情书", "星光棒"};
        BigDecimal[] profits = {
                new BigDecimal("18.5"), new BigDecimal("-6.0"), new BigDecimal("42.0"),
                new BigDecimal("0.0"), new BigDecimal("-12.5"), new BigDecimal("85.0")
        };
        BigDecimal[] boxValues = {
                new BigDecimal("15.0"), new BigDecimal("30.0"), new BigDecimal("50.0"),
                new BigDecimal("15.0"), new BigDecimal("30.0"), new BigDecimal("100.0")
        };
        for (int i = 0; i < 36; i++) {
            long ts = startMs + (long) ((durationMs * (i + 1.0)) / 38.0);
            int viewerIdx = i % viewerUids.size();
            JSONObject box = new JSONObject();
            box.put("sender", viewerUids.get(viewerIdx));
            box.put("timestamp", ts);
            box.put("value", boxValues[i % boxValues.length]);
            box.put("profit", profits[i % profits.length]);
            JSONObject randomGiftInfo = new JSONObject();
            randomGiftInfo.put("name", boxNames[i % boxNames.length]);
            randomGiftInfo.put("count", (i % 3) + 1);
            box.put("randomGiftInfo", randomGiftInfo);
            JSONObject giftInfo = new JSONObject();
            giftInfo.put("name", dropGifts[i % dropGifts.length]);
            giftInfo.put("count", (i % 3) + 1);
            box.put("giftInfo", giftInfo);
            boxes.add(box);
        }

        List<JSONObject> freeGifts = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            JSONObject fg = new JSONObject();
            fg.put("sender", viewerUids.get(i % viewerUids.size()));
            fg.put("timestamp", startMs + (long) ((durationMs * (i + 1.0)) / 26.0));
            JSONObject gi = new JSONObject();
            gi.put("name", i % 2 == 0 ? "小心心" : "粉丝团灯牌");
            gi.put("count", (i % 5) + 1);
            fg.put("giftInfo", gi);
            freeGifts.add(fg);
        }

        List<JSONObject> paidGifts = new ArrayList<>();
        String[] paidGiftNames = {"花式夸夸", "小花花", "浪漫城堡", "摩天大楼", "星光棒"};
        BigDecimal[] paidGiftVals = {
                new BigDecimal("5.2"), new BigDecimal("19.9"), new BigDecimal("52.0"),
                new BigDecimal("99.0"), new BigDecimal("28.8")
        };
        for (int i = 0; i < 40; i++) {
            JSONObject pg = new JSONObject();
            pg.put("sender", viewerUids.get(i % viewerUids.size()));
            pg.put("timestamp", startMs + (long) ((durationMs * (i + 1.0)) / 42.0));
            pg.put("value", paidGiftVals[i % paidGiftVals.length]);
            JSONObject gi = new JSONObject();
            gi.put("name", paidGiftNames[i % paidGiftNames.length]);
            gi.put("count", (i % 4) + 1);
            pg.put("giftInfo", gi);
            paidGifts.add(pg);
        }

        List<JSONObject> superChats = new ArrayList<>();
        BigDecimal[] scVals = {new BigDecimal("30"), new BigDecimal("50"), new BigDecimal("100"), new BigDecimal("200"), new BigDecimal("500")};
        for (int i = 0; i < 24; i++) {
            JSONObject sc = new JSONObject();
            sc.put("sender", viewerUids.get(i % viewerUids.size()));
            sc.put("timestamp", startMs + (long) ((durationMs * (i + 1.0)) / 26.0));
            sc.put("value", scVals[i % scVals.length]);
            superChats.add(sc);
        }

        // Guard events with BOTH ACTIVATION and RENEWAL so beta12's two new guard distribution charts render full data
        List<JSONObject> guards = new ArrayList<>();
        guards.add(guardRecord(viewerUids.get(0), "Governor", 1, "ACTIVATION", startMs + durationMs / 6));
        guards.add(guardRecord(viewerUids.get(1), "Commander", 1, "ACTIVATION", startMs + durationMs / 5));
        guards.add(guardRecord(viewerUids.get(2), "Commander", 2, "RENEWAL", startMs + durationMs / 4));
        guards.add(guardRecord(viewerUids.get(3), "Captain", 3, "RENEWAL", startMs + durationMs / 3));
        guards.add(guardRecord(viewerUids.get(4), "Captain", 1, "ACTIVATION", startMs + durationMs / 2));
        guards.add(guardRecord(viewerUids.get(5), "Captain", 2, "RENEWAL", startMs + (durationMs * 3) / 5));
        guards.add(guardRecord(viewerUids.get(6), "Captain", 1, "ACTIVATION", startMs + (durationMs * 2) / 3));
        guards.add(guardRecord(viewerUids.get(7), "Captain", 1, "RENEWAL", startMs + (durationMs * 3) / 4));
        guards.add(guardRecord(viewerUids.get(8), "Captain", 1, "ACTIVATION", startMs + (durationMs * 4) / 5));

        List<JSONObject> enters = new ArrayList<>();
        for (int i = 0; i < 160; i++) {
            JSONObject en = new JSONObject();
            en.put("sender", viewerUids.get(i % viewerUids.size()));
            en.put("timestamp", startMs + (long) ((durationMs * (i + 1.0)) / 162.0));
            enters.add(en);
        }

        Map<String, Integer> customCounts = Map.of(
                "BeforeFansCount", 128400,
                "AfterFansCount", 128965,
                "BeforeFansMedalCount", 1842,
                "AfterFansMedalCount", 1879,
                "BeforeGuardCount", 126,
                "AfterGuardCount", 134
        );

        return (LiveDataService) java.lang.reflect.Proxy.newProxyInstance(
                LiveDataService.class.getClassLoader(),
                new Class<?>[]{LiveDataService.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getLiveStartTime" -> Optional.of(startMs);
                    case "getLiveEndTime" -> Optional.of(endMs);
                    case "getCustomObject" -> {
                        if (args != null && args.length >= 2 && args[1] instanceof String[] keys && keys.length >= 2) {
                            yield Optional.ofNullable(customCounts.get(keys[1]));
                        }
                        yield Optional.empty();
                    }
                    case "getDanmu" -> danmus;
                    case "getEmoji" -> emojis;
                    case "getRandomGift" -> boxes;
                    case "getFreeGift" -> freeGifts;
                    case "getPaidGift" -> paidGifts;
                    case "getSuperChat" -> superChats;
                    case "getMemberShip" -> guards;
                    case "getEnterRoom" -> enters;
                    case "getFollow", "getLike", "getShare" -> List.of();
                    default -> defaultReturnValue(method.getReturnType());
                }
        );
    }

    private static JSONObject guardRecord(String senderUid, String guardType, long months, String operateType, long ts) {
        JSONObject g = new JSONObject();
        g.put("sender", senderUid);
        g.put("type", guardType);
        g.put("count", months);
        g.put("operateType", operateType);
        g.put("timestamp", ts);
        return g;
    }

    private Map<String, String> buildViewerNames() {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < VIEWER_NAMES.length; i++) {
            map.put(String.valueOf(100001 + i), VIEWER_NAMES[i]);
        }
        return map;
    }

    private Map<String, String> buildViewerFaces(Set<String> uids) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String uid : uids) {
            map.put(uid, "preview://avatar/" + uid);
        }
        return map;
    }

    private BufferedImage getSyntheticAvatar(String key) {
        return this.syntheticAvatarCache.computeIfAbsent(key, k -> {
            int hash = Math.abs(k.hashCode());
            Color c1 = AVATAR_PALETTE[hash % AVATAR_PALETTE.length];
            Color c2 = AVATAR_PALETTE[(hash + 3) % AVATAR_PALETTE.length];
            BufferedImage img = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setPaint(new GradientPaint(0, 0, c1, 128, 128, c2));
                g.fillRect(0, 0, 128, 128);
                g.setColor(new Color(255, 255, 255, 45));
                g.fillOval(-18, -18, 96, 96);
                g.setColor(Color.WHITE);
                g.setFont(new Font("SansSerif", Font.BOLD, 44));
                String glyph = k.contains("up-") ? "UP" : String.valueOf((char) ('A' + (hash % 26)));
                FontMetrics fm = g.getFontMetrics();
                int x = (128 - fm.stringWidth(glyph)) / 2;
                int y = ((128 - fm.getHeight()) / 2) + fm.getAscent();
                g.drawString(glyph, x, y);
            } finally {
                g.dispose();
            }
            return img;
        });
    }

    private ClassLoader resolveBilibiliClassLoader() {
        // 1. Prefer the exact classloader from the loaded BilibiliLiveReportPainterFactory bean
        if (this.applicationContext != null) {
            for (String beanName : this.applicationContext.getBeanDefinitionNames()) {
                try {
                    Class<?> type = this.applicationContext.getType(beanName, false);
                    if (type != null && (FACTORY_CLASS.equals(type.getName()) || WORDCLOUD_CLASS.equals(type.getName()))) {
                        return type.getClassLoader();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        // 2. Fallback to checking standard classloaders
        List<ClassLoader> candidates = new ArrayList<>();
        if (this.applicationContext != null && this.applicationContext.getClassLoader() != null) {
            candidates.add(this.applicationContext.getClassLoader());
        }
        if (Thread.currentThread().getContextClassLoader() != null) {
            candidates.add(Thread.currentThread().getContextClassLoader());
        }
        candidates.add(getClass().getClassLoader());
        for (ClassLoader cl : candidates) {
            try {
                Class.forName(PAINTER_CLASS, false, cl);
                return cl;
            } catch (ClassNotFoundException ignored) {
            }
        }
        return null;
    }

    private static void validatePngBase64(String base64) {
        byte[] decoded = Base64.getDecoder().decode(base64);
        if (decoded.length < PNG_MAGIC.length) {
            throw new IllegalStateException("生成的预览图片不是有效的 PNG 格式");
        }
        for (int i = 0; i < PNG_MAGIC.length; i++) {
            if (decoded[i] != PNG_MAGIC[i]) {
                throw new IllegalStateException("生成的预览图片文件头不是 PNG 签名");
            }
        }
    }

    private static Object defaultReturnValue(Class<?> returnType) {
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        if (returnType == double.class) {
            return 0.0d;
        }
        if (returnType == Optional.class) {
            return Optional.empty();
        }
        if (returnType == List.class) {
            return List.of();
        }
        if (returnType == Map.class) {
            return Map.of();
        }
        return null;
    }
}
