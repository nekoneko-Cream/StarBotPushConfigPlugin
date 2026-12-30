package com.starbot.pushconfig.datasource;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import com.starbot.pushconfig.config.StarBotPushConfigProperties;
import com.starbot.pushconfig.migration.Beta12ReportSchema;
import com.starbot.pushconfig.migration.PushConfigMigrationService;
import com.starlwr.bot.core.config.ConfigService;
import com.starlwr.bot.core.config.StarBotCoreProperties;
import com.starlwr.bot.core.message.PushTargetType;
import com.starlwr.bot.core.message.Sender;
import com.starlwr.bot.core.message.StarBotSenderService;
import com.starlwr.bot.core.plugin.StarBotComponent;
import com.starlwr.bot.core.push.datasource.DataSourceService;
import com.starlwr.bot.core.push.datasource.JsonDataSource;
import com.starlwr.bot.core.push.handler.StarBotEventHandler;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.util.ReflectionUtils;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Manages datasource.json persistence, draft staging, revision locking, backups, beta12 validation,
 * and runtime handler / sender platform discovery.
 */
@StarBotComponent
public class PushDataSourceService {
    private static final Logger log = LoggerFactory.getLogger(PushDataSourceService.class);
    private static final DateTimeFormatter BACKUP_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
            .withZone(ZoneId.systemDefault());

    private final StarBotCoreProperties coreProperties;
    private final StarBotPushConfigProperties pluginProperties;
    private final PushConfigMigrationService migrationService;
    private final ApplicationContext applicationContext;
    private final ObjectProvider<StarBotSenderService> senderServiceProvider;
    private final ObjectProvider<ConfigService> configServiceProvider;
    private final ObjectProvider<JsonDataSource> jsonDataSourceProvider;
    private final Object ioLock = new Object();

    @Autowired
    public PushDataSourceService(
            StarBotCoreProperties coreProperties,
            StarBotPushConfigProperties pluginProperties,
            PushConfigMigrationService migrationService,
            ApplicationContext applicationContext,
            ObjectProvider<StarBotSenderService> senderServiceProvider,
            ObjectProvider<ConfigService> configServiceProvider,
            ObjectProvider<JsonDataSource> jsonDataSourceProvider
    ) {
        this.coreProperties = coreProperties;
        this.pluginProperties = pluginProperties;
        this.migrationService = migrationService;
        this.applicationContext = applicationContext;
        this.senderServiceProvider = senderServiceProvider;
        this.configServiceProvider = configServiceProvider;
        this.jsonDataSourceProvider = jsonDataSourceProvider;
    }

    public static class RevisionConflictException extends IllegalStateException {
        private final String expectedRevision;
        private final String currentRevision;

        public RevisionConflictException(String message, String expectedRevision, String currentRevision) {
            super(message);
            this.expectedRevision = expectedRevision;
            this.currentRevision = currentRevision;
        }

        public String getExpectedRevision() {
            return this.expectedRevision;
        }

        public String getCurrentRevision() {
            return this.currentRevision;
        }
    }

    public record ValidationReport(
            boolean valid,
            List<String> errors,
            List<String> warnings,
            int userCount,
            int targetCount,
            int messageCount
    ) {
        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            obj.put("valid", this.valid);
            obj.put("errors", this.errors);
            obj.put("warnings", this.warnings);
            obj.put("userCount", this.userCount);
            obj.put("targetCount", this.targetCount);
            obj.put("messageCount", this.messageCount);
            return obj;
        }
    }

    public record ApplyResult(
            String revision,
            String backupFile,
            boolean autoReloadEnabled,
            boolean manualReloadTriggered,
            ValidationReport validation
    ) {
    }

    public Path getDatasourcePath() {
        String configured = this.coreProperties != null && this.coreProperties.getDatasource() != null
                ? this.coreProperties.getDatasource().getJsonPath()
                : "data/datasource.json";
        if (StringUtils.isBlank(configured)) {
            configured = "data/datasource.json";
        }
        return Path.of(configured).toAbsolutePath().normalize();
    }

    public boolean isJsonAutoReloadEnabled() {
        return this.coreProperties != null
                && this.coreProperties.getDatasource() != null
                && this.coreProperties.getDatasource().isJsonAutoReload();
    }

    public Path getEditorDir() {
        return getDatasourceParent().resolve(".push-config-editor");
    }

    public Path getBackupDir() {
        return getDatasourceParent().resolve("backup").resolve("push-config");
    }

    private Path getDatasourceParent() {
        Path parent = getDatasourcePath().getParent();
        return parent != null ? parent : Path.of(".").toAbsolutePath().normalize();
    }

    /**
     * Reads current live datasource.json and staged draft state.
     */
    public JSONObject getState() throws IOException {
        synchronized (this.ioLock) {
            Path dsPath = getDatasourcePath();
            boolean exists = Files.exists(dsPath);
            String liveRaw = exists ? Files.readString(dsPath, StandardCharsets.UTF_8) : "[]";
            String revision = sha256(liveRaw);

            JSONArray liveUsers = null;
            String liveParseError = null;
            PushConfigMigrationService.FormatVersion liveFormat = PushConfigMigrationService.FormatVersion.V3;
            try {
                liveFormat = this.migrationService.detectVersion(liveRaw);
                if (liveFormat == PushConfigMigrationService.FormatVersion.V3) {
                    liveUsers = PushConfigMigrationService.parseRootArray(liveRaw);
                }
            } catch (RuntimeException e) {
                liveParseError = e.getMessage();
            }

            Path draftFile = getEditorDir().resolve("draft.json");
            Path stateFile = getEditorDir().resolve("state.json");
            boolean hasDraft = Files.exists(draftFile);
            JSONArray draftUsers = null;
            String draftRaw = null;
            String draftBaseRevision = null;
            String draftUpdatedAt = null;
            boolean draftStale = false;

            if (hasDraft) {
                draftRaw = Files.readString(draftFile, StandardCharsets.UTF_8);
                try {
                    draftUsers = PushConfigMigrationService.parseRootArray(draftRaw);
                } catch (RuntimeException e) {
                    log.warn("读取草稿文件失败，将忽略损坏草稿: {}", e.getMessage());
                    hasDraft = false;
                    draftRaw = null;
                }
                if (hasDraft && Files.exists(stateFile)) {
                    try {
                        JSONObject meta = JSON.parseObject(Files.readString(stateFile, StandardCharsets.UTF_8));
                        if (meta != null) {
                            draftBaseRevision = meta.getString("baseRevision");
                            draftUpdatedAt = meta.getString("updatedAt");
                            draftStale = StringUtils.isNotBlank(draftBaseRevision) && !Objects.equals(draftBaseRevision, revision);
                        }
                    } catch (RuntimeException ignored) {
                    }
                }
            }

            JSONArray effectiveUsers = hasDraft ? draftUsers : (liveUsers != null ? liveUsers : new JSONArray());
            ValidationReport validation = validateUsers(effectiveUsers);

            JSONObject state = new JSONObject();
            state.put("datasourcePath", dsPath.toString());
            state.put("datasourceType", this.coreProperties != null && this.coreProperties.getDatasource() != null
                    ? this.coreProperties.getDatasource().getType() : "json");
            state.put("datasourceExists", exists);
            state.put("jsonAutoReload", isJsonAutoReloadEnabled());
            state.put("revision", revision);
            state.put("liveFormat", liveFormat.name());
            state.put("liveParseError", liveParseError);
            state.put("liveRaw", liveRaw);
            state.put("liveUsers", liveUsers != null ? liveUsers : new JSONArray());
            state.put("hasDraft", hasDraft);
            state.put("draftRaw", draftRaw);
            state.put("draftUsers", draftUsers);
            state.put("draftBaseRevision", draftBaseRevision);
            state.put("draftUpdatedAt", draftUpdatedAt);
            state.put("draftStale", draftStale);
            state.put("users", effectiveUsers);
            state.put("validation", validation.toJson());
            return state;
        }
    }

    /**
     * Saves a staged draft without touching datasource.json.
     */
    public JSONObject saveDraft(JSONArray users, String expectedRevision) throws IOException {
        synchronized (this.ioLock) {
            Path dsPath = getDatasourcePath();
            String liveRaw = Files.exists(dsPath) ? Files.readString(dsPath, StandardCharsets.UTF_8) : "[]";
            String currentRevision = sha256(liveRaw);
            if (StringUtils.isNotBlank(expectedRevision) && !Objects.equals(expectedRevision, currentRevision)) {
                throw new RevisionConflictException("datasource.json 已被外部修改，请重新读取后再保存草稿", expectedRevision, currentRevision);
            }

            JSONArray safeUsers = users == null ? new JSONArray() : users;
            ValidationReport validation = validateUsers(safeUsers);

            Path editorDir = getEditorDir();
            Files.createDirectories(editorDir);
            String formatted = JSON.toJSONString(safeUsers, JSONWriter.Feature.PrettyFormat);
            atomicWrite(editorDir.resolve("draft.json"), formatted);

            JSONObject meta = new JSONObject();
            meta.put("baseRevision", currentRevision);
            meta.put("updatedAt", Instant.now().toString());
            atomicWrite(editorDir.resolve("state.json"), JSON.toJSONString(meta, JSONWriter.Feature.PrettyFormat));

            JSONObject result = new JSONObject();
            result.put("revision", currentRevision);
            result.put("hasDraft", true);
            result.put("updatedAt", meta.getString("updatedAt"));
            result.put("validation", validation.toJson());
            return result;
        }
    }

    /**
     * Discards the staged draft.
     */
    public JSONObject revertDraft() throws IOException {
        synchronized (this.ioLock) {
            Path editorDir = getEditorDir();
            Files.deleteIfExists(editorDir.resolve("draft.json"));
            Files.deleteIfExists(editorDir.resolve("state.json"));
            return getState();
        }
    }

    /**
     * Validates, writes datasource.json atomically (no backup files created), clears staged draft,
     * and lets StarBot's official JsonDataSource auto-reload pick up the updated file.
     */
    public ApplyResult applyUsers(JSONArray users, String expectedRevision, boolean clearDraft, String reason) throws IOException {
        synchronized (this.ioLock) {
            Path dsPath = getDatasourcePath();
            String liveRaw = Files.exists(dsPath) ? Files.readString(dsPath, StandardCharsets.UTF_8) : "[]";
            String currentRevision = sha256(liveRaw);
            if (StringUtils.isNotBlank(expectedRevision) && !Objects.equals(expectedRevision, currentRevision)) {
                throw new RevisionConflictException("datasource.json 已被外部修改，请重新读取后再应用", expectedRevision, currentRevision);
            }

            JSONArray safeUsers = users == null ? new JSONArray() : users;
            ValidationReport validation = validateUsers(safeUsers);
            if (!validation.valid()) {
                throw new IllegalArgumentException("推送配置校验失败：" + String.join("；", validation.errors()));
            }

            if (dsPath.getParent() != null) {
                Files.createDirectories(dsPath.getParent());
            }

            String formatted = JSON.toJSONString(safeUsers, JSONWriter.Feature.PrettyFormat) + "\n";
            atomicWrite(dsPath, formatted);

            if (clearDraft) {
                Path editorDir = getEditorDir();
                Files.deleteIfExists(editorDir.resolve("draft.json"));
                Files.deleteIfExists(editorDir.resolve("state.json"));
            }

            boolean autoReload = isJsonAutoReloadEnabled();
            boolean manualReloadTriggered = false;
            if (!autoReload) {
                manualReloadTriggered = tryManualReload(dsPath);
            }

            return new ApplyResult(sha256(formatted), null, autoReload, manualReloadTriggered, validation);
        }
    }

    private void pruneBackups(Path backupDir) {
        int maxBackups = 30;
        try (Stream<Path> stream = Files.list(backupDir)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                    .toList();
            for (int i = maxBackups; i < files.size(); i++) {
                Files.deleteIfExists(files.get(i));
            }
        } catch (IOException e) {
            log.warn("清理历史备份失败: {}", e.getMessage());
        }
    }

    public List<JSONObject> listBackups() throws IOException {
        synchronized (this.ioLock) {
            Path backupDir = getBackupDir();
            if (!Files.isDirectory(backupDir)) {
                return List.of();
            }
            try (Stream<Path> stream = Files.list(backupDir)) {
                List<Path> files = stream
                        .filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().endsWith(".json"))
                        .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                        .toList();
                List<JSONObject> result = new ArrayList<>();
                for (Path p : files) {
                    JSONObject item = new JSONObject();
                    item.put("filename", p.getFileName().toString());
                    item.put("size", Files.size(p));
                    item.put("modifiedAt", Files.getLastModifiedTime(p).toInstant().toString());
                    result.add(item);
                }
                return result;
            }
        }
    }

    public JSONObject stageBackupAsDraft(String filename) throws IOException {
        synchronized (this.ioLock) {
            if (StringUtils.isBlank(filename) || filename.contains("/") || filename.contains("\\") || filename.contains("..")) {
                throw new IllegalArgumentException("备份文件名无效");
            }
            Path backupDir = getBackupDir().toAbsolutePath().normalize();
            Path target = backupDir.resolve(filename).normalize();
            if (!target.startsWith(backupDir) || !Files.isRegularFile(target)) {
                throw new IllegalArgumentException("找不到指定的备份文件: " + filename);
            }
            String content = Files.readString(target, StandardCharsets.UTF_8);
            PushConfigMigrationService.ConversionResult converted = this.migrationService.convert(
                    content,
                    PushConfigMigrationService.ConversionOptions.of(
                            resolveDefaultTargetPlatform(),
                            this.pluginProperties != null && this.pluginProperties.getV2Import() != null
                                    ? this.pluginProperties.getV2Import().getBotPlatforms()
                                    : Map.of()
                    )
            );
            JSONObject saved = saveDraft(converted.users(), null);
            saved.put("restoredFrom", filename);
            saved.put("sourceVersion", converted.sourceVersion().name());
            saved.put("warnings", converted.warnings());
            saved.put("users", converted.users());
            return saved;
        }
    }

    /**
     * Strict StarBot 3.0-beta12 datasource.json validator.
     */
    public ValidationReport validateRaw(String rawJson) {
        try {
            PushConfigMigrationService.FormatVersion version = this.migrationService.detectVersion(rawJson);
            if (version == PushConfigMigrationService.FormatVersion.V2) {
                return new ValidationReport(false, List.of("当前文件仍为 StarBot 2.0 格式，请先转换为 3.0-beta13 格式"), List.of(), 0, 0, 0);
            }
            return validateUsers(PushConfigMigrationService.parseRootArray(rawJson));
        } catch (RuntimeException e) {
            return new ValidationReport(false, List.of(e.getMessage()), List.of(), 0, 0, 0);
        }
    }

    public ValidationReport validateUsers(JSONArray users) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (users == null) {
            errors.add("配置根节点必须是 JSON 数组");
            return new ValidationReport(false, errors, warnings, 0, 0, 0);
        }

        Set<String> registeredHandlers = getRegisteredHandlerNames();
        Set<String> registeredSenders = new LinkedHashSet<>(getRegisteredSenderPlatforms());
        Set<String> seenUsers = new LinkedHashSet<>();

        int targetCount = 0;
        int messageCount = 0;

        for (int u = 0; u < users.size(); u++) {
            Object rawUser = users.get(u);
            if (!(rawUser instanceof JSONObject user)) {
                errors.add("第 " + (u + 1) + " 项主播配置必须是 JSON 对象");
                continue;
            }
            String uid = user.getString("uid");
            String platform = user.getString("platform");
            if (StringUtils.isBlank(uid)) {
                errors.add("第 " + (u + 1) + " 项主播缺失 uid 字段");
            }
            if (StringUtils.isBlank(platform)) {
                errors.add("第 " + (u + 1) + " 项主播缺失 platform 字段");
            }
            if (user.containsKey("enabled") && !(user.get("enabled") instanceof Boolean)) {
                errors.add("主播 " + uid + " 的 enabled 必须是布尔值");
            }
            if (StringUtils.isNotBlank(uid) && StringUtils.isNotBlank(platform)) {
                String uKey = platform + ":" + uid;
                if (!seenUsers.add(uKey)) {
                    errors.add("推送用户列表中存在重复的主播：" + uKey);
                }
            }

            if (user.containsKey("targets") && user.get("targets") != null) {
                if (!(user.get("targets") instanceof JSONArray targets)) {
                    errors.add("主播 " + uid + " 的 targets 必须是数组");
                    continue;
                }
                Set<String> seenTargets = new LinkedHashSet<>();
                for (int t = 0; t < targets.size(); t++) {
                    Object rawTarget = targets.get(t);
                    if (!(rawTarget instanceof JSONObject target)) {
                        errors.add("主播 " + uid + " 第 " + (t + 1) + " 个目标必须是 JSON 对象");
                        continue;
                    }
                    targetCount++;
                    String tPlatform = target.getString("platform");
                    Integer tType = null;
                    try {
                        tType = target.getInteger("type");
                    } catch (RuntimeException ignored) {
                    }
                    String tNum = target.getString("num");
                    if (StringUtils.isBlank(tPlatform)) {
                        errors.add("主播 " + uid + " 第 " + (t + 1) + " 个目标缺失 platform 字段");
                    } else if (!registeredSenders.isEmpty() && !registeredSenders.contains(tPlatform)) {
                        warnings.add("主播 " + uid + " 目标 " + tNum + " 使用的发送平台 \"" + tPlatform + "\" 当前未在已注册发送器中发现");
                    }
                    if (tType == null || PushTargetType.of(tType) == PushTargetType.UNKNOWN) {
                        errors.add("主播 " + uid + " 第 " + (t + 1) + " 个目标的 type 必须是 0（好友）或 1（群）");
                    }
                    if (StringUtils.isBlank(tNum)) {
                        errors.add("主播 " + uid + " 第 " + (t + 1) + " 个目标缺失 num 字段");
                    }
                    if (target.containsKey("enabled") && !(target.get("enabled") instanceof Boolean)) {
                        errors.add("目标 " + tNum + " 的 enabled 必须是布尔值");
                    }
                    if (StringUtils.isNotBlank(tPlatform) && tType != null && StringUtils.isNotBlank(tNum)) {
                        String tKey = tPlatform + ":" + tType + ":" + tNum;
                        if (!seenTargets.add(tKey)) {
                            warnings.add("主播 " + uid + " 存在重复的推送目标：" + tKey);
                        }
                    }

                    if (target.containsKey("messages") && target.get("messages") != null) {
                        if (!(target.get("messages") instanceof JSONArray messages)) {
                            errors.add("目标 " + tNum + " 的 messages 必须是数组");
                            continue;
                        }
                        for (int m = 0; m < messages.size(); m++) {
                            Object rawMsg = messages.get(m);
                            if (!(rawMsg instanceof JSONObject msg)) {
                                errors.add("目标 " + tNum + " 第 " + (m + 1) + " 条消息必须是 JSON 对象");
                                continue;
                            }
                            messageCount++;
                            String handler = msg.getString("handler");
                            if (StringUtils.isBlank(handler)) {
                                String legacyEvent = msg.getString("event");
                                if (StringUtils.isNotBlank(legacyEvent)) {
                                    errors.add("目标 " + tNum + " 第 " + (m + 1) + " 条消息仍使用旧版 event 字段（" + legacyEvent + "），请先转换为 3.0-beta13 的 handler 字段");
                                } else {
                                    errors.add("目标 " + tNum + " 第 " + (m + 1) + " 条消息缺失 handler 字段");
                                }
                                continue;
                            }
                            if (!registeredHandlers.isEmpty() && !registeredHandlers.contains(handler)) {
                                warnings.add("目标 " + tNum + " 引用了当前未加载的事件处理器：" + handler);
                            }
                            if (msg.containsKey("enabled") && !(msg.get("enabled") instanceof Boolean)) {
                                errors.add("目标 " + tNum + " 消息[" + (m + 1) + "] 的 enabled 必须是布尔值");
                            }
                            if (msg.containsKey("params") && msg.get("params") != null) {
                                if (!(msg.get("params") instanceof JSONObject params)) {
                                    errors.add("目标 " + tNum + " 消息[" + (m + 1) + "] 的 params 必须是 JSON 对象");
                                } else {
                                    validateHandlerParams(handler, params, tNum, errors, warnings);
                                }
                            }
                        }
                    }
                }
            }
        }

        return new ValidationReport(errors.isEmpty(), errors, warnings, users.size(), targetCount, messageCount);
    }

    private void validateHandlerParams(
            String handler,
            JSONObject params,
            String targetNum,
            List<String> errors,
            List<String> warnings
    ) {
        if (params.containsKey("at_all") && params.get("at_all") != null && !(params.get("at_all") instanceof Boolean)) {
            errors.add("目标 " + targetNum + " 的 params.at_all 必须是布尔值");
        }
        if (Beta12ReportSchema.HANDLER_LIVE_OFF.equals(handler) && params.containsKey("modules") && params.get("modules") != null) {
            if (!(params.get("modules") instanceof JSONObject modules)) {
                errors.add("目标 " + targetNum + " 的直播报告 params.modules 必须是 JSON 对象");
                return;
            }
            for (String removed : Beta12ReportSchema.REMOVED_BETA10_REPORT_FIELDS) {
                if (modules.containsKey(removed)) {
                    warnings.add("目标 " + targetNum + " 的直播报告包含 3.0-beta13 已移除的旧字段：" + removed);
                }
            }
            if (modules.containsKey("sequence") && modules.get("sequence") != null) {
                if (!(modules.get("sequence") instanceof List<?> seq)) {
                    errors.add("目标 " + targetNum + " 的直播报告 sequence 必须是数组");
                } else {
                    for (Object rawItem : seq) {
                        String item = rawItem == null ? "" : rawItem.toString();
                        if (Beta12ReportSchema.REMOVED_BETA10_SEQUENCE_KEYS.contains(item)) {
                            warnings.add("目标 " + targetNum + " 的直播报告 sequence 包含 3.0-beta13 已移除模块：" + item);
                        }
                    }
                }
            }
            for (String rankingField : Beta12ReportSchema.RANKING_LIMIT_FIELDS) {
                if (modules.containsKey(rankingField) && modules.get(rankingField) != null) {
                    Object val = modules.get(rankingField);
                    if (!(val instanceof Number n) || val instanceof Double || val instanceof Float || n.longValue() < 0 || n.longValue() > Integer.MAX_VALUE) {
                        errors.add("目标 " + targetNum + " 的直播报告 " + rankingField + " 必须是非负整数");
                    }
                }
            }
        }
        if (Beta12ReportSchema.HANDLER_DYNAMIC.equals(handler)) {
            if (params.containsKey("only_self_origin") && params.get("only_self_origin") != null
                    && !(params.get("only_self_origin") instanceof Boolean)) {
                errors.add("目标 " + targetNum + " 的动态推送 only_self_origin 必须是布尔值");
            }
            for (String listKey : List.of("white_list", "black_list")) {
                if (params.containsKey(listKey) && params.get(listKey) != null && !(params.get(listKey) instanceof List<?>)) {
                    errors.add("目标 " + targetNum + " 的动态推送 " + listKey + " 必须是数组");
                }
            }
        }
    }

    public Set<String> getRegisteredHandlerNames() {
        if (this.applicationContext == null) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (StarBotEventHandler handler : this.applicationContext.getBeansOfType(StarBotEventHandler.class).values()) {
            names.add(handler.getClass().getName());
        }
        return names;
    }

    public List<JSONObject> getRegisteredHandlersMetadata() {
        if (this.applicationContext == null) {
            return List.of();
        }
        List<JSONObject> list = new ArrayList<>();
        for (StarBotEventHandler handler : this.applicationContext.getBeansOfType(StarBotEventHandler.class).values()) {
            JSONObject item = new JSONObject();
            String className = handler.getClass().getName();
            item.put("className", className);
            item.put("simpleName", handler.getClass().getSimpleName());
            item.put("label", labelForHandler(className, handler.getClass().getSimpleName()));
            Class<?> eventType = handler.getEventType();
            item.put("eventType", eventType != null ? eventType.getName() : null);
            try {
                item.put("defaultParams", handler.getDefaultParams());
            } catch (RuntimeException e) {
                item.put("defaultParams", new JSONObject());
            }
            list.add(item);
        }
        list.sort(Comparator.comparing(o -> o.getString("className")));
        return list;
    }

    public List<String> getRegisteredLivePlatforms() {
        Set<String> platforms = new LinkedHashSet<>();
        platforms.add(Beta12ReportSchema.DEFAULT_LIVE_PLATFORM);
        if (this.applicationContext != null) {
            for (DataSourceService service : this.applicationContext.getBeansOfType(DataSourceService.class).values()) {
                if (StringUtils.isNotBlank(service.getPlatform())) {
                    platforms.add(service.getPlatform().strip());
                }
            }
        }
        return new ArrayList<>(platforms);
    }

    public List<String> getRegisteredSenderPlatforms() {
        Set<String> platforms = new LinkedHashSet<>();

        // 1. Registered runtime senders in StarBotSenderService (includes OneBot & third-party plugins)
        StarBotSenderService senderService = this.senderServiceProvider != null ? this.senderServiceProvider.getIfAvailable() : null;
        if (senderService != null) {
            try {
                Field sendersField = ReflectionUtils.findField(StarBotSenderService.class, "senders");
                if (sendersField != null) {
                    ReflectionUtils.makeAccessible(sendersField);
                    Object raw = ReflectionUtils.getField(sendersField, senderService);
                    if (raw instanceof Map<?, ?> map) {
                        for (Object key : map.keySet()) {
                            if (key != null && StringUtils.isNotBlank(key.toString())) {
                                platforms.add(key.toString().strip());
                            }
                        }
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }

        // 2. Built-in core sender list from StarBotCoreProperties
        if (this.coreProperties != null && this.coreProperties.getSender() != null) {
            for (Sender sender : this.coreProperties.getSender()) {
                if (sender != null && StringUtils.isNotBlank(sender.getName())) {
                    platforms.add(sender.getName().strip());
                }
            }
        }

        // 3. Configured OneBot / plugin senders in ConfigService active values
        ConfigService configService = this.configServiceProvider != null ? this.configServiceProvider.getIfAvailable() : null;
        if (configService != null) {
            try {
                collectSenderNamesFromConfig(configService.getActiveValues(), platforms);
            } catch (RuntimeException ignored) {
            }
        }

        // 4. Configured default platform and bot-platforms from our own plugin
        if (this.pluginProperties != null && this.pluginProperties.getV2Import() != null) {
            String def = this.pluginProperties.getV2Import().getDefaultPlatform();
            if (StringUtils.isNotBlank(def)) {
                platforms.add(def.strip());
            }
            if (this.pluginProperties.getV2Import().getBotPlatforms() != null) {
                for (String p : this.pluginProperties.getV2Import().getBotPlatforms().values()) {
                    if (StringUtils.isNotBlank(p)) {
                        platforms.add(p.strip());
                    }
                }
            }
        }

        return new ArrayList<>(platforms);
    }

    public String resolveDefaultTargetPlatform() {
        if (this.pluginProperties != null && this.pluginProperties.getV2Import() != null
                && StringUtils.isNotBlank(this.pluginProperties.getV2Import().getDefaultPlatform())) {
            return this.pluginProperties.getV2Import().getDefaultPlatform().strip();
        }
        List<String> registered = getRegisteredSenderPlatforms();
        if (!registered.isEmpty()) {
            return registered.get(0);
        }
        return Beta12ReportSchema.DEFAULT_TARGET_PLATFORM;
    }

    private void collectSenderNamesFromConfig(Object node, Set<String> out) {
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = entry.getKey() == null ? "" : entry.getKey().toString();
                Object val = entry.getValue();
                if (("sender".equalsIgnoreCase(key) || "senders".equalsIgnoreCase(key) || "bots".equalsIgnoreCase(key))
                        && val instanceof Collection<?> col) {
                    for (Object item : col) {
                        if (item instanceof Map<?, ?> itemMap) {
                            Object name = itemMap.get("name");
                            if (name instanceof String s && StringUtils.isNotBlank(s)) {
                                out.add(s.strip());
                            }
                            Object platform = itemMap.get("platform");
                            if (platform instanceof String s && StringUtils.isNotBlank(s)) {
                                out.add(s.strip());
                            }
                        }
                    }
                } else if (val instanceof Map<?, ?>) {
                    collectSenderNamesFromConfig(val, out);
                }
            }
        }
    }

    private boolean tryManualReload(Path dsPath) {
        JsonDataSource ds = this.jsonDataSourceProvider != null ? this.jsonDataSourceProvider.getIfAvailable() : null;
        if (ds == null) {
            return false;
        }
        try {
            Method reload = ReflectionUtils.findMethod(JsonDataSource.class, "reload", Path.class);
            if (reload != null) {
                ReflectionUtils.makeAccessible(reload);
                reload.invoke(ds, dsPath);
                return true;
            }
        } catch (Exception e) {
            log.warn("手动触发 JsonDataSource 重载失败（将在下次重启时生效）: {}", e.getMessage());
        }
        return false;
    }

    private static String labelForHandler(String className, String simpleName) {
        return switch (className) {
            case Beta12ReportSchema.HANDLER_LIVE_ON -> "B 站开播推送";
            case Beta12ReportSchema.HANDLER_LIVE_OFF -> "B 站下播 / 直播报告推送";
            case Beta12ReportSchema.HANDLER_DYNAMIC -> "B 站动态更新推送";
            default -> simpleName;
        };
    }

    public static void atomicWrite(Path target, String content) throws IOException {
        Path parent = target.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = Files.createTempFile(parent, target.getFileName().toString() + ".", ".tmp");
        try {
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicNotSupported) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static String sha256(String content) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
