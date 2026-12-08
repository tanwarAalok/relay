package com.relay.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Requires {@code Authorization: Bearer <token>} on the platform API, or, from the web app, a
 * signed-in session plus the {@code X-Relay-Client} header. A cross-site page can't add that
 * header without a CORS preflight (which isn't allowed), so a session alone never authorizes a
 * request: the CSRF defence, on top of the SameSite=Strict cookie.
 *
 * <p>Not covered: {@code /hooks/**} (webhooks authenticate with the workflow's own secret)
 * {@code /actuator/health} (liveness probes), and {@code /console/**} and its assets, which use a
 * login session instead (see ConsoleAuth). One shared demo token covers the builder,
 * operator and approver roles; per-user auth and roles would move this to Spring Security.
 */
@Component
class ApiTokenFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";
    static final String SIGNED_IN = "relay.signedIn";
    static final String CLIENT_HEADER = "X-Relay-Client";

    private final ApiToken token;
    private final JsonMapper jsonMapper;

    ApiTokenFilter(ApiToken token, JsonMapper jsonMapper) {
        this.token = token;
        this.jsonMapper = jsonMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return path.startsWith("/hooks/") || path.equals("/actuator/health") || path.equals("/auth/session")
                || path.startsWith("/actuator/health/")
                || path.equals("/console") || path.startsWith("/console/") || path.startsWith("/webjars/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER) && token.matches(header.substring(BEARER.length()))) {
            chain.doFilter(request, response);
            return;
        }
        HttpSession session = request.getSession(false);
        if (session != null && session.getAttribute(SIGNED_IN) != null && request.getHeader(CLIENT_HEADER) != null) {
            chain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        jsonMapper.writeValue(response.getOutputStream(),
                ErrorResponse.of("unauthorized", "Missing or invalid bearer token"));
    }
}
