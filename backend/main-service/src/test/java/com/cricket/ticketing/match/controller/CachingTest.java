package com.cricket.ticketing.match.controller;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.TestTokens;
import com.cricket.ticketing.match.config.MatchCacheConfig;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CachingTest extends IntegrationTest {

    static final String PRICES = "/api/v1/matches/" + SEED_MATCH + "/prices";
    static final String KEY = "match-prices::" + SEED_MATCH;

    @Autowired JdbcTemplate jdbc;
    @Autowired CacheManager caches;

    @Test
    void pricesAreCachedAndAnAdminChangeEvictsThem() throws Exception {
        String original = prices();
        assertThat(redis.getExpire(KEY)).isBetween(1L, 10L);

        // A change behind the app's back isn't seen: the second read really comes from Redis.
        jdbc.update("UPDATE match_block_prices SET price = 1 WHERE match_id = ?::uuid", SEED_MATCH);
        assertThat(prices()).isEqualTo(original);   // also proves the JSON survives the round trip unchanged

        String block = JsonPath.read(original, "$.blocks[0].blockId");
        assertThat(mvc.put().uri("/api/v1/admin/matches/" + SEED_MATCH + "/block-prices")
                .header("Authorization", TestTokens.admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"prices\": [{\"blockId\": \"" + block + "\", \"price\": 1234}]}")).hasStatusOk();
        assertThat(redis.hasKey(KEY)).isFalse();
        assertThat(((Number) JsonPath.read(prices(), "$.blocks[0].basePrice")).intValue()).isEqualTo(1234);
    }

    /** By default Spring only sends the delete and doesn't wait: now and then the old value was still there. Hence many tries. */
    @Test
    void anEvictedEntryIsGoneAtOnce() throws Exception {
        String value = prices();
        Cache cache = caches.getCache(MatchCacheConfig.PRICES);
        int stale = 0;
        for (int i = 0; i < 500; i++) {
            redis.opsForValue().set(KEY, value);
            cache.evict(SEED_MATCH);
            if (redis.hasKey(KEY)) stale++;
        }
        assertThat(stale).as("evicted, but still in Redis").isZero();
    }

    @Test
    void cacheControlPerEndpoint() {
        assertCacheControl("/api/v1/matches", "max-age=60, public");
        assertCacheControl("/api/v1/matches/" + SEED_MATCH, "max-age=60, public");
        assertCacheControl(PRICES, "max-age=10, public");
        assertCacheControl("/api/v1/matches/" + SEED_MATCH + "/seat-status", "max-age=1, public");
        assertCacheControl("/api/v1/stadiums/" + SEED_STADIUM + "/layout?v=1", "max-age=31536000, public, immutable");
        assertCacheControl("/api/v1/stadiums/" + SEED_STADIUM + "/layout?v=99", "no-store");
        assertCacheControl("/api/v1/stadiums/" + SEED_STADIUM + "/layout", "no-store");
    }

    @Test
    void errorsAreNotCacheable() {
        assertThat(mvc.get().uri("/api/v1/matches/" + UUID.randomUUID()))
                .headers().hasValue(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate");
    }

    private void assertCacheControl(String uri, String expected) {
        assertThat(mvc.get().uri(uri)).hasStatusOk().headers().hasValue(HttpHeaders.CACHE_CONTROL, expected);
    }

    private String prices() throws Exception {
        return mvc.get().uri(PRICES).exchange().getResponse().getContentAsString();
    }
}
