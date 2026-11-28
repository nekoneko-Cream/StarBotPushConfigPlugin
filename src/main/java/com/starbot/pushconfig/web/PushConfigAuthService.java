package com.starbot.pushconfig.web;

import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import com.starlwr.bot.core.config.web.ConfigWebEndpoint;
import com.starlwr.bot.core.plugin.StarBotComponent;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Reuses official beta12 ConfigWebEndpoint authentication (Bearer password + Origin/Host CSRF + rate limiting)
 * with zero reflection and zero duplicated password storage.
 */
@StarBotComponent
public class PushConfigAuthService {
    private static final String AUTH_PROBE_PATH = "/config/api/action-status/__push_config_auth__";
    private final ObjectProvider<ConfigWebEndpoint> configWebEndpointProvider;

    @Autowired
    public PushConfigAuthService(ObjectProvider<ConfigWebEndpoint> configWebEndpointProvider) {
        this.configWebEndpointProvider = configWebEndpointProvider;
    }

    /**
     * Returns null if authorized; otherwise returns the exact rejection ResponseEntity from ConfigWebEndpoint.
     */
    public ResponseEntity<byte[]> checkAuthorized(HttpServletRequest request) {
        ConfigWebEndpoint endpoint = this.configWebEndpointProvider != null
                ? this.configWebEndpointProvider.getIfAvailable()
                : null;
        if (endpoint == null) {
            byte[] body = JSONObject.of("message", "配置中心未启用").toJSONString(JSONWriter.Feature.WriteNulls).getBytes(StandardCharsets.UTF_8);
            return ResponseEntity.status(403)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Cache-Control", "no-store")
                    .header("X-Content-Type-Options", "nosniff")
                    .body(body);
        }
        try {
            ConfigWebEndpoint.Response probe = endpoint.handle(
                    "GET",
                    AUTH_PROBE_PATH,
                    request.getHeader("Authorization"),
                    request.getHeader("Origin"),
                    request.getHeader("Host"),
                    InputStream::nullInputStream
            );
            // ConfigWebEndpoint checks authorize() BEFORE action-status lookup:
            // 404 (or 200) means auth + CSRF passed; 401/403/429 means rejected.
            if (probe.getStatus() == 404 || probe.getStatus() == 200) {
                return null;
            }
            return ResponseEntity.status(probe.getStatus())
                    .header("Content-Type", probe.getContentType())
                    .header("Cache-Control", "no-store")
                    .header("X-Content-Type-Options", "nosniff")
                    .body(probe.getBody());
        } catch (Throwable t) {
            byte[] body = JSONObject.of("message", "鉴权校验失败").toJSONString(JSONWriter.Feature.WriteNulls).getBytes(StandardCharsets.UTF_8);
            return ResponseEntity.status(500)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Cache-Control", "no-store")
                    .header("X-Content-Type-Options", "nosniff")
                    .body(body);
        }
    }
}
