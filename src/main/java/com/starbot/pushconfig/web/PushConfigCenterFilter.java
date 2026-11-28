package com.starbot.pushconfig.web;

import com.starlwr.bot.core.plugin.StarBotComponent;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Seamlessly integrates the Push Config UI assets into the official StarBot 3.0-beta12 /config page
 * without modifying StarBotCore.jar.
 */
@StarBotComponent
@Order(Ordered.HIGHEST_PRECEDENCE + 50)
public class PushConfigCenterFilter extends OncePerRequestFilter {
    private static final String ASSET_CSS_PATH = "/config/assets/push-config.css";
    private static final String ASSET_JS_PATH = "/config/assets/push-config.js";
    private static final String APP_DIR_PATH = "/config/push-config-app";
    private static final String APP_HTML_PATH = "/config/push-config-app/";
    private static final String RESOURCE_CSS = "/push-config-ui/push-config.css";
    private static final String RESOURCE_JS = "/push-config-ui/push-config.js";
    private static final String RESOURCE_APP_HTML = "/push-config-ui/app.html";
    private static final String APP_JS_TAG = "<script defer src=\"assets/app.js\"></script>";
    private static final String INJECTION_TAGS =
            "  <link rel=\"stylesheet\" href=\"assets/push-config.css\">\n"
                    + "  <script defer src=\"assets/push-config.js\"></script>\n  ";

    private volatile byte[] cachedCss;
    private volatile byte[] cachedJs;
    private volatile byte[] cachedAppHtml;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!"GET".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && path.startsWith(ctx)) {
            path = path.substring(ctx.length());
        }

        if (ASSET_CSS_PATH.equals(path)) {
            serveAsset(response, "text/css; charset=utf-8", loadCss());
            return;
        }
        if (ASSET_JS_PATH.equals(path)) {
            serveAsset(response, "text/javascript; charset=utf-8", loadJs());
            return;
        }
        if (APP_DIR_PATH.equals(path) || APP_HTML_PATH.equals(path) || (APP_HTML_PATH + "index.html").equals(path)) {
            serveAsset(response, "text/html; charset=utf-8", loadAppHtml());
            return;
        }
        if ("/config/".equals(path)) {
            ContentCachingResponseWrapper wrapped = new ContentCachingResponseWrapper(response);
            filterChain.doFilter(request, wrapped);
            byte[] body = wrapped.getContentAsByteArray();
            String contentType = wrapped.getContentType();
            if (wrapped.getStatus() == 200 && contentType != null && contentType.toLowerCase().contains("text/html") && body.length > 0) {
                String html = new String(body, StandardCharsets.UTF_8);
                if (!html.contains("assets/push-config.js")) {
                    String modified;
                    if (html.contains(APP_JS_TAG)) {
                        modified = html.replace(APP_JS_TAG, INJECTION_TAGS + APP_JS_TAG);
                    } else if (html.contains("</head>")) {
                        modified = html.replace("</head>", INJECTION_TAGS + "</head>");
                    } else {
                        modified = html;
                    }
                    byte[] outBytes = modified.getBytes(StandardCharsets.UTF_8);
                    response.setContentLength(outBytes.length);
                    response.getOutputStream().write(outBytes);
                    return;
                }
            }
            wrapped.copyBodyToResponse();
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void serveAsset(HttpServletResponse response, String contentType, byte[] data) throws IOException {
        if (data == null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType(contentType);
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setContentLength(data.length);
        response.getOutputStream().write(data);
    }

    private byte[] loadCss() throws IOException {
        if (this.cachedCss == null) {
            this.cachedCss = readClasspathResource(RESOURCE_CSS);
        }
        return this.cachedCss;
    }

    private byte[] loadJs() throws IOException {
        if (this.cachedJs == null) {
            this.cachedJs = readClasspathResource(RESOURCE_JS);
        }
        return this.cachedJs;
    }

    private byte[] loadAppHtml() throws IOException {
        if (this.cachedAppHtml == null) {
            this.cachedAppHtml = readClasspathResource(RESOURCE_APP_HTML);
        }
        return this.cachedAppHtml;
    }

    private byte[] readClasspathResource(String resourcePath) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(resourcePath)) {
            return in == null ? null : in.readAllBytes();
        }
    }
}
