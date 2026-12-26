package com.cricket.auth.session;

import com.cricket.auth.AuthProperties;
import com.cricket.auth.user.UserEntity;
import com.cricket.auth.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * Long-lived logins (D-029). Refresh token = "sessionId.secret"; every use replaces the secret.
 *
 * Why rotate: if a token is stolen, the thief and the real user both use it sooner or later. The second one shows
 * up with an old secret, and we end the session: we can't tell who is who, so both must log in again.
 */
@Service
public class SessionService {

    /** refreshToken is null when the browser already has a newer one. */
    public record Issued(UserEntity user, String refreshToken) { }

    /** Two tabs may refresh at the same moment with the same cookie. That's not theft. */
    static final Duration GRACE = Duration.ofSeconds(10);

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);

    private final SessionRepository sessions;
    private final UserRepository users;
    private final Duration ttl;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    SessionService(SessionRepository sessions, UserRepository users, AuthProperties props, Clock clock) {
        this.sessions = sessions;
        this.users = users;
        this.ttl = props.refreshTokenTtl();
        this.clock = clock;
    }

    /** The phone is verified. First login = sign-up. */
    @Transactional
    public Issued start(String phone) {
        UserEntity user = users.findByPhone(phone).orElseGet(() -> users.save(new UserEntity(phone)));
        String secret = newSecret();
        Instant now = clock.instant();
        SessionEntity session = sessions.save(new SessionEntity(user.getId(), hash(secret), now, now.plus(ttl)));
        return new Issued(user, session.getId() + "." + secret);
    }

    /** Empty = log in again. Not an exception: that would roll back ending the session. */
    @Transactional
    public Optional<Issued> refresh(String refreshToken) {
        Token token = Token.parse(refreshToken);
        if (token == null) return Optional.empty();
        SessionEntity session = sessions.findForUpdate(token.sessionId).orElse(null);
        Instant now = clock.instant();
        if (session == null || session.getExpiresAt().isBefore(now)) return Optional.empty();

        byte[] given = hash(token.secret);
        UserEntity user = users.findById(session.getUserId()).orElseThrow();   // read again: the role may have changed
        if (MessageDigest.isEqual(given, session.getTokenHash())) {
            String secret = newSecret();
            session.rotate(hash(secret), now, now.plus(ttl));
            return Optional.of(new Issued(user, session.getId() + "." + secret));
        }
        if (Arrays.equals(given, session.getPreviousHash()) && now.isBefore(session.getRotatedAt().plus(GRACE))) {
            return Optional.of(new Issued(user, null));
        }
        log.warn("Old refresh token used again: ending session {} of user {}", session.getId(), user.getId());
        sessions.delete(session);
        return Optional.empty();
    }

    @Transactional
    public void end(String refreshToken) {
        Token token = Token.parse(refreshToken);
        if (token == null) return;
        sessions.findForUpdate(token.sessionId)
                .filter(s -> Arrays.equals(hash(token.secret), s.getTokenHash()) || Arrays.equals(hash(token.secret), s.getPreviousHash()))
                .ifPresent(sessions::delete);
    }

    @Scheduled(fixedDelayString = "PT1H")
    @Transactional
    void deleteExpired() { sessions.deleteExpired(clock.instant()); }

    private String newSecret() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Plain SHA-256 is enough here: 256 random bits can't be guessed, unlike a password (which needs bcrypt). */
    private static byte[] hash(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record Token(UUID sessionId, String secret) {
        static Token parse(String value) {
            int dot = value == null ? -1 : value.indexOf('.');
            if (dot < 0) return null;
            try {
                return new Token(UUID.fromString(value.substring(0, dot)), value.substring(dot + 1));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }
}
