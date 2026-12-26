package com.cricket.ticketing.match.controller;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.TestTokens;
import com.cricket.ticketing.seat.service.SeatStatusCodec;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole admin setup, end to end: stadium → layout → match → prices → sale → refund policy → block seats.
 * One test on purpose: each step needs the ids from the step before.
 */
class AdminFlowTest extends IntegrationTest {

    @Test
    void adminSetsUpAMatchFromScratch() throws Exception {
        // 1. Stadium: capacity 0 until the layout is imported
        MvcTestResult created = post("/api/v1/admin/stadiums", """
                {"name": "Test Oval", "country": "India", "state": "Karnataka"}""");
        assertThat(created).hasStatus(HttpStatus.CREATED).containsHeader("Location");
        String stadiumId = read(created, "$.id");
        assertThat((Integer) JsonPath.read(body(created), "$.totalCapacity")).isZero();

        // 2. Layout: 2 stands × 1 block × 2 rows × 5 seats = 20 seats; version 1 → 2
        MvcTestResult imported = put("/api/v1/admin/stadiums/" + stadiumId + "/layout", """
                {"stands": [
                  {"name": "North", "gateNumber": "G1", "blocks": [
                    {"code": "NA", "tier": "LOWER", "covered": false, "rows": [
                      {"label": "A", "seatCount": 5, "specialSeats": [{"number": 1, "type": "WHEELCHAIR"}]},
                      {"label": "B", "seatCount": 5}]}]},
                  {"name": "South", "blocks": [
                    {"code": "SA", "tier": "UPPER", "covered": true, "rows": [
                      {"label": "A", "seatCount": 5},
                      {"label": "B", "seatCount": 5}]}]}]}""");
        assertThat(imported).hasStatusOk();
        assertThat((Integer) JsonPath.read(body(imported), "$.totalCapacity")).isEqualTo(20);
        assertThat((Integer) JsonPath.read(body(imported), "$.layoutVersion")).isEqualTo(2);

        MvcTestResult layout = mvc.get().uri("/api/v1/stadiums/" + stadiumId + "/layout").exchange();
        String blockNA = read(layout, "$.stands[0].blocks[0].id");
        String blockSA = read(layout, "$.stands[1].blocks[0].id");
        assertThat((Integer) JsonPath.read(body(layout), "$.stands[1].blocks[0].rows[0].seats[0].index")).isEqualTo(10);
        assertThat((String) JsonPath.read(body(layout), "$.stands[0].blocks[0].rows[0].seats[0].type")).isEqualTo("WHEELCHAIR");

        // 3. Match: creates 20 match_seats in the same transaction
        Instant startsAt = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        MvcTestResult match = post("/api/v1/admin/matches", """
                {"stadiumId": "%s", "homeTeam": "Delhi", "awayTeam": "Kolkata", "startsAt": "%s"}"""
                .formatted(stadiumId, startsAt));
        assertThat(match).hasStatus(HttpStatus.CREATED);
        String matchId = read(match, "$.id");

        // The layout is now frozen (seat_index is published)
        assertThat(put("/api/v1/admin/stadiums/" + stadiumId + "/layout", """
                {"stands": [{"name": "X", "blocks": [{"code": "X", "tier": "LOWER", "covered": false,
                  "rows": [{"label": "A", "seatCount": 1}]}]}]}"""))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson().extractingPath("$.code").isEqualTo("LAYOUT_IN_USE");

        // 4. Prices + a sale open right now → finalPrice has the discount
        assertThat(put("/api/v1/admin/matches/" + matchId + "/block-prices", """
                {"prices": [{"blockId": "%s", "price": 1000}, {"blockId": "%s", "price": 500}]}"""
                .formatted(blockNA, blockSA)))
                .hasStatusOk();

        // Overlapping sales are allowed (D-020); per seat, the best discount wins.
        Instant now = Instant.now();
        assertThat(post("/api/v1/admin/matches/" + matchId + "/sales", """
                {"name": "Everything 25%%", "startsAt": "%s", "endsAt": "%s", "discountPercent": 25}"""
                .formatted(now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.HOURS))))
                .hasStatus(HttpStatus.CREATED);
        assertThat(post("/api/v1/admin/matches/" + matchId + "/sales", """
                {"name": "South 40%%", "startsAt": "%s", "durationMinutes": 120, "discountPercent": 40,
                 "scope": "BLOCKS", "blockIds": ["%s"]}"""
                .formatted(now.minus(1, ChronoUnit.HOURS), blockSA)))
                .hasStatus(HttpStatus.CREATED)
                .bodyJson().extractingPath("$.scope").isEqualTo("BLOCKS");
        assertThat(post("/api/v1/admin/matches/" + matchId + "/sales", """
                {"name": "Seat 3 at 60%%", "startsAt": "%s", "durationMinutes": 60, "discountPercent": 60,
                 "scope": "SEATS", "seatIndexes": [3]}"""
                .formatted(now.minus(10, ChronoUnit.MINUTES))))
                .hasStatus(HttpStatus.CREATED);

        assertThat(mvc.get().uri("/api/v1/matches/" + matchId + "/prices"))
                .hasStatusOk()
                .bodyJson()
                .hasPathSatisfying("$.activeSales.length()", v -> v.assertThat().isEqualTo(3))
                // NA: only the ALL sale → 1000 − 25% = 750
                .hasPathSatisfying("$.blocks[?(@.blockCode == 'NA')].blockFinalPrice", v -> v.assertThat().isEqualTo(List.of(750.0)))
                // SA: ALL 25% and BLOCKS 40% → best = 40% → 500 − 40% = 300
                .hasPathSatisfying("$.blocks[?(@.blockCode == 'SA')].blockFinalPrice", v -> v.assertThat().isEqualTo(List.of(300.0)));

        // A sale can't have both endsAt and durationMinutes
        assertThat(post("/api/v1/admin/matches/" + matchId + "/sales", """
                {"name": "Bad", "startsAt": "%s", "endsAt": "%s", "durationMinutes": 10, "discountPercent": 10}"""
                .formatted(now, now.plus(1, ChronoUnit.HOURS))))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .bodyJson().extractingPath("$.code").isEqualTo("INVALID_SALE_WINDOW");

        // 5. Refund policy (sent unsorted; returned sorted by hours, descending)
        assertThat(put("/api/v1/admin/matches/" + matchId + "/refund-policy", """
                {"tiers": [{"minHoursBeforeStart": 0, "refundPercent": 0},
                           {"minHoursBeforeStart": 168, "refundPercent": 90}]}"""))
                .hasStatusOk()
                .bodyJson().extractingPath("$[0].minHoursBeforeStart").isEqualTo(168);

        // 6. Block seats 0 and 1 → seat-status shows them BLOCKED
        assertThat(patch("/api/v1/admin/matches/" + matchId + "/seats", """
                {"seatIndexes": [0, 1, 1], "action": "BLOCK"}"""))
                .hasStatusOk()
                .bodyJson()
                .hasPathSatisfying("$.requested", v -> v.assertThat().isEqualTo(2))
                .hasPathSatisfying("$.updated", v -> v.assertThat().isEqualTo(2));

        byte[] status = mvc.get().uri("/api/v1/matches/" + matchId + "/seat-status").exchange()
                .getResponse().getContentAsByteArray();
        assertThat(status).hasSize(5);   // 20 seats / 4
        assertThat(List.of(SeatStatusCodec.get(status, 0), SeatStatusCodec.get(status, 1), SeatStatusCodec.get(status, 2)))
                .containsExactly(SeatStatusCodec.BLOCKED, SeatStatusCodec.BLOCKED, SeatStatusCodec.AVAILABLE);
    }

    @Test
    void invalidBodyListsEveryBadField() {
        assertThat(post("/api/v1/admin/stadiums", """
                {"name": "", "country": ""}"""))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .hasPathSatisfying("$.code", v -> v.assertThat().isEqualTo("VALIDATION_FAILED"))
                .hasPathSatisfying("$.errors.length()", v -> v.assertThat().isEqualTo(2));
    }

    @Test
    void matchOnStadiumWithoutLayoutIs422() throws Exception {
        String stadiumId = read(post("/api/v1/admin/stadiums", """
                {"name": "Empty", "country": "India"}"""), "$.id");
        assertThat(post("/api/v1/admin/matches", """
                {"stadiumId": "%s", "homeTeam": "A", "awayTeam": "B", "startsAt": "2030-01-01T00:00:00Z"}"""
                .formatted(stadiumId)))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .bodyJson().extractingPath("$.code").isEqualTo("STADIUM_HAS_NO_LAYOUT");
    }

    private MvcTestResult post(String uri, String json) {
        return mvc.post().uri(uri).header("Authorization", TestTokens.admin()).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    private MvcTestResult put(String uri, String json) {
        return mvc.put().uri(uri).header("Authorization", TestTokens.admin()).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    private MvcTestResult patch(String uri, String json) {
        return mvc.patch().uri(uri).header("Authorization", TestTokens.admin()).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    private static String body(MvcTestResult r) throws Exception {
        return r.getResponse().getContentAsString();
    }

    private static String read(MvcTestResult r, String path) throws Exception {
        return JsonPath.read(body(r), path);
    }
}
