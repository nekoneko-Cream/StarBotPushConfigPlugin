package com.starbot.pushconfig.migration;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import com.starlwr.bot.core.plugin.StarBotComponent;
import com.starlwr.bot.core.push.handler.StarBotEventHandler;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Detects and converts StarBot 2.0 and StarBot 3.0 push configurations to official StarBot 3.0-beta12 format.
 */
@StarBotComponent
public class PushConfigMigrationService {
    private static final Pattern DIGITS_1_TO_20 = Pattern.compile("^\\d{1,20}$");
    private static final Pattern QQ_PATTERN = Pattern.compile("^[1-9]\\d{4,19}$");
    private static final Pattern ZERO_ONLY = Pattern.compile("^0+$");
    private static final Pattern V2_AT_USER = Pattern.compile("\\{at(\\d+)\\}");

    private final ObjectProvider<StarBotEventHandler> handlerProvider;

    public PushConfigMigrationService() {
        this(null);
    }

    @Autowired
    public PushConfigMigrationService(ObjectProvider<StarBotEventHandler> handlerProvider) {
        this.handlerProvider = handlerProvider;
    }

    public enum FormatVersion {
        V2,
        V3
    }

    public record ConversionOptions(
            String defaultPlatform,
            Map<String, String> botPlatforms,
            boolean stripRemovedBeta10Fields
    ) {
        public static ConversionOptions of(String defaultPlatform, Map<String, String> botPlatforms) {
            return new ConversionOptions(
                    StringUtils.isBlank(defaultPlatform) ? Beta12ReportSchema.DEFAULT_TARGET_PLATFORM : defaultPlatform.strip(),
                    botPlatforms == null ? Map.of() : botPlatforms,
                    true
            );
        }
    }

    public record ConversionResult(
            FormatVersion sourceVersion,
            JSONArray users,
            List<String> warnings,
            int userCount,
            int targetCount,
            int messageCount
    ) {
        public String toPrettyJson() {
            return JSON.toJSONString(this.users, JSONWriter.Feature.PrettyFormat);
        }
    }

    /**
     * Inspect raw JSON text and determine whether it is StarBot 2.0 or StarBot 3.0 format.
     */
    public FormatVersion detectVersion(String rawJson) {
        JSONArray array = parseRootArray(rawJson);
        return detectVersion(array);
    }

    public FormatVersion detectVersion(JSONArray root) {
        if (root == null) {
            throw new IllegalArgumentException("配置根节点必须是 JSON 数组");
        }
        boolean hasV2 = false;
        boolean hasV3 = false;
        for (int i = 0; i < root.size(); i++) {
            Object item = root.get(i);
            if (!(item instanceof JSONObject obj)) {
                throw new IllegalArgumentException("配置第 " + (i + 1) + " 项必须是 JSON 对象");
            }
            boolean isOld = obj.containsKey("qq") || obj.containsKey("ups");
            if (isOld) {
                hasV2 = true;
            } else {
                hasV3 = true;
            }
        }
        if (hasV2 && hasV3) {
            throw new IllegalArgumentException("不能在同一个文件中混合存放 StarBot 2.0 与 3.0 格式的配置");
        }
        return hasV2 ? FormatVersion.V2 : FormatVersion.V3;
    }

    /**
     * Checks whether a StarBot 3.0 JSON config still uses legacy {@code event} fields instead of beta12 {@code handler}.
     */
    public boolean hasLegacyV3EventFormat(String rawJson) {
        JSONArray array = parseRootArray(rawJson);
        return hasLegacyV3EventFormat(array);
    }

    public boolean hasLegacyV3EventFormat(JSONArray root) {
        if (root == null || detectVersion(root) != FormatVersion.V3) {
            return false;
        }
        for (int i = 0; i < root.size(); i++) {
            Object uObj = root.get(i);
            if (!(uObj instanceof JSONObject user)) {
                continue;
            }
            Object tObj = user.get("targets");
            if (!(tObj instanceof JSONArray targets)) {
                continue;
            }
            for (int t = 0; t < targets.size(); t++) {
                Object targetItem = targets.get(t);
                if (!(targetItem instanceof JSONObject target)) {
                    continue;
                }
                Object mObj = target.get("messages");
                if (!(mObj instanceof JSONArray messages)) {
                    continue;
                }
                for (int m = 0; m < messages.size(); m++) {
                    Object msgItem = messages.get(m);
                    if (msgItem instanceof JSONObject msg && msg.containsKey("event")) {
                        Object ev = msg.get("event");
                        if (ev instanceof String s && StringUtils.isNotBlank(s)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Resolves a legacy StarBot 3.0 {@code event} class name to its StarBot 3.0-beta12 {@code handler} class name.
     */
    public String resolveLegacyEventHandler(String eventClassName) {
        if (StringUtils.isBlank(eventClassName)) {
            return null;
        }
        String trimmed = eventClassName.strip();
        String mapped = Beta12ReportSchema.LEGACY_EVENT_TO_HANDLER.get(trimmed);
        if (mapped != null) {
            return mapped;
        }
        if (this.handlerProvider != null) {
            Set<String> matches = new LinkedHashSet<>();
            try {
                this.handlerProvider.stream().forEach(handler -> {
                    if (handler != null) {
                        Class<?> eventType = handler.getEventType();
                        if (eventType != null && trimmed.equals(eventType.getName())) {
                            matches.add(handler.getClass().getName());
                        }
                    }
                });
            } catch (RuntimeException ignored) {
            }
            if (matches.size() == 1) {
                return matches.iterator().next();
            }
        }
        int lastDot = trimmed.lastIndexOf('.');
        String simpleName = lastDot >= 0 ? trimmed.substring(lastDot + 1) : trimmed;
        return Beta12ReportSchema.LEGACY_EVENT_SIMPLE_TO_HANDLER.get(simpleName);
    }

    /**
     * Converts raw StarBot 2.0 or 3.0 JSON into official StarBot 3.0-beta12 JSONArray.
     */
    public ConversionResult convert(String rawJson, ConversionOptions options) {
        JSONArray root = parseRootArray(rawJson);
        FormatVersion version = detectVersion(root);
        ConversionOptions opts = options != null
                ? options
                : ConversionOptions.of(Beta12ReportSchema.DEFAULT_TARGET_PLATFORM, Map.of());
        if (version == FormatVersion.V2) {
            return convertV2(root, opts);
        }
        return normalizeV3(root, opts.stripRemovedBeta10Fields());
    }

    /**
     * Extracts all active bot QQ numbers from a StarBot 2.0 config.
     */
    public List<String> extractActiveV2Bots(String rawJson) {
        JSONArray root = parseRootArray(rawJson);
        if (detectVersion(root) != FormatVersion.V2) {
            return List.of();
        }
        List<String> bots = new ArrayList<>();
        for (int i = 0; i < root.size(); i++) {
            JSONObject bot = root.getJSONObject(i);
            String qq = normalizeQq(bot.get("qq"), "机器人[" + i + "].qq");
            JSONArray ups = bot.getJSONArray("ups");
            if (ups != null && hasAnyTargets(ups)) {
                bots.add(qq);
            }
        }
        return bots;
    }

    public static String migratePlaceholders(String text) {
        if (text == null) {
            return "";
        }
        String result = text.replace("{atall}", "{at=all}");
        result = V2_AT_USER.matcher(result).replaceAll("{at=$1}");
        result = result.replace("{urlpic=", "{image_url=")
                .replace("{pathpic=", "{image_path=")
                .replace("{base64pic=", "{image_base64=");
        return result;
    }

    /**
     * Combines existing and incoming beta12 user arrays according to writeMode ("replace" or "merge").
     */
    public JSONArray combineUsers(JSONArray existing, JSONArray incoming, String writeMode) {
        JSONArray safeIncoming = incoming == null ? new JSONArray() : JSON.parseArray(incoming.toJSONString());
        if (!"merge".equalsIgnoreCase(writeMode) || existing == null || existing.isEmpty()) {
            return safeIncoming;
        }
        JSONArray merged = JSON.parseArray(existing.toJSONString());
        Map<String, JSONObject> userIndex = new LinkedHashMap<>();
        for (int i = 0; i < merged.size(); i++) {
            JSONObject u = merged.getJSONObject(i);
            userIndex.put(userKey(u), u);
        }
        for (int i = 0; i < safeIncoming.size(); i++) {
            JSONObject inUser = safeIncoming.getJSONObject(i);
            String uKey = userKey(inUser);
            JSONObject curUser = userIndex.get(uKey);
            if (curUser == null) {
                merged.add(inUser);
                userIndex.put(uKey, inUser);
                continue;
            }
            if (inUser.containsKey("enabled")) {
                curUser.put("enabled", inUser.getBoolean("enabled"));
            }
            JSONArray curTargets = curUser.getJSONArray("targets");
            if (curTargets == null) {
                curTargets = new JSONArray();
                curUser.put("targets", curTargets);
            }
            Map<String, Integer> targetIndex = new LinkedHashMap<>();
            for (int t = 0; t < curTargets.size(); t++) {
                targetIndex.put(targetKey(curTargets.getJSONObject(t)), t);
            }
            JSONArray inTargets = inUser.getJSONArray("targets");
            if (inTargets != null) {
                for (int t = 0; t < inTargets.size(); t++) {
                    JSONObject inTarget = inTargets.getJSONObject(t);
                    String tKey = targetKey(inTarget);
                    Integer existingIdx = targetIndex.get(tKey);
                    if (existingIdx == null) {
                        targetIndex.put(tKey, curTargets.size());
                        curTargets.add(inTarget);
                    } else {
                        curTargets.set(existingIdx, inTarget);
                    }
                }
            }
        }
        return merged;
    }

    private ConversionResult convertV2(JSONArray botsArray, ConversionOptions options) {
        Set<String> warnings = new LinkedHashSet<>();
        Set<String> seenBots = new LinkedHashSet<>();
        List<JSONObject> parsedBots = new ArrayList<>();
        List<String> activeBotQqs = new ArrayList<>();

        for (int i = 0; i < botsArray.size(); i++) {
            JSONObject bot = requireObject(botsArray.get(i), "机器人[" + i + "]");
            String qq = normalizeQq(bot.get("qq"), "机器人[" + i + "].qq");
            if (!seenBots.add(qq)) {
                throw new IllegalArgumentException("2.0 配置存在重复的机器人 QQ: " + qq);
            }
            JSONArray ups = requireArray(bot.get("ups"), "机器人[" + qq + "].ups");
            JSONObject normalizedBot = new JSONObject();
            normalizedBot.put("qq", qq);
            normalizedBot.put("ups", ups);
            parsedBots.add(normalizedBot);
            if (hasAnyTargets(ups)) {
                activeBotQqs.add(qq);
            }
        }

        Map<String, String> mappedPlatforms = new LinkedHashMap<>();
        if (options.botPlatforms() != null) {
            for (Map.Entry<String, String> entry : options.botPlatforms().entrySet()) {
                if (StringUtils.isNotBlank(entry.getKey()) && StringUtils.isNotBlank(entry.getValue())) {
                    mappedPlatforms.put(entry.getKey().strip(), entry.getValue().strip());
                }
            }
        }

        String fallbackPlatform = activeBotQqs.size() <= 1
                ? (StringUtils.isBlank(options.defaultPlatform()) ? Beta12ReportSchema.DEFAULT_TARGET_PLATFORM : options.defaultPlatform().strip())
                : "";

        List<String> missingBots = new ArrayList<>();
        Map<String, String> resolvedBotRoutes = new LinkedHashMap<>();
        Map<String, String> routeOwner = new LinkedHashMap<>();

        for (String qq : activeBotQqs) {
            String route = mappedPlatforms.getOrDefault(qq, fallbackPlatform);
            if (StringUtils.isBlank(route)) {
                missingBots.add(qq);
            } else {
                String previousOwner = routeOwner.putIfAbsent(route, qq);
                if (previousOwner != null && !previousOwner.equals(qq)) {
                    throw new IllegalArgumentException("多个 2.0 机器人 (" + previousOwner + " 与 " + qq + ") 不能映射到同一个 3.0 发送平台 \"" + route + "\"，请为每个机器人指定独立发送平台");
                }
                resolvedBotRoutes.put(qq, route);
            }
        }

        if (!missingBots.isEmpty()) {
            throw new MissingBotPlatformMappingException(
                    "检测到多机器人 StarBot 2.0 配置，请先为以下机器人 QQ 指定对应的 3.0 发送平台：" + String.join(", ", missingBots),
                    missingBots,
                    activeBotQqs.size()
            );
        }

        List<JSONObject> convertedUsers = new ArrayList<>();
        for (JSONObject bot : parsedBots) {
            String qq = bot.getString("qq");
            String targetPlatform = resolvedBotRoutes.getOrDefault(qq, StringUtils.isBlank(fallbackPlatform) ? Beta12ReportSchema.DEFAULT_TARGET_PLATFORM : fallbackPlatform);
            JSONArray ups = bot.getJSONArray("ups");
            for (int uIdx = 0; uIdx < ups.size(); uIdx++) {
                JSONObject up = requireObject(ups.get(uIdx), "机器人[" + qq + "].ups[" + uIdx + "]");
                String uid = normalizeNumericIdentifier(up.get("uid"), "机器人[" + qq + "].ups[" + uIdx + "].uid");
                JSONArray v2Targets = up.containsKey("targets") && up.get("targets") != null
                        ? requireArray(up.get("targets"), "主播[" + uid + "].targets")
                        : new JSONArray();

                JSONObject v3User = new JSONObject();
                v3User.put("uid", uid);
                v3User.put("platform", Beta12ReportSchema.DEFAULT_LIVE_PLATFORM);
                v3User.put("enabled", true);

                JSONArray v3Targets = new JSONArray();
                for (int tIdx = 0; tIdx < v2Targets.size(); tIdx++) {
                    JSONObject v2Target = requireObject(v2Targets.get(tIdx), "主播[" + uid + "].targets[" + tIdx + "]");
                    int type = parseTargetType(v2Target.containsKey("type") ? v2Target.get("type") : 1, "主播[" + uid + "].targets[" + tIdx + "].type");
                    String num = normalizeNumericIdentifier(v2Target.get("id"), "主播[" + uid + "].targets[" + tIdx + "].id");

                    JSONObject v3Target = new JSONObject();
                    v3Target.put("platform", targetPlatform);
                    v3Target.put("type", type);
                    v3Target.put("num", num);
                    v3Target.put("enabled", true);

                    JSONArray messages = new JSONArray();
                    convertV2Section(v2Target, "live_on", type, uid, num, messages, warnings);
                    convertV2Section(v2Target, "live_off", type, uid, num, messages, warnings);
                    convertV2LiveReport(v2Target, type, uid, num, messages, warnings);
                    convertV2Section(v2Target, "dynamic_update", type, uid, num, messages, warnings);

                    v3Target.put("messages", messages);
                    v3Targets.add(v3Target);
                }
                v3User.put("targets", v3Targets);
                convertedUsers.add(v3User);
            }
        }

        JSONArray deduped = deduplicateUsers(convertedUsers);
        return buildResult(FormatVersion.V2, deduped, new ArrayList<>(warnings));
    }

    private void convertV2Section(
            JSONObject v2Target,
            String sectionKey,
            int targetType,
            String uid,
            String num,
            JSONArray outMessages,
            Set<String> warnings
    ) {
        Object rawSection = v2Target.get(sectionKey);
        if (rawSection == null) {
            return;
        }
        JSONObject section = requireObject(rawSection, "主播[" + uid + "]目标[" + num + "]." + sectionKey);
        boolean enabled = parseBoolean(section.get("enabled"), false, sectionKey + ".enabled");
        Object rawMsg = section.get("message");
        String messageText = rawMsg == null ? "" : requireString(rawMsg, sectionKey + ".message");
        boolean hadAtAll = messageText.contains("{atall}") || messageText.contains("{at=all}");
        boolean atAll = false;
        String cleanedText = messageText;
        if (hadAtAll) {
            if (targetType == 1) {
                atAll = true;
            } else {
                warnings.add("好友目标 " + num + " 的 " + sectionKey + " 包含 {atall}，StarBot 3.0 好友私聊场景下已自动关闭 at_all");
            }
            // Strip leading {atall} / {at=all} along with an optional immediate line break, and any remaining occurrences
            cleanedText = cleanedText.replaceFirst("^\\{(?:atall|at=all)\\}(?:\\r?\\n)?", "");
            cleanedText = cleanedText.replace("{atall}", "").replace("{at=all}", "");
        }
        String migrated = migratePlaceholders(cleanedText);

        if (targetType == 0 && Pattern.compile("\\{at=\\d+\\}").matcher(migrated).find()) {
            warnings.add("好友目标 " + num + " 的 " + sectionKey + " 包含 @ 占位符，StarBot 3.0 好友私聊场景下 @ 不会生效");
        }

        JSONObject msg = new JSONObject();
        JSONObject params = new JSONObject();
        params.put("at_all", atAll);
        params.put("message", migrated);

        switch (sectionKey) {
            case "live_on" -> {
                msg.put("handler", Beta12ReportSchema.HANDLER_LIVE_ON);
                params.put("reconnect_message", Beta12ReportSchema.DEFAULT_LIVE_ON_RECONNECT_MESSAGE);
            }
            case "live_off" -> msg.put("handler", Beta12ReportSchema.HANDLER_LIVE_OFF);
            case "dynamic_update" -> {
                msg.put("handler", Beta12ReportSchema.HANDLER_DYNAMIC);
                params.put("white_list", new JSONArray());
                params.put("black_list", new JSONArray());
                params.put("only_self_origin", false);
            }
            default -> throw new IllegalArgumentException("未知的 2.0 推送块: " + sectionKey);
        }

        msg.put("enabled", enabled);
        msg.put("params", params);
        outMessages.add(msg);
    }

    private void convertV2LiveReport(
            JSONObject v2Target,
            int targetType,
            String uid,
            String num,
            JSONArray outMessages,
            Set<String> warnings
    ) {
        Object rawReport = v2Target.get("live_report");
        if (rawReport == null) {
            return;
        }
        JSONObject report = requireObject(rawReport, "主播[" + uid + "]目标[" + num + "].live_report");
        boolean enabled = parseBoolean(report.get("enabled"), false, "live_report.enabled");

        for (String unsupported : List.of("logo", "logo_base64", "guard_diagram")) {
            Object val = report.get(unsupported);
            if (val instanceof String s && StringUtils.isNotBlank(s)) {
                warnings.add("StarBot 3.0-beta12 直播报告不支持 2.0 的 " + unsupported + " 配置，已跳过迁移");
            } else if (val instanceof Boolean b && b) {
                warnings.add("StarBot 3.0-beta12 直播报告不支持 2.0 的 " + unsupported + " 配置，已跳过迁移（beta12 可改用大航海开通类型分布图）");
            }
        }

        JSONObject modules = Beta12ReportSchema.emptyReportModules();
        Set<String> activeGroups = new LinkedHashSet<>();

        for (Map.Entry<String, String> entry : Beta12ReportSchema.V2_REPORT_FIELD_MAP.entrySet()) {
            String v2Field = entry.getKey();
            String v3Field = entry.getValue();
            if (!report.containsKey(v2Field) || report.get(v2Field) == null) {
                continue;
            }
            Beta12ReportSchema.ReportFieldDef def = Beta12ReportSchema.REPORT_FIELD_MAP.get(v3Field);
            if (def.ranking()) {
                int limit = parseNonNegativeInt(report.get(v2Field), "live_report." + v2Field);
                modules.put(v3Field, limit);
                if (limit > 0) {
                    activeGroups.add(def.groupKey());
                }
            } else {
                boolean flag = parseBoolean(report.get(v2Field), false, "live_report." + v2Field);
                modules.put(v3Field, flag);
                if (flag) {
                    activeGroups.add(def.groupKey());
                }
            }
        }

        // Legacy box summary also implied box profit summary.
        if (report.containsKey("box") && report.get("box") != null) {
            boolean boxFlag = parseBoolean(report.get("box"), false, "live_report.box");
            modules.put("showBoxProfitDetails", boxFlag);
            if (boxFlag) {
                activeGroups.add("enableBoxAnalysis");
            }
        }

        for (Beta12ReportSchema.ReportGroupDef g : Beta12ReportSchema.REPORT_GROUPS) {
            modules.put(g.key(), activeGroups.contains(g.key()));
        }

        // Preserve any explicit v3 modules overrides if someone had hybrid live_report.modules
        if (report.containsKey("modules") && report.get("modules") != null) {
            JSONObject explicit = requireObject(report.get("modules"), "live_report.modules");
            normalizeReportModulesInPlace(explicit, true, warnings);
            for (String key : explicit.keySet()) {
                modules.put(key, explicit.get(key));
            }
        }

        JSONObject params = new JSONObject();
        params.put("at_all", false);
        params.put("message", "{picture}");
        params.put("modules", modules);

        JSONObject msg = new JSONObject();
        msg.put("handler", Beta12ReportSchema.HANDLER_LIVE_OFF);
        msg.put("enabled", enabled);
        msg.put("params", params);
        outMessages.add(msg);
    }

    private ConversionResult normalizeV3(JSONArray root, boolean stripRemovedBeta10Fields) {
        Set<String> warnings = new LinkedHashSet<>();
        List<JSONObject> normalizedUsers = new ArrayList<>();
        int migratedEventCount = 0;
        int cleanedRedundantEventCount = 0;

        for (int uIdx = 0; uIdx < root.size(); uIdx++) {
            JSONObject rawUser = requireObject(root.get(uIdx), "用户[" + uIdx + "]");
            JSONObject user = JSON.parseObject(rawUser.toJSONString());
            if (!user.containsKey("uid") || user.get("uid") == null || StringUtils.isBlank(user.getString("uid"))) {
                throw new IllegalArgumentException("用户[" + uIdx + "] 缺失 uid 字段");
            }
            String platform = requireNonBlankString(user.get("platform"), "用户[" + uIdx + "].platform");
            String uid = normalizeV3Id(user.get("uid"), "bilibili".equalsIgnoreCase(platform), "用户[" + uIdx + "].uid");
            user.put("uid", uid);
            user.put("platform", platform);
            if (user.containsKey("enabled")) {
                user.put("enabled", parseBoolean(user.get("enabled"), true, "用户[" + uid + "].enabled"));
            }

            if (user.containsKey("targets") && user.get("targets") != null) {
                JSONArray rawTargets = requireArray(user.get("targets"), "用户[" + uid + "].targets");
                JSONArray normalizedTargets = new JSONArray();
                for (int tIdx = 0; tIdx < rawTargets.size(); tIdx++) {
                    JSONObject target = requireObject(rawTargets.get(tIdx), "用户[" + uid + "].targets[" + tIdx + "]");
                    String targetPlatform = requireNonBlankString(target.get("platform"), "用户[" + uid + "].targets[" + tIdx + "].platform");
                    int type = parseTargetType(target.get("type"), "用户[" + uid + "].targets[" + tIdx + "].type");
                    String num = normalizeV3Id(target.get("num"), false, "用户[" + uid + "].targets[" + tIdx + "].num");
                    target.put("platform", targetPlatform);
                    target.put("type", type);
                    target.put("num", num);
                    if (target.containsKey("enabled")) {
                        target.put("enabled", parseBoolean(target.get("enabled"), true, "目标[" + num + "].enabled"));
                    }
                    if (target.containsKey("messages") && target.get("messages") != null) {
                        JSONArray rawMsgs = requireArray(target.get("messages"), "目标[" + num + "].messages");
                        for (int mIdx = 0; mIdx < rawMsgs.size(); mIdx++) {
                            JSONObject msg = requireObject(rawMsgs.get(mIdx), "目标[" + num + "].messages[" + mIdx + "]");
                            Object handlerObj = msg.get("handler");
                            if (handlerObj != null && !(handlerObj instanceof String)) {
                                throw new IllegalArgumentException("目标[" + num + "].messages[" + mIdx + "].handler 必须是字符串");
                            }
                            Object eventObj = msg.get("event");
                            if (eventObj != null && !(eventObj instanceof String)) {
                                throw new IllegalArgumentException("目标[" + num + "].messages[" + mIdx + "].event 必须是字符串");
                            }
                            String rawHandler = handlerObj instanceof String s ? s.strip() : "";
                            String rawEvent = eventObj instanceof String s ? s.strip() : "";
                            String handler;
                            if (StringUtils.isNotBlank(rawHandler)) {
                                handler = rawHandler;
                                msg.put("handler", handler);
                                if (msg.containsKey("event")) {
                                    msg.remove("event");
                                    cleanedRedundantEventCount++;
                                }
                            } else if (StringUtils.isNotBlank(rawEvent)) {
                                String mapped = resolveLegacyEventHandler(rawEvent);
                                if (mapped == null) {
                                    throw new IllegalArgumentException(
                                            "目标[" + num + "].messages[" + mIdx + "] 缺少 handler，且旧版 event \"" + rawEvent + "\" 无法映射到已知 3.0 处理器"
                                    );
                                }
                                handler = mapped;
                                msg = rebuildMessageWithHandler(msg, handler);
                                rawMsgs.set(mIdx, msg);
                                migratedEventCount++;
                            } else {
                                throw new IllegalArgumentException("目标[" + num + "].messages[" + mIdx + "].handler 必须是非空字符串");
                            }
                            if (msg.containsKey("enabled")) {
                                msg.put("enabled", parseBoolean(msg.get("enabled"), true, "消息[" + mIdx + "].enabled"));
                            }
                            if (msg.containsKey("params") && msg.get("params") != null) {
                                JSONObject params = requireObject(msg.get("params"), "消息[" + mIdx + "].params");
                                if (params.containsKey("at_all") && params.get("at_all") != null) {
                                    params.put("at_all", parseBoolean(params.get("at_all"), false, "params.at_all"));
                                }
                                if (Beta12ReportSchema.HANDLER_LIVE_OFF.equals(handler)
                                        && params.containsKey("modules")
                                        && params.get("modules") != null) {
                                    JSONObject modules = requireObject(params.get("modules"), "params.modules");
                                    normalizeReportModulesInPlace(modules, stripRemovedBeta10Fields, warnings);
                                }
                                if (Beta12ReportSchema.HANDLER_DYNAMIC.equals(handler)) {
                                    if (params.containsKey("only_self_origin") && params.get("only_self_origin") != null) {
                                        params.put("only_self_origin", parseBoolean(params.get("only_self_origin"), false, "params.only_self_origin"));
                                    }
                                }
                            }
                        }
                    }
                    normalizedTargets.add(target);
                }
                user.put("targets", normalizedTargets);
            }
            normalizedUsers.add(user);
        }

        if (migratedEventCount > 0) {
            warnings.add("检测到旧版 StarBot 3.0 的 event 字段格式，已自动将 " + migratedEventCount + " 条消息升级为 3.0-beta12 的 handler 字段");
        }
        if (cleanedRedundantEventCount > 0) {
            warnings.add("已自动清理 " + cleanedRedundantEventCount + " 条消息中冗余的旧版 event 字段");
        }

        JSONArray deduped = deduplicateUsers(normalizedUsers);
        return buildResult(FormatVersion.V3, deduped, new ArrayList<>(warnings));
    }

    private static JSONObject rebuildMessageWithHandler(JSONObject original, String handler) {
        JSONObject rebuilt = new JSONObject();
        rebuilt.put("handler", handler);
        if (original.containsKey("enabled")) {
            rebuilt.put("enabled", original.get("enabled"));
        }
        if (original.containsKey("params")) {
            rebuilt.put("params", original.get("params"));
        }
        for (String key : original.keySet()) {
            if (!"handler".equals(key) && !"event".equals(key) && !"enabled".equals(key) && !"params".equals(key)) {
                rebuilt.put(key, original.get(key));
            }
        }
        return rebuilt;
    }

    public void normalizeReportModulesInPlace(JSONObject modules, boolean stripRemovedBeta10Fields, Set<String> warnings) {
        if (modules == null) {
            return;
        }
        List<String> removedKeysFound = new ArrayList<>();
        for (String removed : Beta12ReportSchema.REMOVED_BETA10_REPORT_FIELDS) {
            if (modules.containsKey(removed)) {
                removedKeysFound.add(removed);
                if (stripRemovedBeta10Fields) {
                    modules.remove(removed);
                }
            }
        }
        if (!removedKeysFound.isEmpty()) {
            warnings.add("检测到 StarBot 3.0-beta12 已移除的旧版直播报告字段（" + String.join(", ", removedKeysFound) + "），"
                    + (stripRemovedBeta10Fields ? "已自动清理以适配 beta12" : "建议移除以保持与 beta12 一致"));
        }

        if (modules.containsKey("sequence") && modules.get("sequence") != null) {
            JSONArray seq = requireArray(modules.get("sequence"), "modules.sequence");
            JSONArray cleaned = new JSONArray();
            List<String> removedSeq = new ArrayList<>();
            for (int i = 0; i < seq.size(); i++) {
                String name = requireNonBlankString(seq.get(i), "modules.sequence[" + i + "]");
                if (Beta12ReportSchema.REMOVED_BETA10_SEQUENCE_KEYS.contains(name)) {
                    removedSeq.add(name);
                    if (!stripRemovedBeta10Fields) {
                        cleaned.add(name);
                    }
                } else {
                    if (!cleaned.contains(name)) {
                        cleaned.add(name);
                    }
                }
            }
            if (!removedSeq.isEmpty()) {
                warnings.add("检测到 StarBot 3.0-beta12 已移除的直播报告顺序项（" + String.join(", ", removedSeq) + "），"
                        + (stripRemovedBeta10Fields ? "已自动从 sequence 中移除" : "运行时将被 BilibiliLiveReportPainter 忽略"));
            }
            modules.put("sequence", cleaned);
        }

        for (String field : Beta12ReportSchema.RANKING_LIMIT_FIELDS) {
            if (modules.containsKey(field) && modules.get(field) != null) {
                int limit = parseNonNegativeInt(modules.get(field), "modules." + field);
                modules.put(field, limit);
            }
        }
        for (String key : Beta12ReportSchema.ALL_REPORT_MODULE_KEYS) {
            if ("sequence".equals(key) || Beta12ReportSchema.RANKING_LIMIT_FIELDS.contains(key)) {
                continue;
            }
            if (modules.containsKey(key) && modules.get(key) != null) {
                modules.put(key, parseBoolean(modules.get(key), false, "modules." + key));
            }
        }
    }

    private JSONArray deduplicateUsers(List<JSONObject> users) {
        Map<String, JSONObject> byKey = new LinkedHashMap<>();
        for (JSONObject user : users) {
            String key = userKey(user);
            JSONObject existing = byKey.get(key);
            if (existing == null) {
                byKey.put(key, user);
            } else {
                boolean eEnabled = !existing.containsKey("enabled") || existing.getBooleanValue("enabled");
                boolean nEnabled = !user.containsKey("enabled") || user.getBooleanValue("enabled");
                if (eEnabled != nEnabled) {
                    throw new IllegalArgumentException("重复主播的配置冲突: " + key);
                }
                JSONArray eTargets = existing.getJSONArray("targets");
                if (eTargets == null) {
                    eTargets = new JSONArray();
                    existing.put("targets", eTargets);
                }
                JSONArray nTargets = user.getJSONArray("targets");
                if (nTargets != null) {
                    eTargets.addAll(nTargets);
                }
            }
        }

        JSONArray result = new JSONArray();
        for (JSONObject user : byKey.values()) {
            if (user.containsKey("targets") && user.getJSONArray("targets") != null) {
                JSONArray rawTargets = user.getJSONArray("targets");
                Map<String, JSONObject> targetMap = new LinkedHashMap<>();
                for (int i = 0; i < rawTargets.size(); i++) {
                    JSONObject t = rawTargets.getJSONObject(i);
                    String tKey = targetKey(t);
                    JSONObject prev = targetMap.get(tKey);
                    if (prev != null) {
                        if (!Objects.equals(prev.toJSONString(), t.toJSONString())) {
                            throw new IllegalArgumentException("主播 " + userKey(user) + " 下存在重复但配置冲突的推送目标: " + tKey);
                        }
                    } else {
                        targetMap.put(tKey, t);
                    }
                }
                JSONArray dedupedTargets = new JSONArray();
                dedupedTargets.addAll(targetMap.values());
                user.put("targets", dedupedTargets);
            }
            result.add(user);
        }
        return result;
    }

    private ConversionResult buildResult(FormatVersion version, JSONArray users, List<String> warnings) {
        int targets = 0;
        int messages = 0;
        for (int i = 0; i < users.size(); i++) {
            JSONObject u = users.getJSONObject(i);
            JSONArray ts = u.getJSONArray("targets");
            if (ts != null) {
                targets += ts.size();
                for (int j = 0; j < ts.size(); j++) {
                    JSONArray ms = ts.getJSONObject(j).getJSONArray("messages");
                    if (ms != null) {
                        messages += ms.size();
                    }
                }
            }
        }
        return new ConversionResult(version, users, Collections.unmodifiableList(warnings), users.size(), targets, messages);
    }

    public static JSONArray parseRootArray(String rawJson) {
        if (rawJson == null) {
            throw new IllegalArgumentException("配置内容不能为空");
        }
        String trimmed = stripBom(rawJson).strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("配置内容不能为空");
        }
        Object parsed;
        try {
            parsed = JSON.parse(trimmed);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("JSON 格式解析失败: " + e.getMessage(), e);
        }
        if (!(parsed instanceof JSONArray array)) {
            throw new IllegalArgumentException("配置根节点必须是 JSON 数组");
        }
        return array;
    }

    private static boolean hasAnyTargets(JSONArray ups) {
        for (int i = 0; i < ups.size(); i++) {
            Object item = ups.get(i);
            if (item instanceof JSONObject up) {
                JSONArray targets = up.getJSONArray("targets");
                if (targets != null && !targets.isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String userKey(JSONObject user) {
        return StringUtils.trimToEmpty(user.getString("platform")) + ":" + StringUtils.trimToEmpty(user.getString("uid"));
    }

    private static String targetKey(JSONObject target) {
        return StringUtils.trimToEmpty(target.getString("platform"))
                + ":" + target.getInteger("type")
                + ":" + StringUtils.trimToEmpty(target.getString("num"));
    }

    private static String normalizeQq(Object value, String path) {
        String text = valueToIdString(value, path);
        if (!QQ_PATTERN.matcher(text).matches()) {
            throw new IllegalArgumentException(path + " 必须是 5～20 位数字 QQ 号");
        }
        return text;
    }

    private static String normalizeNumericIdentifier(Object value, String path) {
        String text = valueToIdString(value, path);
        if (!DIGITS_1_TO_20.matcher(text).matches() || ZERO_ONLY.matcher(text).matches()) {
            throw new IllegalArgumentException(path + " 必须是 1～20 位非零数字编号");
        }
        return text.replaceFirst("^0+", "");
    }

    private static String normalizeV3Id(Object value, boolean numericPreferred, String path) {
        String text = valueToIdString(value, path);
        if (StringUtils.isBlank(text)) {
            throw new IllegalArgumentException(path + " 不能为空");
        }
        if (numericPreferred) {
            if (!DIGITS_1_TO_20.matcher(text).matches() || ZERO_ONLY.matcher(text).matches()) {
                throw new IllegalArgumentException(path + " 必须是 1～20 位非零数字 UID");
            }
            return text.replaceFirst("^0+", "");
        }
        return text;
    }

    private static String valueToIdString(Object value, String path) {
        if (value == null) {
            throw new IllegalArgumentException(path + " 不能为空");
        }
        if (value instanceof Number n) {
            if (value instanceof Double || value instanceof Float) {
                throw new IllegalArgumentException(path + " 不能是小数");
            }
            return n.toString();
        }
        if (value instanceof String s) {
            return s.strip();
        }
        throw new IllegalArgumentException(path + " 格式不正确");
    }

    private static int parseTargetType(Object value, String path) {
        if (value instanceof Number n && !(value instanceof Double) && !(value instanceof Float)) {
            int code = n.intValue();
            if (code == 0 || code == 1) {
                return code;
            }
        }
        throw new IllegalArgumentException(path + " 必须是 0（好友）或 1（群）");
    }

    private static boolean parseBoolean(Object value, boolean fallback, String path) {
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        throw new IllegalArgumentException(path + " 必须是布尔值");
    }

    private static int parseNonNegativeInt(Object value, String path) {
        if (value instanceof Number n && !(value instanceof Double) && !(value instanceof Float)) {
            long v = n.longValue();
            if (v >= 0 && v <= Integer.MAX_VALUE) {
                return (int) v;
            }
        }
        throw new IllegalArgumentException(path + " 必须是 0 到 " + Integer.MAX_VALUE + " 的整数");
    }

    private static String requireString(Object value, String path) {
        if (value instanceof String s) {
            return s;
        }
        throw new IllegalArgumentException(path + " 必须是字符串");
    }

    private static String requireNonBlankString(Object value, String path) {
        if (value instanceof String s && StringUtils.isNotBlank(s)) {
            return s.strip();
        }
        throw new IllegalArgumentException(path + " 必须是非空字符串");
    }

    private static JSONObject requireObject(Object value, String path) {
        if (value instanceof JSONObject obj) {
            return obj;
        }
        throw new IllegalArgumentException(path + " 必须是 JSON 对象");
    }

    private static JSONArray requireArray(Object value, String path) {
        if (value instanceof JSONArray arr) {
            return arr;
        }
        throw new IllegalArgumentException(path + " 必须是 JSON 数组");
    }

    public static String stripBom(String text) {
        return text != null && text.startsWith("\uFEFF") ? text.substring(1) : text;
    }
}
