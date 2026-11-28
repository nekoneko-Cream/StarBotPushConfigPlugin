package com.starbot.pushconfig.config;

import com.starlwr.bot.core.plugin.StarBotComponent;

import java.util.LinkedHashMap;
import java.util.Map;

@StarBotComponent
public class StarBotPushConfigProperties {
    private V2Import v2Import = new V2Import();

    public V2Import getV2Import() {
        return this.v2Import;
    }

    public void setV2Import(V2Import v2Import) {
        this.v2Import = v2Import != null ? v2Import : new V2Import();
    }

    public static class V2Import {
        private boolean enabled = true;
        private String sourceFile = "推送配置.json";
        private boolean autoConvertDatasource = true;
        private String writeMode = "replace";
        private String defaultPlatform = "qq-onebot";
        private Map<String, String> botPlatforms = new LinkedHashMap<>();

        public boolean isEnabled() {
            return this.enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getSourceFile() {
            return this.sourceFile;
        }

        public void setSourceFile(String sourceFile) {
            this.sourceFile = sourceFile;
        }

        public boolean isAutoConvertDatasource() {
            return this.autoConvertDatasource;
        }

        public void setAutoConvertDatasource(boolean autoConvertDatasource) {
            this.autoConvertDatasource = autoConvertDatasource;
        }

        public String getWriteMode() {
            return this.writeMode;
        }

        public void setWriteMode(String writeMode) {
            this.writeMode = writeMode;
        }

        public String getDefaultPlatform() {
            return this.defaultPlatform;
        }

        public void setDefaultPlatform(String defaultPlatform) {
            this.defaultPlatform = defaultPlatform;
        }

        public Map<String, String> getBotPlatforms() {
            return this.botPlatforms;
        }

        public void setBotPlatforms(Map<String, String> botPlatforms) {
            this.botPlatforms = botPlatforms != null ? botPlatforms : new LinkedHashMap<>();
        }
    }
}
