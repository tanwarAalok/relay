package com.relay.console;

import com.relay.api.ApiToken;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Sign in with the shared demo token; the session then stands in for the bearer header. */
@Controller
@RequestMapping("/console")
class ConsoleLoginController {

    private final ApiToken token;

    ConsoleLoginController(ApiToken token) {
        this.token = token;
    }

    @GetMapping("/login")
    String loginPage() {
        return "console/login";
    }

    @PostMapping("/login")
    String login(@RequestParam(defaultValue = "") String token, HttpServletRequest request,
                 HttpServletResponse response, Model model) {
        if (!this.token.matches(token)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            model.addAttribute("error", "That token is not valid.");
            return "console/login";
        }
        HttpSession old = request.getSession(false);
        if (old != null) {
            old.invalidate(); // a fresh session id on sign-in (no session fixation)
        }
        request.getSession(true).setAttribute(ConsoleSecurity.SIGNED_IN, true);
        return "redirect:/console";
    }

    @PostMapping("/logout")
    String logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return "redirect:/console/login";
    }
}
