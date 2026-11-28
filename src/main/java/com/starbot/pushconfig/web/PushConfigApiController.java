package com.starbot.pushconfig.web;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import com.starbot.pushconfig.config.StarBotPushConfigProperties;
import com.starbot.pushconfig.datasource.BilibiliProfileLookupService;
import com.starbot.pushconfig.datasource.LiveStatusService;
import com.starbot.pushconfig.datasource.PushDataSourceService;
import com.starbot.pushconfig.migration.Beta12ReportSchema;
import com.starbot.pushconfig.migration.MissingBotPlatformMappingException;
import com.starbot.pushconfig.migration.PushConfigMigrationService;
import com.starbot.pushconfig.migration.V2AutoImportService;
import com.starbot.pushconfig.preview.Beta12LiveReportPreviewService;
import com.starlwr.bot.core.plugin.StarBotComponent;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * REST endpoints for the Config Center Push Config tab, protected by official ConfigWebEndpoint auth.
 */
@StarBotComponent
@RestController
@RequestMapping("/config/api/push-config")
public class PushConfigApiController {
    private final PushConfigAuthService authService;
    private final PushDataSourceService dataSourceService;
    private final PushConfigMigrationService migrationService;
    private final V2AutoImportService autoImportService;
    private final BilibiliProfileLookupService profileLookupService;
    private final Beta12LiveReportPreviewService previewService;
    private final StarBotPushConfigProperties pluginProperties;
    private final LiveStatusService liveStatusService;

    @Autowired
    public PushConfigApiController(
            PushConfigAuthService authService,
            PushDataSourceService dataSourceService,
            PushConfigMigrationService migrationService,
            V2AutoImportService autoImportService,
            BilibiliProfileLookupService profileLookupService,
            Beta12LiveReportPreviewService previewService,
            StarBotPushConfigProperties pluginProperties,
            LiveStatusService liveStatusService
    ) {
        this.authService = authService;
        this.dataSourceService = dataSourceService;
        this.migrationService = migrationService;
        this.autoImportService = autoImportService;
        this.profileLookupService = profileLookupService;
        this.previewService = previewService;
        this.pluginProperties = pluginProperties;
        this.liveStatusService = liveStatusService;
    }

    @PostMapping("/live-status")
    public ResponseEntity<byte[]> liveStatus(HttpServletRequest request, @RequestBody(required = false) String body) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            JSONObject payload = parseBody(body);
            JSONArray uids = payload.getJSONArray("uids");
            return okJson(this.liveStatusService.query(uids == null ? new JSONArray() : uids));
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        } catch (Exception e) {
            return errorJson(500, "查询直播状态失败：" + e.getMessage());
        }
    }

    @GetMapping("/state")
    public ResponseEntity<byte[]> getState(HttpServletRequest request) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            JSONObject state = this.dataSourceService.getState();
            state.put("v2Status", this.autoImportService.getStatus());
            return okJson(state);
        } catch (Exception e) {
            return errorJson(500, "读取推送配置状态失败：" + e.getMessage());
        }
    }

    @GetMapping("/metadata")
    public ResponseEntity<byte[]> getMetadata(HttpServletRequest request) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        JSONObject meta = new JSONObject();
        meta.put("schema", Beta12ReportSchema.toMetadataJson());
        meta.put("registeredHandlers", this.dataSourceService.getRegisteredHandlersMetadata());
        meta.put("livePlatforms", this.dataSourceService.getRegisteredLivePlatforms());
        meta.put("senderPlatforms", this.dataSourceService.getRegisteredSenderPlatforms());
        meta.put("defaultTargetPlatform", this.dataSourceService.resolveDefaultTargetPlatform());
        meta.put("nativePreviewAvailable", this.previewService.isNativePreviewAvailable());
        meta.put("jsonAutoReload", this.dataSourceService.isJsonAutoReloadEnabled());
        meta.put("v2Config", JSON.toJSON(this.pluginProperties.getV2Import()));
        return okJson(meta);
    }

    @PostMapping("/validate")
    public ResponseEntity<byte[]> validate(HttpServletRequest request, @RequestBody(required = false) String body) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            JSONObject payload = parseBody(body);
            PushDataSourceService.ValidationReport report;
            if (payload.containsKey("raw") && payload.get("raw") instanceof String raw) {
                report = this.dataSourceService.validateRaw(raw);
            } else {
                report = this.dataSourceService.validateUsers(payload.getJSONArray("users"));
            }
            return okJson(report.toJson());
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        }
    }

    @PostMapping("/draft")
    public ResponseEntity<byte[]> saveDraft(HttpServletRequest request, @RequestBody(required = false) String body) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            JSONObject payload = parseBody(body);
            JSONArray users = payload.getJSONArray("users");
            String expectedRevision = payload.getString("expectedRevision");
            return okJson(this.dataSourceService.saveDraft(users, expectedRevision));
        } catch (PushDataSourceService.RevisionConflictException conflict) {
            JSONObject err = JSONObject.of(
                    "message", conflict.getMessage(),
                    "conflict", true,
                    "expectedRevision", conflict.getExpectedRevision(),
                    "currentRevision", conflict.getCurrentRevision()
            );
            return jsonResponse(409, err);
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        } catch (Exception e) {
            return errorJson(500, "保存草稿失败：" + e.getMessage());
        }
    }

    @PostMapping("/draft/apply")
    public ResponseEntity<byte[]> applyDraft(HttpServletRequest request, @RequestBody(required = false) String body) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            JSONObject payload = parseBody(body);
            JSONArray users = payload.getJSONArray("users");
            String expectedRevision = payload.getString("expectedRevision");
            boolean clearDraft = !payload.containsKey("clearDraft") || payload.getBooleanValue("clearDraft");
            PushDataSourceService.ApplyResult applied = this.dataSourceService.applyUsers(users, expectedRevision, clearDraft, "panel-apply");
            JSONObject resp = new JSONObject();
            resp.put("applied", true);
            resp.put("revision", applied.revision());
            resp.put("backupFile", applied.backupFile());
            resp.put("autoReloadEnabled", applied.autoReloadEnabled());
            resp.put("manualReloadTriggered", applied.manualReloadTriggered());
            resp.put("validation", applied.validation().toJson());
            resp.put("state", this.dataSourceService.getState());
            return okJson(resp);
        } catch (PushDataSourceService.RevisionConflictException conflict) {
            JSONObject err = JSONObject.of(
                    "message", conflict.getMessage(),
                    "conflict", true,
                    "expectedRevision", conflict.getExpectedRevision(),
                    "currentRevision", conflict.getCurrentRevision()
            );
            return jsonResponse(409, err);
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        } catch (Exception e) {
            return errorJson(500, "应用推送配置失败：" + e.getMessage());
        }
    }

    @PostMapping("/draft/revert")
    public ResponseEntity<byte[]> revertDraft(HttpServletRequest request) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            return okJson(this.dataSourceService.revertDraft());
        } catch (Exception e) {
            return errorJson(500, "放弃草稿失败：" + e.getMessage());
        }
    }

    @PostMapping("/convert")
    public ResponseEntity<byte[]> convertConfig(HttpServletRequest request, @RequestBody(required = false) String body) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            JSONObject payload = parseBody(body);
            String raw = payload.getString("raw");
            if (StringUtils.isBlank(raw)) {
                return errorJson(400, "导入的 JSON 内容不能为空");
            }
            String defaultPlatform = payload.getString("defaultPlatform");
            if (StringUtils.isBlank(defaultPlatform)) {
                defaultPlatform = this.dataSourceService.resolveDefaultTargetPlatform();
            }
            Map<String, String> botPlatforms = new LinkedHashMap<>();
            if (this.pluginProperties.getV2Import().getBotPlatforms() != null) {
                botPlatforms.putAll(this.pluginProperties.getV2Import().getBotPlatforms());
            }
            JSONObject reqPlatforms = payload.getJSONObject("botPlatforms");
            if (reqPlatforms != null) {
                for (String key : reqPlatforms.keySet()) {
                    String val = reqPlatforms.getString(key);
                    if (StringUtils.isNotBlank(val)) {
                        botPlatforms.put(key.strip(), val.strip());
                    }
                }
            }
            PushConfigMigrationService.ConversionResult converted = this.migrationService.convert(
                    raw,
                    PushConfigMigrationService.ConversionOptions.of(defaultPlatform, botPlatforms)
            );
            String writeMode = payload.getString("writeMode");
            JSONArray resultUsers = converted.users();
            if ("merge".equalsIgnoreCase(writeMode)) {
                JSONArray baseUsers = payload.getJSONArray("baseUsers");
                if (baseUsers != null) {
                    resultUsers = this.migrationService.combineUsers(baseUsers, resultUsers, "merge");
                }
            }
            PushDataSourceService.ValidationReport validation = this.dataSourceService.validateUsers(resultUsers);
            JSONObject resp = new JSONObject();
            resp.put("needsPlatformMapping", false);
            resp.put("sourceVersion", converted.sourceVersion().name());
            resp.put("users", resultUsers);
            resp.put("warnings", converted.warnings());
            resp.put("userCount", converted.userCount());
            resp.put("targetCount", converted.targetCount());
            resp.put("messageCount", converted.messageCount());
            resp.put("validation", validation.toJson());
            return okJson(resp);
        } catch (MissingBotPlatformMappingException missing) {
            JSONObject resp = new JSONObject();
            resp.put("needsPlatformMapping", true);
            resp.put("sourceVersion", "V2");
            resp.put("missingBots", missing.getMissingBots());
            resp.put("totalActiveBots", missing.getTotalActiveBots());
            resp.put("message", missing.getMessage());
            return okJson(resp);
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        } catch (Exception e) {
            return errorJson(500, "转换配置失败：" + e.getMessage());
        }
    }

    @GetMapping("/backups")
    public ResponseEntity<byte[]> listBackups(HttpServletRequest request) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            return okJson(JSONObject.of("backups", this.dataSourceService.listBackups()));
        } catch (Exception e) {
            return errorJson(500, "获取备份列表失败：" + e.getMessage());
        }
    }

    @PostMapping("/backups/{filename}/stage")
    public ResponseEntity<byte[]> stageBackup(HttpServletRequest request, @PathVariable("filename") String filename) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            return okJson(this.dataSourceService.stageBackupAsDraft(filename));
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        } catch (Exception e) {
            return errorJson(500, "载入备份到草稿失败：" + e.getMessage());
        }
    }

    @GetMapping("/v2/status")
    public ResponseEntity<byte[]> getV2Status(HttpServletRequest request) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        return okJson(this.autoImportService.getStatus());
    }

    @PostMapping("/v2/settings")
    public ResponseEntity<byte[]> updateV2Settings(HttpServletRequest request, @RequestBody(required = false) String body) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            JSONObject payload = parseBody(body);
            JSONObject result = this.autoImportService.updateSettings(payload);
            result.put("state", this.dataSourceService.getState());
            return okJson(result);
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        } catch (Exception e) {
            return errorJson(500, "更新 2.0 自动转换设置失败：" + e.getMessage());
        }
    }

    @PostMapping("/v2/scan")
    public ResponseEntity<byte[]> scanV2(HttpServletRequest request) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            V2AutoImportService.ScanSummary summary = this.autoImportService.scanNow(true);
            JSONObject resp = new JSONObject();
            resp.put("summary", summary.toJson());
            resp.put("status", this.autoImportService.getStatus());
            resp.put("state", this.dataSourceService.getState());
            return okJson(resp);
        } catch (Exception e) {
            return errorJson(500, "扫描 2.0 目录失败：" + e.getMessage());
        }
    }

    @PostMapping("/v2/pending/{key}/convert")
    public ResponseEntity<byte[]> convertPendingV2(
            HttpServletRequest request,
            @PathVariable("key") String key,
            @RequestBody(required = false) String body
    ) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            JSONObject payload = parseBody(body);
            Map<String, String> botPlatforms = new LinkedHashMap<>();
            JSONObject reqMap = payload.getJSONObject("botPlatforms");
            if (reqMap != null) {
                for (String k : reqMap.keySet()) {
                    String v = reqMap.getString(k);
                    if (StringUtils.isNotBlank(v)) {
                        botPlatforms.put(k.strip(), v.strip());
                    }
                }
            }
            String writeMode = payload.getString("writeMode");
            JSONObject result = this.autoImportService.convertPendingFile(key, botPlatforms, writeMode);
            result.put("state", this.dataSourceService.getState());
            return okJson(result);
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        } catch (Exception e) {
            return errorJson(500, "转换待处理 2.0 文件失败：" + e.getMessage());
        }
    }

    @PostMapping("/v2/pending/{key}/discard")
    public ResponseEntity<byte[]> discardPendingV2(HttpServletRequest request, @PathVariable("key") String key) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            return okJson(this.autoImportService.discardPendingFile(key));
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        } catch (Exception e) {
            return errorJson(500, "忽略待处理文件失败：" + e.getMessage());
        }
    }

    @GetMapping("/bilibili/user/{uid}")
    public ResponseEntity<byte[]> lookupBilibiliUser(HttpServletRequest request, @PathVariable("uid") String uid) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            return okJson(this.profileLookupService.lookupUp(uid));
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        }
    }

    @PostMapping("/live-report/preview")
    public ResponseEntity<byte[]> previewLiveReport(HttpServletRequest request, @RequestBody(required = false) String body) {
        ResponseEntity<byte[]> denied = this.authService.checkAuthorized(request);
        if (denied != null) {
            return denied;
        }
        try {
            JSONObject payload = parseBody(body);
            JSONObject modules = payload.getJSONObject("modules");
            String uid = payload.getString("uid");
            String uname = payload.getString("uname");
            String roomId = payload.getString("roomId");
            Beta12LiveReportPreviewService.PreviewResult result = this.previewService.renderPreview(modules, uid, uname, roomId);
            return okJson(result.toJson());
        } catch (IllegalStateException e) {
            return errorJson(503, e.getMessage());
        } catch (IllegalArgumentException e) {
            return errorJson(400, e.getMessage());
        } catch (Exception e) {
            return errorJson(500, "渲染直播报告预览失败：" + e.getMessage());
        }
    }

    private static JSONObject parseBody(String body) {
        if (StringUtils.isBlank(body)) {
            return new JSONObject();
        }
        try {
            JSONObject parsed = JSON.parseObject(body);
            if (parsed == null) {
                throw new IllegalArgumentException("请求体必须是 JSON 对象");
            }
            return parsed;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("请求体 JSON 格式错误：" + e.getMessage(), e);
        }
    }

    private static ResponseEntity<byte[]> okJson(Object data) {
        return jsonResponse(200, data);
    }

    private static ResponseEntity<byte[]> errorJson(int status, String message) {
        return jsonResponse(status, JSONObject.of("message", message));
    }

    private static ResponseEntity<byte[]> jsonResponse(int status, Object data) {
        byte[] bytes = JSON.toJSONString(data, JSONWriter.Feature.WriteNulls).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Cache-Control", "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .body(bytes);
    }
}
