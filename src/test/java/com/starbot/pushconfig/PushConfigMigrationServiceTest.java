package com.starbot.pushconfig;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.starbot.pushconfig.migration.Beta12ReportSchema;
import com.starbot.pushconfig.migration.MissingBotPlatformMappingException;
import com.starbot.pushconfig.migration.PushConfigMigrationService;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PushConfigMigrationServiceTest {
    private final PushConfigMigrationService service = new PushConfigMigrationService();

    @Test
    void convertsSingleBotV2WithNativeAtAllPlaceholdersAndBeta12ReportModules() {
        String v2 = """
                [
                  {
                    "qq": 123456789,
                    "ups": [
                      {
                        "uid": 22637261,
                        "targets": [
                          {
                            "type": 1,
                            "id": 987654321,
                            "live_on": {
                              "enabled": true,
                              "message": "{atall}\\n{uname} 开播啦 {at114514} {urlpic=https://example.com/a.jpg}"
                            },
                            "live_off": {
                              "enabled": false,
                              "message": "{uname} 下播了 {pathpic=/tmp/a.png}"
                            },
                            "live_report": {
                              "enabled": true,
                              "logo": "custom.png",
                              "guard_diagram": true,
                              "time": true,
                              "fans_change": true,
                              "danmu": true,
                              "danmu_ranking": 8,
                              "danmu_diagram": true,
                              "danmu_cloud": true,
                              "box": true,
                              "box_profit_diagram": true,
                              "guard_list": true
                            },
                            "dynamic_update": {
                              "enabled": true,
                              "message": "{uname} 发动态了 {base64pic=AAAA}"
                            }
                          },
                          {
                            "type": 0,
                            "id": 555666777,
                            "live_on": {
                              "enabled": true,
                              "message": "{atall}\\n好友开播通知"
                            }
                          }
                        ]
                      }
                    ]
                  }
                ]
                """;

        assertEquals(PushConfigMigrationService.FormatVersion.V2, service.detectVersion(v2));

        PushConfigMigrationService.ConversionResult result = service.convert(
                v2,
                PushConfigMigrationService.ConversionOptions.of("qq-onebot", Map.of())
        );

        assertEquals(PushConfigMigrationService.FormatVersion.V2, result.sourceVersion());
        assertEquals(1, result.userCount());
        assertEquals(2, result.targetCount());
        assertEquals(5, result.messageCount());

        JSONObject user = result.users().getJSONObject(0);
        assertEquals("22637261", user.getString("uid"));
        assertEquals("bilibili", user.getString("platform"));
        assertTrue(user.getBooleanValue("enabled"));

        JSONObject groupTarget = user.getJSONArray("targets").getJSONObject(0);
        assertEquals("qq-onebot", groupTarget.getString("platform"));
        assertEquals(1, groupTarget.getIntValue("type"));
        assertEquals("987654321", groupTarget.getString("num"));

        JSONArray msgs = groupTarget.getJSONArray("messages");
        assertEquals(4, msgs.size());

        // Group {atall}\n -> at_all: true and leading {atall}\n stripped cleanly
        JSONObject liveOn = msgs.getJSONObject(0);
        assertEquals(Beta12ReportSchema.HANDLER_LIVE_ON, liveOn.getString("handler"));
        assertTrue(liveOn.getJSONObject("params").getBooleanValue("at_all"));
        assertEquals("{uname} 开播啦 {at=114514} {image_url=https://example.com/a.jpg}",
                liveOn.getJSONObject("params").getString("message"));
        assertNotNull(liveOn.getJSONObject("params").getString("reconnect_message"));

        // Friend {atall}\n -> at_all stays false, warning emitted
        JSONObject friendTarget = user.getJSONArray("targets").getJSONObject(1);
        JSONObject friendLiveOn = friendTarget.getJSONArray("messages").getJSONObject(0);
        assertFalse(friendLiveOn.getJSONObject("params").getBooleanValue("at_all"));
        assertEquals("好友开播通知", friendLiveOn.getJSONObject("params").getString("message"));

        JSONObject liveOff = msgs.getJSONObject(1);
        assertEquals(Beta12ReportSchema.HANDLER_LIVE_OFF, liveOff.getString("handler"));
        assertFalse(liveOff.getBooleanValue("enabled"));
        assertEquals("{uname} 下播了 {image_path=/tmp/a.png}", liveOff.getJSONObject("params").getString("message"));

        JSONObject liveReport = msgs.getJSONObject(2);
        assertEquals(Beta12ReportSchema.HANDLER_LIVE_OFF, liveReport.getString("handler"));
        assertTrue(liveReport.getBooleanValue("enabled"));
        assertEquals("{picture}", liveReport.getJSONObject("params").getString("message"));
        JSONObject modules = liveReport.getJSONObject("params").getJSONObject("modules");
        assertEquals(7, modules.getJSONArray("sequence").size());
        assertTrue(modules.getBooleanValue("enableBasicInfo"));
        assertTrue(modules.getBooleanValue("showLiveTime"));
        assertTrue(modules.getBooleanValue("enableChangeInfo"));
        assertTrue(modules.getBooleanValue("showFansChange"));
        assertTrue(modules.getBooleanValue("enableDanmuAnalysis"));
        assertEquals(8, modules.getIntValue("danmuRankingLimit"));
        assertTrue(modules.getBooleanValue("showDanmuInteractionChart"));
        assertTrue(modules.getBooleanValue("showDanmuWordCloud"));
        assertTrue(modules.getBooleanValue("enableBoxAnalysis"));
        assertTrue(modules.getBooleanValue("showBoxDetails"));
        assertTrue(modules.getBooleanValue("showBoxProfitDetails"));
        assertTrue(modules.getBooleanValue("showBoxProfitGrowthChart"));
        assertTrue(modules.getBooleanValue("enableGuardAnalysis"));
        assertTrue(modules.getBooleanValue("showGuardList"));
        assertFalse(modules.containsKey("enableLikeAnalysis"));
        assertFalse(modules.containsKey("enableShareAnalysis"));

        JSONObject dynamic = msgs.getJSONObject(3);
        assertEquals(Beta12ReportSchema.HANDLER_DYNAMIC, dynamic.getString("handler"));
        assertEquals("{uname} 发动态了 {image_base64=AAAA}", dynamic.getJSONObject("params").getString("message"));
        assertFalse(dynamic.getJSONObject("params").getBooleanValue("only_self_origin"));

        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("logo")));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("guard_diagram")));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("好友目标")));
    }

    @Test
    void preservesSixteenDigitUidAndOptionalExternalV2FileCleanly() throws Exception {
        String longUidV2 = """
                [
                  {
                    "qq": 123456789,
                    "ups": [
                      {
                        "uid": 3546824098974101,
                        "targets": [
                          {
                            "type": 1,
                            "id": 987654321,
                            "live_on": {
                              "enabled": true,
                              "message": "{atall}\\n『{uname} 』开播啦！"
                            }
                          }
                        ]
                      }
                    ]
                  }
                ]
                """;
        PushConfigMigrationService.ConversionResult result = service.convert(
                longUidV2,
                PushConfigMigrationService.ConversionOptions.of("qq-onebot", Map.of())
        );
        assertEquals(1, result.userCount());
        assertTrue(result.warnings().isEmpty());
        assertEquals("3546824098974101", result.users().getJSONObject(0).getString("uid"));
        JSONObject firstLiveOn = result.users().getJSONObject(0)
                .getJSONArray("targets").getJSONObject(0)
                .getJSONArray("messages").getJSONObject(0);
        assertTrue(firstLiveOn.getJSONObject("params").getBooleanValue("at_all"));
        assertFalse(firstLiveOn.getJSONObject("params").getString("message").contains("{atall}"));
        assertEquals("『{uname} 』开播啦！", firstLiveOn.getJSONObject("params").getString("message"));

        String externalPath = System.getenv("STARBOT_TEST_V2_FILE");
        if (externalPath != null && !externalPath.isBlank()) {
            Path extFile = Path.of(externalPath);
            Assumptions.assumeTrue(Files.isRegularFile(extFile));
            String raw = Files.readString(extFile, StandardCharsets.UTF_8);
            PushConfigMigrationService.ConversionResult extRes = service.convert(
                    raw,
                    PushConfigMigrationService.ConversionOptions.of("qq-onebot", Map.of())
            );
            assertTrue(extRes.userCount() > 0);
        }
    }

    @Test
    void detectsMultiBotMappingRequirementAndRejectsCollision() {
        String multiBotV2 = """
                [
                  {
                    "qq": 100001,
                    "ups": [{ "uid": 22637261, "targets": [{ "type": 1, "id": 11111, "live_on": { "enabled": true, "message": "hi" } }] }]
                  },
                  {
                    "qq": 200002,
                    "ups": [{ "uid": 22637261, "targets": [{ "type": 1, "id": 22222, "live_on": { "enabled": true, "message": "hi2" } }] }]
                  }
                ]
                """;

        MissingBotPlatformMappingException ex = assertThrows(
                MissingBotPlatformMappingException.class,
                () -> service.convert(multiBotV2, PushConfigMigrationService.ConversionOptions.of("qq-onebot", Map.of()))
        );
        assertEquals(List.of("100001", "200002"), ex.getMissingBots());
        assertEquals(2, ex.getTotalActiveBots());

        assertThrows(IllegalArgumentException.class, () -> service.convert(
                multiBotV2,
                PushConfigMigrationService.ConversionOptions.of("qq-onebot", Map.of("100001", "bot-a", "200002", "bot-a"))
        ));

        PushConfigMigrationService.ConversionResult ok = service.convert(
                multiBotV2,
                PushConfigMigrationService.ConversionOptions.of("qq-onebot", Map.of("100001", "bot-a", "200002", "bot-b"))
        );
        assertEquals(1, ok.userCount());
        assertEquals(2, ok.targetCount());
        JSONArray targets = ok.users().getJSONObject(0).getJSONArray("targets");
        assertEquals("bot-a", targets.getJSONObject(0).getString("platform"));
        assertEquals("bot-b", targets.getJSONObject(1).getString("platform"));
    }

    @Test
    void stripsRemovedBeta10FieldsFromV3AndMergesProperly() {
        String beta10V3 = """
                [
                  {
                    "uid": 22637261,
                    "platform": "bilibili",
                    "enabled": true,
                    "targets": [
                      {
                        "platform": "qq-onebot",
                        "type": 1,
                        "num": 123456,
                        "enabled": true,
                        "messages": [
                          {
                            "handler": "com.starlwr.bot.bilibili.handler.BilibiliLiveOffPushHandler",
                            "enabled": true,
                            "params": {
                              "message": "{uname} 直播结束了{next}{picture}",
                              "modules": {
                                "sequence": ["changeInfo", "danmuAnalysis", "likeAnalysis", "shareAnalysis"],
                                "enableBasicInfo": true,
                                "enableLikeAnalysis": true,
                                "likeRankingLimit": 5,
                                "enableShareAnalysis": true
                              }
                            }
                          }
                        ]
                      }
                    ]
                  }
                ]
                """;

        PushConfigMigrationService.ConversionResult res = service.convert(
                beta10V3,
                PushConfigMigrationService.ConversionOptions.of("qq-onebot", Map.of())
        );
        JSONObject modules = res.users().getJSONObject(0)
                .getJSONArray("targets").getJSONObject(0)
                .getJSONArray("messages").getJSONObject(0)
                .getJSONObject("params").getJSONObject("modules");
        assertFalse(modules.containsKey("enableLikeAnalysis"));
        assertFalse(modules.containsKey("enableShareAnalysis"));
        assertFalse(modules.getJSONArray("sequence").contains("likeAnalysis"));
        assertFalse(modules.getJSONArray("sequence").contains("shareAnalysis"));
        assertTrue(res.warnings().stream().anyMatch(w -> w.contains("enableLikeAnalysis")));

        JSONArray incoming = PushConfigMigrationService.parseRootArray("""
                [
                  {
                    "uid": "999999",
                    "platform": "bilibili",
                    "enabled": true,
                    "targets": []
                  }
                ]
                """);
        JSONArray merged = service.combineUsers(res.users(), incoming, "merge");
        assertEquals(2, merged.size());
        JSONArray replaced = service.combineUsers(res.users(), incoming, "replace");
        assertEquals(1, replaced.size());
    }

    @Test
    void upgradesLegacyV3EventFieldFormatToBeta12HandlerFormat() {
        String legacyEventV3 = """
                [
                  {
                    "uid": "3546824098974101",
                    "platform": "bilibili",
                    "enabled": true,
                    "targets": [
                      {
                        "platform": "qq-onebot",
                        "type": 1,
                        "num": 700001234,
                        "enabled": true,
                        "messages": [
                          {
                            "enabled": true,
                            "event": "com.starlwr.bot.bilibili.event.dynamic.BilibiliDynamicUpdateEvent",
                            "params": {
                              "message": "{uname} {action}{url}{picture}",
                              "white_list": [],
                              "black_list": [],
                              "only_self_origin": true,
                              "at_all": false
                            }
                          },
                          {
                            "enabled": true,
                            "event": "com.starlwr.bot.bilibili.event.live.BilibiliLiveOnEvent",
                            "params": {
                              "message": "{at=all}{uname} 正在直播 {title}{url}{cover}",
                              "reconnect_message": "检测到下播后短时间内重新开播,本次开播不再重复通知",
                              "only_self_origin": false,
                              "at_all": true
                            }
                          },
                          {
                            "enabled": true,
                            "event": "com.starlwr.bot.bilibili.event.live.BilibiliLiveOffEvent",
                            "params": {
                              "message": "直播时长{time}\\n{uname} 下播休息了！",
                              "only_self_origin": false,
                              "at_all": false
                            }
                          }
                        ]
                      },
                      {
                        "platform": "qq-onebot",
                        "type": 1,
                        "num": "800005678",
                        "enabled": true,
                        "messages": [
                          {
                            "handler": "com.starlwr.bot.bilibili.handler.BilibiliLiveOnPushHandler",
                            "event": "com.starlwr.bot.bilibili.event.live.BilibiliLiveOnEvent",
                            "enabled": true,
                            "params": { "message": "{uname} 开播了", "at_all": false }
                          }
                        ]
                      }
                    ]
                  }
                ]
                """;

        assertEquals(PushConfigMigrationService.FormatVersion.V3, service.detectVersion(legacyEventV3));
        assertTrue(service.hasLegacyV3EventFormat(legacyEventV3));

        PushConfigMigrationService.ConversionResult res = service.convert(
                legacyEventV3,
                PushConfigMigrationService.ConversionOptions.of("qq-onebot", Map.of())
        );

        assertEquals(PushConfigMigrationService.FormatVersion.V3, res.sourceVersion());
        assertEquals(1, res.userCount());
        assertEquals(2, res.targetCount());
        assertEquals(4, res.messageCount());
        assertFalse(service.hasLegacyV3EventFormat(res.users()));

        JSONObject user = res.users().getJSONObject(0);
        assertEquals("3546824098974101", user.getString("uid"));
        JSONObject firstTarget = user.getJSONArray("targets").getJSONObject(0);
        assertEquals("700001234", firstTarget.getString("num"));
        JSONArray msgs = firstTarget.getJSONArray("messages");

        assertEquals(Beta12ReportSchema.HANDLER_DYNAMIC, msgs.getJSONObject(0).getString("handler"));
        assertFalse(msgs.getJSONObject(0).containsKey("event"));
        assertTrue(msgs.getJSONObject(0).getJSONObject("params").getBooleanValue("only_self_origin"));

        assertEquals(Beta12ReportSchema.HANDLER_LIVE_ON, msgs.getJSONObject(1).getString("handler"));
        assertFalse(msgs.getJSONObject(1).containsKey("event"));
        assertEquals("{at=all}{uname} 正在直播 {title}{url}{cover}",
                msgs.getJSONObject(1).getJSONObject("params").getString("message"));
        assertTrue(msgs.getJSONObject(1).getJSONObject("params").getBooleanValue("at_all"));

        assertEquals(Beta12ReportSchema.HANDLER_LIVE_OFF, msgs.getJSONObject(2).getString("handler"));
        assertFalse(msgs.getJSONObject(2).containsKey("event"));
        assertEquals("直播时长{time}\n{uname} 下播休息了！",
                msgs.getJSONObject(2).getJSONObject("params").getString("message"));

        JSONObject secondTargetMsg = user.getJSONArray("targets").getJSONObject(1)
                .getJSONArray("messages").getJSONObject(0);
        assertEquals(Beta12ReportSchema.HANDLER_LIVE_ON, secondTargetMsg.getString("handler"));
        assertFalse(secondTargetMsg.containsKey("event"));

        assertTrue(res.warnings().stream().anyMatch(w -> w.contains("event") && w.contains("handler")));

        // Unknown legacy event fails with an actionable message
        String unknownEvent = """
                [{
                  "uid": "12345",
                  "platform": "bilibili",
                  "targets": [{
                    "platform": "qq-onebot",
                    "type": 1,
                    "num": "66666",
                    "messages": [{ "enabled": true, "event": "com.example.UnknownCustomEvent", "params": {} }]
                  }]
                }]
                """;
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.convert(unknownEvent, PushConfigMigrationService.ConversionOptions.of("qq-onebot", Map.of()))
        );
        assertTrue(ex.getMessage().contains("UnknownCustomEvent"));
    }
}
