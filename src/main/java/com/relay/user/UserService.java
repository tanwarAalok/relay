package com.relay.user;

import com.relay.common.BadRequestException;
import com.relay.common.ConflictException;
import com.relay.common.UnauthorizedException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/** Sign-up and sign-in for web app accounts. */
@Service
public class UserService {

    /** Holds the signed-in username: a session attribute, and a request attribute the API filter sets. */
    public static final String SIGNED_IN = "relay.user";

    private static final Pattern USERNAME = Pattern.compile("[a-z0-9_.-]{3,32}");
    private static final int MIN_PASSWORD = 8;
    /** BCrypt only reads the first 72 bytes; longer passwords are refused rather than silently cut. */
    private static final int MAX_PASSWORD_BYTES = 72;

    private final UserRepository users;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    /** Compared against when the username doesn't exist, so a miss takes as long as a wrong password. */
    private final String dummyHash = encoder.encode("relay-timing-equaliser");

    UserService(UserRepository users) {
        this.users = users;
    }

    /** Creates the account and returns its normalised username. */
    public String signUp(String username, String password) {
        String name = normalise(username);
        if (!USERNAME.matcher(name).matches()) {
            throw new BadRequestException("invalid_username",
                    "Usernames are 3-32 characters: letters, digits, '.', '_' or '-'");
        }
        if (password == null || password.length() < MIN_PASSWORD
                || password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new BadRequestException("invalid_password", "Passwords are 8-72 characters");
        }
        try {
            users.saveAndFlush(new User(name, encoder.encode(password)));
        } catch (DataIntegrityViolationException e) { // the unique index, also under a concurrent sign-up
            throw new ConflictException("username_taken", "That username is taken");
        }
        return name;
    }

    /**
     * The shared demo account behind the web app's "Try the demo" button: created on first use
     * with a random password nobody knows, so the only way in is the demo sign-in itself.
     */
    public String demoAccount(String username) {
        String name = normalise(username);
        if (users.findByUsername(name).isEmpty()) {
            try {
                signUp(name, UUID.randomUUID().toString());
            } catch (ConflictException e) {
                // another request created it first
            }
        }
        return name;
    }

    /** Returns the username when the password matches; one error for both unknown user and wrong password. */
    public String authenticate(String username, String password) {
        var user = users.findByUsername(normalise(username));
        String hash = user.map(User::getPasswordHash).orElse(dummyHash);
        boolean matches = password != null
                && password.getBytes(StandardCharsets.UTF_8).length <= MAX_PASSWORD_BYTES
                && encoder.matches(password, hash);
        if (user.isEmpty() || !matches) {
            throw new UnauthorizedException("invalid_credentials", "Wrong username or password");
        }
        return user.get().getUsername();
    }

    private static String normalise(String username) {
        return username == null ? "" : username.strip().toLowerCase(Locale.ROOT);
    }
}
