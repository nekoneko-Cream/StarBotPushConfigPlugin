package com.starbot.pushconfig.migration;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Canonical schema for official StarBot 3.0-beta12 push handlers and Bilibili live report config.
 */
public final class Beta12ReportSchema {
    public static final String DEFAULT_TARGET_PLATFORM = "qq-onebot";
    public static final String DEFAULT_LIVE_PLATFORM = "bilibili";
    public static final int DEFAULT_RANKING_LIMIT = 5;
    public static final int UI_RANKING_MAX = 20;

    public static final String HANDLER_LIVE_ON = "com.starlwr.bot.bilibili.handler.BilibiliLiveOnPushHandler";
    public static final String HANDLER_LIVE_OFF = "com.starlwr.bot.bilibili.handler.BilibiliLiveOffPushHandler";
    public static final String HANDLER_DYNAMIC = "com.starlwr.bot.bilibili.handler.BilibiliDynamicPushHandler";

    public static final String EVENT_LIVE_ON = "com.starlwr.bot.bilibili.event.live.BilibiliLiveOnEvent";
    public static final String EVENT_LIVE_OFF = "com.starlwr.bot.bilibili.event.live.BilibiliLiveOffEvent";
    public static final String EVENT_DYNAMIC = "com.starlwr.bot.bilibili.event.dynamic.BilibiliDynamicUpdateEvent";

    public static final Map<String, String> LEGACY_EVENT_TO_HANDLER = Map.of(
            EVENT_LIVE_ON, HANDLER_LIVE_ON,
            EVENT_LIVE_OFF, HANDLER_LIVE_OFF,
            EVENT_DYNAMIC, HANDLER_DYNAMIC
    );

    public static final Map<String, String> LEGACY_EVENT_SIMPLE_TO_HANDLER = Map.of(
            "BilibiliLiveOnEvent", HANDLER_LIVE_ON,
            "BilibiliLiveOffEvent", HANDLER_LIVE_OFF,
            "BilibiliLiveReportEvent", HANDLER_LIVE_OFF,
            "BilibiliDynamicUpdateEvent", HANDLER_DYNAMIC
    );

    public static final String DEFAULT_LIVE_ON_MESSAGE = "{uname} 正在直播 {title}\n{url}{next}{cover}";
    public static final String DEFAULT_LIVE_ON_RECONNECT_MESSAGE = "检测到下播后短时间内重新开播,本次开播不再重复通知";
    public static final String DEFAULT_LIVE_OFF_MESSAGE = "{uname} 直播结束了{next}{picture}";
    public static final String DEFAULT_DYNAMIC_MESSAGE = "{uname} {action}\n{url}{next}{picture}";

    public record ReportFieldDef(String key, String label, boolean ranking, String groupKey) {
    }

    public record ReportGroupDef(String key, String label, String sequenceKey, List<ReportFieldDef> fields) {
    }

    public record DynamicTypeDef(String type, String label) {
    }

    public static final List<String> DEFAULT_SEQUENCE = List.of(
            "changeInfo",
            "danmuAnalysis",
            "boxAnalysis",
            "giftAnalysis",
            "superChatAnalysis",
            "guardAnalysis",
            "enterRoomAnalysis"
    );

    public static final Set<String> SUPPORTED_SEQUENCE_SET = Collections.unmodifiableSet(new LinkedHashSet<>(DEFAULT_SEQUENCE));

    public static final Set<String> REMOVED_BETA10_SEQUENCE_KEYS = Set.of(
            "likeAnalysis",
            "shareAnalysis"
    );

    public static final Set<String> REMOVED_BETA10_REPORT_FIELDS = Set.of(
            "enableLikeAnalysis",
            "showLikeDetails",
            "likeRankingLimit",
            "showLikeGrowthChart",
            "showLikeInteractionChart",
            "enableShareAnalysis",
            "showShareDetails",
            "showShareGrowthChart",
            "showShareInteractionChart"
    );

    public static final List<ReportGroupDef> REPORT_GROUPS;
    public static final Map<String, ReportFieldDef> REPORT_FIELD_MAP;
    public static final Set<String> ALL_REPORT_MODULE_KEYS;
    public static final Set<String> RANKING_LIMIT_FIELDS;

    public static final List<DynamicTypeDef> DYNAMIC_TYPES = List.of(
            new DynamicTypeDef("DYNAMIC_TYPE_AV", "投稿视频"),
            new DynamicTypeDef("DYNAMIC_TYPE_DRAW", "图文动态"),
            new DynamicTypeDef("DYNAMIC_TYPE_WORD", "纯文字动态"),
            new DynamicTypeDef("DYNAMIC_TYPE_FORWARD", "转发动态"),
            new DynamicTypeDef("DYNAMIC_TYPE_ARTICLE", "专栏文章"),
            new DynamicTypeDef("DYNAMIC_TYPE_COMMON_SQUARE", "通用卡片"),
            new DynamicTypeDef("DYNAMIC_TYPE_LIVE", "直播间分享"),
            new DynamicTypeDef("DYNAMIC_TYPE_LIVE_RCMD", "直播推荐"),
            new DynamicTypeDef("DYNAMIC_TYPE_PGC_UNION", "番剧 / 影视"),
            new DynamicTypeDef("DYNAMIC_TYPE_UGC_SEASON", "合集更新")
    );

    public static final Map<String, String> V2_REPORT_FIELD_MAP;

    static {
        List<ReportGroupDef> groups = new ArrayList<>();
        groups.add(group("enableBasicInfo", "基本信息", null,
                field("showLiveArea", "直播分区", false, "enableBasicInfo"),
                field("showLiveTitle", "直播标题", false, "enableBasicInfo"),
                field("showLiveTime", "直播时长", false, "enableBasicInfo")
        ));
        groups.add(group("enableChangeInfo", "数据变动", "changeInfo",
                field("showFansChange", "粉丝变动", false, "enableChangeInfo"),
                field("showFansMedalChange", "粉丝团变动", false, "enableChangeInfo"),
                field("showGuardChange", "大航海变动", false, "enableChangeInfo")
        ));
        groups.add(group("enableDanmuAnalysis", "弹幕分析", "danmuAnalysis",
                field("showDanmuDetails", "弹幕详情（条数 / 人数）", false, "enableDanmuAnalysis"),
                field("danmuRankingLimit", "弹幕排行榜人数", true, "enableDanmuAnalysis"),
                field("showDanmuGrowthChart", "弹幕累计曲线图", false, "enableDanmuAnalysis"),
                field("showDanmuInteractionChart", "弹幕互动曲线图", false, "enableDanmuAnalysis"),
                field("showDanmuTypeDistributionChart", "弹幕类型分布图", false, "enableDanmuAnalysis"),
                field("showDanmuSenderDistributionChart", "发送弹幕观众分布图", false, "enableDanmuAnalysis"),
                field("showDanmuWordCloud", "弹幕词云", false, "enableDanmuAnalysis")
        ));
        groups.add(group("enableBoxAnalysis", "盲盒分析", "boxAnalysis",
                field("showBoxDetails", "盲盒数量详情", false, "enableBoxAnalysis"),
                field("showBoxProfitDetails", "盲盒盈亏详情", false, "enableBoxAnalysis"),
                field("boxRankingLimit", "盲盒数量排行榜人数", true, "enableBoxAnalysis"),
                field("boxProfitRankingLimit", "盲盒盈亏排行榜人数", true, "enableBoxAnalysis"),
                field("showBoxGrowthChart", "盲盒数量累计曲线图", false, "enableBoxAnalysis"),
                field("showBoxInteractionChart", "盲盒数量互动曲线图", false, "enableBoxAnalysis"),
                field("showBoxProfitGrowthChart", "盲盒盈亏累计曲线图", false, "enableBoxAnalysis"),
                field("showBoxProfitInteractionChart", "盲盒盈亏互动曲线图", false, "enableBoxAnalysis"),
                field("showBoxProfitDistributionChart", "盲盒盈亏分布图", false, "enableBoxAnalysis"),
                field("showBoxGiftDistributionChart", "盲盒爆出礼物分布图", false, "enableBoxAnalysis")
        ));
        groups.add(group("enableGiftAnalysis", "礼物分析", "giftAnalysis",
                field("showGiftDetails", "礼物价值详情", false, "enableGiftAnalysis"),
                field("giftRankingLimit", "礼物排行榜人数", true, "enableGiftAnalysis"),
                field("showGiftGrowthChart", "礼物累计曲线图", false, "enableGiftAnalysis"),
                field("showGiftInteractionChart", "礼物互动曲线图", false, "enableGiftAnalysis"),
                field("showGiftTypeDistributionChart", "礼物类型分布图", false, "enableGiftAnalysis")
        ));
        groups.add(group("enableSuperChatAnalysis", "SC（醒目留言）分析", "superChatAnalysis",
                field("showSuperChatDetails", "SC 金额详情", false, "enableSuperChatAnalysis"),
                field("superChatRankingLimit", "SC 排行榜人数", true, "enableSuperChatAnalysis"),
                field("showSuperChatGrowthChart", "SC 累计曲线图", false, "enableSuperChatAnalysis"),
                field("showSuperChatInteractionChart", "SC 互动曲线图", false, "enableSuperChatAnalysis")
        ));
        groups.add(group("enableGuardAnalysis", "大航海分析", "guardAnalysis",
                field("showGuardDetails", "大航海统计详情", false, "enableGuardAnalysis"),
                field("showGuardList", "本场开通大航海观众名单", false, "enableGuardAnalysis"),
                field("showGuardOperateTypeMonthDistributionChart", "开通类型分布图（按月）", false, "enableGuardAnalysis"),
                field("showGuardOperateTypeUserDistributionChart", "开通类型分布图（按人数）", false, "enableGuardAnalysis")
        ));
        groups.add(group("enableEnterRoomAnalysis", "进房分析", "enterRoomAnalysis",
                field("showEnterRoomDetails", "进房人次详情", false, "enableEnterRoomAnalysis"),
                field("showEnterRoomGrowthChart", "进房累计曲线图", false, "enableEnterRoomAnalysis"),
                field("showEnterRoomInteractionChart", "进房互动曲线图", false, "enableEnterRoomAnalysis")
        ));
        REPORT_GROUPS = Collections.unmodifiableList(groups);

        Map<String, ReportFieldDef> fieldMap = new LinkedHashMap<>();
        Set<String> allKeys = new LinkedHashSet<>();
        Set<String> rankings = new LinkedHashSet<>();
        allKeys.add("sequence");
        for (ReportGroupDef g : REPORT_GROUPS) {
            allKeys.add(g.key());
            for (ReportFieldDef f : g.fields()) {
                fieldMap.put(f.key(), f);
                allKeys.add(f.key());
                if (f.ranking()) {
                    rankings.add(f.key());
                }
            }
        }
        REPORT_FIELD_MAP = Collections.unmodifiableMap(fieldMap);
        ALL_REPORT_MODULE_KEYS = Collections.unmodifiableSet(allKeys);
        RANKING_LIMIT_FIELDS = Collections.unmodifiableSet(rankings);

        Map<String, String> v2Map = new LinkedHashMap<>();
        v2Map.put("time", "showLiveTime");
        v2Map.put("fans_change", "showFansChange");
        v2Map.put("fans_medal_change", "showFansMedalChange");
        v2Map.put("guard_change", "showGuardChange");
        v2Map.put("danmu", "showDanmuDetails");
        v2Map.put("box", "showBoxDetails");
        v2Map.put("gift", "showGiftDetails");
        v2Map.put("sc", "showSuperChatDetails");
        v2Map.put("guard", "showGuardDetails");
        v2Map.put("danmu_ranking", "danmuRankingLimit");
        v2Map.put("box_ranking", "boxRankingLimit");
        v2Map.put("box_profit_ranking", "boxProfitRankingLimit");
        v2Map.put("gift_ranking", "giftRankingLimit");
        v2Map.put("sc_ranking", "superChatRankingLimit");
        v2Map.put("guard_list", "showGuardList");
        v2Map.put("box_profit_diagram", "showBoxProfitGrowthChart");
        v2Map.put("danmu_diagram", "showDanmuInteractionChart");
        v2Map.put("box_diagram", "showBoxInteractionChart");
        v2Map.put("gift_diagram", "showGiftInteractionChart");
        v2Map.put("sc_diagram", "showSuperChatInteractionChart");
        v2Map.put("danmu_cloud", "showDanmuWordCloud");
        V2_REPORT_FIELD_MAP = Collections.unmodifiableMap(v2Map);
    }

    private Beta12ReportSchema() {
    }

    private static ReportGroupDef group(String key, String label, String sequenceKey, ReportFieldDef... fields) {
        return new ReportGroupDef(key, label, sequenceKey, List.of(fields));
    }

    private static ReportFieldDef field(String key, String label, boolean ranking, String groupKey) {
        return new ReportFieldDef(key, label, ranking, groupKey);
    }

    public static JSONObject defaultReportModules() {
        JSONObject modules = new JSONObject();
        modules.put("sequence", new JSONArray(DEFAULT_SEQUENCE));
        for (ReportGroupDef g : REPORT_GROUPS) {
            modules.put(g.key(), true);
            for (ReportFieldDef f : g.fields()) {
                modules.put(f.key(), f.ranking() ? DEFAULT_RANKING_LIMIT : true);
            }
        }
        return modules;
    }

    public static JSONObject emptyReportModules() {
        JSONObject modules = new JSONObject();
        modules.put("sequence", new JSONArray(DEFAULT_SEQUENCE));
        for (ReportGroupDef g : REPORT_GROUPS) {
            modules.put(g.key(), false);
            for (ReportFieldDef f : g.fields()) {
                modules.put(f.key(), f.ranking() ? 0 : false);
            }
        }
        return modules;
    }

    public static JSONObject defaultLiveOnParams() {
        JSONObject params = new JSONObject();
        params.put("at_all", false);
        params.put("message", DEFAULT_LIVE_ON_MESSAGE);
        params.put("reconnect_message", DEFAULT_LIVE_ON_RECONNECT_MESSAGE);
        return params;
    }

    public static JSONObject defaultLiveOffParams(boolean withPicture) {
        JSONObject params = new JSONObject();
        params.put("at_all", false);
        params.put("message", withPicture ? DEFAULT_LIVE_OFF_MESSAGE : "{uname} 直播结束了");
        params.put("modules", defaultReportModules());
        return params;
    }

    public static JSONObject defaultDynamicParams() {
        JSONObject params = new JSONObject();
        params.put("at_all", false);
        params.put("message", DEFAULT_DYNAMIC_MESSAGE);
        params.put("white_list", new JSONArray());
        params.put("black_list", new JSONArray());
        params.put("only_self_origin", false);
        return params;
    }

    public static JSONObject toMetadataJson() {
        JSONObject schema = new JSONObject();
        schema.put("defaultTargetPlatform", DEFAULT_TARGET_PLATFORM);
        schema.put("defaultLivePlatform", DEFAULT_LIVE_PLATFORM);
        schema.put("defaultRankingLimit", DEFAULT_RANKING_LIMIT);
        schema.put("uiRankingMax", UI_RANKING_MAX);
        schema.put("defaultSequence", new ArrayList<>(DEFAULT_SEQUENCE));
        schema.put("removedBeta10SequenceKeys", new ArrayList<>(REMOVED_BETA10_SEQUENCE_KEYS));
        schema.put("removedBeta10ReportFields", new ArrayList<>(REMOVED_BETA10_REPORT_FIELDS));

        JSONObject handlers = new JSONObject();
        handlers.put("live_on", HANDLER_LIVE_ON);
        handlers.put("live_off", HANDLER_LIVE_OFF);
        handlers.put("dynamic_update", HANDLER_DYNAMIC);
        schema.put("knownHandlers", handlers);

        JSONObject defaults = new JSONObject();
        defaults.put(HANDLER_LIVE_ON, defaultLiveOnParams());
        defaults.put(HANDLER_LIVE_OFF, defaultLiveOffParams(true));
        defaults.put(HANDLER_DYNAMIC, defaultDynamicParams());
        schema.put("defaultHandlerParams", defaults);

        JSONArray groupsArr = new JSONArray();
        for (ReportGroupDef g : REPORT_GROUPS) {
            JSONObject gObj = new JSONObject();
            gObj.put("key", g.key());
            gObj.put("label", g.label());
            gObj.put("sequence", g.sequenceKey());
            JSONArray fieldsArr = new JSONArray();
            for (ReportFieldDef f : g.fields()) {
                JSONObject fObj = new JSONObject();
                fObj.put("key", f.key());
                fObj.put("label", f.label());
                fObj.put("ranking", f.ranking());
                fieldsArr.add(fObj);
            }
            gObj.put("fields", fieldsArr);
            groupsArr.add(gObj);
        }
        schema.put("reportGroups", groupsArr);

        JSONArray dynArr = new JSONArray();
        for (DynamicTypeDef d : DYNAMIC_TYPES) {
            JSONObject dObj = new JSONObject();
            dObj.put("type", d.type());
            dObj.put("label", d.label());
            dynArr.add(dObj);
        }
        schema.put("dynamicTypes", dynArr);
        return schema;
    }
}
