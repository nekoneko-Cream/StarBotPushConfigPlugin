package com.starbot.pushconfig;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.starbot.pushconfig.config.StarBotPushConfigProperties;
import com.starbot.pushconfig.datasource.PushDataSourceService;
import com.starbot.pushconfig.migration.Beta12ReportSchema;
import com.starbot.pushconfig.migration.PushConfigMigrationService;
import com.starlwr.bot.core.config.StarBotCoreProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PushDataSourceServiceTest {

    @Test
    void managesDraftRevisionLockingAtomicApplyWithoutBackupAndValidation(@TempDir Path tempDir) throws Exception {
        Path dsPath = tempDir.resolve("datasource.json");
        Files.writeString(dsPath, "[]", StandardCharsets.UTF_8);

        StarBotCoreProperties coreProps = new StarBotCoreProperties();
        coreProps.getDatasource().setJsonPath(dsPath.toString());

        StarBotPushConfigProperties pluginProps = new StarBotPushConfigProperties();

        PushDataSourceService service = new PushDataSourceService(
                coreProps, pluginProps, new PushConfigMigrationService(), null, null, null, null
        );

        JSONObject initial = service.getState();
        String rev0 = initial.getString("revision");
        assertFalse(initial.getBooleanValue("hasDraft"));

        JSONArray oneUser = sampleUsers("22637261");
        JSONObject draftResp = service.saveDraft(oneUser, rev0);
        assertTrue(draftResp.getBooleanValue("hasDraft"));

        // Wrong revision triggers RevisionConflictException
        assertThrows(PushDataSourceService.RevisionConflictException.class,
                () -> service.saveDraft(oneUser, "wrong-revision"));

        // Apply writes datasource.json directly, clears draft, does not create backup folder
        PushDataSourceService.ApplyResult applied = service.applyUsers(oneUser, rev0, true, "test1");
        assertNull(applied.backupFile());
        assertFalse(Files.exists(tempDir.resolve("backup")));
        assertFalse(service.getState().getBooleanValue("hasDraft"));

        // Validation catches invalid target type
        JSONArray broken = sampleUsers("22637261");
        broken.getJSONObject(0).getJSONArray("targets").getJSONObject(0).put("type", 99);
        PushDataSourceService.ValidationReport report = service.validateUsers(broken);
        assertFalse(report.valid());
        assertFalse(report.errors().isEmpty());
    }

    private static JSONArray sampleUsers(String uid) {
        JSONObject msg = new JSONObject();
        msg.put("handler", Beta12ReportSchema.HANDLER_LIVE_ON);
        msg.put("enabled", true);
        msg.put("params", Beta12ReportSchema.defaultLiveOnParams());

        JSONObject target = new JSONObject();
        target.put("platform", "qq-onebot");
        target.put("type", 1);
        target.put("num", "123456");
        target.put("enabled", true);
        target.put("messages", new JSONArray(List.of(msg)));

        JSONObject user = new JSONObject();
        user.put("uid", uid);
        user.put("platform", "bilibili");
        user.put("enabled", true);
        user.put("targets", new JSONArray(List.of(target)));
        return new JSONArray(List.of(user));
    }
}
