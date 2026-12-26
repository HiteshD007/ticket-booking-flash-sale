package com.cricket.ticketing;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/** What happens when someone reaches this service directly, without the gateway (D-030). */
class SecurityTest extends IntegrationTest {

    static final String ID = "00000000-0000-0000-0000-00000000c002";
    static final Instant LATER = Instant.now().plusSeconds(600);

    @Test
    void noTokenIs401InOurErrorFormat() {
        assertThat(history(null)).hasStatus(HttpStatus.UNAUTHORIZED).bodyJson().extractingPath("$.code").isEqualTo("UNAUTHORIZED");
        assertThat(mvc.get().uri("/api/v1/me/bookings").header("X-User-Id", ID)).as("the old header means nothing").hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.get().uri("/api/v1/some/new/path")).as("closed by default").hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void forgedExpiredAndForeignTokensAre401() {
        assertThat(history(TestTokens.user(ID))).hasStatusOk();
        assertThat(history(TestTokens.token(TestTokens.newKey(), "cricket-auth", ID, "ADMIN", LATER))).as("signed by someone else").hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(history(TestTokens.token(TestTokens.KEY, "cricket-auth", ID, "USER", Instant.now().minusSeconds(120)))).as("expired").hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(history(TestTokens.token(TestTokens.KEY, "someone-else", ID, "USER", LATER))).as("other issuer").hasStatus(HttpStatus.UNAUTHORIZED);

        String[] parts = TestTokens.user(ID).split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1])).replace("USER", "ADMIN");
        String tampered = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes()) + "." + parts[2];
        assertThat(history(tampered)).as("role changed").hasStatus(HttpStatus.UNAUTHORIZED);
        String none = "Bearer " + Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes()) + "." + parts[1] + ".";
        assertThat(history(none)).as("alg: none").hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void adminUrlsNeedTheAdminRole() {
        assertThat(createStadium(null)).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(createStadium(TestTokens.user(ID))).hasStatus(HttpStatus.FORBIDDEN).bodyJson().extractingPath("$.code").isEqualTo("FORBIDDEN");
        assertThat(createStadium(TestTokens.admin())).hasStatus(HttpStatus.CREATED);
    }

    private MvcTestResult history(String token) {
        var req = mvc.get().uri("/api/v1/me/bookings");
        return (token == null ? req : req.header("Authorization", token)).exchange();
    }

    private MvcTestResult createStadium(String token) {
        var req = mvc.post().uri("/api/v1/admin/stadiums").contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"S\", \"country\": \"India\"}");
        return (token == null ? req : req.header("Authorization", token)).exchange();
    }
}
