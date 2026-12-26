package com.cricket.ticketing.match.controller;

import com.cricket.ticketing.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

class MatchControllerTest extends IntegrationTest {

    @Test
    void listsUpcomingMatches() {
        assertThat(mvc.get().uri("/api/v1/matches?from=2027-01-01T00:00:00Z&size=5"))
                .hasStatusOk()
                .bodyJson()
                .hasPathSatisfying("$.items[0].id", v -> v.assertThat().isEqualTo(SEED_MATCH))
                .hasPathSatisfying("$.items[0].stadiumName", v -> v.assertThat().isEqualTo("Demo Cricket Ground"))
                .hasPathSatisfying("$.items[0].openDiscountPercent", v -> v.assertThat().isEqualTo(0))
                .hasPathSatisfying("$.items[0].nextSaleStartsAt", v -> v.assertThat().isNotNull())   // seed sale: March 2027
                .hasPathSatisfying("$.size", v -> v.assertThat().isEqualTo(5));
    }

    @Test
    void matchAfterFromIsExcluded() {
        assertThat(mvc.get().uri("/api/v1/matches?from=2027-04-01T00:00:00Z"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.totalElements").isEqualTo(0);
    }

    @Test
    void detailIncludesStadiumSalesAndPolicy() {
        assertThat(mvc.get().uri("/api/v1/matches/{id}", SEED_MATCH))
                .hasStatusOk()
                .bodyJson()
                .hasPathSatisfying("$.stadium.layoutVersion", v -> v.assertThat().isEqualTo(1))
                .hasPathSatisfying("$.stadium.totalCapacity", v -> v.assertThat().isEqualTo(1920))
                .hasPathSatisfying("$.sales.length()", v -> v.assertThat().isEqualTo(1))
                .hasPathSatisfying("$.refundPolicy[0].minHoursBeforeStart", v -> v.assertThat().isEqualTo(168));
    }

    @Test
    void pricesWithNoOpenSaleUseBasePrice() {
        // The seed sale is in March 2027, so it isn't open now.
        assertThat(mvc.get().uri("/api/v1/matches/{id}/prices", SEED_MATCH))
                .hasStatusOk()
                .bodyJson()
                .hasPathSatisfying("$.activeSales.length()", v -> v.assertThat().isEqualTo(0))
                .hasPathSatisfying("$.blocks.length()", v -> v.assertThat().isEqualTo(12))
                .hasPathSatisfying("$.blocks[0].blockFinalPrice", v -> v.assertThat().isEqualTo(1500.0));
    }

    @Test
    void unknownMatchIsProblemDetail404() {
        assertThat(mvc.get().uri("/api/v1/matches/{id}", "00000000-0000-0000-0000-000000000000"))
                .hasStatus(HttpStatus.NOT_FOUND)
                .bodyJson()
                .hasPathSatisfying("$.code", v -> v.assertThat().isEqualTo("MATCH_NOT_FOUND"))
                .hasPathSatisfying("$.status", v -> v.assertThat().isEqualTo(404));
    }

    @Test
    void pageSizeOverLimitIs400() {
        assertThat(mvc.get().uri("/api/v1/matches?size=500")).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void malformedIdIs400NotServerError() {
        assertThat(mvc.get().uri("/api/v1/matches/not-a-uuid")).hasStatus(HttpStatus.BAD_REQUEST);
    }
}
