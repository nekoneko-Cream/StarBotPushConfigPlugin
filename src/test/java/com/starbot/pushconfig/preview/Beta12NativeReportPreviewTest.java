package com.starbot.pushconfig.preview;

import com.alibaba.fastjson2.JSONObject;
import com.starbot.pushconfig.migration.Beta12ReportSchema;
import com.starlwr.bot.core.config.StarBotCoreProperties;
import com.starlwr.bot.core.painter.FontService;
import com.starlwr.bot.core.painter.StarBotCommonPainterFactory;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.info.BuildProperties;
import org.springframework.core.io.DefaultResourceLoader;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies real StarBot 3.0-beta12 BilibiliLiveReportPainter PNG rendering (including new beta12 guard charts).
 */
class Beta12NativeReportPreviewTest {

    @Test
    void rendersRealBeta12LiveReportPngWithAll48FieldsAndGuardCharts() throws Exception {
        String starbotDir = System.getenv("STARBOT_BETA13_DIR");
        if (starbotDir == null || starbotDir.isBlank()) {
            starbotDir = System.getenv("STARBOT_BETA12_DIR");
        }
        Assumptions.assumeTrue(starbotDir != null && !starbotDir.isBlank(),
                "Set STARBOT_BETA13_DIR or STARBOT_BETA12_DIR to a local StarBot directory to run native painter verification");
        Path root = Path.of(starbotDir);
        Path biliJar = root.resolve("plugins").resolve("starbot-bilibili-1.0.0.0-beta.jar");
        Path jiebaJar = root.resolve("plugins-lib").resolve("jieba-analysis-1.0.2.jar");
        if (!Files.isRegularFile(jiebaJar)) {
            Path fallbackJieba = Path.of(System.getProperty("user.home"), ".m2", "repository", "com", "huaban", "jieba-analysis", "1.0.2", "jieba-analysis-1.0.2.jar");
            if (Files.isRegularFile(fallbackJieba)) {
                jiebaJar = fallbackJieba;
            }
        }
        Assumptions.assumeTrue(Files.isRegularFile(biliJar) && Files.isRegularFile(jiebaJar),
                "Local starbot-bilibili or jieba-analysis JAR not present; skipping native painter verification");

        try (URLClassLoader pluginLoader = new URLClassLoader(
                new URL[]{biliJar.toUri().toURL(), jiebaJar.toUri().toURL()},
                getClass().getClassLoader()
        )) {
            StarBotCoreProperties coreProps = new StarBotCoreProperties();
            FontService fontService = new FontService(new DefaultResourceLoader(pluginLoader), coreProps);
            Method initFonts = FontService.class.getDeclaredMethod("init");
            initFonts.setAccessible(true);
            initFonts.invoke(fontService);

            Properties bp = new Properties();
            bp.setProperty("version", "3.0.0.0");
            StarBotCommonPainterFactory painterFactory = new StarBotCommonPainterFactory(
                    new BuildProperties(bp), coreProps, fontService
            );

            Beta12LiveReportPreviewService previewService = new Beta12LiveReportPreviewService(coreProps, null, null, null);

            // 1. Render full 48-field beta12 report (all groups enabled, including 2 new guard distribution charts)
            JSONObject fullModules = Beta12ReportSchema.defaultReportModules();
            Beta12LiveReportPreviewService.PreviewResult fullRes = previewService.renderPreviewInternal(
                    pluginLoader, coreProps, fontService, painterFactory, fullModules, "22637261", "测试主播", "22637261"
            );
            assertFalse(fullRes.empty());
            assertNotNull(fullRes.base64Png());
            byte[] pngBytes = Base64.getDecoder().decode(fullRes.base64Png());
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(pngBytes));
            assertNotNull(img, "Decoded preview must be a readable PNG BufferedImage");
            assertEquals(1000, img.getWidth());
            assertTrue(img.getHeight() > 2000, "Full beta12 live report should be tall (>2000px), got " + img.getHeight());

            // 2. Render custom module order (guardAnalysis first)
            JSONObject reordered = Beta12ReportSchema.emptyReportModules();
            reordered.put("sequence", List.of("guardAnalysis", "changeInfo"));
            reordered.put("enableBasicInfo", true);
            reordered.put("showLiveTitle", true);
            reordered.put("enableGuardAnalysis", true);
            reordered.put("showGuardDetails", true);
            reordered.put("showGuardList", true);
            reordered.put("showGuardOperateTypeMonthDistributionChart", true);
            reordered.put("showGuardOperateTypeUserDistributionChart", true);
            Beta12LiveReportPreviewService.PreviewResult guardRes = previewService.renderPreviewInternal(
                    pluginLoader, coreProps, fontService, painterFactory, reordered, "22637261", "测试主播", "22637261"
            );
            assertFalse(guardRes.empty());
            BufferedImage guardImg = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(guardRes.base64Png())));
            assertNotNull(guardImg);
            assertEquals(1000, guardImg.getWidth());

            // 3. All modules disabled returns empty=true cleanly
            JSONObject emptyModules = Beta12ReportSchema.emptyReportModules();
            Beta12LiveReportPreviewService.PreviewResult emptyRes = previewService.renderPreviewInternal(
                    pluginLoader, coreProps, fontService, painterFactory, emptyModules, "22637261", "测试主播", "22637261"
            );
            assertTrue(emptyRes.empty());
        }
    }
}
