package com.starbot.pushconfig;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.starbot.pushconfig.config.StarBotPushConfigProperties;
import com.starbot.pushconfig.datasource.PushDataSourceService;
import com.starbot.pushconfig.migration.PushConfigMigrationService;
import com.starbot.pushconfig.migration.V2AutoImportService;
import com.starlwr.bot.core.config.StarBotCoreProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class V2AutoImportServiceTest {
    private static final String SINGLE_BOT_V2 = """
            [
              {
                "qq": 12345678,
                "ups": [
                  {
                    "uid": 22637261,
                    "targets": [
                      {
                        "type": 1,
                        "id": 888888,
                        "live_on": { "enabled": true, "message": "{atall}\\n{uname} 开播了" },
                        "live_off": { "enabled": true, "message": "{uname} 直播结束了" },
                        "live_report": { "enabled": true, "time": true, "danmu": true, "danmu_ranking": 5, "guard_list": true },
                        "dynamic_update": { "enabled": true, "message": "{uname} 发动态了" }
                      }
                    ]
                  }
                ]
              }
            ]
            """;

    private static final String MULTI_BOT_V2 = """
            [
              {
                "qq": 111111,
                "ups": [{ "uid": 10001, "targets": [{ "type": 1, "id": 77777, "live_on": { "enabled": true, "message": "bot1" } }] }]
              },
              {
                "qq": 222222,
                "ups": [{ "uid": 10002, "targets": [{ "type": 1, "id": 88888, "live_on": { "enabled": true, "message": "bot2" } }] }]
              }
            ]
            """;

    @Test
    void convertsRootV2FileDirectlyDeletesSourceCreatesNoBackupOrExtraDirs(@TempDir Path tempDir) throws Exception {
        Path dsPath = tempDir.resolve("datasource.json");
        Path v2File = tempDir.resolve("推送配置.json");

        StarBotCoreProperties coreProps = new StarBotCoreProperties();
        coreProps.getDatasource().setJsonPath(dsPath.toString());

        StarBotPushConfigProperties pluginProps = new StarBotPushConfigProperties();
        pluginProps.getV2Import().setEnabled(true);
        pluginProps.getV2Import().setSourceFile(v2File.toString());
        pluginProps.getV2Import().setAutoConvertDatasource(true);
        pluginProps.getV2Import().setWriteMode("replace");
        pluginProps.getV2Import().setDefaultPlatform("qq-onebot");

        PushConfigMigrationService migration = new PushConfigMigrationService();
        PushDataSourceService dsService = new PushDataSourceService(coreProps, pluginProps, migration, null, null, null, null);
        V2AutoImportService autoImport = new V2AutoImportService(pluginProps, migration, dsService);

        // 1. Place 推送配置.json directly in root -> converts to datasource.json, deletes 推送配置.json, creates NO backup/ or v2-import/
        Files.writeString(v2File, SINGLE_BOT_V2, StandardCharsets.UTF_8);
        V2AutoImportService.ScanSummary summary = autoImport.scanNow(false);
        assertEquals(1, summary.convertedCount());
        assertFalse(Files.exists(v2File), "推送配置.json must be deleted after conversion");
        assertTrue(Files.exists(dsPath), "datasource.json must be written");
        assertFalse(Files.exists(tempDir.resolve("backup")), "Must not create backup/ directory");
        assertFalse(Files.exists(tempDir.resolve("v2-import")), "Must not create v2-import/ directory");

        JSONArray converted = JSON.parseArray(Files.readString(dsPath));
        assertEquals(1, converted.size());
        JSONObject liveOn = converted.getJSONObject(0)
                .getJSONArray("targets").getJSONObject(0)
                .getJSONArray("messages").getJSONObject(0);
        assertTrue(liveOn.getJSONObject("params").getBooleanValue("at_all"));
        assertEquals("{uname} 开播了", liveOn.getJSONObject("params").getString("message"));

        // 2. Place another 推送配置.json in merge mode -> merges and deletes source file
        pluginProps.getV2Import().setWriteMode("merge");
        Files.writeString(v2File, SINGLE_BOT_V2.replace("22637261", "999999"), StandardCharsets.UTF_8);
        V2AutoImportService.ScanSummary mergeSummary = autoImport.scanNow(false);
        assertEquals(1, mergeSummary.convertedCount());
        assertFalse(Files.exists(v2File));
        assertEquals(2, JSON.parseArray(Files.readString(dsPath)).size());

        // 3. Place multi-bot 推送配置.json -> kept intact in pending queue until mapped, then deleted on resolve
        Files.writeString(v2File, MULTI_BOT_V2, StandardCharsets.UTF_8);
        V2AutoImportService.ScanSummary multiSummary = autoImport.scanNow(false);
        assertEquals(0, multiSummary.convertedCount());
        assertEquals(1, multiSummary.pendingCount());
        assertTrue(Files.exists(v2File), "Unmapped multi-bot file must NOT be deleted before resolution");

        JSONObject resolved = autoImport.convertPendingFile(
                V2AutoImportService.KEY_SOURCE_FILE,
                Map.of("111111", "qq-bot-1", "222222", "qq-bot-2"),
                "replace"
        );
        assertTrue(resolved.getBooleanValue("converted"));
        assertFalse(Files.exists(v2File), "Resolved multi-bot 推送配置.json must be deleted");
        assertTrue(autoImport.getStatus().getJSONArray("pendingFiles").isEmpty());
        assertEquals(2, JSON.parseArray(Files.readString(dsPath)).size());
    }

    @Test
    void backgroundRootWatcherDetectsDroppedPushConfigJsonAtRuntime(@TempDir Path tempDir) throws Exception {
        Path dsPath = tempDir.resolve("datasource.json");
        Path v2File = tempDir.resolve("推送配置.json");
        Files.writeString(dsPath, "[]", StandardCharsets.UTF_8);

        StarBotCoreProperties coreProps = new StarBotCoreProperties();
        coreProps.getDatasource().setJsonPath(dsPath.toString());

        StarBotPushConfigProperties pluginProps = new StarBotPushConfigProperties();
        pluginProps.getV2Import().setEnabled(true);
        pluginProps.getV2Import().setSourceFile(v2File.toString());

        PushConfigMigrationService migration = new PushConfigMigrationService();
        PushDataSourceService dsService = new PushDataSourceService(coreProps, pluginProps, migration, null, null, null, null);
        V2AutoImportService autoImport = new V2AutoImportService(pluginProps, migration, dsService);

        autoImport.startOrRestartWatcher();
        try {
            assertTrue(autoImport.getStatus().getBooleanValue("watcherRunning"));
            Files.writeString(v2File, SINGLE_BOT_V2, StandardCharsets.UTF_8);

            long deadline = System.currentTimeMillis() + 6000;
            while (System.currentTimeMillis() < deadline && Files.exists(v2File)) {
                Thread.sleep(150);
            }
            assertFalse(Files.exists(v2File), "Root watcher should auto-convert and delete 推送配置.json");
            assertFalse(Files.exists(tempDir.resolve("backup")));
            JSONArray users = JSON.parseArray(Files.readString(dsPath));
            assertEquals(1, users.size());
            assertEquals("22637261", users.getJSONObject(0).getString("uid"));
        } finally {
            autoImport.shutdown();
        }
    }

    @Test
    void persistsV2AutoConvertToggleSettingsAcrossRestart(@TempDir Path tempDir) throws Exception {
        Path dsPath = tempDir.resolve("datasource.json");
        Files.writeString(dsPath, "[]", StandardCharsets.UTF_8);

        StarBotCoreProperties coreProps = new StarBotCoreProperties();
        coreProps.getDatasource().setJsonPath(dsPath.toString());

        StarBotPushConfigProperties props1 = new StarBotPushConfigProperties();
        PushConfigMigrationService migration = new PushConfigMigrationService();
        PushDataSourceService dsService1 = new PushDataSourceService(coreProps, props1, migration, null, null, null, null);
        V2AutoImportService service1 = new V2AutoImportService(props1, migration, dsService1);
        try {
            service1.updateSettings(JSONObject.of("enabled", false, "autoConvertDatasource", false));
            assertFalse(props1.getV2Import().isEnabled());
            assertFalse(props1.getV2Import().isAutoConvertDatasource());
            assertFalse(service1.getStatus().getBooleanValue("watcherRunning"));
        } finally {
            service1.shutdown();
        }

        // Simulate restart with fresh instances
        StarBotPushConfigProperties props2 = new StarBotPushConfigProperties();
        PushDataSourceService dsService2 = new PushDataSourceService(coreProps, props2, migration, null, null, null, null);
        V2AutoImportService service2 = new V2AutoImportService(props2, migration, dsService2);
        service2.loadPersistedSettings();
        assertFalse(props2.getV2Import().isEnabled());
        assertFalse(props2.getV2Import().isAutoConvertDatasource());
    }

    @Test
    void autoUpgradesLegacyV3EventDatasourceInPlaceWithoutBackup(@TempDir Path tempDir) throws Exception {
        Path dsPath = tempDir.resolve("datasource.json");
        String legacyEventDs = """
                [
                  {
                    "uid": "1234567",
                    "platform": "bilibili",
                    "enabled": true,
                    "targets": [
                      {
                        "platform": "qq-onebot",
                        "type": 1,
                        "num": 777888999,
                        "enabled": true,
                        "messages": [
                          {
                            "enabled": true,
                            "event": "com.starlwr.bot.bilibili.event.live.BilibiliLiveOnEvent",
                            "params": { "message": "{at=all}{uname} 开播啦", "at_all": true }
                          },
                          {
                            "enabled": true,
                            "event": "com.starlwr.bot.bilibili.event.live.BilibiliLiveOffEvent",
                            "params": { "message": "直播时长{time}\\n{uname} 下播了" }
                          },
                          {
                            "enabled": true,
                            "event": "com.starlwr.bot.bilibili.event.dynamic.BilibiliDynamicUpdateEvent",
                            "params": { "message": "{uname} {action}{url}{picture}", "only_self_origin": true, "at_all": false }
                          }
                        ]
                      }
                    ]
                  }
                ]
                """;
        Files.writeString(dsPath, legacyEventDs, StandardCharsets.UTF_8);

        StarBotCoreProperties coreProps = new StarBotCoreProperties();
        coreProps.getDatasource().setJsonPath(dsPath.toString());

        StarBotPushConfigProperties pluginProps = new StarBotPushConfigProperties();
        pluginProps.getV2Import().setEnabled(true);
        pluginProps.getV2Import().setAutoConvertDatasource(true);
        pluginProps.getV2Import().setSourceFile(tempDir.resolve("推送配置.json").toString());

        PushConfigMigrationService migration = new PushConfigMigrationService();
        PushDataSourceService dsService = new PushDataSourceService(coreProps, pluginProps, migration, null, null, null, null);
        V2AutoImportService autoImport = new V2AutoImportService(pluginProps, migration, dsService);

        V2AutoImportService.ScanSummary summary = autoImport.scanNow(false);
        assertTrue(summary.datasourceConverted(), "Legacy V3 event datasource.json should auto-upgrade in place");
        assertEquals(0, summary.errorCount());
        assertFalse(Files.exists(tempDir.resolve("backup")));

        String upgradedRaw = Files.readString(dsPath, StandardCharsets.UTF_8);
        assertFalse(migration.hasLegacyV3EventFormat(upgradedRaw));
        JSONArray users = JSON.parseArray(upgradedRaw);
        JSONArray msgs = users.getJSONObject(0).getJSONArray("targets").getJSONObject(0).getJSONArray("messages");
        assertEquals("com.starlwr.bot.bilibili.handler.BilibiliLiveOnPushHandler", msgs.getJSONObject(0).getString("handler"));
        assertEquals("com.starlwr.bot.bilibili.handler.BilibiliLiveOffPushHandler", msgs.getJSONObject(1).getString("handler"));
        assertEquals("com.starlwr.bot.bilibili.handler.BilibiliDynamicPushHandler", msgs.getJSONObject(2).getString("handler"));
        assertFalse(msgs.getJSONObject(0).containsKey("event"));
        assertTrue(dsService.validateUsers(users).valid());

        // Second scan should be a clean no-op
        V2AutoImportService.ScanSummary second = autoImport.scanNow(false);
        assertFalse(second.datasourceConverted());
        assertEquals(0, second.errorCount());
    }
}
