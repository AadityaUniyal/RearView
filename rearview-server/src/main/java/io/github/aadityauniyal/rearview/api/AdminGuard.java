package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.admin.Sessions;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Lets a request under {@code /api/admin} through only with the token of a live session in its
 * {@code Authorization: Bearer} header; signing in is the one exception. Anything else gets 401 before any
 * controller runs, also for paths that do not exist, so the answer does not tell what does.
 *
 * <p>A header rather than a cookie: browsers never send it by themselves, so another site cannot make a signed-in
 * admin's browser act for it.
 *
 * <p>Every admin answer, the sign-in that carries a new token included, is marked {@code no-store}, so neither the
 * browser nor anything between it and the server keeps a copy.
 */
@Configuration(proxyBeanMethods = false)
public class AdminGuard implements HandlerInterceptor, WebMvcConfigurer {

    /** The request attribute that holds the session of a request let through. */
    public static final String SESSION = "rearview.admin.session";
    /** The request attribute that holds its token. */
    public static final String TOKEN = "rearview.admin.token";

    static final String SIGN_IN = "/api/admin/session";

    private final Sessions sessions;

    public AdminGuard(Sessions sessions) {
        this.sessions = sessions;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/admin", "/api/admin/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        response.setHeader("Cache-Control", "no-store");
        if (request.getMethod().equals("POST") && request.getRequestURI().equals(SIGN_IN)) {
            return true;
        }
        Optional<String> token = bearer(request.getHeader("Authorization"));
        Optional<Sessions.Session> session = token.flatMap(sessions::use);
        if (session.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setHeader("WWW-Authenticate", "Bearer realm=\"rearview\"");
            response.setContentType("application/json");
            response.getOutputStream().write("{\"error\":\"sign in first\"}".getBytes(StandardCharsets.UTF_8));
            return false;
        }
        request.setAttribute(SESSION, session.get());
        request.setAttribute(TOKEN, token.get());
        return true;
    }

    static Optional<String> bearer(String header) {
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        String token = header.substring(7).trim();
        return token.isEmpty() ? Optional.empty() : Optional.of(token);
    }
}
