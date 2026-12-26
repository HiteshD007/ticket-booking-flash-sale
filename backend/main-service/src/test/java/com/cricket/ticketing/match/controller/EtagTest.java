package com.cricket.ticketing.match.controller;

import com.cricket.ticketing.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

class EtagTest extends IntegrationTest {

    @Test
    void unchangedPublicResponseIs304() {
        String uri = "/api/v1/matches/" + SEED_MATCH;
        String etag = mvc.get().uri(uri).exchange().getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).isNotBlank();
        assertThat(mvc.get().uri(uri).header(HttpHeaders.IF_NONE_MATCH, etag)).hasStatus(HttpStatus.NOT_MODIFIED);
    }
}
