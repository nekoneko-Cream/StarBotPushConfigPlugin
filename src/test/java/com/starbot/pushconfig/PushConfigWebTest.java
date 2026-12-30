package com.starbot.pushconfig;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.starbot.pushconfig.config.StarBotPushConfigProperties;
import com.starbot.pushconfig.datasource.BilibiliProfileLookupService;
import com.starbot.pushconfig.datasource.LiveStatusService;
import com.starbot.pushconfig.datasource.PushDataSourceService;
import com.starbot.pushconfig.migration.PushConfigMigrationService;
import com.starbot.pushconfig.migration.V2AutoImportService;
import com.starbot.pushconfig.preview.Beta12LiveReportPreviewService;
import com.starbot.pushconfig.web.PushConfigApiController;
import com.starbot.pushconfig.web.PushConfigAuthService;
import com.starbot.pushconfig.web.PushConfigCenterFilter;
import com.starlwr.bot.core.config.ConfigService;
import com.starlwr.bot.core.config.SpringPropertyBridge;
import com.starlwr.bot.core.config.StarBotCoreProperties;
import com.starlwr.bot.core.config.service.ConfigActionService;
import com.starlwr.bot.core.config.service.ConfigEditService;
import com.starlwr.bot.core.config.service.ConfigMetaRegistry;
import com.starlwr.bot.core.config.web.ConfigController;
import com.starlwr.bot.core.config.web.ConfigWebEndpoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies ConfigWebEndpoint auth reuse, HTML asset injection filter, and PushConfigApiController routes.
 */
class PushConfigWebTest {

    @Test
    void enforcesOfficialConfigAuthAndInjectsConfigCenterAssets(@TempDir Path tempDir) throws Exception {
        Path dataDir = tempDir.resolve("data");
        Files.createDirectories(dataDir);
        Path configPath = dataDir.resolve("config.json");
        Files.writeString(configPath, "{}", StandardCharsets.UTF_8);
        Path dsPath = dataDir.resolve("datasource.json");
        Files.writeString(dsPath, "[]", StandardCharsets.UTF_8);

        ConfigMetaRegistry registry = new ConfigMetaRegistry(List.of(), Map.of(), Map.of());
        SpringPropertyBridge bridge = new SpringPropertyBridge(registry);
        ConfigService configService = new ConfigService(configPath, registry, bridge, false);
        ConfigEditService editService = new ConfigEditService(configService, bridge);
        ConfigActionService actionService = new ConfigActionService(registry, bridge, null, getClass().getClassLoader());
        String password = "TestPassword1234";
        ConfigWebEndpoint endpoint = new ConfigWebEndpoint(registry, editService, actionService, password, false, false, "");

        try {
            StarBotCoreProperties coreProps = new StarBotCoreProperties();
            coreProps.getDatasource().setJsonPath(dsPath.toString());
            StarBotPushConfigProperties pluginProps = new StarBotPushConfigProperties();
            pluginProps.getV2Import().setSourceFile(tempDir.resolve("推送配置.json").toString());

            PushConfigMigrationService migration = new PushConfigMigrationService();
            PushDataSourceService dsService = new PushDataSourceService(coreProps, pluginProps, migration, null, null, null, null);
            V2AutoImportService v2Service = new V2AutoImportService(pluginProps, migration, dsService);
            BilibiliProfileLookupService lookup = new BilibiliProfileLookupService(null);
            Beta12LiveReportPreviewService preview = new Beta12LiveReportPreviewService(coreProps, null, null, null);

            ObjectProvider<ConfigWebEndpoint> endpointProvider = new SimpleProvider<>(endpoint);
            PushConfigAuthService authService = new PushConfigAuthService(endpointProvider);
            LiveStatusService liveStatus = new LiveStatusService(null, null);
            liveStatus.setNetworkFallbackEnabled(false);
            PushConfigApiController apiController = new PushConfigApiController(
                    authService, dsService, migration, v2Service, lookup, preview, pluginProps, liveStatus
            );
            ConfigController officialController = new ConfigController(endpoint);

            MockMvc mockMvc = MockMvcBuilders.standaloneSetup(apiController, officialController)
                    .addFilters(new PushConfigCenterFilter())
                    .build();

            // 1. /config/ HTML contains injected push-config.css and push-config.js BEFORE app.js
            MvcResult htmlRes = mockMvc.perform(get("/config/"))
                    .andExpect(status().isOk())
                    .andReturn();
            String html = htmlRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            int pushJsIdx = html.indexOf("assets/push-config.js");
            int appJsIdx = html.indexOf("assets/app.js");
            assertTrue(html.contains("assets/push-config.css"));
            assertTrue(pushJsIdx > 0 && appJsIdx > pushJsIdx, "push-config.js must be injected before app.js");

            // 2. Plugin UI static assets and isolated previous-style app page are served
            mockMvc.perform(get("/config/assets/push-config.css")).andExpect(status().isOk());
            mockMvc.perform(get("/config/assets/push-config.js")).andExpect(status().isOk());
            MvcResult appRes = mockMvc.perform(get("/config/push-config-app/"))
                    .andExpect(status().isOk())
                    .andReturn();
            String appHtml = appRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertTrue(appHtml.contains("ConfigJsonPluginApp"));
            assertTrue(appHtml.contains("添加开播推送"));
            assertTrue(appHtml.contains("自动检测转换"));
            assertTrue(appHtml.contains("showGuardOperateTypeMonthDistributionChart"));

            // 2b. No duplicate Config Center tab is registered
            assertTrue(registry.getMeta().stream().noneMatch(m -> "推送迁移".equals(m.getString("title"))));

            // 3. Unauthorized API requests rejected with 401
            mockMvc.perform(get("/config/api/push-config/state")).andExpect(status().isUnauthorized());
            mockMvc.perform(get("/config/api/push-config/state")
                    .header("Authorization", "Bearer WrongPassword999"))
                    .andExpect(status().isUnauthorized());

            // 4. Cross-origin request rejected with 403
            mockMvc.perform(get("/config/api/push-config/state")
                    .header("Authorization", "Bearer " + password)
                    .header("Host", "127.0.0.1:7827")
                    .header("Origin", "https://evil.example"))
                    .andExpect(status().isForbidden());

            // 5. Authorized requests succeed
            MvcResult stateRes = mockMvc.perform(get("/config/api/push-config/state")
                    .header("Authorization", "Bearer " + password)
                    .header("Host", "127.0.0.1:7827")
                    .header("Origin", "http://127.0.0.1:7827"))
                    .andExpect(status().isOk())
                    .andReturn();
            JSONObject stateJson = JSON.parseObject(stateRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertEquals("V3", stateJson.getString("liveFormat"));

            // 6. Convert single-bot 2.0 via API
            JSONObject convertBody = JSONObject.of("raw", """
                    [{"qq":123456,"ups":[{"uid":22637261,"targets":[{"type":1,"id":99999,"live_on":{"enabled":true,"message":"{atall} hi"}}]}]}]
                    """);
            MvcResult convRes = mockMvc.perform(post("/config/api/push-config/convert")
                    .header("Authorization", "Bearer " + password)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(convertBody.toJSONString()))
                    .andExpect(status().isOk())
                    .andReturn();
            JSONObject convJson = JSON.parseObject(convRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertFalse(convJson.getBooleanValue("needsPlatformMapping"));
            assertEquals("V2", convJson.getString("sourceVersion"));
            assertEquals(1, convJson.getIntValue("userCount"));

            // 7. Toggle 2.0 auto-convert settings via single-entry API and verify persistence
            MvcResult settingsRes = mockMvc.perform(post("/config/api/push-config/v2/settings")
                            .header("Authorization", "Bearer " + password)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enabled\":false,\"autoConvertDatasource\":false}"))
                    .andExpect(status().isOk())
                    .andReturn();
            JSONObject settingsJson = JSON.parseObject(settingsRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertFalse(settingsJson.getJSONObject("status").getBooleanValue("enabled"));
            assertFalse(settingsJson.getJSONObject("status").getBooleanValue("autoConvertDatasource"));
            assertTrue(Files.isRegularFile(dsService.getEditorDir().resolve("v2-settings.json")));

            // 8. Live status endpoint (offline: StarBot LiveDataService absent, network fallback disabled)
            MvcResult liveRes = mockMvc.perform(post("/config/api/push-config/live-status")
                            .header("Authorization", "Bearer " + password)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"uids\":[\"22637261\",\"3546824098974101\",\"bad-uid\"]}"))
                    .andExpect(status().isOk())
                    .andReturn();
            JSONObject liveJson = JSON.parseObject(liveRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertEquals(2, liveJson.getIntValue("queried"));
            assertEquals(0, liveJson.getIntValue("liveCount"));
            assertTrue(liveJson.getJSONObject("statuses").containsKey("3546824098974101"));
            mockMvc.perform(post("/config/api/push-config/live-status")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"uids\":[\"22637261\"]}"))
                    .andExpect(status().isUnauthorized());
        } finally {
            endpoint.destroy();
            configService.destroy();
        }
    }

    private static final class SimpleProvider<T> implements ObjectProvider<T> {
        private final T instance;

        SimpleProvider(T instance) {
            this.instance = instance;
        }

        @Override
        public T getObject() {
            return this.instance;
        }

        @Override
        public T getObject(Object... args) {
            return this.instance;
        }

        @Override
        public T getIfAvailable() {
            return this.instance;
        }

        @Override
        public T getIfUnique() {
            return this.instance;
        }
    }
}
