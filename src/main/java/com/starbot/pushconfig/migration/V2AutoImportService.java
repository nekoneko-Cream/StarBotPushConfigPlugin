package com.starbot.pushconfig.migration;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import com.starbot.pushconfig.config.StarBotPushConfigProperties;
import com.starbot.pushconfig.datasource.PushDataSourceService;
import com.starlwr.bot.core.event.config.StarBotConfigChangedEvent;
import com.starlwr.bot.core.plugin.StarBotComponent;
import jakarta.annotation.PreDestroy;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Watches the StarBot root directory directly for the StarBot 2.0 config file (default: 推送配置.json)
 * and datasource.json, converts 2.0 configs to StarBot 3.0-beta12 datasource.json without creating
 * extra folders or backups, and deletes the 2.0 source file upon successful conversion so official
 * StarBot JsonDataSource automatically loads/reloads datasource.json.
 */
@StarBotComponent
public class V2AutoImportService {
    private static final Logger log = LoggerFactory.getLogger(V2AutoImportService.class);
    private static final int MAX_HISTORY = 50;
    public static final String KEY_SOURCE_FILE = "__source__";
    public static final String KEY_DATA_SOURCE_FILE = "__data_source__";
    public static final String KEY_DATASOURCE = "__datasource__";

    private final StarBotPushConfigProperties pluginProperties;
    private final PushConfigMigrationService migrationService;
    private final PushDataSourceService dataSourceService;

    private final Object scanLock = new Object();
    private final Object watchLock = new Object();
    private final Map<String, PendingFile> pendingFiles = new ConcurrentHashMap<>();
    private final Map<String, String> lastFailedHash = new ConcurrentHashMap<>();
    private final Deque<JSONObject> history = new ConcurrentLinkedDeque<>();

    private WatchService watchService;
    private Thread watchThread;
    private ScheduledExecutorService debounceExecutor;
    private ScheduledFuture<?> pendingScanTask;
    private volatile boolean watcherRunning;
    private volatile String activeWatchedFile;

    public record PendingFile(
            String key,
            String filename,
            String path,
            List<String> missingBots,
            int totalActiveBots,
            String reason,
            String contentHash,
            String detectedAt
    ) {
        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            obj.put("key", this.key);
            obj.put("filename", this.filename);
            obj.put("path", this.path);
            obj.put("missingBots", this.missingBots);
            obj.put("totalActiveBots", this.totalActiveBots);
            obj.put("reason", this.reason);
            obj.put("detectedAt", this.detectedAt);
            return obj;
        }
    }

    public record ScanSummary(
            boolean datasourceConverted,
            int convertedCount,
            int pendingCount,
            int skippedCount,
            int errorCount,
            List<String> messages
    ) {
        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            obj.put("datasourceConverted", this.datasourceConverted);
            obj.put("convertedCount", this.convertedCount);
            obj.put("pendingCount", this.pendingCount);
            obj.put("skippedCount", this.skippedCount);
            obj.put("errorCount", this.errorCount);
            obj.put("messages", this.messages);
            return obj;
        }
    }

    @Autowired
    public V2AutoImportService(
            StarBotPushConfigProperties pluginProperties,
            PushConfigMigrationService migrationService,
            PushDataSourceService dataSourceService
    ) {
        this.pluginProperties = pluginProperties;
        this.migrationService = migrationService;
        this.dataSourceService = dataSourceService;
    }

    /**
     * Runs on ApplicationStartedEvent (before ApplicationReadyEvent / BilibiliAccountService QR wait / LoadDataSourceListener)
     * so root 推送配置.json and 2.0 datasource.json convert immediately and watching is live right away.
     */
    @EventListener(ApplicationStartedEvent.class)
    public void onApplicationStarted() {
        try {
            loadPersistedSettings();
            ScanSummary summary = scanNow(false);
            if (summary.datasourceConverted() || summary.convertedCount() > 0 || summary.pendingCount() > 0) {
                log.info("启动期 2.0 自动转换完成: datasource转换={}, 根目录2.0转换={}, 待映射={}",
                        summary.datasourceConverted(), summary.convertedCount(), summary.pendingCount());
            }
            startOrRestartWatcher();
        } catch (Exception e) {
            log.error("启动期 2.0 自动转换初始化异常", e);
        }
    }

    public Path getSettingsFile() {
        return this.dataSourceService.getEditorDir().resolve("v2-settings.json");
    }

    public void loadPersistedSettings() {
        synchronized (this.scanLock) {
            Path settingsFile = getSettingsFile();
            if (!Files.isRegularFile(settingsFile)) {
                Path legacyFile = Path.of(".push-config-editor", "v2-settings.json").toAbsolutePath().normalize();
                if (!legacyFile.equals(settingsFile) && Files.isRegularFile(legacyFile)) {
                    settingsFile = legacyFile;
                } else {
                    return;
                }
            }
            try {
                JSONObject saved = JSON.parseObject(Files.readString(settingsFile, StandardCharsets.UTF_8));
                if (saved == null) {
                    return;
                }
                applySettingsPatch(saved);
            } catch (Exception e) {
                log.warn("读取 2.0 自动转换设置失败，将使用默认配置: {}", e.getMessage());
            }
        }
    }

    public JSONObject updateSettings(JSONObject patch) throws IOException {
        synchronized (this.scanLock) {
            if (patch != null) {
                applySettingsPatch(patch);
                savePersistedSettings();
            }
            this.lastFailedHash.clear();
            startOrRestartWatcher();
            StarBotPushConfigProperties.V2Import cfg = this.pluginProperties.getV2Import();
            ScanSummary scan = (cfg.isEnabled() || cfg.isAutoConvertDatasource())
                    ? scanNow(false)
                    : new ScanSummary(false, 0, this.pendingFiles.size(), 0, 0, List.of());
            JSONObject resp = new JSONObject();
            resp.put("status", getStatus());
            resp.put("summary", scan.toJson());
            return resp;
        }
    }

    private void applySettingsPatch(JSONObject patch) {
        StarBotPushConfigProperties.V2Import cfg = this.pluginProperties.getV2Import();
        if (patch.containsKey("enabled") && patch.get("enabled") instanceof Boolean b) {
            cfg.setEnabled(b);
        }
        if (patch.containsKey("autoConvertDatasource") && patch.get("autoConvertDatasource") instanceof Boolean b) {
            cfg.setAutoConvertDatasource(b);
        }
        if (patch.containsKey("sourceFile")) {
            String sf = patch.getString("sourceFile");
            if (StringUtils.isNotBlank(sf)) {
                cfg.setSourceFile(sf.strip());
            }
        }
        if (patch.containsKey("writeMode")) {
            String mode = patch.getString("writeMode");
            if ("replace".equalsIgnoreCase(mode) || "merge".equalsIgnoreCase(mode)) {
                cfg.setWriteMode(mode.toLowerCase());
            }
        }
        if (patch.containsKey("defaultPlatform")) {
            String dp = patch.getString("defaultPlatform");
            cfg.setDefaultPlatform(dp == null ? "" : dp.strip());
        }
        if (patch.containsKey("botPlatforms") && patch.get("botPlatforms") instanceof JSONObject mapObj) {
            Map<String, String> next = new LinkedHashMap<>();
            for (String k : mapObj.keySet()) {
                String v = mapObj.getString(k);
                if (StringUtils.isNotBlank(k) && StringUtils.isNotBlank(v)) {
                    next.put(k.strip(), v.strip());
                }
            }
            cfg.setBotPlatforms(next);
        }
    }

    private void savePersistedSettings() throws IOException {
        StarBotPushConfigProperties.V2Import cfg = this.pluginProperties.getV2Import();
        JSONObject out = new JSONObject();
        out.put("enabled", cfg.isEnabled());
        out.put("autoConvertDatasource", cfg.isAutoConvertDatasource());
        out.put("sourceFile", cfg.getSourceFile());
        out.put("writeMode", cfg.getWriteMode());
        out.put("defaultPlatform", cfg.getDefaultPlatform());
        out.put("botPlatforms", cfg.getBotPlatforms());

        Path settingsFile = getSettingsFile();
        Files.createDirectories(settingsFile.getParent());
        Path tmp = settingsFile.resolveSibling(settingsFile.getFileName() + ".tmp");
        Files.writeString(tmp, JSON.toJSONString(out, JSONWriter.Feature.PrettyFormat) + "\n", StandardCharsets.UTF_8);
        try {
            Files.move(tmp, settingsFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, settingsFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Re-checks right before official LoadDataSourceListener (@Order(0)) after all senders finish registering.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Order(-100)
    public void onStartupPreLoad() {
        try {
            ScanSummary summary = scanNow(false);
            if (summary.datasourceConverted() || summary.convertedCount() > 0 || summary.pendingCount() > 0) {
                log.info("加载数据源前 2.0 自动转换完成: datasource转换={}, 根目录2.0转换={}, 待映射={}",
                        summary.datasourceConverted(), summary.convertedCount(), summary.pendingCount());
            }
            if (!this.watcherRunning) {
                startOrRestartWatcher();
            }
        } catch (Exception e) {
            log.error("加载数据源前 2.0 自动转换检测异常", e);
        }
    }

    @EventListener(StarBotConfigChangedEvent.class)
    public void onConfigChanged(StarBotConfigChangedEvent event) {
        if (event != null && event.isChanged("starbot.push-config.v2-import")) {
            log.info("检测到 2.0 自动转换配置变更，正在重新初始化监听并执行扫描");
            this.lastFailedHash.clear();
            startOrRestartWatcher();
            scheduleDebouncedScan();
        }
    }

    @PreDestroy
    public void shutdown() {
        stopWatcher();
    }

    public Path resolveSourceFile() {
        String configured = this.pluginProperties != null && this.pluginProperties.getV2Import() != null
                ? this.pluginProperties.getV2Import().getSourceFile()
                : "推送配置.json";
        if (StringUtils.isBlank(configured)) {
            configured = "推送配置.json";
        }
        return Path.of(configured).toAbsolutePath().normalize();
    }

    /**
     * Resolves all watched 2.0 source file candidates.
     * In StarBot 3.0-beta13, datasource.json moved to data/datasource.json; when sourceFile is a bare
     * filename (default: 推送配置.json), both root/推送配置.json and data/推送配置.json are supported.
     */
    public Map<String, Path> resolveSourceCandidates() {
        Map<String, Path> candidates = new LinkedHashMap<>();
        String configured = this.pluginProperties != null && this.pluginProperties.getV2Import() != null
                ? this.pluginProperties.getV2Import().getSourceFile()
                : "推送配置.json";
        if (StringUtils.isBlank(configured)) {
            configured = "推送配置.json";
        }
        Path rawPath = Path.of(configured);
        Path primary = rawPath.toAbsolutePath().normalize();
        candidates.put(KEY_SOURCE_FILE, primary);

        if (!rawPath.isAbsolute() && rawPath.getParent() == null) {
            Path dsParent = this.dataSourceService.getDatasourcePath().getParent();
            if (dsParent != null) {
                Path secondary = dsParent.resolve(rawPath.getFileName()).toAbsolutePath().normalize();
                if (!secondary.equals(primary)) {
                    candidates.put(KEY_DATA_SOURCE_FILE, secondary);
                }
            }
        }
        return candidates;
    }

    public JSONObject getStatus() {
        StarBotPushConfigProperties.V2Import cfg = this.pluginProperties.getV2Import();
        Map<String, Path> candidates = resolveSourceCandidates();
        Path sourceFile = candidates.get(KEY_SOURCE_FILE);
        boolean anyExists = candidates.values().stream().anyMatch(Files::isRegularFile);
        JSONObject status = new JSONObject();
        status.put("enabled", cfg.isEnabled());
        status.put("sourceFile", sourceFile.toString());
        status.put("sourceFiles", candidates.values().stream().map(Path::toString).toList());
        status.put("sourceFileRaw", cfg.getSourceFile());
        status.put("sourceFileExists", anyExists);
        status.put("autoConvertDatasource", cfg.isAutoConvertDatasource());
        status.put("writeMode", cfg.getWriteMode());
        status.put("defaultPlatform", this.dataSourceService.resolveDefaultTargetPlatform());
        status.put("configuredDefaultPlatform", cfg.getDefaultPlatform());
        status.put("botPlatforms", cfg.getBotPlatforms());
        status.put("watcherRunning", this.watcherRunning);
        status.put("activeWatchedFile", this.activeWatchedFile);

        List<JSONObject> pending = this.pendingFiles.values().stream()
                .sorted(Comparator.comparing(PendingFile::filename))
                .map(PendingFile::toJson)
                .toList();
        status.put("pendingFiles", pending);
        status.put("history", new ArrayList<>(this.history));
        return status;
    }

    /**
     * Scans root 推送配置.json and (optionally) datasource.json for StarBot 2.0 configs.
     */
    public ScanSummary scanNow(boolean manualTrigger) {
        synchronized (this.scanLock) {
            StarBotPushConfigProperties.V2Import cfg = this.pluginProperties.getV2Import();
            List<String> messages = new ArrayList<>();
            boolean dsConverted = false;
            int convertedCount = 0;
            int skippedCount = 0;
            int errorCount = 0;

            if (manualTrigger) {
                this.lastFailedHash.clear();
            }

            // 1. Check root datasource.json if autoConvertDatasource is enabled
            Path dsPath = this.dataSourceService.getDatasourcePath();
            if (cfg.isAutoConvertDatasource()) {
                if (Files.isRegularFile(dsPath)) {
                    try {
                        String raw = Files.readString(dsPath, StandardCharsets.UTF_8);
                        if (StringUtils.isNotBlank(raw)) {
                            PushConfigMigrationService.FormatVersion version = this.migrationService.detectVersion(raw);
                            if (version == PushConfigMigrationService.FormatVersion.V2
                                    || this.migrationService.hasLegacyV3EventFormat(raw)) {
                                dsConverted = convertRootDatasourceWithMappings(dsPath, raw, cfg.getBotPlatforms(), messages);
                                if (dsConverted) {
                                    this.lastFailedHash.remove(KEY_SOURCE_FILE);
                                    this.lastFailedHash.remove(KEY_DATA_SOURCE_FILE);
                                }
                            } else {
                                this.pendingFiles.remove(KEY_DATASOURCE);
                            }
                        }
                    } catch (MissingBotPlatformMappingException missing) {
                        String hash = safeHashFile(dsPath);
                        this.pendingFiles.put(KEY_DATASOURCE, new PendingFile(
                                KEY_DATASOURCE,
                                dsPath.getFileName().toString(),
                                dsPath.toString(),
                                missing.getMissingBots(),
                                missing.getTotalActiveBots(),
                                missing.getMessage(),
                                hash,
                                Instant.now().toString()
                        ));
                        messages.add("数据源 " + dsPath.getFileName() + " 为多机器人 2.0 格式，等待补充平台映射：" + String.join(", ", missing.getMissingBots()));
                    } catch (Exception e) {
                        errorCount++;
                        messages.add("检测数据源 " + dsPath.getFileName() + " 失败：" + e.getMessage());
                        log.warn("检测数据源 {} 失败: {}", dsPath, e.getMessage());
                    }
                } else {
                    this.pendingFiles.remove(KEY_DATASOURCE);
                }
            }

            // 2. Check StarBot 2.0 file candidates (default: 推送配置.json in root and data/)
            if (cfg.isEnabled() || manualTrigger) {
                Map<String, Path> candidates = resolveSourceCandidates();
                if (!candidates.containsKey(KEY_DATA_SOURCE_FILE)) {
                    this.pendingFiles.remove(KEY_DATA_SOURCE_FILE);
                }
                for (Map.Entry<String, Path> entry : candidates.entrySet()) {
                    String candidateKey = entry.getKey();
                    Path sourceFile = entry.getValue();
                    if (!Files.isRegularFile(sourceFile)) {
                        this.pendingFiles.remove(candidateKey);
                        continue;
                    }
                    if (sourceFile.equals(dsPath)) {
                        this.pendingFiles.remove(candidateKey);
                        continue;
                    }
                    String name = sourceFile.getFileName().toString();
                    String dsHash = safeHashFile(dsPath);
                    try {
                        String raw = Files.readString(sourceFile, StandardCharsets.UTF_8);
                        String failureKey = PushDataSourceService.sha256(raw) + ":" + dsHash;
                        if (!manualTrigger && Objects.equals(this.lastFailedHash.get(candidateKey), failureKey)) {
                            skippedCount++;
                        } else if (StringUtils.isBlank(raw)) {
                            skippedCount++;
                        } else {
                            PushConfigMigrationService.FormatVersion version = this.migrationService.detectVersion(raw);
                            if (version != PushConfigMigrationService.FormatVersion.V2
                                    && !this.migrationService.hasLegacyV3EventFormat(raw)) {
                                skippedCount++;
                                messages.add("跳过非旧版格式文件：" + name);
                            } else {
                                convertSourceFileWithOptions(sourceFile, raw, cfg.getBotPlatforms(), cfg.getWriteMode(), messages);
                                this.pendingFiles.remove(candidateKey);
                                this.lastFailedHash.remove(candidateKey);
                                convertedCount++;
                            }
                        }
                    } catch (MissingBotPlatformMappingException missing) {
                        String hash = safeHashFile(sourceFile);
                        this.pendingFiles.put(candidateKey, new PendingFile(
                                candidateKey,
                                name,
                                sourceFile.toString(),
                                missing.getMissingBots(),
                                missing.getTotalActiveBots(),
                                missing.getMessage(),
                                hash,
                                Instant.now().toString()
                        ));
                        this.lastFailedHash.put(candidateKey, hash + ":" + dsHash);
                        messages.add("待映射多机器人 2.0 文件：" + name + "（缺少 " + String.join(", ", missing.getMissingBots()) + "）");
                    } catch (Exception e) {
                        errorCount++;
                        String hash = safeHashFile(sourceFile);
                        this.lastFailedHash.put(candidateKey, hash + ":" + dsHash);
                        recordHistory("error", name, e.getMessage(), List.of());
                        messages.add("转换文件 " + name + " 失败：" + e.getMessage());
                        log.warn("自动转换 2.0 文件 {} 失败: {}", sourceFile, e.getMessage());
                    }
                }
            }

            return new ScanSummary(dsConverted, convertedCount, this.pendingFiles.size(), skippedCount, errorCount, messages);
        }
    }

    /**
     * Converts a pending multi-bot 2.0 file with user-supplied bot -> platform mappings, then deletes the 2.0 file.
     */
    public JSONObject convertPendingFile(String key, Map<String, String> extraBotPlatforms, String writeModeOverride) throws IOException {
        synchronized (this.scanLock) {
            PendingFile pending = this.pendingFiles.get(key);
            if (pending == null) {
                throw new IllegalArgumentException("找不到待转换的 2.0 文件记录: " + key);
            }
            Path file = Path.of(pending.path());
            if (!Files.isRegularFile(file)) {
                this.pendingFiles.remove(key);
                throw new IllegalArgumentException("待转换文件已不存在: " + pending.filename());
            }
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            StarBotPushConfigProperties.V2Import cfg = this.pluginProperties.getV2Import();
            Map<String, String> mergedPlatforms = new LinkedHashMap<>();
            if (cfg.getBotPlatforms() != null) {
                mergedPlatforms.putAll(cfg.getBotPlatforms());
            }
            if (extraBotPlatforms != null) {
                mergedPlatforms.putAll(extraBotPlatforms);
            }
            List<String> messages = new ArrayList<>();
            if (KEY_DATASOURCE.equals(key)) {
                convertRootDatasourceWithMappings(file, raw, mergedPlatforms, messages);
                this.lastFailedHash.remove(KEY_SOURCE_FILE);
                this.lastFailedHash.remove(KEY_DATA_SOURCE_FILE);
            } else {
                String mode = StringUtils.isBlank(writeModeOverride) ? cfg.getWriteMode() : writeModeOverride;
                convertSourceFileWithOptions(file, raw, mergedPlatforms, mode, messages);
            }
            this.pendingFiles.remove(key);
            this.lastFailedHash.remove(key);

            JSONObject resp = new JSONObject();
            resp.put("converted", true);
            resp.put("filename", pending.filename());
            resp.put("messages", messages);
            resp.put("status", getStatus());
            return resp;
        }
    }

    public JSONObject discardPendingFile(String key) throws IOException {
        synchronized (this.scanLock) {
            PendingFile pending = this.pendingFiles.remove(key);
            if (pending == null) {
                throw new IllegalArgumentException("找不到待转换文件记录: " + key);
            }
            if (!KEY_DATASOURCE.equals(key)) {
                Path file = Path.of(pending.path());
                Files.deleteIfExists(file);
            }
            this.lastFailedHash.remove(key);
            recordHistory("discarded", pending.filename(), "已删除待转换的 2.0 文件", List.of());
            return getStatus();
        }
    }

    private boolean convertRootDatasourceWithMappings(Path dsPath, String raw, Map<String, String> botPlatforms, List<String> messages) throws IOException {
        PushConfigMigrationService.ConversionOptions opts = PushConfigMigrationService.ConversionOptions.of(
                this.dataSourceService.resolveDefaultTargetPlatform(),
                botPlatforms
        );
        PushConfigMigrationService.ConversionResult converted = this.migrationService.convert(raw, opts);
        String expectedRevision = PushDataSourceService.sha256(raw);
        this.dataSourceService.applyUsers(converted.users(), expectedRevision, true, "v2-root-auto");
        this.pendingFiles.remove(KEY_DATASOURCE);
        String label = converted.sourceVersion() == PushConfigMigrationService.FormatVersion.V2
                ? "2.0"
                : "旧版 3.0（event 字段）";
        String msg = "已自动将 " + label + " " + dsPath.getFileName() + " 原地转为 3.0-beta13 格式（"
                + converted.userCount() + " 位主播 / " + converted.targetCount() + " 个目标）";
        messages.add(msg);
        recordHistory("converted", dsPath.getFileName().toString(), msg, converted.warnings());
        log.info("{}", msg);
        return true;
    }

    private void convertSourceFileWithOptions(
            Path sourceFile,
            String raw,
            Map<String, String> botPlatforms,
            String writeMode,
            List<String> messages
    ) throws IOException {
        PushConfigMigrationService.ConversionOptions opts = PushConfigMigrationService.ConversionOptions.of(
                this.dataSourceService.resolveDefaultTargetPlatform(),
                botPlatforms
        );
        PushConfigMigrationService.ConversionResult converted = this.migrationService.convert(raw, opts);

        boolean mergeMode = "merge".equalsIgnoreCase(writeMode);
        JSONArray combined;
        String expectedRevision = null;
        if (mergeMode) {
            ExistingDatasource existing = readCurrentUsersForMerge(opts);
            expectedRevision = existing.revision();
            combined = this.migrationService.combineUsers(existing.users(), converted.users(), "merge");
        } else {
            combined = converted.users();
        }
        this.dataSourceService.applyUsers(combined, expectedRevision, true, "v2-import");

        // Delete source file only after datasource.json has been validated and written atomically
        Files.deleteIfExists(sourceFile);

        String modeLabel = mergeMode ? "合并更新" : "整份替换";
        String msg = "已自动将 " + sourceFile.getFileName() + " 转换为 3.0-beta13 格式写入 " + this.dataSourceService.getDatasourcePath().getFileName() + "（"
                + modeLabel + "，" + converted.userCount() + " 位主播 / " + converted.targetCount() + " 个目标），并已删除原 2.0 文件";
        messages.add(msg);
        recordHistory("converted", sourceFile.getFileName().toString(), msg, converted.warnings());
        log.info("{}", msg);
    }

    private record ExistingDatasource(JSONArray users, String revision) {
    }

    /**
     * Reads and validates the current datasource.json strictly for merge mode.
     * Never silently falls back to an empty array when datasource.json exists with non-blank
     * content that cannot be read, parsed, or converted, preventing merge from degenerating into overwrite.
     */
    private ExistingDatasource readCurrentUsersForMerge(PushConfigMigrationService.ConversionOptions opts) throws IOException {
        Path dsPath = this.dataSourceService.getDatasourcePath();
        if (!Files.exists(dsPath)) {
            return new ExistingDatasource(new JSONArray(), PushDataSourceService.sha256("[]"));
        }
        if (!Files.isRegularFile(dsPath)) {
            throw new IllegalArgumentException("合并模式中止：当前 datasource.json 路径不是普通文件，已保留现有配置与导入源文件");
        }
        String raw;
        try {
            raw = Files.readString(dsPath, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IOException("合并模式中止：读取现有 datasource.json 失败（" + e.getMessage() + "），已保留现有配置与导入源文件", e);
        }
        String revision = PushDataSourceService.sha256(raw);
        if (StringUtils.isBlank(raw)) {
            return new ExistingDatasource(new JSONArray(), revision);
        }
        try {
            PushConfigMigrationService.FormatVersion version = this.migrationService.detectVersion(raw);
            if (version != PushConfigMigrationService.FormatVersion.V3) {
                throw new IllegalArgumentException(
                        "当前 datasource.json 仍为未转换的 StarBot 2.0 格式，无法直接合并，请先完成 datasource.json 转换或改用整份替换模式"
                );
            }
            PushConfigMigrationService.ConversionResult normalized = this.migrationService.convert(raw, opts);
            return new ExistingDatasource(normalized.users(), revision);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(
                    "合并模式中止：现有 datasource.json 无法解析或转换（" + e.getMessage() + "），已保留现有配置与导入源文件",
                    e
            );
        }
    }

    public void startOrRestartWatcher() {
        synchronized (this.watchLock) {
            stopWatcher();
            StarBotPushConfigProperties.V2Import cfg = this.pluginProperties.getV2Import();
            if (cfg == null || (!cfg.isEnabled() && !cfg.isAutoConvertDatasource())) {
                return;
            }
            try {
                this.watchService = FileSystems.getDefault().newWatchService();
                this.debounceExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "starbot-v2-import-debounce");
                    t.setDaemon(true);
                    return t;
                });

                Map<WatchKey, Path> keyMap = new LinkedHashMap<>();
                Map<Path, List<String>> watchedFilesByDir = new LinkedHashMap<>();
                Map<String, Path> candidates = resolveSourceCandidates();
                Path primarySource = candidates.get(KEY_SOURCE_FILE);

                if (cfg.isEnabled()) {
                    for (Path candidate : candidates.values()) {
                        Path parent = candidate.getParent();
                        if (parent == null) {
                            continue;
                        }
                        if (!Files.exists(parent)) {
                            Files.createDirectories(parent);
                        }
                        if (Files.isDirectory(parent)) {
                            watchedFilesByDir.computeIfAbsent(parent, k -> new ArrayList<>())
                                    .add(candidate.getFileName().toString());
                        }
                    }
                    this.activeWatchedFile = primarySource.toString();
                }

                Path dsPath = this.dataSourceService.getDatasourcePath();
                Path dsParent = dsPath.getParent();
                if (cfg.isAutoConvertDatasource() && dsParent != null) {
                    if (!Files.exists(dsParent)) {
                        Files.createDirectories(dsParent);
                    }
                    if (Files.isDirectory(dsParent)) {
                        watchedFilesByDir.computeIfAbsent(dsParent, k -> new ArrayList<>())
                                .add(dsPath.getFileName().toString());
                    }
                }

                for (Path dir : watchedFilesByDir.keySet()) {
                    WatchKey key = dir.register(
                            this.watchService,
                            StandardWatchEventKinds.ENTRY_CREATE,
                            StandardWatchEventKinds.ENTRY_MODIFY
                    );
                    keyMap.put(key, dir);
                }

                if (keyMap.isEmpty()) {
                    stopWatcher();
                    return;
                }

                this.watcherRunning = true;
                WatchService localWatch = this.watchService;

                this.watchThread = new Thread(
                        () -> runWatchLoop(localWatch, keyMap, watchedFilesByDir),
                        "starbot-v2-import-watcher"
                );
                this.watchThread.setDaemon(true);
                this.watchThread.start();
                log.info("已启动 2.0 推送配置监听（监听文件: {}，数据源: {}，自动升级旧版数据源: {}）",
                        candidates.values(), dsPath, cfg.isAutoConvertDatasource());
            } catch (IOException e) {
                log.error("启动 2.0 推送配置监听失败", e);
                stopWatcher();
            }
        }
    }

    private void runWatchLoop(
            WatchService ws,
            Map<WatchKey, Path> keyMap,
            Map<Path, List<String>> watchedFilesByDir
    ) {
        while (this.watcherRunning) {
            WatchKey key;
            try {
                key = ws.take();
            } catch (InterruptedException | ClosedWatchServiceException e) {
                break;
            }
            Path dir = keyMap.get(key);
            List<String> expectedNames = dir != null ? watchedFilesByDir.getOrDefault(dir, List.of()) : List.of();
            boolean relevant = false;
            for (WatchEvent<?> event : key.pollEvents()) {
                if (event.kind() == StandardWatchEventKinds.OVERFLOW) {
                    relevant = true;
                    continue;
                }
                Object ctx = event.context();
                if (!(ctx instanceof Path filename)) {
                    continue;
                }
                String name = filename.toString();
                for (String expected : expectedNames) {
                    if (name.equalsIgnoreCase(expected)) {
                        relevant = true;
                        break;
                    }
                }
            }
            boolean valid = key.reset();
            if (relevant) {
                scheduleDebouncedScan();
            }
            if (!valid) {
                keyMap.remove(key);
                if (keyMap.isEmpty()) {
                    break;
                }
            }
        }
    }

    private void scheduleDebouncedScan() {
        synchronized (this.watchLock) {
            if (this.debounceExecutor == null || this.debounceExecutor.isShutdown()) {
                return;
            }
            if (this.pendingScanTask != null) {
                this.pendingScanTask.cancel(false);
            }
            this.pendingScanTask = this.debounceExecutor.schedule(() -> {
                try {
                    scanNow(false);
                } catch (Exception e) {
                    log.warn("后台 2.0 自动转换扫描失败: {}", e.getMessage());
                }
            }, 800, TimeUnit.MILLISECONDS);
        }
    }

    private void stopWatcher() {
        synchronized (this.watchLock) {
            this.watcherRunning = false;
            this.activeWatchedFile = null;
            if (this.pendingScanTask != null) {
                this.pendingScanTask.cancel(false);
                this.pendingScanTask = null;
            }
            if (this.watchService != null) {
                try {
                    this.watchService.close();
                } catch (IOException ignored) {
                }
                this.watchService = null;
            }
            if (this.watchThread != null) {
                this.watchThread.interrupt();
                this.watchThread = null;
            }
            if (this.debounceExecutor != null) {
                this.debounceExecutor.shutdownNow();
                this.debounceExecutor = null;
            }
        }
    }

    private void recordHistory(String status, String filename, String message, List<String> warnings) {
        JSONObject item = new JSONObject();
        item.put("time", Instant.now().toString());
        item.put("status", status);
        item.put("filename", filename);
        item.put("message", message);
        item.put("warnings", warnings);
        this.history.addFirst(item);
        while (this.history.size() > MAX_HISTORY) {
            this.history.removeLast();
        }
    }

    private static String safeHashFile(Path path) {
        try {
            return PushDataSourceService.sha256(Files.readString(path, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return "";
        }
    }
}
