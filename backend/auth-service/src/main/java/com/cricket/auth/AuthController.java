package com.cricket.auth;

import com.cricket.auth.error.ApiException;
import com.cricket.auth.otp.OtpService;
import com.cricket.auth.session.SessionService;
import com.cricket.auth.token.AccessTokens;
import com.cricket.auth.user.PhoneNumbers;
import com.cricket.auth.user.UserEntity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.UUID;

/**
 * The refresh token travels only in an httpOnly cookie: scripts can't read it, so an XSS bug can't steal it.
 * SameSite=Strict: other sites can't make the browser send it, so refresh and logout need no CSRF token.
 */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    record OtpRequest(@NotBlank String phone) { }
    record OtpSent(long resendAfterSeconds) { }
    record LoginRequest(@NotBlank String phone, @NotBlank @Pattern(regexp = "\\d{6}") String code) { }
    record User(UUID id, String phone, String name, UserEntity.Role role) { }
    record LoginResponse(String accessToken, long expiresInSeconds, User user) { }

    static final String COOKIE = "refresh_token";

    private final OtpService otp;
    private final SessionService sessions;
    private final AccessTokens accessTokens;
    private final AuthProperties props;

    AuthController(OtpService otp, SessionService sessions, AccessTokens accessTokens, AuthProperties props) {
        this.otp = otp;
        this.sessions = sessions;
        this.accessTokens = accessTokens;
        this.props = props;
    }

    @PostMapping("/otp")
    @ResponseStatus(HttpStatus.ACCEPTED)
    OtpSent sendOtp(@Valid @RequestBody OtpRequest req) { return new OtpSent(otp.send(PhoneNumbers.normalize(req.phone()))); }

    /** Log in, or sign up if the phone is new. */
    @PostMapping("/login")
    ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest req) {
        String phone = PhoneNumbers.normalize(req.phone());
        otp.verify(phone, req.code());
        return respond(sessions.start(phone));
    }

    /** A new access token for the cookie. 401 = log in again. */
    @PostMapping("/refresh")
    ResponseEntity<LoginResponse> refresh(@CookieValue(name = COOKIE, required = false) String refreshToken) {
        return sessions.refresh(refreshToken).map(this::respond)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_ENDED", "Please log in again."));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = COOKIE, required = false) String refreshToken) {
        sessions.end(refreshToken);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    private ResponseEntity<LoginResponse> respond(SessionService.Issued issued) {
        UserEntity u = issued.user();
        ResponseEntity.BodyBuilder response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (issued.refreshToken() != null) response.header(HttpHeaders.SET_COOKIE, cookie(issued.refreshToken(), props.refreshTokenTtl()));
        return response.body(new LoginResponse(accessTokens.issue(u), props.accessTokenTtl().toSeconds(),
                new User(u.getId(), u.getPhone(), u.getName(), u.getRole())));
    }

    private String cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(props.cookieSecure()).sameSite("Strict")
                .path("/api/v1/auth").maxAge(maxAge).build().toString();   // path: not sent with other API calls
    }
}
