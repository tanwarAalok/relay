package com.relay.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Browser sign-in for the web app: trade the API token for an HttpOnly session cookie once, so
 * the token never lives in JavaScript. Scripts and other services keep using the bearer header.
 */
@RestController
@RequestMapping("/auth/session")
class SessionController {

    record SignIn(String token) {
    }

    record SessionView(boolean signedIn) {
    }

    private final ApiToken token;

    SessionController(ApiToken token) {
        this.token = token;
    }

    @PostMapping
    ResponseEntity<?> signIn(@RequestBody SignIn body, HttpServletRequest request) {
        if (body == null || !token.matches(body.token())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ErrorResponse.of("invalid_token", "That token is not valid"));
        }
        HttpSession old = request.getSession(false);
        if (old != null) {
            old.invalidate(); // a fresh session id at sign-in: no session fixation
        }
        request.getSession(true).setAttribute(ApiTokenFilter.SIGNED_IN, true);
        return ResponseEntity.ok(new SessionView(true));
    }

    /** 200 when signed in, 401 otherwise: lets the web app decide whether to show the sign-in page. */
    @GetMapping
    ResponseEntity<SessionView> current(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        boolean signedIn = session != null && session.getAttribute(ApiTokenFilter.SIGNED_IN) != null;
        return ResponseEntity.status(signedIn ? HttpStatus.OK : HttpStatus.UNAUTHORIZED).body(new SessionView(signedIn));
    }

    @DeleteMapping
    ResponseEntity<Void> signOut(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return ResponseEntity.noContent().build();
    }
}
