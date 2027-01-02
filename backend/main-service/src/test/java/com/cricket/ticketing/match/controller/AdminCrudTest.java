package com.cricket.ticketing.match.controller;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.TestTokens;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** List, edit and delete for stadiums, matches and sales, and the rules that stop them. */
class AdminCrudTest extends IntegrationTest {

    static final Instant START = Instant.now().plus(40, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);

    @Autowired JdbcTemplate jdbc;

    @Test
    void everythingNeedsTheAdminRole() {
        String user = TestTokens.user(UUID.randomUUID());
        String match = "/api/v1/admin/matches/" + SEED_MATCH;
        for (String url : List.of("/api/v1/admin/stadiums", "/api/v1/admin/matches", match, match + "/waiting-room")) {
            assertThat(mvc.get().uri(url)).as(url).hasStatus(HttpStatus.UNAUTHORIZED);
            assertThat(mvc.get().uri(url).header("Authorization", user)).as(url).hasStatus(HttpStatus.FORBIDDEN);
        }
        assertThat(mvc.post().uri(match + "/cancel").header("Authorization", user)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.delete().uri(match).header("Authorization", user)).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void stadiumCanBeRenamedAndDeletedUntilItHasAMatch() throws Exception {
        String id = stadium();
        assertThat(send(HttpMethod.PUT, "/stadiums/" + id, """
                {"name": "New name", "country": "India", "state": "Goa"}""")).hasStatusOk().bodyJson()
                .hasPathSatisfying("$.state", v -> v.assertThat().isEqualTo("Goa"))
                .hasPathSatisfying("$.layoutVersion", v -> v.assertThat().isEqualTo(3));   // the cached layout has the old name

        match(id, START);
        List<Boolean> inUse = JsonPath.read(body(send(HttpMethod.GET, "/stadiums", null)), "$[?(@.id == '" + id + "')].hasMatches");
        assertThat(inUse).containsExactly(true);
        assertCode(send(HttpMethod.DELETE, "/stadiums/" + id, null), HttpStatus.CONFLICT, "STADIUM_IN_USE");

        String unused = stadium();
        assertThat(send(HttpMethod.DELETE, "/stadiums/" + unused, null)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(mvc.get().uri("/api/v1/stadiums/" + unused + "/layout")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(send(HttpMethod.DELETE, "/stadiums/" + unused, null)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void matchesAtTheSameTimeNeedDifferentStadiums() throws Exception {
        String one = stadium(), two = stadium();
        String match = match(one, START);
        assertCode(create(one, START.plus(3, ChronoUnit.HOURS), ""), HttpStatus.CONFLICT, "STADIUM_BUSY");
        assertThat(create(one, START.plus(4, ChronoUnit.HOURS), "")).hasStatus(HttpStatus.CREATED);
        assertThat(create(two, START, "")).hasStatus(HttpStatus.CREATED);

        assertCode(update(match, START.plus(1, ChronoUnit.HOURS)), HttpStatus.CONFLICT, "STADIUM_BUSY");   // too close to the second one
        assertThat(update(match, START.minus(1, ChronoUnit.HOURS))).as("not in its own way").hasStatusOk();
    }

    @Test
    void pricesAreSavedWithTheMatchOrNotAtAll() throws Exception {
        String stadium = stadium();
        List<String> blocks = JsonPath.read(body(mvc.get().uri("/api/v1/stadiums/" + stadium + "/layout").exchange()), "$.stands[*].blocks[*].id");
        String price = "{\"blockId\": \"%s\", \"price\": 700}";
        assertCode(create(stadium, START, price.formatted(blocks.get(0))), HttpStatus.UNPROCESSABLE_CONTENT, "PRICES_INCOMPLETE");

        String id = read(create(stadium, START.plus(1, ChronoUnit.DAYS), price.formatted(blocks.get(0)) + "," + price.formatted(blocks.get(1))), "$.id");
        assertThat(send(HttpMethod.GET, "/matches/" + id, null)).hasStatusOk().bodyJson()
                .hasPathSatisfying("$.prices.blocks.length()", v -> v.assertThat().isEqualTo(2))
                .hasPathSatisfying("$.editable", v -> v.assertThat().isEqualTo(true))
                .hasPathSatisfying("$.deletable", v -> v.assertThat().isEqualTo(true));
    }

    @Test
    void deletingAMatchTakesItsDataWithIt() throws Exception {
        String id = match(stadium(), START);
        sale(id, 20);
        send(HttpMethod.PUT, "/matches/" + id + "/waiting-room", "{\"opensAt\": \"%s\", \"maxActive\": 5}".formatted(Instant.now()));
        assertThat(send(HttpMethod.GET, "/matches/" + id + "/waiting-room", null)).bodyJson().extractingPath("$.maxActive").isEqualTo(5);

        assertThat(send(HttpMethod.DELETE, "/matches/" + id, null)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(send(HttpMethod.GET, "/matches/" + id, null)).hasStatus(HttpStatus.NOT_FOUND);
        for (String table : List.of("match_seats", "sales", "waiting_rooms")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE match_id = ?::uuid", Integer.class, id)).as(table).isZero();
        }
    }

    @Test
    void bookedMatchCantBeEditedOrDeleted() {
        booking("CONFIRMED");
        assertCode(update(SEED_MATCH, START), HttpStatus.CONFLICT, "MATCH_HAS_BOOKINGS");
        assertCode(send(HttpMethod.DELETE, "/matches/" + SEED_MATCH, null), HttpStatus.CONFLICT, "MATCH_HAS_BOOKINGS");
        assertThat(send(HttpMethod.GET, "/matches/" + SEED_MATCH, null)).bodyJson().extractingPath("$.editable").isEqualTo(false);
    }

    @Test
    void anExpiredBookingAllowsEditingButNotDeleting() {
        booking("EXPIRED");
        assertThat(update(SEED_MATCH, Instant.parse("2035-01-01T10:00:00Z"))).hasStatusOk();
        assertCode(send(HttpMethod.DELETE, "/matches/" + SEED_MATCH, null), HttpStatus.CONFLICT, "MATCH_HAS_BOOKINGS");
    }

    @Test
    void matchCantMoveBeforeItsSaleEnds() throws Exception {
        String id = match(stadium(), START);
        sale(id, 20);   // ends in an hour
        assertCode(update(id, Instant.now().plus(30, ChronoUnit.MINUTES)), HttpStatus.UNPROCESSABLE_CONTENT, "SALE_AFTER_MATCH_START");
    }

    @Test
    void openSaleCanBeChangedAndEnded() throws Exception {
        String sale = sale(SEED_MATCH, 20);
        assertThat(discount()).isEqualTo(20);
        assertThat(send(HttpMethod.PUT, "/matches/" + SEED_MATCH + "/sales/" + sale, saleJson(35))).hasStatusOk();
        assertThat(discount()).isEqualTo(35);

        String other = match(stadium(), START);
        assertThat(send(HttpMethod.DELETE, "/matches/" + other + "/sales/" + sale, null)).as("another match's URL").hasStatus(HttpStatus.NOT_FOUND);
        assertThat(send(HttpMethod.DELETE, "/matches/" + SEED_MATCH + "/sales/" + sale, null)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(discount()).isZero();
    }

    @Test
    void cancelledMatchLeavesThePublicListButNotTheAdminList() throws Exception {
        String id = match(stadium(), START);
        for (int i = 0; i < 2; i++) {   // twice: safe to repeat
            assertThat(send(HttpMethod.POST, "/matches/" + id + "/cancel", null)).hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("CANCELLED");
        }
        assertThat(body(mvc.get().uri("/api/v1/matches?size=100").exchange())).doesNotContain(id);
        assertThat(body(send(HttpMethod.GET, "/matches", null))).contains(id);
        assertCode(send(HttpMethod.POST, "/matches/" + id + "/sales", saleJson(10)), HttpStatus.CONFLICT, "MATCH_NOT_SCHEDULED");
    }

    @Test
    void startedMatchCantBeCancelled() {
        jdbc.update("UPDATE matches SET starts_at = now() - interval '1 hour' WHERE id = ?::uuid", SEED_MATCH);
        assertCode(send(HttpMethod.POST, "/matches/" + SEED_MATCH + "/cancel", null), HttpStatus.CONFLICT, "MATCH_STARTED");
        assertThat(body(send(HttpMethod.GET, "/matches?past=true", null))).contains(SEED_MATCH);
    }

    private int discount() {
        return JsonPath.read(body(mvc.get().uri("/api/v1/admin/matches/" + SEED_MATCH).header("Authorization", TestTokens.admin()).exchange()),
                "$.prices.blocks[0].blockDiscountPercent");
    }

    private String sale(String match, int percent) {
        return read(send(HttpMethod.POST, "/matches/" + match + "/sales", saleJson(percent)), "$.id");
    }

    private static String saleJson(int percent) {
        return "{\"name\": \"S\", \"startsAt\": \"%s\", \"durationMinutes\": 61, \"discountPercent\": %d}".formatted(Instant.now().minusSeconds(60), percent);
    }

    /** 2 stands × 1 block × 4 seats */
    private String stadium() {
        String id = read(send(HttpMethod.POST, "/stadiums", "{\"name\": \"Oval\", \"country\": \"India\"}"), "$.id");
        String stand = "{\"name\": \"%s\", \"blocks\": [{\"code\": \"A\", \"tier\": \"LOWER\", \"covered\": false, \"rows\": [{\"label\": \"A\", \"seatCount\": 4}]}]}";
        assertThat(send(HttpMethod.PUT, "/stadiums/" + id + "/layout", "{\"stands\": [" + stand.formatted("N") + "," + stand.formatted("S") + "]}")).hasStatusOk();
        return id;
    }

    private String match(String stadium, Instant start) { return read(create(stadium, start, ""), "$.id"); }

    private MvcTestResult create(String stadium, Instant start, String prices) {
        return send(HttpMethod.POST, "/matches", "{\"stadiumId\": \"%s\", \"homeTeam\": \"A\", \"awayTeam\": \"B\", \"startsAt\": \"%s\"%s}"
                .formatted(stadium, start, prices.isEmpty() ? "" : ", \"prices\": [" + prices + "]"));
    }

    private MvcTestResult update(String match, Instant start) {
        return send(HttpMethod.PUT, "/matches/" + match, "{\"homeTeam\": \"C\", \"awayTeam\": \"D\", \"startsAt\": \"%s\"}".formatted(start));
    }

    private void booking(String status) {
        jdbc.update("""
                INSERT INTO bookings (user_id, match_id, status, expires_at, total_amount, idempotency_key, request_hash)
                VALUES (gen_random_uuid(), ?::uuid, ?, now() + interval '10 min', 0, 'k', 'h')""", SEED_MATCH, status);
    }

    private MvcTestResult send(HttpMethod method, String path, String json) {
        var req = mvc.method(method).uri("/api/v1/admin" + path).header("Authorization", TestTokens.admin());
        return (json == null ? req : req.contentType(MediaType.APPLICATION_JSON).content(json)).exchange();
    }

    private static void assertCode(MvcTestResult r, HttpStatus status, String code) {
        assertThat(r).hasStatus(status).bodyJson().extractingPath("$.code").isEqualTo(code);
    }

    private static String body(MvcTestResult r) {
        try { return r.getResponse().getContentAsString(); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    private static String read(MvcTestResult r, String path) { return JsonPath.read(body(r), path); }
}
