package com.relay.api;

import com.relay.user.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Accounts for the web app: sign up or sign in with a username and password, and get an HttpOnly
 * session cookie. Scripts and other services keep using the bearer token.
 */
@RestController
class SessionController {

    record Credentials(String username, String password) {
    }

    record SessionView(boolean signedIn, String username) {
    }

    private final UserService users;

    SessionController(UserService users) {
        this.users = users;
    }

    @PostMapping("/auth/signup")
    ResponseEntity<SessionView> signUp(@RequestBody Credentials body, HttpServletRequest request) {
        String username = users.signUp(body.username(), body.password());
        return ResponseEntity.status(HttpStatus.CREATED).body(startSession(request, username));
    }

    @PostMapping("/auth/session")
    SessionView signIn(@RequestBody Credentials body, HttpServletRequest request) {
        return startSession(request, users.authenticate(body.username(), body.password()));
    }

    /** 200 when signed in, 401 otherwise: lets the web app decide whether to show the sign-in page. */
    @GetMapping("/auth/session")
    ResponseEntity<SessionView> current(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object username = session == null ? null : session.getAttribute(UserService.SIGNED_IN);
        return username == null
                ? ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new SessionView(false, null))
                : ResponseEntity.ok(new SessionView(true, (String) username));
    }

    @DeleteMapping("/auth/session")
    ResponseEntity<Void> signOut(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return ResponseEntity.noContent().build();
    }

    private static SessionView startSession(HttpServletRequest request, String username) {
        HttpSession old = request.getSession(false);
        if (old != null) {
            old.invalidate(); // a fresh session id at sign-in: no session fixation
        }
        request.getSession(true).setAttribute(UserService.SIGNED_IN, username);
        return new SessionView(true, username);
    }
}
