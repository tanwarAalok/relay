package com.relay.console;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Console pages need a signed-in session (the API needs the bearer header instead). The session
 * cookie is HttpOnly and SameSite=Strict (application.yaml), which is the CSRF defence for the
 * console's forms: a request started by another site never carries it.
 */
@Configuration
class ConsoleSecurity implements WebMvcConfigurer, HandlerInterceptor {

    static final String SIGNED_IN = "relay.console.signedIn";

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/console", "/console/**")
                .excludePathPatterns("/console/login", "/console/console.css");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        HttpSession session = request.getSession(false);
        if (session != null && Boolean.TRUE.equals(session.getAttribute(SIGNED_IN))) {
            return true;
        }
        response.sendRedirect(request.getContextPath() + "/console/login");
        return false;
    }
}
